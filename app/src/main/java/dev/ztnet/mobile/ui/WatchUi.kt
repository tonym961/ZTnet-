package dev.ztnet.mobile.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ztnet.mobile.watch.Watch
import java.time.Instant

@Composable
fun WatchSection(watch: Watch) {
    val context = LocalContext.current
    val on by watch.on.collectAsStateWithLifecycle()
    val lastCheck by watch.lastCheck.collectAsStateWithLifecycle()
    var allowed by remember { mutableStateOf(watch.canNotify()) }
    var unrestricted by remember { mutableStateOf(watch.unrestricted()) }
    // Acceso dall'utente, ma Android ha detto di no: se poi lo consente dalle impostazioni si attiva da solo.
    var refused by remember { mutableStateOf(false) }

    fun turnOn() {
        allowed = watch.canNotify()
        refused = !allowed
        if (allowed) watch.setOn(true)
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { turnOn() }
    // Permessi e batteria si cambiano nelle schermate di Android: al ritorno si rileggono.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        allowed = watch.canNotify()
        unrestricted = watch.unrestricted()
        if (refused && allowed) turnOn()
    }

    Section("Notifiche") {
        SwitchLine("Dispositivi da autorizzare", "Avvisa quando un dispositivo nuovo chiede di entrare in una rete", on, true) { wanted ->
            when {
                !wanted -> watch.setOn(false)
                !watch.canNotify() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                else -> turnOn()
            }
        }
        if ((on || refused) && !allowed) {
            Message(
                "Android non lascia mostrare le notifiche di ZTnet!",
                action = "Apri impostazioni",
                onAction = { context.startActivity(watch.notificationSettings()) },
                isError = true,
            )
        }
        if (on) {
            if (!unrestricted) {
                Message(
                    "Per risparmiare batteria Android può ritardare i controlli anche di ore.",
                    action = "Togli il limite",
                    onAction = { context.startActivity(watch.unrestrictedRequest()) },
                )
            }
            Note(
                "Controlla ogni 15 minuti circa, anche ad app chiusa. " +
                    "Ultimo controllo riuscito: ${relativeTime(Instant.ofEpochMilli(lastCheck).toString())}.",
            )
        }
        Note(
            "Per controllare senza impronta l'app tiene una seconda copia degli accessi: è cifrata, ma con una chiave che " +
                "non chiede la biometria. Se spegni gli avvisi la copia si cancella.",
        )
    }
}
