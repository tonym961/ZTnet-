package dev.ztnet.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.ztnet.mobile.net.IpPool
import dev.ztnet.mobile.net.Link
import dev.ztnet.mobile.net.Member
import dev.ztnet.mobile.net.NetMath
import dev.ztnet.mobile.net.NetworkDetail
import dev.ztnet.mobile.net.Route

/** Campo che mostra "salva" solo quando il testo è diverso da quello del server. */
@Composable
private fun EditField(label: String, value: String, enabled: Boolean, allowEmpty: Boolean = true, onSave: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    val clean = text.trim()
    OutlinedTextField(
        text, { text = it },
        Modifier.fillMaxWidth(),
        enabled = enabled,
        label = { Text(label) },
        singleLine = true,
        trailingIcon = {
            if (clean != value && (allowEmpty || clean.isNotEmpty())) {
                IconButton({ onSave(clean) }) { Icon(Icons.Default.Check, contentDescription = "Salva $label") }
            }
        },
    )
}

@Composable
fun SwitchLine(title: String, hint: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onChange, enabled = enabled)
    }
}

@Composable
private fun RemovableLine(text: String, detail: String?, enabled: Boolean, removeLabel: String, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            if (!detail.isNullOrBlank()) Mono(detail)
        }
        if (enabled) IconButton(onRemove) { Icon(Icons.Default.Close, contentDescription = removeLabel) }
    }
}

@Composable
fun MemberPane(m: Member, network: NetworkDetail, vm: NetworkViewModel, onRemoved: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    var confirmOff by remember(m.id) { mutableStateOf(false) }
    var confirmRemove by remember(m.id) { mutableStateOf(false) }
    var newIp by remember(m.id) { mutableStateOf("") }
    val manage = network.canManage
    val isController = m.link == Link.CONTROLLER

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusDot(m.link, m.authorized)
            Column(Modifier.weight(1f)) {
                Text(m.title, style = MaterialTheme.typography.titleLarge)
                Mono(m.id)
            }
            IconButton({ clipboard.setText(AnnotatedString(m.id)) }) {
                Icon(Icons.Default.ContentCopy, contentDescription = "Copia ID")
            }
        }

        SwitchLine(
            "Autorizzato",
            if (m.authorized) "Può comunicare nella rete" else "Non può ancora entrare nella rete",
            m.authorized,
            network.canAuthorize && !isController,
        ) { on ->
            if (on) vm.act("${m.title} autorizzato") { setAuthorized(it, m.id, true) } else confirmOff = true
        }

        // Dalla 0.8.11 anche il ruolo che può solo autorizzare può rinominare.
        EditField("Nome", m.name, network.canAuthorize, allowEmpty = false) { name -> vm.act("Nome salvato") { renameMember(it, m.id, name) } }
        EditField("Descrizione", m.description, network.canDescribeMembers) { text -> vm.act("Descrizione salvata") { setMemberDescription(it, m.id, text) } }

        Section("Indirizzi IP") {
            if (m.ips.isEmpty()) Text("Nessun indirizzo assegnato", style = MaterialTheme.typography.bodyMedium)
            m.ips.forEach { ip ->
                RemovableLine(ip, null, manage, "Togli $ip") {
                    vm.act("$ip tolto") { setMemberIps(it, m.id, m.ips - ip) }
                }
            }
            if (manage) {
                val ip = newIp.trim()
                OutlinedTextField(
                    newIp, { newIp = it },
                    Modifier.fillMaxWidth(),
                    label = { Text("Aggiungi indirizzo") },
                    singleLine = true,
                    isError = ip.isNotEmpty() && !NetMath.isIp(ip),
                    trailingIcon = {
                        if (NetMath.isIp(ip) && ip !in m.ips) {
                            IconButton({
                                newIp = ""
                                vm.act("$ip assegnato") { setMemberIps(it, m.id, m.ips + ip) }
                            }) { Icon(Icons.Default.Check, contentDescription = "Assegna $ip") }
                        }
                    },
                )
            }
        }

        Section("Opzioni") {
            SwitchLine("Bridge", "Può unire altre reti Ethernet", m.activeBridge, manage) { on ->
                vm.act("Bridge aggiornato") { setActiveBridge(it, m.id, on) }
            }
            SwitchLine("Non assegnare IP in automatico", "Usa solo gli indirizzi impostati a mano", m.noAutoAssignIps, manage) { on ->
                vm.act("Opzione aggiornata") { setNoAutoAssign(it, m.id, on) }
            }
        }

        Section("Stato") {
            InfoLine("Connessione", m.link.label)
            InfoLine("Ultimo contatto", if (m.link.online && m.link != Link.ONLINE) "adesso" else relativeTime(m.lastSeen))
            InfoLine("Indirizzo fisico", m.physicalAddress.ifBlank { "sconosciuto" })
            InfoLine("Versione client", m.version.ifBlank { "sconosciuta" })
        }

        if (network.canManageMembers && !isController) {
            OutlinedButton(
                { confirmRemove = true },
                Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text("Rimuovi dalla rete") }
        }
    }

    if (confirmOff) {
        ConfirmDialog(
            title = "Togliere l'autorizzazione?",
            text = "${m.title} perde subito l'accesso alla rete. Se è il dispositivo che stai usando per raggiungere il controller, potresti restare fuori.",
            confirm = "Togli",
            danger = true,
            onDismiss = { confirmOff = false },
            onConfirm = { vm.act("Autorizzazione tolta a ${m.title}") { setAuthorized(it, m.id, false) } },
        )
    }
    if (confirmRemove) {
        ConfirmDialog(
            title = "Rimuovere ${m.title}?",
            text = "Perde l'accesso e gli indirizzi IP assegnati. " + if (network.removedAreListed) {
                "Resta tra i membri rimossi, da cui si può ripristinare."
            } else {
                "Per rimetterlo nella rete aggiungilo di nuovo per ID: ${m.id}."
            },
            confirm = "Rimuovi",
            danger = true,
            onDismiss = { confirmRemove = false },
            onConfirm = {
                vm.act("${m.title} rimosso") { stashMember(it, m.id) }
                onRemoved()
            },
        )
    }
}

@Composable
fun ConfigPane(n: NetworkDetail, vm: NetworkViewModel) {
    val edit = n.canConfigure
    val manage = n.canManage
    var confirmPublic by remember { mutableStateOf(false) }
    var removeRoute by remember { mutableStateOf<Route?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!edit) Message(n.readOnlyReason ?: "Il tuo ruolo permette di vedere la configurazione, non di cambiarla.")

            Section("Generale") {
                EditField("Nome", n.name, manage, allowEmpty = false) { name -> vm.act("Nome salvato") { setName(it, name) } }
                EditField("Descrizione", n.description, manage) { text -> vm.act("Descrizione salvata") { setDescription(it, text) } }
                SwitchLine(
                    "Rete privata",
                    if (n.isPrivate) "I nuovi membri vanno autorizzati" else "Chiunque conosca l'ID può entrare",
                    n.isPrivate,
                    manage,
                ) { on -> if (on) vm.act("Rete privata") { setPrivate(it, true) } else confirmPublic = true }
                val limit = n.memberLimit?.let { " su $it" }.orEmpty()
                InfoLine("Membri", "${n.memberCount}, autorizzati ${n.authorizedCount}$limit")
                n.mtu?.let { InfoLine("MTU", it.toString()) }
            }

            Section("Rotte") {
                if (n.routes.isEmpty()) Text("Nessuna rotta", style = MaterialTheme.typography.bodyMedium)
                n.routes.forEach { r ->
                    val via = r.via?.let { "via $it" } ?: "LAN"
                    RemovableLine(r.target, listOf(via, r.notes).filter { it.isNotBlank() }.joinToString("  "), edit, "Togli la rotta ${r.target}") {
                        removeRoute = r
                    }
                }
                if (edit) AddRoute(n, vm)
            }

            Section("Assegnazione IPv4") {
                SwitchLine("Assegna in automatico", "Usa gli intervalli qui sotto", n.autoAssignV4, edit) { on ->
                    vm.act("Assegnazione aggiornata") { setAutoAssignV4(it, on) }
                }
                n.pools.forEach { p ->
                    RemovableLine("${p.start} - ${p.end}", null, edit, "Togli l'intervallo ${p.start}") {
                        vm.act("Intervallo tolto") { setPools(it, n.pools - p) }
                    }
                }
                if (edit) AddPool(n, vm)
            }

            Section("DNS") { DnsEditor(n, edit, vm) }

            if (n.removedMembers.isNotEmpty()) {
                Section("Membri rimossi") {
                    n.removedMembers.forEach { m ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(m.title, style = MaterialTheme.typography.bodyMedium)
                                Mono(m.id)
                            }
                            if (n.canManageMembers) TextButton({ vm.act("${m.title} ripristinato") { restoreMember(it, m.id) } }) { Text("Ripristina") }
                        }
                    }
                }
            }

            if (manage) {
                OutlinedButton(
                    { confirmDelete = true },
                    Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("Elimina la rete") }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmPublic) {
        ConfirmDialog(
            title = "Rendere pubblica la rete?",
            text = "Chiunque conosca l'ID della rete potrà entrare senza autorizzazione.",
            confirm = "Rendi pubblica",
            danger = true,
            onDismiss = { confirmPublic = false },
            onConfirm = { vm.act("Rete pubblica") { setPrivate(it, false) } },
        )
    }
    removeRoute?.let { r ->
        ConfirmDialog(
            title = "Togliere la rotta ${r.target}?",
            text = "Tutti i membri smettono di usarla. Se passa da qui anche il collegamento al controller, potresti perderlo.",
            confirm = "Togli",
            danger = true,
            onDismiss = { removeRoute = null },
            onConfirm = {
                vm.act("Rotta tolta") { net -> setRoutes(net, net.routes.filterNot { it.target == r.target && it.via == r.via }) }
            },
        )
    }
    if (confirmDelete) {
        var typed by remember { mutableStateOf("") }
        val expected = n.name.ifBlank { n.nwid }
        ConfirmDialog(
            title = "Eliminare la rete?",
            text = "La rete e tutti i suoi membri vengono cancellati dal controller. Non si può annullare. Scrivi \"$expected\" per confermare.",
            confirm = "Elimina",
            danger = true,
            enabled = typed.trim() == expected,
            onDismiss = { confirmDelete = false },
            onConfirm = vm::delete,
        ) {
            OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Nome della rete") })
        }
    }
}

@Composable
private fun AddRoute(n: NetworkDetail, vm: NetworkViewModel) {
    var target by remember { mutableStateOf("") }
    var via by remember { mutableStateOf("") }
    val t = target.trim()
    val v = via.trim()
    val duplicate = n.routes.any { it.target == t && it.via.orEmpty() == v }
    OutlinedTextField(
        target, { target = it }, Modifier.fillMaxWidth(),
        label = { Text("Destinazione") }, placeholder = { Text("10.10.0.0/24") }, singleLine = true,
        isError = t.isNotEmpty() && !NetMath.isCidr(t),
    )
    OutlinedTextField(
        via, { via = it }, Modifier.fillMaxWidth(),
        label = { Text("Via (vuoto = LAN)") }, placeholder = { Text("10.147.20.1") }, singleLine = true,
        isError = v.isNotEmpty() && !NetMath.isIp(v),
    )
    FilledTonalButton(
        onClick = {
            target = ""
            via = ""
            vm.act("Rotta aggiunta") { setRoutes(it, it.routes + Route(null, t, v.ifEmpty { null }, "")) }
        },
        enabled = NetMath.isCidr(t) && (v.isEmpty() || NetMath.isIp(v)) && !duplicate,
    ) { Text("Aggiungi rotta") }
}

@Composable
private fun AddPool(n: NetworkDetail, vm: NetworkViewModel) {
    var start by remember { mutableStateOf("") }
    var end by remember { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(start, { start = it }, Modifier.weight(1f), label = { Text("Da") }, singleLine = true)
        OutlinedTextField(end, { end = it }, Modifier.weight(1f), label = { Text("A") }, singleLine = true)
    }
    val pool = IpPool(start.trim(), end.trim())
    FilledTonalButton(
        onClick = {
            start = ""
            end = ""
            vm.act("Intervallo aggiunto") { setPools(it, it.pools + pool) }
        },
        enabled = NetMath.isRange(pool.start, pool.end) && pool !in n.pools,
    ) { Text("Aggiungi intervallo") }
}

@Composable
private fun DnsEditor(n: NetworkDetail, edit: Boolean, vm: NetworkViewModel) {
    val savedServers = n.dnsServers.joinToString(", ")
    var domain by remember(n.dnsDomain) { mutableStateOf(n.dnsDomain) }
    var servers by remember(savedServers) { mutableStateOf(savedServers) }
    val list = servers.split(',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }
    val d = domain.trim()
    val valid = NetMath.isDomain(d) && list.isNotEmpty() && list.all(NetMath::isIp)
    OutlinedTextField(domain, { domain = it }, Modifier.fillMaxWidth(), enabled = edit, label = { Text("Dominio") }, singleLine = true)
    OutlinedTextField(
        servers, { servers = it }, Modifier.fillMaxWidth(), enabled = edit,
        label = { Text("Server, separati da virgola") }, singleLine = true,
        isError = list.any { !NetMath.isIp(it) },
    )
    if (edit) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                { vm.act("DNS salvato") { setDns(it, d, list) } },
                enabled = valid && (d != n.dnsDomain || list != n.dnsServers),
            ) { Text("Salva DNS") }
            if (n.dnsDomain.isNotEmpty()) {
                TextButton({ vm.act("DNS tolto") { setDns(it, "", emptyList()) } }) { Text("Togli") }
            }
        }
    }
}
