package it.riccardo.listen

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranscriptionSettings(
    remote: RemoteSettings, onRemote: (RemoteSettings) -> Unit,
    model: ModelState, onDownload: () -> Unit, onDeleteModel: () -> Unit,
) {
    Text("Trascrizione", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        listOf("Telefono" to false, "NAS" to true).forEachIndexed { i, (label, nas) ->
            SegmentedButton(
                selected = remote.enabled == nas,
                onClick = { onRemote(remote.copy(enabled = nas)) },
                shape = SegmentedButtonDefaults.itemShape(i, 2),
            ) { Text(label) }
        }
    }
    if (remote.enabled) {
        NasFields(remote, onRemote)
        if (model == ModelState.Ready) {
            TextButton(onDeleteModel) { Text("Elimina modello e motore dal telefono e libera spazio") }
        }
    } else {
        ModelDownload(model, onDownload, onDeleteModel)
    }
}

@Composable
private fun NasFields(remote: RemoteSettings, onRemote: (RemoteSettings) -> Unit) {
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    @Composable
    fun field(value: String, label: String, hint: String, secret: Boolean = false, change: (String) -> Unit) {
        OutlinedTextField(
            value, { result = null; change(it) }, Modifier.fillMaxWidth(),
            label = { Text(label) }, placeholder = { Text(hint) }, singleLine = true,
            visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        )
    }
    field(remote.home, "Indirizzo in casa", "192.168.1.10:8765") { onRemote(remote.copy(home = it)) }
    field(remote.away, "Indirizzo fuori casa (facoltativo)", "IP Tailscale:8765") { onRemote(remote.copy(away = it)) }
    field(remote.token, "Token", "Lo trovi nei log del container", secret = true) { onRemote(remote.copy(token = it)) }
    OutlinedButton(
        {
            testing = true
            scope.launch { result = Remote.test(remote); testing = false }
        },
        Modifier.padding(top = 8.dp), enabled = !testing && remote.complete,
    ) { Text(if (testing) "Provo…" else "Prova connessione") }
    result?.let { Text(it, Modifier.padding(top = 4.dp)) }
}

@Composable
private fun ModelDownload(model: ModelState, onDownload: () -> Unit, onDeleteModel: () -> Unit) {
    Text("Parakeet 0.6B (NVIDIA, licenza CC BY 4.0). Gira sul telefono, in italiano e altre lingue.", Modifier.padding(bottom = 8.dp))
    when (model) {
        ModelState.Ready -> OutlinedButton(onDeleteModel) { Text("Motore e modello installati · elimina") }
        is ModelState.Downloading -> {
            val what = if (model.engine) "motore (58 MB)" else "modello (488 MB)"
            Text(if (model.waiting) "In attesa della rete…" else "Download $what ${(model.progress * 100).toInt()}%")
            LinearProgressIndicator({ model.progress }, Modifier.fillMaxWidth().padding(vertical = 8.dp))
            TextButton(onDeleteModel) { Text("Annulla") }
        }
        is ModelState.Installing -> {
            Text("Installazione ${(model.progress * 100).toInt()}%: tieni aperta l'app")
            LinearProgressIndicator({ model.progress }, Modifier.fillMaxWidth().padding(vertical = 8.dp))
        }
        else -> {
            if (model is ModelState.Failed) Text(model.message, color = MaterialTheme.colorScheme.error)
            Button(onDownload) { Text("Scarica motore e modello (circa 550 MB)") }
        }
    }
}
