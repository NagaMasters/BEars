package it.riccardo.listen

import android.net.Uri
import android.os.Build
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.util.Date
import java.util.Locale

@Composable
fun ListenTheme(dark: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = colors, content = content)
}

const val APP_NAME = "BListen and Transcribe"

enum class LabelMode { Full, SenderOnly, None }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    audios: List<Audio>,
    heard: Set<String>,
    playback: Playback,
    speed: Float,
    hasFolder: Boolean,
    loading: Boolean,
    error: String?,
    info: suspend (Uri) -> AudioInfo,
    onSettings: () -> Unit,
    onRefresh: () -> Unit,
    onToggle: (Audio) -> Unit,
    onSeek: (Audio, Float) -> Unit,
    onSpeed: () -> Unit,
    senders: List<VoiceNotice> = emptyList(),
    transcripts: Map<String, String> = emptyMap(),
    working: Set<String> = emptySet(),
    onTranscribe: (Audio) -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    title: String = APP_NAME,
    onBack: (() -> Unit)? = null,
    assoc: Map<String, ChatRef> = emptyMap(),
    labelMode: LabelMode = LabelMode.Full,
) {
    Scaffold(
        bottomBar = bottomBar,
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1) },
                navigationIcon = {
                    if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Indietro") }
                },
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
            if (!hasFolder) {
                Empty("Scegli la cartella dei vocali di WhatsApp per iniziare.", "Apri impostazioni", onSettings)
            } else if (audios.isEmpty() && !loading) {
                Empty("Nessun audio in questa cartella.", "Aggiorna", onRefresh)
            } else {
                val days = remember(audios) { audios.groupBy { dayLabel(it.modified) } }
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    days.forEach { (day, list) ->
                        item(key = day) { DayChip(day) }
                        items(list, key = { it.uri.toString() }) { audio ->
                            Bubble(
                                audio, audio.name in heard,
                                playback.takeIf { it.uri == audio.uri },
                                speed, info, onToggle, onSeek, onSpeed, senders, assoc[audio.name], labelMode,
                                transcripts[audio.name], audio.name in working, onTranscribe,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Empty(text: String, action: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Default.GraphicEq, null, Modifier.size(64.dp), MaterialTheme.colorScheme.primary)
        Text(text, Modifier.padding(vertical = 16.dp), textAlign = TextAlign.Center)
        Button(onClick) { Text(action) }
    }
}

@Composable
private fun DayChip(day: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), Alignment.Center) {
        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
            Text(day, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun Bubble(
    audio: Audio,
    heard: Boolean,
    active: Playback?,
    speed: Float,
    info: suspend (Uri) -> AudioInfo,
    onToggle: (Audio) -> Unit,
    onSeek: (Audio, Float) -> Unit,
    onSpeed: () -> Unit,
    senders: List<VoiceNotice>,
    ref: ChatRef?,
    labelMode: LabelMode,
    transcript: String?,
    transcribing: Boolean,
    onTranscribe: (Audio) -> Unit,
) {
    val details by produceState<AudioInfo?>(null, audio.uri) { value = info(audio.uri) }
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val progress = if (active != null && active.durationMs > 0) active.positionMs.toFloat() / active.durationMs else 0f
    Surface(
        Modifier.fillMaxWidth(0.92f),
        shape = RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 18.dp),
        color = colors.surfaceContainerHigh,
    ) {
        Column {
        // In un gruppo si vede chi parla, in una chat singola il nome sarebbe ripetuto in ogni vocale
        val sender = when {
            ref != null -> when (labelMode) {
                LabelMode.Full -> ref.label
                LabelMode.SenderOnly -> ref.sender.takeIf { ref.group }
                LabelMode.None -> null
            }
            labelMode == LabelMode.Full -> details?.let { matchSender(audio.modified, it.durationMs, senders) }
            else -> null
        }
        if (sender != null) Text(
            sender, Modifier.padding(start = 16.dp, top = 8.dp),
            style = MaterialTheme.typography.labelLarge, color = colors.primary,
        )
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            // Come su WhatsApp: l'avatar diventa il tasto velocità durante l'ascolto
            if (active != null) {
                FilledTonalButton(onSpeed, Modifier.width(52.dp), contentPadding = PaddingValues(0.dp)) {
                    Text(if (speed == 1.5f) "1,5×" else "${speed.toInt()}×")
                }
            } else {
                Surface(Modifier.size(44.dp), CircleShape, color = if (heard) colors.surfaceVariant else colors.primaryContainer) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.Mic,
                            if (heard) "Già ascoltato nell'app" else "Da ascoltare",
                            tint = if (heard) colors.outline else colors.primary,
                        )
                    }
                }
            }
            IconButton({ onToggle(audio) }) {
                val playing = active?.playing == true
                Icon(
                    if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    if (playing) "Pausa" else "Riproduci",
                    Modifier.size(32.dp),
                )
            }
            Column(Modifier.weight(1f).padding(end = 4.dp)) {
                Waveform(details?.bars ?: List(BAR_COUNT) { 0.15f }, progress) { onSeek(audio, it) }
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    val ms = if (active != null && active.positionMs > 0) active.positionMs.toLong() else details?.durationMs
                    Text(ms?.let(::clock) ?: "–:––", style = MaterialTheme.typography.labelSmall)
                    Text(
                        DateFormat.getTimeFormat(context).format(Date(audio.modified)),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
        when {
            transcript != null -> SelectionContainer {
                Text(transcript, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), style = MaterialTheme.typography.bodyMedium)
            }
            transcribing -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp))
            else -> TextButton({ onTranscribe(audio) }, Modifier.padding(start = 4.dp)) { Text("Trascrivi") }
        }
        }
    }
}

@Composable
private fun Toggle(title: String, detail: String, on: Boolean, change: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(detail) },
        trailingContent = { Switch(on, change) },
    )
}

@Composable
private fun Waveform(bars: List<Float>, progress: Float, onSeek: (Float) -> Unit) {
    val played = MaterialTheme.colorScheme.primary
    val rest = MaterialTheme.colorScheme.outlineVariant
    val seek by rememberUpdatedState(onSeek)
    Canvas(
        Modifier.fillMaxWidth().height(32.dp)
            .semantics { contentDescription = "Posizione nell'audio" }
            .pointerInput(Unit) {
                detectTapGestures { seek((it.x / size.width).coerceIn(0f, 0.99f)) }
            },
    ) {
        val step = size.width / bars.size
        val width = step * 0.55f
        bars.forEachIndexed { i, v ->
            val h = maxOf(width, v * size.height * 0.9f)
            drawRoundRect(
                if ((i + 0.5f) / bars.size <= progress) played else rest,
                Offset(i * step, (size.height - h) / 2), Size(width, h), CornerRadius(width / 2),
            )
        }
        if (progress > 0f) drawCircle(played, 6.dp.toPx(), Offset(progress * size.width, size.height / 2))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    folders: List<Uri>, onBack: () -> Unit, onAdd: () -> Unit, onRemove: (Uri) -> Unit,
    notificationAccess: Boolean, onNotificationAccess: () -> Unit,
    autoNext: Boolean, onAutoNext: (Boolean) -> Unit,
    earpiece: Boolean, onEarpiece: (Boolean) -> Unit,
    model: ModelState, onDownload: () -> Unit, onDeleteModel: () -> Unit,
    remote: RemoteSettings, onRemote: (RemoteSettings) -> Unit,
    historyCount: Int = 0, historyBytes: Long = 0L, onClearHistory: () -> Unit = {},
) {
    var confirmClear by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Impostazioni") },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Indietro") } },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
            item {
                Text("Accesso ai file", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                Text(
                    "Tocca il pulsante, apri «WhatsApp Voice Notes» e conferma con «Usa questa cartella». " +
                        "Di solito si trova in:\nAndroid › media › com.whatsapp › WhatsApp › Media",
                    Modifier.padding(vertical = 8.dp),
                )
                Button(onAdd) {
                    Icon(Icons.Default.FolderOpen, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Aggiungi cartella")
                }
                Spacer(Modifier.height(16.dp))
            }
            items(folders, key = { it.toString() }) { folder ->
                ListItem(
                    headlineContent = { Text(folder.lastPathSegment?.substringAfterLast('/')?.substringAfter(':') ?: "Cartella") },
                    supportingContent = { Text(folder.lastPathSegment?.substringAfter(':') ?: "") },
                    trailingContent = { IconButton({ onRemove(folder) }) { Icon(Icons.Default.Delete, "Rimuovi") } },
                )
                HorizontalDivider()
            }
            item {
                Spacer(Modifier.height(16.dp))
                Text("Ascolto", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                Toggle("Vocale successivo", "Continua con quelli più recenti non ascoltati", autoNext, onAutoNext)
                Toggle("Auricolare", "Avvicina il telefono all'orecchio per ascoltare in privato", earpiece, onEarpiece)
                Spacer(Modifier.height(16.dp))
                Text("Nome del mittente", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                Text(
                    "Serve l'accesso alle notifiche. BListen and Transcribe salva solo nome, ora e durata dei vocali di WhatsApp, " +
                        "da quando lo attivi. Se Android blocca l'interruttore: Info app BListen and Transcribe › ⋮ › " +
                        "Consenti impostazioni con limitazioni.",
                    Modifier.padding(vertical = 8.dp),
                )
                OutlinedButton(onNotificationAccess) {
                    Text(if (notificationAccess) "Accesso attivo · gestisci" else "Consenti accesso alle notifiche")
                }
            }
            item {
                Spacer(Modifier.height(16.dp))
                TranscriptionSettings(remote, onRemote, model, onDownload, onDeleteModel)
            }
            item {
                Spacer(Modifier.height(16.dp))
                Text("Cronologia", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                Text(
                    if (historyCount == 0) "Nessuna trascrizione salvata."
                    else "$historyCount trascrizioni salvate, ${sizeLabel(historyBytes)} sul telefono (solo testo, compresso).",
                    Modifier.padding(vertical = 8.dp),
                )
                OutlinedButton({ confirmClear = true }, enabled = historyCount > 0) { Text("Elimina cronologia") }
            }
            item {
                Text(
                    "BListen and Transcribe usa Internet solo per scaricare il modello o raggiungere il tuo NAS. Nessun audio va a servizi esterni.",
                    Modifier.padding(top = 16.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }

    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Eliminare la cronologia?") },
        text = { Text("Le trascrizioni salvate verranno cancellate dal telefono. I vocali di WhatsApp non vengono toccati.") },
        confirmButton = { TextButton({ confirmClear = false; onClearHistory() }) { Text("Elimina") } },
        dismissButton = { TextButton({ confirmClear = false }) { Text("Annulla") } },
    )
}

private fun sizeLabel(bytes: Long): String =
    if (bytes < 1024) "$bytes B" else if (bytes < 1024 * 1024) "${bytes / 1024} KB" else "%.1f MB".format(bytes / 1048576.0)

private fun dayLabel(time: Long): String = when {
    DateUtils.isToday(time) -> "Oggi"
    DateUtils.isToday(time + DateUtils.DAY_IN_MILLIS) -> "Ieri"
    else -> java.text.SimpleDateFormat("d MMMM yyyy", Locale.ITALY).format(Date(time))
}

private fun clock(ms: Long): String {
    val s = (ms + 500) / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
