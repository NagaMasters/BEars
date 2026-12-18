package it.riccardo.listen

import android.content.Context
import java.io.File
import java.util.Calendar
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Una trascrizione salvata. L'audio non viene copiato: si conserva solo il testo e pochi dati. */
data class HistoryEntry(
    val id: String,          // nome del file audio: evita duplicati se si trascrive due volte lo stesso vocale
    val time: Long,          // quando è arrivato il vocale
    val durationMs: Long,    // 0 se non nota
    val sender: String?,
    val text: String,
)

/**
 * Archivio unico, un file di testo compresso (gzip): un migliaio di trascrizioni
 * pesa poche centinaia di KB. Tutto resta sul telefono.
 */
object HistoryStore {
    private const val FILE = "history.gz"
    private var cache: List<HistoryEntry>? = null

    @Synchronized
    fun load(context: Context, force: Boolean = false): List<HistoryEntry> {
        if (!force) cache?.let { return it }
        val file = File(context.filesDir, FILE)
        var list = if (file.exists()) {
            runCatching { GZIPInputStream(file.inputStream()).bufferedReader().use { decode(it.readText()) } }
                .getOrDefault(emptyList())
        } else {
            migrate(context)
        }
        list = list.sortedByDescending { it.time }
        cache = list
        return list
    }

    @Synchronized
    fun add(context: Context, entry: HistoryEntry): List<HistoryEntry> =
        save(context, listOf(entry) + load(context).filter { it.id != entry.id })

    @Synchronized
    fun remove(context: Context, ids: Set<String>): List<HistoryEntry> =
        save(context, load(context).filter { it.id !in ids })

    @Synchronized
    fun clear(context: Context): List<HistoryEntry> = save(context, emptyList())

    /** Occupazione su disco, in byte. */
    fun size(context: Context): Long = File(context.filesDir, FILE).takeIf { it.exists() }?.length() ?: 0L

    private fun save(context: Context, list: List<HistoryEntry>): List<HistoryEntry> {
        val sorted = list.sortedByDescending { it.time }
        val file = File(context.filesDir, FILE)
        if (sorted.isEmpty()) {
            file.delete()
        } else {
            // Scrittura in un file d'appoggio: un'interruzione non rovina l'archivio
            val tmp = File(context.filesDir, "$FILE.tmp")
            GZIPOutputStream(tmp.outputStream()).bufferedWriter().use { it.write(encode(sorted)) }
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
        cache = sorted
        return sorted
    }

    /** Le trascrizioni delle versioni precedenti stavano nelle preferenze: si spostano qui una volta sola. */
    private fun migrate(context: Context): List<HistoryEntry> {
        val old = context.getSharedPreferences("transcripts", Context.MODE_PRIVATE)
        val entries = old.all.mapNotNull { (name, text) ->
            (text as? String)?.let { HistoryEntry(name, timeFromName(name) ?: System.currentTimeMillis(), 0L, null, it) }
        }
        if (entries.isNotEmpty()) {
            save(context, entries)
            old.edit().clear().apply()
        }
        return entries
    }
}

/** "PTT-20261218-WA0001.opus" → 18 dicembre 2026. */
fun timeFromName(name: String): Long? {
    val m = Regex("(20\\d{2})(\\d{2})(\\d{2})").find(name) ?: return null
    val (y, mo, d) = m.destructured
    if (mo.toInt() !in 1..12 || d.toInt() !in 1..31) return null
    return Calendar.getInstance().apply { clear(); set(y.toInt(), mo.toInt() - 1, d.toInt(), 12, 0) }.timeInMillis
}

private fun esc(s: String) = buildString {
    for (ch in s) when (ch) {
        '\\' -> append("\\\\")
        '\t' -> append("\\t")
        '\n' -> append("\\n")
        '\r' -> {}
        else -> append(ch)
    }
}

private fun unesc(s: String) = buildString {
    var i = 0
    while (i < s.length) {
        val ch = s[i]
        if (ch == '\\' && i + 1 < s.length) {
            i++
            append(when (s[i]) { 't' -> '\t'; 'n' -> '\n'; else -> s[i] })
        } else append(ch)
        i++
    }
}

internal fun encode(list: List<HistoryEntry>): String = list.joinToString("\n") {
    listOf(esc(it.id), it.time, it.durationMs, esc(it.sender.orEmpty()), esc(it.text)).joinToString("\t")
}

internal fun decode(raw: String): List<HistoryEntry> = raw.lineSequence().mapNotNull { line ->
    val p = line.split('\t')
    if (p.size != 5) return@mapNotNull null
    val time = p[1].toLongOrNull() ?: return@mapNotNull null
    HistoryEntry(unesc(p[0]), time, p[2].toLongOrNull() ?: 0L, unesc(p[3]).ifEmpty { null }, unesc(p[4]))
}.toList()
