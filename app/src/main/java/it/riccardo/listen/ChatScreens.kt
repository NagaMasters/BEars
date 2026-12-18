package it.riccardo.listen

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Date

/** Data breve come nell'elenco delle chat: l'ora se è di oggi, altrimenti il giorno. */
@Composable
private fun shortDate(time: Long): String {
    val context = LocalContext.current
    return if (DateUtils.isToday(time)) DateFormat.getTimeFormat(context).format(Date(time))
    else if (DateUtils.isToday(time + DateUtils.DAY_IN_MILLIS)) "Ieri"
    else DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
}

/** Elenco delle chat con i loro vocali, come nell'app dei messaggi. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatListScreen(
    chats: List<ChatSummary>,
    totalUnheard: Int,
    latest: Long?,
    hasFolder: Boolean,
    loading: Boolean,
    error: String?,
    notificationAccess: Boolean,
    onNotificationAccess: () -> Unit,
    onSettings: () -> Unit,
    onRefresh: () -> Unit,
    onOpen: (String) -> Unit,
    bottomBar: @Composable () -> Unit = {},
) {
    Scaffold(
        bottomBar = bottomBar,
        topBar = {
            TopAppBar(
                title = { Text(APP_NAME, maxLines = 1) },
                actions = {
                    IconButton(onRefresh) { Icon(Icons.Default.Refresh, "Aggiorna") }
                    IconButton(onSettings) { Icon(Icons.Outlined.Settings, "Impostazioni") }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error != null) Text(error, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
            if (!notificationAccess) AccessBanner(onNotificationAccess)
            if (!hasFolder) {
                EmptyChats("Scegli la cartella dei vocali di WhatsApp per iniziare.", "Apri impostazioni", onSettings)
            } else if (chats.isEmpty() && !loading) {
                EmptyChats("Nessun audio in questa cartella.", "Aggiorna", onRefresh)
            } else {
                LazyColumn {
                    item(key = ALL_CHATS) {
                        ChatRow(
                            "Tutti i vocali", ALL_CHATS, "In ordine di arrivo", latest, totalUnheard,
                            group = false, all = true,
                        ) { onOpen(ALL_CHATS) }
                    }
                    items(chats, key = { it.key }) { chat ->
                        val who = chat.lastSender
                        val preview = when {
                            chat.key == UNKNOWN_CHAT -> "Vocali senza una notifica collegata"
                            chat.group && who != null -> "$who: vocale"
                            else -> "Vocale"
                        }
                        ChatRow(chat.title, chat.key, preview, chat.audios.first().modified, chat.unheard, chat.group) {
                            onOpen(chat.key)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AccessBanner(onClick: () -> Unit) {
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.NotificationsOff, null, tint = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(Modifier.width(12.dp))
            Text(
                "Accesso alle notifiche disattivato: i nuovi vocali non vengono collegati alle chat. Tocca per attivarlo.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}

@Composable
private fun ChatRow(
    title: String,
    key: String,
    preview: String,
    time: Long?,
    unheard: Int,
    group: Boolean,
    all: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val unknown = key == UNKNOWN_CHAT
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            Modifier.size(48.dp), CircleShape,
            color = if (all || unknown) colors.secondaryContainer else colors.primaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                when {
                    all -> Icon(Icons.Default.GraphicEq, null, tint = colors.onSecondaryContainer)
                    unknown -> Icon(Icons.Default.HelpOutline, null, tint = colors.onSecondaryContainer)
                    group -> Icon(Icons.Default.Groups, null, tint = colors.onPrimaryContainer)
                    else -> Text(
                        title.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?",
                        style = MaterialTheme.typography.titleMedium, color = colors.onPrimaryContainer,
                    )
                }
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (unheard > 0) FontWeight.Bold else FontWeight.Normal,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!all && !unknown) {
                    Icon(Icons.Default.Mic, null, Modifier.size(14.dp), colors.primary)
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    preview, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            if (time != null) Text(
                shortDate(time), style = MaterialTheme.typography.labelMedium,
                color = if (unheard > 0) colors.primary else colors.onSurfaceVariant,
            )
            if (unheard > 0) Surface(
                Modifier.padding(top = 4.dp), CircleShape, color = colors.primary, contentColor = colors.onPrimary,
            ) {
                Text(
                    if (unheard > 99) "99+" else "$unheard",
                    Modifier.widthIn(min = 22.dp).padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun EmptyChats(text: String, action: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Default.GraphicEq, null, Modifier.size(64.dp), MaterialTheme.colorScheme.primary)
        Text(text, Modifier.padding(vertical = 16.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Button(onClick) { Text(action) }
    }
}
