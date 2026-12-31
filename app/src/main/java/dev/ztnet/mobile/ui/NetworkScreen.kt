package dev.ztnet.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import dev.ztnet.mobile.watch.Watch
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
    private val watch: Watch,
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
                watch.looked(controllerId, nwid, present.filter { !it.authorized }.map { it.id })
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

private val TABS = listOf("Membri", "Configurazione")

@Composable
fun NetworkScreen(app: ZtApp, controllerId: String, nwid: String, onLogin: () -> Unit, onBack: () -> Unit) {
    val vm = viewModel<NetworkViewModel>(factory = factoryOf { NetworkViewModel(app.sessions, app.watch, controllerId, nwid) })
    val state by vm.state.collectAsStateWithLifecycle()
    val kind = remember(controllerId) { app.sessions.controller(controllerId)?.kind }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Pieghevole aperto o tablet: elenco e dettagli affiancati.
    val wide = LocalConfiguration.current.screenWidthDp >= 600

    LaunchedEffect(vm) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { vm.poll() } }
    LaunchedEffect(state.notice) {
        state.notice?.let {
            // Prima si mostra e poi si toglie: toglierlo subito farebbe ripartire l'effetto e sparire l'avviso.
            snackbar.showSnackbar(it)
            vm.noticeShown()
        }
    }
    LaunchedEffect(state.deleted) { if (state.deleted) onBack() }

    val network = state.network
    val selected = state.members.firstOrNull { it.id == selectedId }
    val canAdd = network?.canManageMembers == true && tab == 0 && !searching

    ZtScreen(
        header = {
            Header {
                if (searching) {
                    SearchField(query, "Nome, ID o indirizzo", { query = it }) { searching = false; query = "" }
                } else {
                    TitleRow(network?.name?.ifBlank { nwid } ?: nwid, onBack, kind, { Mono(nwid) }) {
                        if (state.working) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        if (wide) Segmented(TABS, tab, Modifier.width(300.dp)) { tab = it }
                    }
                    if (!wide) Segmented(TABS, tab, Modifier.fillMaxWidth()) { tab = it }
                }
            }
        },
        floating = { if (canAdd && !wide) FloatingButton("Aggiungi per ID", Icons.Rounded.Add) { adding = true } },
        snackbar = { SnackbarHost(snackbar) },
    ) { bottom ->
        PullBox(
            refreshing = state.loading,
            onRefresh = { vm.refresh() },
            onSearch = { searching = true }.takeIf { tab == 0 && !searching && state.members.isNotEmpty() },
            Modifier.imePadding(),
        ) {
            Column(Modifier.fillMaxSize()) {
                state.error?.let {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                        Message(
                            it,
                            action = if (state.expired) "Accedi" else "Riprova",
                            onAction = { if (state.expired) onLogin() else vm.refresh() },
                            isError = true,
                        )
                    }
                }
                when {
                    network == null -> LazyColumn(Modifier.fillMaxSize()) {}
                    tab == 1 -> ConfigPane(network, vm, bottom)
                    else -> Row(Modifier.fillMaxSize()) {
                        MemberList(
                            state.members, network, query, selected?.id.takeIf { wide },
                            Modifier.weight(1f).fillMaxHeight(),
                            // Sul telefono in fondo resta lo spazio per il tasto che sta sopra l'elenco.
                            bottom = bottom + if (wide) 16.dp else 88.dp,
                            onSearch = { searching = true }.takeIf { !searching },
                            onAdd = { adding = true }.takeIf { wide && canAdd },
                            onSelect = { selectedId = it.id },
                            onAuthorize = { m -> vm.act("${m.title} autorizzato") { setAuthorized(it, m.id, true) } },
                        )
                        if (wide) {
                            Box(Modifier.weight(1f).fillMaxHeight().padding(top = 12.dp, end = 16.dp, bottom = bottom + 16.dp)) {
                                Panel(Modifier.fillMaxHeight(), shape = MaterialTheme.shapes.extraLarge, padding = PaddingValues(0.dp)) {
                                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
                                        if (selected == null) {
                                            EmptyHint("Nessun membro selezionato", "Scegline uno dall'elenco per vederne i dettagli.")
                                        } else {
                                            MemberPane(selected, network, vm) { selectedId = null }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (!wide && tab == 0 && selected != null && network != null) {
            ModalBottomSheet({ selectedId = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
                SheetBars()
                Box {
                    Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
                        MemberPane(selected, network, vm) { selectedId = null }
                    }
                    // Il pannello copre la schermata: senza questo gli avvisi resterebbero dietro.
                    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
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
    query: String,
    highlighted: String?,
    modifier: Modifier,
    bottom: Dp,
    onSearch: (() -> Unit)?,
    onAdd: (() -> Unit)?,
    onSelect: (Member) -> Unit,
    onAuthorize: (Member) -> Unit,
) {
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    val shown = remember(members, query, filter) { members.filter { filter.test(it) && it.matches(query) } }

    LazyColumn(
        modifier,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottom),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (onSearch != null && members.isNotEmpty()) item(key = "hint") { SearchHint(onSearch) }
        item(key = "filters") {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Filter.entries.forEach { f -> ChoicePill("${f.label} ${members.count(f.test)}", filter == f) { filter = f } }
            }
        }
        if (shown.isEmpty()) {
            item(key = "empty") {
                EmptyHint(
                    if (members.isEmpty()) "Ancora nessun membro" else "Nessun risultato",
                    if (members.isEmpty()) "I dispositivi che chiedono di entrare nella rete compaiono qui." else "Cambia filtro o testo di ricerca.",
                )
            }
        }
        items(shown, key = { it.id }) { m ->
            MemberCard(m, query, m.id == highlighted, { onSelect(m) }, { onAuthorize(m) }.takeIf { !m.authorized && network.canAuthorize })
        }
        if (onAdd != null) {
            item(key = "add") { ZtButton("Aggiungi per ID", onAdd, Modifier.fillMaxWidth(), Look.OUTLINE, Icons.Rounded.Add, height = 52.dp) }
        }
    }
}

@Composable
private fun MemberCard(m: Member, query: String, selected: Boolean, onSelect: () -> Unit, onAuthorize: (() -> Unit)?) = Panel(
    onClick = onSelect,
    border = when {
        selected -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        !m.authorized -> BorderStroke(1.dp, zt.warn)
        else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    },
    padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        MemberMark(m.authorized)
        Column(Modifier.weight(1f)) {
            Text(
                highlighted(m.title, query),
                style = MaterialTheme.typography.titleMedium,
                // Di chi è in attesa si deve leggere tutto l'ID: è quello che si controlla prima di autorizzare.
                maxLines = if (m.authorized) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(m.statusText, style = MaterialTheme.typography.labelMedium, color = m.statusColor)
        }
        if (onAuthorize != null) {
            ZtButton("Autorizza", onAuthorize, height = 44.dp)
        } else if (m.ips.isNotEmpty()) {
            // Gli indirizzi IPv6 sono lunghi: qui bastano i primi IPv4, tutti stanno nei dettagli.
            val short = m.ips.filter { ':' !in it }.take(2)
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                short.forEach { IpPill(it) }
                if (m.ips.size > short.size) Note(if (short.isEmpty()) "IPv6" else "e altri ${m.ips.size - short.size}")
            }
        }
    }
}
