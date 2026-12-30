package dev.ztnet.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ztnet.mobile.BuildConfig
import dev.ztnet.mobile.update.Release
import dev.ztnet.mobile.update.UpdateState
import dev.ztnet.mobile.update.Updater

/** Riquadro nell'elenco dei controller: compare solo se c'è qualcosa da fare. */
@Composable
fun UpdateBanner(updater: Updater) {
    val state by updater.state.collectAsStateWithLifecycle()
    when (state) {
        is UpdateState.Available, is UpdateState.Downloading, is UpdateState.Installing ->
            Section("Aggiornamento disponibile") { UpdateProgress(updater, state) }
        else -> Unit
    }
}

@Composable
fun UpdateSection(updater: Updater) {
    val state by updater.state.collectAsStateWithLifecycle()
    val daily by updater.daily.collectAsStateWithLifecycle()
    Section("Aggiornamenti") {
        InfoLine("Versione installata", BuildConfig.VERSION_NAME)
        UpdateProgress(updater, state)
        SwitchLine("Controlla ogni giorno", "Chiede a GitHub se è uscita una versione nuova", daily, true, updater::setDaily)
    }
}

@Composable
private fun UpdateProgress(updater: Updater, state: UpdateState) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (state) {
            is UpdateState.Available -> AvailableRelease(updater, state.release, state.error)
            is UpdateState.Downloading -> {
                Text("Scarico la versione ${state.release.version}: ${state.percent}%")
                LinearProgressIndicator(progress = { state.percent / 100f }, Modifier.fillMaxWidth())
            }
            is UpdateState.Installing -> Text("Conferma l'installazione della versione ${state.release.version}.")
            else -> {
                if (state is UpdateState.UpToDate) Text("Hai già l'ultima versione.")
                if (state is UpdateState.Failed) Message(state.message, isError = true)
                OutlinedButton({ updater.check() }, enabled = state !is UpdateState.Checking) {
                    Text(if (state is UpdateState.Checking) "Controllo in corso" else "Controlla ora")
                }
            }
        }
    }
}

@Composable
private fun AvailableRelease(updater: Updater, release: Release, error: String?) {
    val context = LocalContext.current
    var askPermission by remember { mutableStateOf(false) }

    Text("ZTnet! ${release.version}", style = MaterialTheme.typography.titleMedium)
    if (release.notes.isNotEmpty()) {
        Text(
            release.notes,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 8,
            overflow = TextOverflow.Ellipsis,
        )
    }
    error?.let { Message(it, isError = true) }
    Button({ if (updater.canInstall()) updater.install(release) else askPermission = true }) { Text("Aggiorna") }

    if (askPermission) {
        ConfirmDialog(
            title = "Serve un permesso",
            text = "Android chiede di autorizzare ZTnet! a installare app. Attiva l'interruttore nella schermata che si apre, poi torna qui e premi di nuovo Aggiorna.",
            confirm = "Apri impostazioni",
            onDismiss = { askPermission = false },
            onConfirm = { context.startActivity(updater.permissionIntent()) },
        )
    }
}
