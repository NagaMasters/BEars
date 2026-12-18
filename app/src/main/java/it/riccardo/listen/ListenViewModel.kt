package it.riccardo.listen

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.text.format.DateFormat
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

data class Playback(
    val uri: Uri? = null,
    val playing: Boolean = false,
    val positionMs: Int = 0,
    val durationMs: Int = 0,
)

class ListenViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("listen", Context.MODE_PRIVATE)

    var folders by mutableStateOf(prefs.getStringSet("folders", emptySet())!!.map(Uri::parse))
        private set
    var audios by mutableStateOf(emptyList<Audio>())
        private set
    var heard by mutableStateOf(prefs.getStringSet("heard", emptySet())!!.toSet())
        private set
    var senders by mutableStateOf(SenderStore.load(app))
        private set
    var assoc by mutableStateOf(emptyMap<String, ChatRef>())
        private set
    var autoNext by mutableStateOf(prefs.getBoolean("autoNext", true))
        private set
    var earpiece by mutableStateOf(prefs.getBoolean("earpiece", true))
        private set
    var notificationAccess by mutableStateOf(false)
        private set
    var history by mutableStateOf(HistoryStore.load(app))
        private set
    var transcripts by mutableStateOf(history.associate { it.id to it.text })
        private set
    var working by mutableStateOf(emptySet<String>())
        private set
    var remote by mutableStateOf(RemoteSettings.load(app))
        private set

    fun changeRemote(settings: RemoteSettings) {
        remote = settings
        settings.save(getApplication())
    }
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var playback by mutableStateOf(Playback())
        private set
    var speed by mutableStateOf(prefs.getFloat("speed", 1f))
        private set

    private var controller: MediaController? = null
    private var pending: (() -> Unit)? = null
    private var ticker: Job? = null
    private var scanJob: Job? = null
    private var chatJob: Job? = null
    private val cache = LruCache<Uri, AudioInfo>(500)
    private val infoSlots = Semaphore(2)
    private val future = MediaController.Builder(
        app, SessionToken(app, ComponentName(app, PlaybackService::class.java)),
    ).buildAsync()

    // Il servizio segna gli ascoltati e il listener delle notifiche salva i mittenti: qui si rileggono
    private val heardListener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
        if (key == "heard") heard = p.getStringSet("heard", emptySet())!!.toSet()
    }
    private val senderListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        senders = SenderStore.load(getApplication())
        resolveChats()
    }

    init {
        viewModelScope.launch { assoc = withContext(Dispatchers.IO) { ChatStore.load(app) } }
        prefs.registerOnSharedPreferenceChangeListener(heardListener)
        SenderStore.prefs(app).registerOnSharedPreferenceChangeListener(senderListener)
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = sync()
                override fun onPlayerError(e: PlaybackException) {
                    error = "Non riesco a riprodurre questo audio."
                    c.clearMediaItems()
                }
            })
            sync()
            pending?.invoke()
            pending = null
        }, ContextCompat.getMainExecutor(app))
    }

    fun addFolder(uri: Uri) {
        getApplication<Application>().contentResolver
            .takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        saveFolders((folders + uri).distinct())
    }

    fun removeFolder(uri: Uri) {
        controller?.clearMediaItems()
        runCatching {
            getApplication<Application>().contentResolver
                .releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        saveFolders(folders - uri)
    }

    private fun saveFolders(list: List<Uri>) {
        folders = list
        prefs.edit().putStringSet("folders", list.map { it.toString() }.toSet()).apply()
        refresh()
    }

    fun refresh() {
        scanJob?.cancel()
        val wanted = folders
        loading = true
        scanJob = viewModelScope.launch {
            var failed = false
            val found = withContext(Dispatchers.IO) {
                wanted.flatMap { folder ->
                    runCatching { scan(getApplication(), folder) }
                        .getOrElse { failed = true; emptyList() }
                }
            }
            audios = found.distinctBy { it.uri }.sortedByDescending { it.modified }
            error = if (failed) "Una cartella non è più leggibile: rimuovila e aggiungila di nuovo." else null
            loading = false
            resolveChats()
        }
    }

    /** Abbina ai vocali non ancora attribuiti la loro chat, leggendo le notifiche salvate. */
    private fun resolveChats() {
        chatJob?.cancel()
        chatJob = viewModelScope.launch {
            val known = assoc
            val notices = senders
            val found = HashMap<String, ChatRef>()
            for (audio in audios) {
                if (audio.name in known || !hasCandidates(audio.modified, notices)) continue
                val notice = matchNotice(audio.modified, info(audio.uri).durationMs, notices) ?: continue
                found[audio.name] = ChatRef(notice.chat, notice.sender, notice.group)
            }
            if (found.isEmpty()) return@launch
            withContext(Dispatchers.IO) { ChatStore.add(getApplication(), found) }
            assoc = assoc + found
        }
    }

    suspend fun info(uri: Uri): AudioInfo = cache.get(uri) ?: infoSlots.withPermit {
        withContext(Dispatchers.IO) { readInfo(getApplication(), uri) }.also { cache.put(uri, it) }
    }

    private fun applyHistory(list: List<HistoryEntry>) {
        history = list
        transcripts = list.associate { it.id to it.text }
    }

    /** Rilegge l'archivio: una trascrizione può essere stata salvata dal pannello «Condividi». */
    fun reloadHistory() = applyHistory(HistoryStore.load(getApplication(), force = true))

    fun deleteHistory(ids: Set<String>) = applyHistory(HistoryStore.remove(getApplication(), ids))

    fun clearHistory() = applyHistory(HistoryStore.clear(getApplication()))

    fun historySize(): Long = HistoryStore.size(getApplication())

    fun transcribe(audio: Audio) {
        if (audio.name in working) return
        working = working + audio.name
        error = null
        viewModelScope.launch {
            try {
                val text = Transcription.run(getApplication(), audio.uri).ifEmpty { "(nessuna parola riconosciuta)" }
                val duration = info(audio.uri).durationMs
                val entry = HistoryEntry(
                    audio.name, audio.modified, duration,
                    assoc[audio.name]?.label ?: matchSender(audio.modified, duration, senders), text,
                )
                applyHistory(withContext(Dispatchers.IO) { HistoryStore.add(getApplication(), entry) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: TranscriptionError) {
                error = e.message
            } catch (e: Exception) {
                error = "Trascrizione non riuscita."
            } finally {
                working = working - audio.name
            }
        }
    }

    fun refreshAccess() {
        val app = getApplication<Application>()
        notificationAccess = app.packageName in NotificationManagerCompat.getEnabledListenerPackages(app)
    }

    fun changeAutoNext(on: Boolean) {
        autoNext = on
        prefs.edit().putBoolean("autoNext", on).apply()
    }

    fun changeEarpiece(on: Boolean) {
        earpiece = on
        prefs.edit().putBoolean("earpiece", on).apply()
    }

    private fun sync() {
        val c = controller ?: return
        val item = c.currentMediaItem
        playback = if (item == null) Playback() else Playback(
            Uri.parse(item.mediaId), c.playWhenReady,
            c.currentPosition.toInt(), c.duration.takeIf { it > 0 }?.toInt() ?: 0,
        )
        ticker?.cancel()
        if (c.isPlaying) ticker = viewModelScope.launch {
            while (isActive) {
                playback = playback.copy(positionMs = c.currentPosition.toInt())
                delay(50)
            }
        }
    }

    fun toggle(audio: Audio, scope: List<Audio> = audios) {
        val c = controller
        when {
            c == null -> pending = { toggle(audio, scope) }
            playback.uri != audio.uri -> start(audio, 0f, scope)
            c.playWhenReady -> c.pause()
            else -> c.play()
        }
    }

    fun seek(audio: Audio, fraction: Float, scope: List<Audio> = audios) {
        val c = controller
        if (c == null || playback.uri != audio.uri || c.duration <= 0) return start(audio, fraction, scope)
        c.seekTo((c.duration * fraction).toLong())
    }

    fun cycleSpeed() {
        speed = when (speed) { 1f -> 1.5f; 1.5f -> 2f; else -> 1f }
        prefs.edit().putFloat("speed", speed).apply()
        controller?.setPlaybackSpeed(speed)
    }

    private fun start(audio: Audio, fraction: Float, scope: List<Audio>) {
        val c = controller ?: run { pending = { start(audio, fraction, scope) }; return }
        viewModelScope.launch {
            val queue = queueFrom(audio, scope, heard, autoNext).take(30)
            val items = queue.map { item(it) }
            val startMs = if (fraction > 0f) (info(audio.uri).durationMs * fraction).toLong() else 0L
            c.setMediaItems(items, 0, startMs)
            c.setPlaybackSpeed(speed)
            c.prepare()
            c.play()
        }
    }

    // Titolo mostrato nella notifica: mittente (se noto) e ora del vocale
    private suspend fun item(audio: Audio): MediaItem {
        val durationMs = info(audio.uri).durationMs
        val time = DateFormat.getTimeFormat(getApplication()).format(Date(audio.modified))
        return MediaItem.Builder()
            .setMediaId(audio.uri.toString())
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(assoc[audio.name]?.label ?: matchSender(audio.modified, durationMs, senders) ?: "Vocale")
                    .setArtist(time)
                    .build(),
            )
            .build()
    }

    override fun onCleared() {
        prefs.unregisterOnSharedPreferenceChangeListener(heardListener)
        SenderStore.prefs(getApplication()).unregisterOnSharedPreferenceChangeListener(senderListener)
        MediaController.releaseFuture(future)
    }
}

/** Il vocale scelto e, se richiesto, quelli più recenti non ancora ascoltati, in ordine di arrivo. */
fun queueFrom(start: Audio, newestFirst: List<Audio>, heard: Set<String>, autoNext: Boolean): List<Audio> {
    val index = newestFirst.indexOfFirst { it.uri == start.uri }
    if (!autoNext || index < 0) return listOf(start)
    return listOf(start) + newestFirst.subList(0, index).asReversed().filter { it.name !in heard }
}
