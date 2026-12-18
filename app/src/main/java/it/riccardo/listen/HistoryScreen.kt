package it.riccardo.listen

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun SectionTabs(selected: Int, onSelect: (Int) -> Unit) {
    NavigationBar {
        NavigationBarItem(
            selected == 0, { onSelect(0) },
            { Icon(Icons.AutoMirrored.Filled.Chat, null) }, label = { Text("Chat") },
        )
        NavigationBarItem(
            selected == 1, { onSelect(1) },
            { Icon(Icons.Default.History, null) }, label = { Text("Cronologia") },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    history: List<HistoryEntry>,
    onSettings: () -> Unit,
    onDelete: (Set<String>) -> Unit,
    onClear: () -> Unit,
    bottomBar: @Composable () -> Unit = {},
) {
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    val shown = remember(history, query) { filterHistory(history, query) }
    val focus = remember { FocusRequester() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (searching) {
                        TextField(
                            query, { query = it },
                            Modifier.fillMaxWidth().focusRequester(focus),
                            placeholder = { Text("Cerca nelle trascrizioni") },
                            singleLine = true,
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                                unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                                focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                                unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                            ),
                        )
                        LaunchedEffect(Unit) { focus.requestFocus() }
                    } else Text("Cronologia")
                },
                navigationIcon = {
                    IconButton({ searching = !searching; if (!searching) query = "" }) {
                        Icon(if (searching) Icons.Default.Close else Icons.Default.Search, if (searching) "Chiudi ricerca" else "Cerca")
                    }
                },
                actions = {
                    if (history.isNotEmpty() && !searching) {
                        IconButton({ confirmClear = true }) { Icon(Icons.Default.DeleteSweep, "Elimina tutta la cronologia") }
                    }
                    IconButton(onSettings) { Icon(Icons.Outlined.Settings, "Impostazioni") }
                },
            )
        },
        bottomBar = bottomBar,
    ) { padding ->
        when {
            history.isEmpty() -> Column(
                Modifier.padding(padding).fillMaxSize().padding(32.dp),
                Arrangement.Center, Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Default.History, null, Modifier.size(64.dp), MaterialTheme.colorScheme.primary)
                Text(
                    "Qui compaiono le trascrizioni. Tocca «Trascrivi» su un vocale, oppure condividi un audio con BListen and Transcribe: restano salvate.",
                    Modifier.padding(top = 16.dp), textAlign = TextAlign.Center,
                )
            }
            shown.isEmpty() -> Box(Modifier.padding(padding).fillMaxSize(), Alignment.Center) { Text("Nessun risultato.") }
            else -> LazyColumn(
                Modifier.padding(padding).fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(shown, key = { it.id }) { entry ->
                    HistoryCard(
                        entry, expanded = open == entry.id,
                        onToggle = { open = if (open == entry.id) null else entry.id },
                        onDelete = { onDelete(setOf(entry.id)); if (open == entry.id) open = null },
                    )
                }
            }
        }
    }

    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Eliminare la cronologia?") },
        text = { Text("Le ${history.size} trascrizioni salvate verranno cancellate dal telefono. I vocali di WhatsApp non vengono toccati.") },
        confirmButton = { TextButton({ confirmClear = false; open = null; onClear() }) { Text("Elimina") } },
        dismissButton = { TextButton({ confirmClear = false }) { Text("Annulla") } },
    )
}

@Composable
private fun HistoryCard(entry: HistoryEntry, expanded: Boolean, onToggle: () -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    Surface(
        Modifier.fillMaxWidth().clickable(onClick = onToggle),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                historyHeader(entry), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            if (expanded) {
                SelectionContainer { Text(entry.text, style = MaterialTheme.typography.bodyLarge) }
                Row(Modifier.padding(top = 8.dp)) {
                    TextButton({ copyText(context, entry.text) }) {
                        Icon(Icons.Default.ContentCopy, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp)); Text("Copia")
                    }
                    TextButton({ shareText(context, entry.text) }) {
                        Icon(Icons.Default.Share, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp)); Text("Condividi")
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onDelete) {
                        Icon(Icons.Default.Delete, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp)); Text("Elimina")
                    }
                }
            } else {
                Text(entry.text, style = MaterialTheme.typography.bodyLarge, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun copyText(context: android.content.Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Trascrizione", text))
}

private fun shareText(context: android.content.Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** «25 ott • 11:40 • Marco • 0:23» (l'anno compare solo per le date di anni passati). */
fun historyHeader(e: HistoryEntry, now: Long = System.currentTimeMillis()): String {
    val sameYear = Calendar.getInstance().apply { timeInMillis = e.time }.get(Calendar.YEAR) ==
        Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.YEAR)
    val day = SimpleDateFormat(if (sameYear) "d MMM" else "d MMM yyyy", Locale.ITALY).format(Date(e.time))
        .replace(".", "")
    val hour = SimpleDateFormat("HH:mm", Locale.ITALY).format(Date(e.time))
    // Senza orario vero (solo la data letta dal nome del file) l'ora sarebbe inventata
    val hasHour = Calendar.getInstance().apply { timeInMillis = e.time }.let {
        !(it.get(Calendar.HOUR_OF_DAY) == 12 && it.get(Calendar.MINUTE) == 0 &&
            it.get(Calendar.SECOND) == 0 && it.get(Calendar.MILLISECOND) == 0)
    }
    return listOfNotNull(
        day, hour.takeIf { hasHour }, e.sender,
        e.durationMs.takeIf { it > 0 }?.let { "%d:%02d".format((it + 500) / 60000, ((it + 500) / 1000) % 60) },
    ).joinToString(" • ")
}

fun filterHistory(list: List<HistoryEntry>, query: String): List<HistoryEntry> {
    val q = query.trim()
    if (q.isEmpty()) return list
    return list.filter { it.text.contains(q, true) || it.sender?.contains(q, true) == true }
}
