package it.riccardo.listen

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * Un vocale visto nelle notifiche: chi l'ha mandato, quando, quanto dura (-1 se non indicato),
 * in quale chat (il gruppo, oppure la persona stessa) e se quella chat è un gruppo.
 */
data class VoiceNotice(
    val sender: String,
    val time: Long,
    val seconds: Int,
    val chat: String = sender,
    val group: Boolean = false,
) {
    /** Nome mostrato quando la chat non è già nota dal contesto: «Marco · Calcetto». */
    val label: String get() = if (group) "$sender · $chat" else sender
}

private const val MIC = "\uD83C\uDFA4"
private val DURATION = Regex("""(\d{1,3}):(\d{2})""")

/**
 * Abbina un file a una notifica per orario e durata. Se più mittenti sono compatibili
 * non mostra nulla: meglio nessun nome che un nome sbagliato.
 */
fun matchNotice(modified: Long, durationMs: Long, notices: List<VoiceNotice>): VoiceNotice? =
    notices.filter {
        val gap = abs(modified - it.time)
        if (it.seconds < 0) gap <= 30_000
        else gap <= 120_000 && durationMs > 0 && abs(durationMs - it.seconds * 1000L) <= 1500
    }.distinctBy { it.chat to it.sender }.singleOrNull()

fun matchSender(modified: Long, durationMs: Long, notices: List<VoiceNotice>): String? =
    matchNotice(modified, durationMs, notices)?.label

/** Ci sono notifiche abbastanza vicine nel tempo da valere la pena di leggere la durata del file? */
fun hasCandidates(modified: Long, notices: List<VoiceNotice>): Boolean =
    notices.any { abs(modified - it.time) <= 120_000 }

object SenderStore {
    fun prefs(context: Context) = context.getSharedPreferences("senders", Context.MODE_PRIVATE)

    fun load(context: Context): List<VoiceNotice> = runCatching {
        val array = JSONArray(prefs(context).getString("list", "[]"))
        List(array.length()) {
            val o = array.getJSONObject(it)
            val sender = o.getString("s")
            if (o.has("c")) VoiceNotice(sender, o.getLong("t"), o.getInt("d"), o.getString("c"), o.optBoolean("g"))
            else {
                // Formato precedente: «Marco · Calcetto» in un solo campo
                val (who, where) = sender.split(" · ", limit = 2).let { it[0] to it.getOrNull(1) }
                VoiceNotice(who, o.getLong("t"), o.getInt("d"), where ?: who, where != null)
            }
        }
    }.getOrDefault(emptyList())

    fun add(context: Context, new: List<VoiceNotice>) {
        val old = load(context)
        val all = (old + new).distinct().takeLast(1000)
        if (all == old) return
        val array = JSONArray()
        all.forEach { array.put(
            JSONObject().put("s", it.sender).put("t", it.time).put("d", it.seconds)
                .put("c", it.chat).put("g", it.group),
        ) }
        prefs(context).edit().putString("list", array.toString()).apply()
    }
}

class SenderListener : NotificationListenerService() {
    override fun onListenerConnected() {
        runCatching { activeNotifications?.forEach(::read) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = read(sbn)

    private fun read(sbn: StatusBarNotification) {
        if (sbn.packageName != "com.whatsapp" && sbn.packageName != "com.whatsapp.w4b") return
        val n: Notification = sbn.notification
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n) ?: return
        val group = style.conversationTitle?.toString()
        val found = style.messages.mapNotNull { m ->
            val text = m.text?.toString() ?: return@mapNotNull null
            if (!text.startsWith(MIC)) return@mapNotNull null
            val person = m.person?.name?.toString()
                ?: n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                ?: return@mapNotNull null
            val inGroup = group != null && group != person
            val seconds = DURATION.find(text)?.destructured
                ?.let { (min, sec) -> min.toInt() * 60 + sec.toInt() } ?: -1
            VoiceNotice(person, m.timestamp, seconds, if (inGroup) group!! else person, inGroup)
        }
        if (found.isNotEmpty()) SenderStore.add(this, found)
    }
}
