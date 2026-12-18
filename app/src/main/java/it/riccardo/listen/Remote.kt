package it.riccardo.listen

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class RemoteSettings(
    val enabled: Boolean = false,
    val home: String = "",
    val away: String = "",
    val token: String = "",
) {
    val complete get() = token.isNotBlank() && (home.isNotBlank() || away.isNotBlank())

    fun save(context: Context) = prefs(context).edit()
        .putBoolean("enabled", enabled).putString("home", home.trim())
        .putString("away", away.trim()).putString("token", token.trim()).apply()

    companion object {
        private fun prefs(context: Context) = context.getSharedPreferences("remote", Context.MODE_PRIVATE)
        fun load(context: Context) = prefs(context).run {
            RemoteSettings(
                getBoolean("enabled", false), getString("home", "")!!,
                getString("away", "")!!, getString("token", "")!!,
            )
        }
    }
}

/** L'errore ha un messaggio da mostrare all'utente. */
class TranscriptionError(message: String) : IOException(message)

/** HTTP senza cifratura solo verso rete di casa o Tailscale, altrimenti serve HTTPS. */
fun allowedServer(address: String): Boolean {
    val url = runCatching { URL(address) }.getOrNull() ?: return false
    if (url.host.isEmpty()) return false
    if (url.protocol == "https") return true
    if (url.protocol != "http") return false
    val host = url.host.lowercase()
    if (host.endsWith(".local") || host.endsWith(".ts.net")) return true
    val parts = host.split('.').map { it.toIntOrNull() ?: return false }
    if (parts.size != 4 || parts.any { it !in 0..255 }) return false
    val (a, b) = parts
    return a == 10 || a == 127 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 100 && b in 64..127)
}

fun normalize(address: String): String {
    val a = address.trim().trimEnd('/')
    return if (a.isEmpty() || "://" in a) a else "http://$a"
}

object Remote {
    /** Primo indirizzo che risponde e accetta il token: prima quello di casa, poi quello fuori. */
    private fun findServer(settings: RemoteSettings): String {
        val addresses = listOf(settings.home, settings.away).map(::normalize).filter { it.isNotEmpty() }
        if (addresses.isEmpty()) throw TranscriptionError("Manca l'indirizzo del NAS.")
        if (!addresses.all(::allowedServer)) {
            throw TranscriptionError("Con http usa un indirizzo di casa o di Tailscale.")
        }
        for (address in addresses) {
            val code = runCatching {
                val c = open("$address/", settings.token)
                c.readTimeout = 5000
                try { c.responseCode } finally { c.disconnect() }
            }.getOrNull() ?: continue
            if (code == 200) return address
            if (code == 401) throw TranscriptionError("Token errato.")
        }
        throw TranscriptionError("NAS non raggiungibile. Controlla rete o Tailscale.")
    }

    private fun open(address: String, token: String) = (URL(address).openConnection() as HttpURLConnection).apply {
        connectTimeout = 3000
        instanceFollowRedirects = false
        setRequestProperty("Authorization", "Bearer ${token.trim()}")
    }

    suspend fun test(settings: RemoteSettings): String = withContext(Dispatchers.IO) {
        try {
            "Collegato a ${findServer(settings)}"
        } catch (e: TranscriptionError) {
            e.message!!
        }
    }

    suspend fun transcribe(context: Context, uri: Uri, settings: RemoteSettings): String = withContext(Dispatchers.IO) {
        val server = findServer(settings)
        val audio = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw TranscriptionError("Audio non leggibile.")
        val connection = open("$server/transcribe", settings.token)
        try {
            connection.readTimeout = 10 * 60_000
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(audio.size)
            connection.outputStream.use { it.write(audio) }
            if (connection.responseCode != 200) {
                throw TranscriptionError("Il NAS ha risposto con un errore (${connection.responseCode}).")
            }
            JSONObject(connection.inputStream.bufferedReader().readText()).getString("text")
        } catch (e: TranscriptionError) {
            throw e
        } catch (e: IOException) {
            throw TranscriptionError("Connessione al NAS interrotta.")
        } finally {
            connection.disconnect()
        }
    }
}

/** Sceglie dove trascrivere, secondo le impostazioni. */
object Transcription {
    fun available(context: Context, model: ModelState): Boolean {
        val remote = RemoteSettings.load(context)
        return if (remote.enabled) remote.complete else model == ModelState.Ready
    }

    suspend fun run(context: Context, uri: Uri): String {
        val remote = RemoteSettings.load(context)
        return if (remote.enabled) Remote.transcribe(context, uri, remote) else Engine.transcribe(context, uri)
    }
}
