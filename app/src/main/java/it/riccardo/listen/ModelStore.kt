package it.riccardo.listen

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.security.MessageDigest

private const val URL =
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2"
private const val SHA256 = "a2bc508667e1016024d4a335627c1f3d866a0b9e70a2279fed299b18e756e3d1"
private const val SIZE = 488251891L
val MODEL_FILES = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt")

// Motore nativo: si scarica solo se si sceglie la trascrizione sul telefono (ne servono 2 librerie dell'AAR ufficiale)
private const val ENGINE_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar"
private const val ENGINE_SHA256 = "1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc"
private const val ENGINE_SIZE = 58117176L
val ENGINE_FILES = listOf("libonnxruntime.so", "libsherpa-onnx-jni.so")
private const val ENGINE_ABI = "jni/arm64-v8a/"

sealed interface ModelState {
    data object Missing : ModelState
    data class Downloading(val progress: Float, val waiting: Boolean, val engine: Boolean = false) : ModelState
    data class Installing(val progress: Float) : ModelState
    data object Ready : ModelState
    data class Failed(val message: String) : ModelState
}

/** Scarica motore e Parakeet 0.6B con il gestore download di Android e li installa nella memoria privata. */
object ModelStore {
    val state = MutableStateFlow<ModelState>(ModelState.Missing)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    fun dir(context: Context) = File(context.filesDir, "model")
    fun engineDir(context: Context) = File(context.filesDir, "engine")
    private fun archive(context: Context) = File(context.getExternalFilesDir(null), "model.tar.bz2")
    private fun engineArchive(context: Context) = File(context.getExternalFilesDir(null), "engine.aar")
    private fun prefs(context: Context) = context.getSharedPreferences("model", Context.MODE_PRIVATE)
    private fun modelReady(context: Context) = MODEL_FILES.all { File(dir(context), it).length() > 0 }
    private fun engineReady(context: Context) = ENGINE_FILES.all { File(engineDir(context), it).length() > 0 }
    private fun ready(context: Context) = engineReady(context) && modelReady(context)

    /** Aggiorna lo stato e riprende un download o un'installazione rimasti a metà. */
    @Synchronized
    fun refresh(context: Context) {
        val app = context.applicationContext
        if (job?.isActive == true) return
        if (ready(app)) { state.value = ModelState.Ready; return }
        val id = prefs(app).getLong("download", -1)
        if (id < 0) { if (state.value !is ModelState.Failed) state.value = ModelState.Missing; return }
        val engine = prefs(app).getString("stage", "model") == "engine"
        job = scope.launch { follow(app, id, engine) }
    }

    fun download(context: Context) {
        val app = context.applicationContext
        if (job?.isActive == true) return
        val external = app.getExternalFilesDir(null)
        if (external == null || external.usableSpace < 1_300_000_000L) {
            state.value = ModelState.Failed("Servono almeno 1,3 GB liberi.")
            return
        }
        // Prima il motore (se manca), poi il modello: lo segue follow() in automatico
        val engine = !engineReady(app)
        enqueue(app, engine)
        state.value = ModelState.Downloading(0f, false, engine)
        refresh(app)
    }

    private fun enqueue(app: Context, engine: Boolean): Long {
        val file = if (engine) engineArchive(app) else archive(app)
        file.delete()
        val request = DownloadManager.Request(Uri.parse(if (engine) ENGINE_URL else URL))
            .setTitle(if (engine) "BListen and Transcribe: motore di trascrizione" else "BListen and Transcribe: modello di trascrizione")
            .setDestinationInExternalFilesDir(app, null, file.name)
        val id = app.getSystemService(DownloadManager::class.java).enqueue(request)
        prefs(app).edit().putLong("download", id).putString("stage", if (engine) "engine" else "model").apply()
        return id
    }

    fun delete(context: Context) {
        val app = context.applicationContext
        job?.cancel()
        job = null
        val id = prefs(app).getLong("download", -1)
        if (id >= 0) app.getSystemService(DownloadManager::class.java).remove(id)
        Engine.release()
        dir(app).deleteRecursively()
        engineDir(app).deleteRecursively()
        archive(app).delete()
        engineArchive(app).delete()
        prefs(app).edit().clear().apply()
        state.value = ModelState.Missing
    }

    private suspend fun follow(context: Context, startId: Long, startEngine: Boolean) {
        var id = startId
        var engine = startEngine
        while (true) {
            if (!await(context, id, engine)) return
            if (engine) {
                runCatching { installEngine(context) }.onFailure {
                    return fail(context, "Installazione del motore non riuscita: ${it.message}")
                }
                engineArchive(context).delete()
                if (!modelReady(context)) {
                    id = enqueue(context, false)
                    engine = false
                    continue
                }
                prefs(context).edit().remove("download").remove("stage").apply()
                state.value = ModelState.Ready
                return
            }
            runCatching { install(context) }
                .onSuccess { state.value = ModelState.Ready }
                .onFailure { fail(context, "Installazione non riuscita: ${it.message}") }
            prefs(context).edit().remove("download").remove("stage").apply()
            archive(context).delete()
            return
        }
    }

    /** Aspetta la fine di un download; false se è fallito (lo stato è già aggiornato). */
    private suspend fun await(context: Context, id: Long, engine: Boolean): Boolean {
        val manager = context.getSystemService(DownloadManager::class.java)
        val size = if (engine) ENGINE_SIZE else SIZE
        while (true) {
            var status = DownloadManager.STATUS_FAILED
            var done = 0L
            manager.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                if (c.moveToFirst()) {
                    status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                }
            }
            if (status == DownloadManager.STATUS_SUCCESSFUL) return true
            if (status == DownloadManager.STATUS_FAILED) { fail(context, "Download non riuscito. Riprova."); return false }
            state.value = ModelState.Downloading(
                (done.toFloat() / size).coerceIn(0f, 1f), status != DownloadManager.STATUS_RUNNING, engine,
            )
            delay(700)
        }
    }

    /** Estrae dall'AAR ufficiale solo le due librerie arm64 che servono. */
    private fun installEngine(context: Context) {
        state.value = ModelState.Installing(0f)
        val tmp = File(context.filesDir, "engine.tmp")
        tmp.deleteRecursively()
        check(tmp.mkdirs()) { "cartella non creata" }
        val digest = MessageDigest.getInstance("SHA-256")
        engineArchive(context).inputStream().buffered(1 shl 16).use { file ->
            val counted = Counting(file, digest) { state.value = ModelState.Installing((it.toFloat() / ENGINE_SIZE).coerceIn(0f, 1f)) }
            extractEngine(counted, tmp)
            val rest = ByteArray(1 shl 16)
            while (counted.read(rest) >= 0) Unit
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        check(hash == ENGINE_SHA256) { "file danneggiato" }
        ENGINE_FILES.forEach { File(tmp, it).setReadOnly() }
        engineDir(context).deleteRecursively()
        check(tmp.renameTo(engineDir(context))) { "spostamento non riuscito" }
    }

    fun extractEngine(input: InputStream, target: File) {
        val zip = java.util.zip.ZipInputStream(input)
        val found = mutableSetOf<String>()
        while (true) {
            val entry = zip.nextEntry ?: break
            val name = entry.name.removePrefix(ENGINE_ABI)
            if (entry.isDirectory || entry.name != ENGINE_ABI + name || name !in ENGINE_FILES) continue
            File(target, name).outputStream().use { zip.copyTo(it, 1 shl 16) }
            found.add(name)
        }
        check(found.size == ENGINE_FILES.size) { "archivio incompleto" }
    }

    private fun fail(context: Context, message: String) {
        prefs(context).edit().remove("download").remove("stage").apply()
        state.value = ModelState.Failed(message)
    }

    private fun install(context: Context) {
        val source = archive(context)
        state.value = ModelState.Installing(0f)
        val tmp = File(context.filesDir, "model.tmp")
        tmp.deleteRecursively()
        check(tmp.mkdirs()) { "cartella non creata" }
        val digest = MessageDigest.getInstance("SHA-256")
        source.inputStream().buffered(1 shl 16).use { file ->
            val counted = Counting(file, digest) { state.value = ModelState.Installing((it.toFloat() / SIZE).coerceIn(0f, 1f)) }
            extract(counted, tmp)
            // Legge il resto del file, così l'impronta copre tutti i byte
            val rest = ByteArray(1 shl 16)
            while (counted.read(rest) >= 0) Unit
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        check(hash == SHA256) { "file danneggiato" }
        dir(context).deleteRecursively()
        check(tmp.renameTo(dir(context))) { "spostamento non riuscito" }
    }

    /** Estrae solo i file del modello, ignorando i percorsi interni all'archivio. */
    fun extract(input: InputStream, target: File) {
        val tar = TarArchiveInputStream(BZip2CompressorInputStream(input))
        val found = mutableSetOf<String>()
        while (true) {
            val entry = tar.nextEntry ?: break
            val name = entry.name.substringAfterLast('/')
            if (entry.isDirectory || name !in MODEL_FILES) continue
            File(target, name).outputStream().use { tar.copyTo(it, 1 shl 16) }
            found.add(name)
        }
        check(found.size == MODEL_FILES.size) { "archivio incompleto" }
    }

    private class Counting(input: InputStream, val digest: MessageDigest, val progress: (Long) -> Unit) :
        FilterInputStream(input) {
        private var total = 0L
        private var reported = 0L
        override fun read(): Int {
            val b = super.read()
            if (b >= 0) { digest.update(b.toByte()); count(1) }
            return b
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) { digest.update(b, off, n); count(n) }
            return n
        }
        private fun count(n: Int) {
            total += n
            if (total - reported > 2_000_000) { reported = total; progress(total) }
        }
    }
}
