package dev.ztnet.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ztnet.mobile.ZtApp
import dev.ztnet.mobile.data.ControllerNetworks
import dev.ztnet.mobile.data.Hit
import dev.ztnet.mobile.data.NetworkHit
import dev.ztnet.mobile.data.OrgHit
import dev.ztnet.mobile.data.search
import dev.ztnet.mobile.security.Controller
import dev.ztnet.mobile.security.ControllerKind
import kotlinx.coroutines.launch

/** Tornando sull'elenco non si rilegge tutto ogni volta: i controller possono essere molti. */
private const val FRESH_MS = 60_000L

/** L'elenco dei controller e, trascinando giù, la ricerca nelle reti e organizzazioni di tutti. */
@Composable
fun ControllersScreen(
    app: ZtApp,
    onOpen: (String) -> Unit,
    onOpenNetwork: (controllerId: String, nwid: String) -> Unit,
    onOpenOrg: (controllerId: String, name: String) -> Unit,
    onAdd: () -> Unit,
    onLogin: (String) -> Unit,
    onSettings: () -> Unit,
) {
    val data by app.vault.data.collectAsStateWithLifecycle()
    val known by app.networks.state.collectAsStateWithLifecycle()
    val update by app.updater.state.collectAsStateWithLifecycle()
    val controllers = data?.controllers.orEmpty()
    val scope = rememberCoroutineScope()
    var removing by remember { mutableStateOf<Controller?>(null) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var only by rememberSaveable { mutableIntStateOf(0) }
    val hits = remember(query, controllers, known) { search(query, controllers, known) }

    fun refresh(maxAgeMs: Long) = controllers.forEach { app.networks.refresh(it.id, maxAgeMs) }

    LaunchedEffect(Unit) { app.updater.checkDaily() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh(FRESH_MS) }

    ZtScreen(
        header = {
            Header {
                if (searching) {
                    SearchField(query, "Reti e organizzazioni", { query = it }) { searching = false; query = "" }
                    if (query.isNotBlank()) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val networks = hits.count { it is NetworkHit }
                            listOf("Tutto ${hits.size}", "Reti $networks", "Organizzazioni ${hits.size - networks}")
                                .forEachIndexed { i, label -> ChoicePill(label, only == i) { only = i } }
                        }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Logo(48.dp)
                        Text(
                            "ZTnet!",
                            Modifier.weight(1f).semantics { heading() },
                            style = MaterialTheme.typography.headlineSmall,
                            color = zt.ztnet,
                        )
                        RoundButton(Icons.Rounded.Lock, "Blocca ora", app.lock::lockNow)
                        RoundButton(Icons.Rounded.Settings, "Impostazioni", onSettings)
                    }
                }
            }
        },
    ) { bottom ->
        PullBox(
            refreshing = controllers.any { known[it.id]?.loading == true },
            onRefresh = { refresh(0) },
            onSearch = { searching = true }.takeIf { !searching && controllers.isNotEmpty() },
            Modifier.imePadding(),
        ) {
            CardGrid(bottom) {
                if (searching && query.isNotBlank()) {
                    results(query, hits, only, controllers.filter { known[it.id]?.loaded != true || known[it.id]?.error != null }, onOpenNetwork, onOpenOrg)
                } else {
                    if (update.pending) full("update") { UpdateBanner(app.updater, update) }
                    if (controllers.isEmpty()) {
                        full("empty") {
                            EmptyHint("Nessun controller", "Aggiungi il primo: un controller ZTNET, con le tue credenziali e il codice 2FA o con un token API, oppure il tuo account ZeroTier Central.")
                        }
                    } else if (!searching) {
                        full("hint") { SearchHint { searching = true } }
                    }
                    if (controllers.isNotEmpty()) full("title") { Heading("I tuoi controller") }
                    items(controllers, key = { it.id }) { c ->
                        ControllerCard(c, known[c.id], { onOpen(c.id) }, { onLogin(c.id) }, { removing = c })
                    }
                    full("add") {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            ZtButton("Aggiungi controller", onAdd, Modifier.widthIn(max = 480.dp).fillMaxWidth(), Look.OUTLINE, Icons.Rounded.Add, height = 52.dp)
                        }
                    }
                }
            }
        }
    }

    removing?.let { c ->
        ConfirmDialog(
            title = "Rimuovere ${c.name}?",
            text = if (c.usesToken) {
                val where = if (c.kind == ControllerKind.CENTRAL) "my.zerotier.com" else "ZTNET"
                "Il token viene cancellato dal telefono, ma resta valido finché non lo elimini da $where. Le reti non vengono toccate."
            } else {
                "La sessione viene chiusa e il controller sparisce dall'app. Le reti su ZTNET non vengono toccate."
            },
            confirm = "Rimuovi",
            danger = true,
            onDismiss = { removing = null },
            onConfirm = {
                scope.launch {
                    app.sessions.remove(c.id)
                    app.networks.forget(c.id)
                }
            },
        )
    }
}

/** Una colonna sul telefono chiuso, due o più sul pieghevole aperto. */
@Composable
fun CardGrid(bottom: Dp, content: LazyGridScope.() -> Unit) = LazyVerticalGrid(
    GridCells.Adaptive(300.dp),
    Modifier.fillMaxSize(),
    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottom + 24.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    content = content,
)

fun LazyGridScope.full(key: String, content: @Composable () -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ControllerCard(c: Controller, entry: ControllerNetworks?, onOpen: () -> Unit, onLogin: () -> Unit, onRemove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Panel(onClick = onOpen, padding = PaddingValues(start = 16.dp, top = 8.dp, end = 6.dp, bottom = 16.dp), spacing = 6.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KindBadge(c.kind)
            Spacer(Modifier.weight(1f))
            Box {
                IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "Altro per ${c.name}") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text(if (c.kind == ControllerKind.CENTRAL) "Cambia token" else "Cambia accesso") }, { menu = false; onLogin() })
                    DropdownMenuItem({ Text("Esci e rimuovi") }, { menu = false; onRemove() })
                }
            }
        }
        Text(c.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            c.baseUrl.substringAfter("://"),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val who = listOfNotNull(
            c.email.ifBlank { c.userName }.ifBlank { null },
            "amministratore".takeIf { c.isAdmin },
            "token API".takeIf { c.usesToken },
        ).joinToString(" · ")
        if (who.isNotEmpty()) Note(who)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                entry?.error != null -> TintPill(if (entry.expired) "Da rifare l'accesso" else "Non risponde", MaterialTheme.colorScheme.error)
                entry?.loaded != true -> Pill("Leggo le reti")
                else -> {
                    Pill(if (entry.networks.size == 1) "1 rete" else "${entry.networks.size} reti")
                    if (entry.pending > 0) PendingPill(entry.pending)
                }
            }
        }
    }
}

private fun LazyGridScope.results(
    query: String,
    hits: List<Hit>,
    only: Int,
    missing: List<Controller>,
    onOpenNetwork: (String, String) -> Unit,
    onOpenOrg: (String, String) -> Unit,
) {
    val networks = hits.filterIsInstance<NetworkHit>().takeIf { only != 2 }.orEmpty()
    val orgs = hits.filterIsInstance<OrgHit>().takeIf { only != 1 }.orEmpty()
    if (missing.isNotEmpty()) {
        full("missing") { Message("Mancano i risultati aggiornati di ${missing.joinToString { it.name }}.") }
    }
    if (networks.isEmpty() && orgs.isEmpty()) {
        full("none") { EmptyHint("Nessun risultato", "La ricerca guarda nome, ID, descrizione e indirizzi delle reti, e i nomi delle organizzazioni.") }
    }
    if (networks.isNotEmpty()) {
        full("h-networks") { Heading("Reti") }
        items(networks, key = { "n-${it.controller.id}-${it.network.nwid}" }) { hit ->
            val n = hit.network
            ResultCard(Icons.Rounded.Hub, n.name.ifBlank { n.nwid }, query, hit.controller, listOfNotNull(hit.controller.name, n.org?.name).joinToString(", ")) {
                onOpenNetwork(hit.controller.id, n.nwid)
            }
        }
    }
    if (orgs.isNotEmpty()) {
        full("h-orgs") { Heading("Organizzazioni") }
        items(orgs, key = { "o-${it.controller.id}-${it.org.id}" }) { hit ->
            val count = if (hit.networks == 1) "1 rete" else "${hit.networks} reti"
            ResultCard(Icons.Rounded.Groups, hit.org.name, query, hit.controller, "${hit.controller.name}, $count") {
                onOpenOrg(hit.controller.id, hit.org.name)
            }
        }
    }
}

@Composable
private fun ResultCard(icon: ImageVector, title: String, query: String, controller: Controller, where: String, onClick: () -> Unit) =
    Panel(onClick = onClick, padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(44.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(highlighted(title, query), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KindBadge(controller.kind)
                    // Un controller senza un nome suo si chiama come l'etichetta: non serve ripeterlo.
                    if (where != controller.kind.label) Text(
                        where,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
