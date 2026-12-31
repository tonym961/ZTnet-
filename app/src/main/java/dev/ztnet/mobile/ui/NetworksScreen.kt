package dev.ztnet.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.ztnet.mobile.ZtApp
import dev.ztnet.mobile.data.Sessions
import dev.ztnet.mobile.net.NetworkSummary
import dev.ztnet.mobile.net.Org
import dev.ztnet.mobile.net.needsLogin
import dev.ztnet.mobile.net.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class NetworksState(
    val networks: List<NetworkSummary> = emptyList(),
    val orgs: List<Org> = emptyList(),
    val loaded: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    val expired: Boolean = false,
)

class NetworksViewModel(private val sessions: Sessions, private val controllerId: String) : ViewModel() {
    private val _state = MutableStateFlow(NetworksState())
    val state = _state.asStateFlow()
    private var job: Job? = null

    fun refresh() {
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            guarded {
                val client = sessions.client(controllerId)
                coroutineScope {
                    val personal = async { client.personalNetworks() }
                    val orgs = client.organizations()
                    val perOrg = orgs.map { async { client.organizationNetworks(it) } }
                    val all = (personal.await() + perOrg.flatMap { it.await() })
                        .distinctBy { it.nwid }
                        .sortedWith(compareBy({ it.org?.name?.lowercase().orEmpty() }, { it.name.lowercase() }))
                    _state.value = NetworksState(all, orgs, loaded = true, loading = true)
                }
            }
        }
    }

    fun create(org: Org?, name: String) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            val ok = guarded { sessions.client(controllerId).createNetwork(org, name) }
            if (ok) refresh()
        }
    }

    private suspend fun guarded(block: suspend () -> Unit): Boolean = try {
        block()
        _state.update { it.copy(error = null, expired = false) }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        _state.update { it.copy(error = e.userMessage(), expired = e.needsLogin) }
        false
    } finally {
        _state.update { it.copy(loading = false) }
    }
}

@Composable
fun NetworksScreen(app: ZtApp, controllerId: String, onOpen: (String) -> Unit, onLogin: () -> Unit, onBack: () -> Unit) {
    val vm = viewModel<NetworksViewModel>(factory = factoryOf { NetworksViewModel(app.sessions, controllerId) })
    val state by vm.state.collectAsStateWithLifecycle()
    val controller = remember(controllerId) { app.sessions.controller(controllerId) }
    var creating by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(controller?.name ?: "Reti", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton(onBack) },
            )
        },
        floatingActionButton = {
            if (state.loaded && !state.expired) {
                ExtendedFloatingActionButton(
                    text = { Text("Nuova rete") },
                    icon = { Icon(Icons.Default.Add, contentDescription = "Nuova rete") },
                    onClick = { creating = true },
                )
            }
        },
    ) { padding ->
        PullToRefreshBox(state.loading, vm::refresh, Modifier.fillMaxSize().padding(padding)) {
            LazyVerticalGrid(
                GridCells.Adaptive(300.dp),
                Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                state.error?.let { text ->
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Message(
                            text,
                            action = if (state.expired) "Accedi" else "Riprova",
                            onAction = if (state.expired) onLogin else vm::refresh,
                            isError = true,
                        )
                    }
                }
                if (state.loaded && state.networks.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        EmptyHint("Nessuna rete", "Su questo controller non hai ancora reti.")
                    }
                }
                state.networks.groupBy { it.org }.forEach { (org, networks) ->
                    // Senza organizzazioni non c'è niente da distinguere.
                    if (state.orgs.isNotEmpty()) {
                        item(key = "h-${org?.id}", span = { GridItemSpan(maxLineSpan) }) {
                            Text(
                                org?.name ?: "Personali",
                                Modifier.padding(top = 8.dp),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    items(networks, key = { it.nwid }) { NetworkCard(it) { onOpen(it.nwid) } }
                }
                item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(88.dp)) }
            }
        }
    }

    if (creating) CreateNetworkDialog(state.orgs, { creating = false }, vm::create)
}

@Composable
private fun NetworkCard(n: NetworkSummary, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(n.name.ifBlank { n.nwid }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Mono(n.nwid)
                Text(
                    when {
                        n.authorized == null -> if (n.total == 1) "1 membro" else "${n.total} membri"
                        n.authorized == 1 -> "1 membro autorizzato"
                        else -> "${n.authorized} membri autorizzati"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (n.pending > 0) {
                Badge(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) { Text("${n.pending} in attesa", Modifier.padding(4.dp)) }
            }
        }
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
