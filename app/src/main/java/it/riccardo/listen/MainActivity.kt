package it.riccardo.listen

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel

private const val VOICE_NOTES =
    "primary:Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val openSettings = intent.getBooleanExtra("settings", false)
        setContent { ListenTheme(isSystemInDarkTheme()) { App(openSettings) } }
    }
}

@Composable
private fun App(openSettings: Boolean, vm: ListenViewModel = viewModel()) {
    var settings by rememberSaveable { mutableStateOf(openSettings) }
    var tab by rememberSaveable { mutableStateOf(0) }
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) vm.addFolder(it)
    }
    val pick = {
        picker.launch(
            DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", VOICE_NOTES)
        )
    }
    // Rilegge la cartella ogni volta che si torna sull'app: i nuovi vocali compaiono subito
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh(); vm.refreshAccess(); vm.reloadHistory(); ModelStore.refresh(context) }
    val model by ModelStore.state.collectAsState()
    // Schermo acceso mentre il modello si installa
    val view = LocalView.current
    view.keepScreenOn = model is ModelState.Installing

    if (settings) {
        BackHandler { settings = false }
        SettingsScreen(
            vm.folders, onBack = { settings = false }, onAdd = pick, onRemove = vm::removeFolder,
            notificationAccess = vm.notificationAccess,
            onNotificationAccess = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
            autoNext = vm.autoNext, onAutoNext = vm::changeAutoNext,
            earpiece = vm.earpiece, onEarpiece = vm::changeEarpiece,
            model = model,
            remote = vm.remote,
            onRemote = vm::changeRemote,
            onDownload = { ModelStore.download(context) },
            onDeleteModel = { ModelStore.delete(context) },
            historyCount = vm.history.size,
            historyBytes = vm.historySize(),
            onClearHistory = vm::clearHistory,
        )
    } else if (tab == 1) {
        BackHandler { tab = 0 }
        HistoryScreen(
            history = vm.history,
            onSettings = { settings = true },
            onDelete = vm::deleteHistory,
            onClear = vm::clearHistory,
            bottomBar = { SectionTabs(tab) { tab = it } },
        )
    } else {
        HomeScreen(
            audios = vm.audios,
            heard = vm.heard,
            senders = vm.senders,
            transcripts = vm.transcripts,
            working = vm.working,
            onTranscribe = { if (Transcription.available(context, model)) vm.transcribe(it) else settings = true },
            playback = vm.playback,
            speed = vm.speed,
            hasFolder = vm.folders.isNotEmpty(),
            loading = vm.loading,
            error = vm.error,
            info = vm::info,
            onSettings = { settings = true },
            onRefresh = vm::refresh,
            onToggle = vm::toggle,
            onSeek = vm::seek,
            onSpeed = vm::cycleSpeed,
            bottomBar = { SectionTabs(tab) { tab = it } },
        )
    }
}
