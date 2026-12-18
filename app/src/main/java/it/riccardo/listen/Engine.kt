package it.riccardo.listen

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteOrder

/** Trascrizione sul telefono. Il modello resta in memoria per due minuti dopo l'ultimo uso. */
object Engine {
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var recognizer: OfflineRecognizer? = null
    private var idle: Job? = null

    suspend fun transcribe(context: Context, uri: Uri): String = lock.withLock {
        idle?.cancel()
        withContext(Dispatchers.Default) {
            try {
                val engine = recognizer ?: try {
                    // Il motore nativo sta nella memoria privata dell'app, scaricato a parte
                    NativeLoader.dir = ModelStore.engineDir(context)
                    load(context.applicationContext).also { recognizer = it }
                } catch (e: LinkageError) {
                    throw TranscriptionError("Motore di trascrizione non caricabile: scaricalo di nuovo dalle impostazioni.")
                }
                val parts = mutableListOf<String>()
                decodeInChunks(context, uri) { samples, rate ->
                    ensureActive()
                    val stream = engine.createStream()
                    try {
                        stream.acceptWaveform(samples, rate)
                        engine.decode(stream)
                        parts.add(engine.getResult(stream).text.trim())
                    } finally {
                        stream.release()
                    }
                }
                parts.filter { it.isNotEmpty() }.joinToString(" ")
            } finally {
                idle = scope.launch { delay(120_000); release() }
            }
        }
    }

    fun release() {
        scope.launch {
            lock.withLock {
                recognizer?.release()
                recognizer = null
            }
        }
    }

    private fun load(context: Context): OfflineRecognizer {
        val dir = ModelStore.dir(context)
        fun path(name: String) = File(dir, name).absolutePath
        return OfflineRecognizer(
            config = OfflineRecognizerConfig(
                modelConfig = OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(
                        encoder = path(MODEL_FILES[0]), decoder = path(MODEL_FILES[1]), joiner = path(MODEL_FILES[2]),
                    ),
                    tokens = path(MODEL_FILES[3]),
                    numThreads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4),
                    modelType = "nemo_transducer",
                ),
            ),
        )
    }
}

/** Decodifica l'audio e lo consegna a pezzi di circa 30 secondi, tagliati nelle pause. */
private fun decodeInChunks(context: Context, uri: Uri, onChunk: (FloatArray, Int) -> Unit) {
    val extractor = MediaExtractor()
    var codec: MediaCodec? = null
    try {
        extractor.setDataSource(context, uri, null)
        val track = (0 until extractor.trackCount).first {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
        }
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec = decoder
        decoder.configure(format, null, null, 0)
        decoder.start()

        var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var isFloat = false
        val chunker = Chunker()
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var stuck = 0
        while (stuck < 500) {
            if (!inputDone) {
                val i = decoder.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    val n = extractor.readSampleData(decoder.getInputBuffer(i)!!, 0)
                    if (n < 0) {
                        decoder.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        decoder.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val o = decoder.dequeueOutputBuffer(info, 10_000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val out = decoder.outputFormat
                rate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                isFloat = out.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                    out.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
            } else if (o >= 0) {
                stuck = 0
                val buffer = decoder.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                buffer.position(info.offset).limit(info.offset + info.size)
                val mono = if (isFloat) {
                    val f = buffer.asFloatBuffer()
                    FloatArray(f.remaining() / channels) { i -> var s = 0f; for (c in 0 until channels) s += f.get(i * channels + c); s / channels }
                } else {
                    val f = buffer.asShortBuffer()
                    FloatArray(f.remaining() / channels) { i -> var s = 0f; for (c in 0 until channels) s += f.get(i * channels + c) / 32768f; s / channels }
                }
                decoder.releaseOutputBuffer(o, false)
                chunker.add(mono, rate, onChunk)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            } else if (inputDone) {
                stuck++
            }
        }
        chunker.finish(rate, onChunk)
    } finally {
        runCatching { codec?.stop() }
        codec?.release()
        extractor.release()
    }
}

class Chunker {
    private var data = FloatArray(0)
    private var size = 0

    fun add(samples: FloatArray, rate: Int, onChunk: (FloatArray, Int) -> Unit) {
        if (size + samples.size > data.size) data = data.copyOf(maxOf(size + samples.size, data.size * 2))
        samples.copyInto(data, size)
        size += samples.size
        while (size >= rate * 30) {
            val cut = quietest(data, rate * 22, rate * 30, rate / 5)
            onChunk(data.copyOfRange(0, cut), rate)
            data.copyInto(data, 0, cut, size)
            size -= cut
        }
    }

    fun finish(rate: Int, onChunk: (FloatArray, Int) -> Unit) {
        if (size > rate / 10) onChunk(data.copyOfRange(0, size), rate)
        size = 0
    }
}

/** Centro della finestra più silenziosa tra from e to. */
fun quietest(data: FloatArray, from: Int, to: Int, window: Int): Int {
    var best = to
    var lowest = Float.MAX_VALUE
    var start = from
    while (start + window <= to) {
        var energy = 0f
        for (i in start until start + window) energy += data[i] * data[i]
        if (energy < lowest) { lowest = energy; best = start + window / 2 }
        start += window / 2
    }
    return best
}
