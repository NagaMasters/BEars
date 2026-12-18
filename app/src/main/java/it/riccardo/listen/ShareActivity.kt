package it.riccardo.listen

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Condividi → BListen and Transcribe: mostra subito la trascrizione in un pannello sopra WhatsApp. */
class ShareActivity : ComponentActivity() {
    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val uris: List<Uri> = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        }.filter { it.scheme == "content" }

        setContent {
            ListenTheme(isSystemInDarkTheme()) {
                val model by ModelStore.state.collectAsState()
                var text by remember { mutableStateOf("") }
                var done by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) { ModelStore.refresh(this@ShareActivity) }
                // Ricontrollato a ogni ritorno dalle impostazioni
                var available by remember { mutableStateOf(false) }
                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { available = Transcription.available(this@ShareActivity, model) }
                LaunchedEffect(model) { available = Transcription.available(this@ShareActivity, model) }
                LaunchedEffect(available) {
                    if (!available || done) return@LaunchedEffect
                    text = ""
                    for (uri in uris) {
                        val part = try {
                            Transcription.run(this@ShareActivity, uri).ifEmpty { "(nessuna parola riconosciuta)" }
                                .also { saveToHistory(uri, it) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: TranscriptionError) {
                            "(${e.message})"
                        } catch (e: Exception) {
                            "(audio non leggibile)"
                        }
                        text = if (text.isEmpty()) part else "$text\n\n$part"
                    }
                    done = true
                }
                ModalBottomSheet(onDismissRequest = { finish() }) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text("Trascrizione", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(12.dp))
                        when {
                            uris.isEmpty() -> Text("Nessun audio ricevuto.")
                            !available -> {
                                Text("Imposta prima la trascrizione: modello sul telefono oppure NAS.")
                                Spacer(Modifier.height(12.dp))
                                Button({
                                    startActivity(
                                        Intent(this@ShareActivity, MainActivity::class.java)
                                            .putExtra("settings", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }) { Text("Apri impostazioni") }
                            }
                            else -> {
                                if (!done) LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 12.dp))
                                SelectionContainer { Text(text) }
                                if (done) Row(Modifier.padding(top = 16.dp)) {
                                    Button({ copy(text) }) { Text("Copia") }
                                    Spacer(Modifier.width(8.dp))
                                    OutlinedButton({ share(text) }) { Text("Condividi testo") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** Ogni trascrizione riuscita finisce nella Cronologia dell'app. */
    private suspend fun saveToHistory(uri: Uri, text: String) = withContext(Dispatchers.IO) {
        runCatching {
            val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
                ?: uri.lastPathSegment ?: "condiviso-${System.currentTimeMillis()}"
            // Il nome del file di WhatsApp contiene la data; altrimenti vale il momento della condivisione
            val time = timeFromName(name) ?: System.currentTimeMillis()
            HistoryStore.add(this@ShareActivity, HistoryEntry(name, time, 0L, null, text))
        }
    }

    private fun copy(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Trascrizione", text))
    }

    private fun share(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, null))
    }
}
