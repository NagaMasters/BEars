package it.riccardo.listen

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** Un vocale visto nelle notifiche: chi, quando, quanto dura (-1 se non indicato). */
data class VoiceNotice(val sender: String, val time: Long, val seconds: Int)

private const val MIC = "\uD83C\uDFA4"
private val DURATION = Regex("""(\d{1,3}):(\d{2})""")

/**
 * Abbina un file a una notifica per orario e durata. Se più mittenti sono compatibili
 * non mostra nulla: meglio nessun nome che un nome sbagliato.
 */
fun matchSender(modified: Long, durationMs: Long, notices: List<VoiceNotice>): String? =
    notices.filter {
        val gap = abs(modified - it.time)
        if (it.seconds < 0) gap <= 30_000
        else gap <= 120_000 && durationMs > 0 && abs(durationMs - it.seconds * 1000L) <= 1500
    }.map { it.sender }.distinct().singleOrNull()

object SenderStore {
    fun prefs(context: Context) = context.getSharedPreferences("senders", Context.MODE_PRIVATE)

    fun load(context: Context): List<VoiceNotice> = runCatching {
        val array = JSONArray(prefs(context).getString("list", "[]"))
        List(array.length()) {
            val o = array.getJSONObject(it)
            VoiceNotice(o.getString("s"), o.getLong("t"), o.getInt("d"))
        }
    }.getOrDefault(emptyList())

    fun add(context: Context, new: List<VoiceNotice>) {
        val old = load(context)
        val all = (old + new).distinct().takeLast(1000)
        if (all == old) return
        val array = JSONArray()
        all.forEach { array.put(JSONObject().put("s", it.sender).put("t", it.time).put("d", it.seconds)) }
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
            val name = if (group != null && group != person) "$person · $group" else person
            val seconds = DURATION.find(text)?.destructured
                ?.let { (min, sec) -> min.toInt() * 60 + sec.toInt() } ?: -1
            VoiceNotice(name, m.timestamp, seconds)
        }
        if (found.isNotEmpty()) SenderStore.add(this, found)
    }
}
