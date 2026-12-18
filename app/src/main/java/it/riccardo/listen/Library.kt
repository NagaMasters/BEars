package it.riccardo.listen

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.nio.ByteBuffer

data class Audio(val uri: Uri, val name: String, val modified: Long)
data class AudioInfo(val durationMs: Long, val bars: List<Float>)

const val BAR_COUNT = 36
private val EXTENSIONS = setOf("opus", "ogg", "m4a", "mp3", "aac", "amr", "wav")

/** Legge ricorsivamente una cartella concessa dall'utente (i vocali sono divisi in sottocartelle). */
fun scan(context: Context, tree: Uri): List<Audio> {
    val out = mutableListOf<Audio>()
    val pending = ArrayDeque(listOf(DocumentsContract.getTreeDocumentId(tree)))
    val columns = arrayOf(
        Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE, Document.COLUMN_LAST_MODIFIED,
    )
    while (pending.isNotEmpty()) {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, pending.removeFirst())
        context.contentResolver.query(children, columns, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val name = c.getString(1) ?: continue
                if (c.getString(2) == Document.MIME_TYPE_DIR) {
                    // "Sent" contiene i file inviati, ".Links" e simili non servono
                    if (!name.startsWith(".") && !name.equals("Sent", true)) pending.add(id)
                } else if (name.substringAfterLast('.').lowercase() in EXTENSIONS) {
                    out.add(Audio(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, c.getLong(3)))
                }
            }
        }
    }
    return out
}

/** Durata e forma d'onda. La dimensione dei pacchetti audio approssima il volume senza decodificare. */
fun readInfo(context: Context, uri: Uri): AudioInfo {
    val duration = runCatching {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
        } finally {
            r.release()
        }
    }.getOrDefault(0L)

    val sizes = mutableListOf<Int>()
    runCatching {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            ex.selectTrack(0)
            val buffer = ByteBuffer.allocate(256 * 1024)
            while (sizes.size < 30_000) {
                val n = ex.readSampleData(buffer, 0)
                if (n < 0) break
                sizes.add(n)
                ex.advance()
            }
        } finally {
            ex.release()
        }
    }
    return AudioInfo(duration, toBars(sizes))
}

fun toBars(sizes: List<Int>): List<Float> {
    if (sizes.isEmpty()) return List(BAR_COUNT) { 0.25f }
    val averages = List(BAR_COUNT) { i ->
        val from = i * sizes.size / BAR_COUNT
        val to = maxOf(from + 1, (i + 1) * sizes.size / BAR_COUNT)
        sizes.subList(from, minOf(to, sizes.size)).average().toFloat()
    }
    val min = averages.min()
    val range = averages.max() - min
    return averages.map { if (range <= 0f) 0.4f else 0.15f + 0.85f * (it - min) / range }
}
