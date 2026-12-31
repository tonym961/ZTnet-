package dev.ztnet.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.ztnet.mobile.ZtApp
import dev.ztnet.mobile.data.Sessions
import dev.ztnet.mobile.net.ControllerClient
import dev.ztnet.mobile.net.Member
import dev.ztnet.mobile.net.NetMath
import dev.ztnet.mobile.net.NetworkDetail
import dev.ztnet.mobile.net.needsLogin
import dev.ztnet.mobile.net.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class NetworkState(
    val network: NetworkDetail? = null,
    val members: List<Member> = emptyList(),
    val loading: Boolean = false,
    val working: Boolean = false,
    val error: String? = null,
    val expired: Boolean = false,
    val notice: String? = null,
    val deleted: Boolean = false,
)

class NetworkViewModel(
    private val sessions: Sessions,
    private val controllerId: String,
    private val nwid: String,
) : ViewModel() {
    private val _state = MutableStateFlow(NetworkState())
    val state = _state.asStateFlow()
    // Una richiesta alla volta: un aggiornamento periodico partito prima di una
    // modifica non deve riportare a schermo i valori vecchi.
    private val mutex = Mutex()

    fun refresh(visible: Boolean = true) {
        viewModelScope.launch { mutex.withLock { load(visible) } }
    }

    suspend fun poll() {
        while (true) {
            mutex.withLock { load(visible = _state.value.network == null) }
            delay(POLL_MS)
        }
    }

    fun act(done: String, block: suspend ControllerClient.(NetworkDetail) -> Unit) {
        val network = _state.value.network ?: return
        viewModelScope.launch {
            mutex.withLock {
                _state.update { it.copy(working = true) }
                try {
                    sessions.client(controllerId).block(network)
                    _state.update { it.copy(notice = done) }
                    load(visible = false)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _state.update { it.copy(notice = e.userMessage(), expired = e.needsLogin) }
                } finally {
                    _state.update { it.copy(working = false) }
                }
            }
        }
    }

    fun delete() {
        val network = _state.value.network ?: return
        viewModelScope.launch {
            mutex.withLock {
                _state.update { it.copy(working = true) }
                try {
                    sessions.client(controllerId).deleteNetwork(network)
                    _state.update { it.copy(deleted = true) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _state.update { it.copy(notice = e.userMessage()) }
                } finally {
                    _state.update { it.copy(working = false) }
                }
            }
        }
    }

    fun noticeShown() = _state.update { it.copy(notice = null) }

    private suspend fun load(visible: Boolean) {
        if (_state.value.deleted) return
        if (visible) _state.update { it.copy(loading = true) }
        try {
            val client = sessions.client(controllerId)
            coroutineScope {
                val members = async { client.members(nwid) }
                val detail = client.network(nwid)
                val (removed, present) = members.await().partition { it.removed }
                val network = detail.copy(removedMembers = detail.removedMembers + removed).let { n ->
                    // Se il controller non dà i conteggi, si ricavano dall'elenco (senza i rimossi).
                    if (n.authorizedCount != null) n
                    else n.copy(memberCount = present.size, authorizedCount = present.count { it.authorized })
                }
                val sorted = present.sortedWith(
                    compareBy<Member>({ it.authorized }, { !it.link.online }, { it.title.lowercase() }),
                )
                _state.update { it.copy(network = network, members = sorted, error = null, expired = false) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(error = e.userMessage(), expired = e.needsLogin) }
        } finally {
            _state.update { it.copy(loading = false) }
        }
    }

    private companion object {
        const val POLL_MS = 15_000L
    }
}

private enum class Filter(val label: String, val test: (Member) -> Boolean) {
    ALL("Tutti", { true }),
    PENDING("In attesa", { !it.authorized }),
    ONLINE("Online", { it.authorized && it.link.online }),
    OFFLINE("Offline", { it.authorized && !it.link.online }),
}

@Composable
fun NetworkScreen(app: ZtApp, controllerId: String, nwid: String, onLogin: () -> Unit, onBack: () -> Unit) {
    val vm = viewModel<NetworkViewModel>(factory = factoryOf { NetworkViewModel(app.sessions, controllerId, nwid) })
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    LaunchedEffect(vm) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { vm.poll() } }
    LaunchedEffect(state.notice) {
        state.notice?.let {
            vm.noticeShown()
            snackbar.showSnackbar(it)
        }
    }
    LaunchedEffect(state.deleted) { if (state.deleted) onBack() }

    val network = state.network
    val selected = state.members.firstOrNull { it.id == selectedId }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(network?.name?.ifBlank { nwid } ?: nwid, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Mono(nwid)
                    }
                },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    if (state.working) CircularProgressIndicator(Modifier.padding(12.dp).height(20.dp), strokeWidth = 2.dp)
                    if (network?.canManageMembers == true) {
                        IconButton({ adding = true }) { Icon(Icons.Default.Add, contentDescription = "Aggiungi un membro per ID") }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            TabRow(tab) {
                listOf("Membri", "Configurazione").forEachIndexed { i, title ->
                    Tab(tab == i, { tab = i }, text = { Text(title) }, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            state.error?.let {
                Column(Modifier.padding(16.dp)) {
                    Message(
                        it,
                        action = if (state.expired) "Accedi" else "Riprova",
                        onAction = { if (state.expired) onLogin() else vm.refresh() },
                        isError = true,
                    )
                }
            }
            PullToRefreshBox(state.loading, { vm.refresh() }, Modifier.fillMaxSize()) {
                if (network == null) {
                    LazyColumn(Modifier.fillMaxSize()) {}
                } else if (tab == 1) {
                    ConfigPane(network, vm)
                } else {
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val wide = maxWidth >= 600.dp
                        Row(Modifier.fillMaxSize()) {
                            MemberList(
                                state.members, network, selected?.id.takeIf { wide },
                                Modifier.weight(1f).fillMaxHeight(),
                                onSelect = { selectedId = it.id },
                                onAuthorize = { m -> vm.act("${m.title} autorizzato") { setAuthorized(it, m.id, true) } },
                            )
                            if (wide) {
                                VerticalDivider()
                                Column(Modifier.weight(1.1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp)) {
                                    if (selected == null) {
                                        EmptyHint("Nessun membro selezionato", "Scegline uno dall'elenco per vederne i dettagli.")
                                    } else {
                                        MemberPane(selected, network, vm) { selectedId = null }
                                    }
                                }
                            }
                        }
                        if (!wide && selected != null) {
                            ModalBottomSheet({ selectedId = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
                                Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 32.dp)) {
                                    MemberPane(selected, network, vm) { selectedId = null }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (adding && network != null) {
        var id by remember { mutableStateOf("") }
        val clean = id.trim().lowercase()
        ConfirmDialog(
            title = "Aggiungi un membro",
            text = "Inserisci l'ID ZeroTier del dispositivo (10 caratteri esadecimali).",
            confirm = "Aggiungi",
            enabled = NetMath.isNodeId(clean),
            onDismiss = { adding = false },
            onConfirm = { vm.act("Membro $clean aggiunto") { addMember(it, clean) } },
        ) {
            OutlinedTextField(id, { id = it.take(12) }, Modifier.fillMaxWidth(), label = { Text("ID ZeroTier") }, singleLine = true)
        }
    }
}

@Composable
private fun MemberList(
    members: List<Member>,
    network: NetworkDetail,
    highlighted: String?,
    modifier: Modifier,
    onSelect: (Member) -> Unit,
    onAuthorize: (Member) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    val shown = remember(members, query, filter) { members.filter { filter.test(it) && it.matches(query) } }

    LazyColumn(modifier) {
        item {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                OutlinedTextField(
                    query, { query = it },
                    Modifier.fillMaxWidth(),
                    placeholder = { Text("Nome, ID o indirizzo") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Filter.entries.forEach { f ->
                        FilterChip(filter == f, { filter = f }, label = { Text("${f.label} ${members.count(f.test)}") })
                    }
                }
            }
        }
        if (shown.isEmpty()) {
            item {
                EmptyHint(
                    if (members.isEmpty()) "Ancora nessun membro" else "Nessun risultato",
                    if (members.isEmpty()) "I dispositivi che chiedono di entrare nella rete compaiono qui." else "Cambia filtro o testo di ricerca.",
                )
            }
        }
        items(shown, key = { it.id }) { m ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(if (m.id == highlighted) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
                    .clickable { onSelect(m) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StatusDot(m.link, m.authorized)
                Column(Modifier.weight(1f)) {
                    Text(m.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val second = if (m.ips.isEmpty()) m.id else m.ips.joinToString("  ")
                    if (second != m.title) Mono(second)
                    Text(
                        when {
                            !m.authorized -> "In attesa"
                            m.link.online -> m.link.label
                            else -> "Offline, visto ${relativeTime(m.lastSeen)}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!m.authorized && network.canAuthorize) {
                    FilledTonalButton({ onAuthorize(m) }) { Text("Autorizza") }
                }
            }
            HorizontalDivider(Modifier.padding(start = 38.dp), color = MaterialTheme.colorScheme.outlineVariant)
        }
        item { Spacer(Modifier.height(32.dp)) }
    }
}
