package dev.ztnet.mobile.data

import dev.ztnet.mobile.net.ControllerClient
import dev.ztnet.mobile.net.NetworkSummary
import dev.ztnet.mobile.net.Org
import dev.ztnet.mobile.net.needsLogin
import dev.ztnet.mobile.net.userMessage
import dev.ztnet.mobile.security.Controller
import java.text.Normalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Reti e organizzazioni di un controller, come lette l'ultima volta. */
data class ControllerNetworks(
    val networks: List<NetworkSummary> = emptyList(),
    val orgs: List<Org> = emptyList(),
    val loadedAt: Long = 0,
    val loading: Boolean = false,
    val error: String? = null,
    val expired: Boolean = false,
) {
    val loaded: Boolean get() = loadedAt > 0
    val pending: Int get() = networks.sumOf { it.pending }
}

/**
 * Le reti di tutti i controller, condivise tra l'elenco iniziale, la ricerca e la schermata
 * delle reti. Solo in memoria. Si usa dal thread principale, quello di [scope].
 */
class NetworkIndex(private val sessions: Sessions, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<Map<String, ControllerNetworks>>(emptyMap())
    val state = _state.asStateFlow()
    private val jobs = HashMap<String, Job>()

    /** Rilegge le reti, a meno che siano più recenti di [maxAgeMs]. Un controller spento non ferma gli altri. */
    fun refresh(id: String, maxAgeMs: Long = 0) {
        if (jobs[id]?.isActive == true) return
        val known = _state.value[id]
        if (known != null && known.error == null && System.currentTimeMillis() - known.loadedAt < maxAgeMs) return
        jobs[id] = scope.launch { guarded(id) { load(id) } }
    }

    fun create(id: String, org: Org?, name: String) {
        scope.launch {
            if (guarded(id) { sessions.client(id).createNetwork(org, name) }) {
                jobs[id]?.join()
                refresh(id)
            }
        }
    }

    fun forget(id: String) {
        jobs.remove(id)?.cancel()
        _state.update { it - id }
    }

    private suspend fun load(id: String) {
        val (orgs, all) = sessions.client(id).allNetworks()
        change(id) { it.copy(networks = all, orgs = orgs, loadedAt = System.currentTimeMillis()) }
    }

    private suspend fun guarded(id: String, block: suspend () -> Unit): Boolean = try {
        change(id) { it.copy(loading = true) }
        block()
        change(id) { it.copy(loading = false, error = null, expired = false) }
        true
    } catch (e: CancellationException) {
        // Chiuso o bloccato durante la lettura: non è un errore da mostrare.
        _state.update { all -> all[id]?.let { all + (id to it.copy(loading = false)) } ?: all }
        throw e
    } catch (e: Exception) {
        change(id) { it.copy(loading = false, error = e.userMessage(), expired = e.needsLogin) }
        false
    }

    private fun change(id: String, block: (ControllerNetworks) -> ControllerNetworks) =
        _state.update { it + (id to block(it[id] ?: ControllerNetworks())) }
}

/** Le organizzazioni, e tutte le reti: personali e loro. */
suspend fun ControllerClient.allNetworks(): Pair<List<Org>, List<NetworkSummary>> = coroutineScope {
    val personal = async { personalNetworks() }
    val orgs = organizations()
    val perOrg = orgs.map { async { organizationNetworks(it) } }
    orgs to (personal.await() + perOrg.flatMap { it.await() })
        .distinctBy { it.nwid }
        .sortedWith(compareBy({ it.org?.name?.lowercase().orEmpty() }, { it.name.lowercase() }))
}

// ---- Ricerca ----

sealed interface Hit {
    val controller: Controller
}

data class NetworkHit(override val controller: Controller, val network: NetworkSummary) : Hit

data class OrgHit(override val controller: Controller, val org: Org, val networks: Int) : Hit

/** Reti e organizzazioni di tutti i controller che corrispondono al testo. */
fun search(query: String, controllers: List<Controller>, known: Map<String, ControllerNetworks>): List<Hit> {
    if (query.isBlank()) return emptyList()
    val networks = controllers.flatMap { c ->
        known[c.id]?.networks.orEmpty().filter { it.matches(query) }.map { NetworkHit(c, it) }
    }
    val orgs = controllers.flatMap { c ->
        val entry = known[c.id] ?: return@flatMap emptyList()
        entry.orgs.filter { indexOfFolded(it.name, query) >= 0 }.map { org -> OrgHit(c, org, entry.networks.count { it.org == org }) }
    }
    return networks + orgs
}

fun NetworkSummary.matches(query: String): Boolean =
    listOf(name, nwid, description, subnet.orEmpty()).any { indexOfFolded(it, query) >= 0 }

/** Dentro un controller il nome di un'organizzazione trova tutte le sue reti. */
fun NetworkSummary.matchesHere(query: String): Boolean = matches(query) || indexOfFolded(org?.name.orEmpty(), query) >= 0

/** Posizione di [query] in [text] senza badare a maiuscole e accenti, o -1. */
fun indexOfFolded(text: String, query: String): Int = fold(text).indexOf(fold(query.trim()))

// Una lettera per una lettera: le posizioni trovate valgono anche nel testo originale.
private fun fold(s: String) = String(CharArray(s.length) { i ->
    val c = s[i]
    if (c.code < 128) c.lowercaseChar() else Normalizer.normalize(c.toString(), Normalizer.Form.NFD).first().lowercaseChar()
})
