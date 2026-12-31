package dev.ztnet.mobile.watch

import dev.ztnet.mobile.data.Sessions
import dev.ztnet.mobile.data.allNetworks
import dev.ztnet.mobile.net.ControllerClient
import dev.ztnet.mobile.net.Member
import dev.ztnet.mobile.net.NetworkSummary
import dev.ztnet.mobile.net.needsLogin
import dev.ztnet.mobile.security.Controller
import dev.ztnet.mobile.security.Vault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Un avviso. [tag] lo identifica, per poterlo togliere quando non serve più:
 * "controller/rete/dispositivo", "controller/rete/" se sono tanti insieme, "controller/login".
 */
data class Alert(val tag: String, val title: String, val text: String, val controller: Controller, val nwid: String?)

interface Alerts {
    fun show(alert: Alert)
    fun cancel(which: (tag: String) -> Boolean)
}

/** Chi aspetta in una rete; `null` se questa volta il controller non l'ha detto. */
private class Waiting(val network: NetworkSummary, val members: List<Member>?)

/** Cerca i dispositivi da autorizzare e avvisa di quelli nuovi. Lavora sulla [copy] dei controller. */
class Checker(private val copy: Vault, private val sessions: Sessions, private val alerts: Alerts) {

    /** Allinea la copia ai controller dell'app. Vero se ce n'è almeno uno mai controllato. */
    fun follow(controllers: List<Controller>): Boolean {
        val old = copy.data.value ?: return false
        if (old.controllers != controllers) {
            val ids = controllers.map { it.id }.toSet()
            val changed = old.controllers.filter { it !in controllers }.map { it.id }.toSet()
            copy.update {
                it.copy(controllers = controllers, seen = it.seen.filterKeys(ids::contains), lost = it.lost - changed)
            }
            sessions.clear()
            alerts.cancel { tag ->
                val id = tag.substringBefore('/')
                id !in ids || (id in changed && tag == "$id/$LOGIN")
            }
        }
        return controllers.any { it.id !in old.seen }
    }

    /** L'utente ha davanti la rete: chi vede in attesa non è più una novità. */
    fun looked(controllerId: String, nwid: String, waiting: List<String>) {
        alerts.cancel { it.startsWith("$controllerId/$nwid/") }
        copy.update { d ->
            // Si aggiunge soltanto: toglie il prossimo controllo, che potrebbe essere già in corso con l'elenco di prima.
            val known = d.seen[controllerId] ?: return@update d
            d.copy(seen = d.seen + (controllerId to known + waiting.map { "$nwid/$it" }))
        }
    }

    /** Vero se almeno un controller ha risposto. Uno spento non ferma gli altri: si riprova la volta dopo. */
    suspend fun check(): Boolean = coroutineScope {
        copy.data.value?.controllers.orEmpty().map { async { check(it) } }.awaitAll().any { it }
    }

    private suspend fun check(c: Controller): Boolean = try {
        report(c, waiting(sessions.client(c.id)))
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (e.needsLogin) accessLost(c)
        false
    }

    private suspend fun waiting(client: ControllerClient): List<Waiting> = client.allNetworks().second
        // Se l'elenco non dice quanti aspettano (ZTNET con token API) si guarda in ogni rete.
        .filter { it.authorized == null || it.pending > 0 }
        .map { n ->
            val members = try {
                client.members(n.nwid).filter { !it.authorized && !it.removed }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e.needsLogin) throw e
                null
            }
            Waiting(n, members)
        }

    private fun report(c: Controller, networks: List<Waiting>) {
        val before = copy.data.value?.seen?.get(c.id)
        val now = networks.flatMap { w ->
            val nwid = w.network.nwid
            w.members?.map { "$nwid/${it.id}" }
                ?: before?.filter { it.startsWith("$nwid/") }
                ?: listOf("$nwid/$UNREAD")
        }.toSet()
        // Prima si salva: se non riesce, meglio nessun avviso che lo stesso ogni quarto d'ora.
        if (!copy.update { it.copy(seen = it.seen + (c.id to now), lost = it.lost - c.id) }) return
        alerts.cancel { tag ->
            val key = tag.removePrefix("${c.id}/")
            key != tag && key !in now && !(key.endsWith("/") && now.any { it.startsWith(key) })
        }
        // La prima volta non ci sono novità: chi aspettava già si vede aprendo l'app.
        if (before == null) return
        networks.forEach { w ->
            val nwid = w.network.nwid
            if ("$nwid/$UNREAD" in before) return@forEach
            val fresh = w.members.orEmpty().filter { "$nwid/${it.id}" !in before }
            val place = w.network.name.ifBlank { nwid }
            if (fresh.size > MANY) {
                alerts.show(Alert("${c.id}/$nwid/", "${fresh.size} nuovi dispositivi in $place", "Aspettano l'autorizzazione", c, nwid))
            } else {
                fresh.forEach { m ->
                    val who = if (m.name.isBlank()) m.id else "${m.name} (${m.id})"
                    alerts.show(Alert("${c.id}/$nwid/${m.id}", "Nuovo dispositivo in $place", "$who aspetta l'autorizzazione", c, nwid))
                }
            }
        }
    }

    private fun accessLost(c: Controller) {
        if (c.id in copy.data.value?.lost.orEmpty()) return
        if (!copy.update { it.copy(lost = it.lost + c.id) }) return
        alerts.show(Alert("${c.id}/$LOGIN", "Accesso a ${c.name} non più valido", "Accedi di nuovo per ricevere gli avvisi sui dispositivi", c, null))
    }

    private companion object {
        const val LOGIN = "login"

        /** Segna una rete che al primo controllo non si è letta: anche per lei la prima lettura non porta novità. */
        const val UNREAD = "?"

        /** Oltre questo numero di dispositivi insieme basta un avviso solo per rete. */
        const val MANY = 3
    }
}
