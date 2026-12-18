package it.riccardo.listen

import android.content.Context
import java.io.File

/** A quale chat appartiene un vocale e chi l'ha mandato: deciso una volta e poi ricordato. */
data class ChatRef(val chat: String, val sender: String, val group: Boolean) {
    val label: String get() = if (group) "$sender · $chat" else sender
}

const val ALL_CHATS = "*"
const val UNKNOWN_CHAT = ""

data class ChatSummary(
    val key: String,
    val title: String,
    val group: Boolean,
    val audios: List<Audio>,
    val unheard: Int,
    val lastSender: String?,
)

fun chatKey(ref: ChatRef) = (if (ref.group) "g:" else "p:") + ref.chat

/** Raggruppa i vocali per chat: le chat con il vocale più recente stanno in alto. */
fun buildChats(audios: List<Audio>, assoc: Map<String, ChatRef>, heard: Set<String>): List<ChatSummary> =
    audios.groupBy { a -> assoc[a.name]?.let(::chatKey) ?: UNKNOWN_CHAT }
        .map { (key, list) ->
            val newest = list.sortedByDescending { it.modified }
            val ref = assoc[newest.first().name]
            ChatSummary(
                key, ref?.chat ?: "Non associati", ref?.group ?: false, newest,
                newest.count { it.name !in heard }, ref?.sender,
            )
        }
        .sortedWith(
            // «Non associati» sempre in fondo, il resto dal più recente
            compareBy<ChatSummary> { it.key == UNKNOWN_CHAT }.thenByDescending { it.audios.first().modified },
        )

/** Archivio locale (nome file → chat), una riga per vocale; vince l'ultima riga di un nome. */
object ChatStore {
    private fun file(context: Context) = File(context.filesDir, "chats.tsv")

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

    fun load(context: Context): Map<String, ChatRef> {
        val f = file(context)
        if (!f.exists()) return emptyMap()
        val out = HashMap<String, ChatRef>()
        runCatching {
            f.forEachLine { line ->
                val p = line.split('\t')
                if (p.size == 4) out[p[0]] = ChatRef(p[1], p[2], p[3] == "1")
            }
        }
        return out
    }

    fun add(context: Context, new: Map<String, ChatRef>) {
        if (new.isEmpty()) return
        val text = new.entries.joinToString("") { (name, r) ->
            "${clean(name)}\t${clean(r.chat)}\t${clean(r.sender)}\t${if (r.group) 1 else 0}\n"
        }
        file(context).appendText(text)
    }
}
