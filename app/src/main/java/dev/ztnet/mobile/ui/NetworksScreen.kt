package dev.ztnet.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ztnet.mobile.ZtApp
import dev.ztnet.mobile.data.ControllerNetworks
import dev.ztnet.mobile.data.matchesHere
import dev.ztnet.mobile.net.NetworkSummary
import dev.ztnet.mobile.net.Org

/** Le reti di un controller. [startQuery] la apre già filtrata, arrivando dalla ricerca di un'organizzazione. */
@Composable
fun NetworksScreen(
    app: ZtApp,
    controllerId: String,
    startQuery: String?,
    onOpen: (String) -> Unit,
    onLogin: () -> Unit,
    onBack: () -> Unit,
) {
    val known by app.networks.state.collectAsStateWithLifecycle()
    val state = known[controllerId] ?: ControllerNetworks()
    val controller = remember(controllerId) { app.sessions.controller(controllerId) }
    var creating by remember { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(startQuery != null) }
    var query by rememberSaveable { mutableStateOf(startQuery.orEmpty()) }
    val shown = remember(state.networks, query) { state.networks.filter { it.matchesHere(query) } }
    val refresh = { app.networks.refresh(controllerId) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }

    ZtScreen(
        header = {
            Header {
                if (searching) {
                    SearchField(query, "Reti e organizzazioni", { query = it }) {
                        // Arrivando dalla ricerca, Indietro torna subito ai risultati.
                        if (query == startQuery) {
                            onBack()
                        } else {
                            searching = false
                            query = ""
                        }
                    }
                } else {
                    TitleRow(controller?.name ?: "Reti", onBack, controller?.kind, { Note(controller?.baseUrl?.substringAfter("://").orEmpty()) })
                }
            }
        },
        floating = { if (state.loaded && !state.expired && !searching) FloatingButton("Nuova rete", Icons.Rounded.Add) { creating = true } },
    ) { bottom ->
        PullBox(state.loading, refresh, { searching = true }.takeIf { !searching && state.networks.isNotEmpty() }, Modifier.imePadding()) {
            CardGrid(bottom + 72.dp) {
                state.error?.let { text ->
                    full("error") {
                        Message(
                            text,
                            action = if (state.expired) "Accedi" else "Riprova",
                            onAction = if (state.expired) onLogin else refresh,
                            isError = true,
                        )
                    }
                }
                if (!searching && state.networks.isNotEmpty()) full("hint") { SearchHint { searching = true } }
                if (state.loaded && state.networks.isEmpty()) {
                    full("empty") { EmptyHint("Nessuna rete", "Su questo controller non hai ancora reti.") }
                } else if (state.loaded && shown.isEmpty()) {
                    full("none") { EmptyHint("Nessun risultato", "Nessuna rete o organizzazione corrisponde alla ricerca.") }
                }
                shown.groupBy { it.org }.forEach { (org, networks) ->
                    // Senza organizzazioni non c'è niente da distinguere.
                    if (state.orgs.isNotEmpty()) full("h-${org?.id}") { Heading(org?.let { "Organizzazione ${it.name}" } ?: "Personali") }
                    items(networks, key = { it.nwid }) { NetworkCard(it, query) { onOpen(it.nwid) } }
                }
            }
        }
    }

    if (creating) CreateNetworkDialog(state.orgs, { creating = false }) { org, name -> app.networks.create(controllerId, org, name) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NetworkCard(n: NetworkSummary, query: String, onClick: () -> Unit) =
    Panel(onClick = onClick, padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp), spacing = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    highlighted(n.name.ifBlank { n.nwid }, query),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Mono(n.nwid)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            n.subnet?.let { IpPill(it) }
            Pill(if (n.total == 1) "1 membro" else "${n.total} membri")
            if (n.pending > 0) PendingPill(n.pending)
        }
    }

@Composable
private fun CreateNetworkDialog(orgs: List<Org>, onDismiss: () -> Unit, onCreate: (Org?, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var org by remember { mutableStateOf<Org?>(null) }
    ConfirmDialog(
        title = "Nuova rete",
        text = "La rete nasce privata, con un intervallo IPv4 libero. Il resto si cambia dalla configurazione.",
        confirm = "Crea",
        onDismiss = onDismiss,
        onConfirm = { onCreate(org, name.trim()) },
    ) {
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Nome (facoltativo)") }, singleLine = true)
        if (orgs.isNotEmpty()) {
            Column {
                (listOf<Org?>(null) + orgs).forEach { choice ->
                    Row(Modifier.fillMaxWidth().clickable { org = choice }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = org == choice, onClick = { org = choice })
                        Text(choice?.name ?: "Personale")
                    }
                }
            }
        }
    }
}
