package dev.ztnet.mobile

import dev.ztnet.mobile.data.ControllerNetworks
import dev.ztnet.mobile.data.NetworkHit
import dev.ztnet.mobile.data.OrgHit
import dev.ztnet.mobile.data.indexOfFolded
import dev.ztnet.mobile.data.matchesHere
import dev.ztnet.mobile.data.search
import dev.ztnet.mobile.net.NetworkSummary
import dev.ztnet.mobile.net.Org
import dev.ztnet.mobile.security.Controller
import dev.ztnet.mobile.security.ControllerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {
    private val lab = Org("org1", "Laboratorio")
    private val home = Controller("c1", "Casa", "https://zt.example.org", "io@example.org", emptyMap())
    private val central = Controller("c2", "Account", "https://my.zerotier.com", "io@example.org", emptyMap(), kind = ControllerKind.CENTRAL, token = "t")
    private fun network(nwid: String, name: String, org: Org? = null, subnet: String? = null) = NetworkSummary(nwid, name, "", 1, 1, org, subnet)
    private val known = mapOf(
        "c1" to ControllerNetworks(
            listOf(network("a1", "contabilità", subnet = "10.55.1.0/24"), network("a2", "server", lab), network("a3", "stampanti", lab)),
            listOf(lab),
            loadedAt = 1,
        ),
        "c2" to ControllerNetworks(listOf(network("b1", "lab-condivisa")), loadedAt = 1),
    )

    @Test fun `trova reti e organizzazioni di tutti i controller`() {
        val hits = search("LAB", listOf(home, central), known)
        assertEquals(listOf("lab-condivisa"), hits.filterIsInstance<NetworkHit>().map { it.network.name })
        val org = hits.filterIsInstance<OrgHit>().single()
        assertEquals("Laboratorio" to 2, org.org.name to org.networks)
        assertEquals("c1", org.controller.id)
        assertTrue(search("  ", listOf(home, central), known).isEmpty())
        // Un controller non ancora letto non ferma la ricerca negli altri.
        assertEquals(1, search("server", listOf(home, central.copy(id = "mai-letto")), known).size)
    }

    @Test fun `accenti, ID e indirizzi`() {
        assertEquals(1, search("contabilita", listOf(home), known).size)
        assertEquals(1, search("10.55.1", listOf(home), known).size)
        assertEquals(1, search("a3", listOf(home), known).size)
        assertEquals(3, indexOfFolded("Caffè", "fÈ"))
        assertEquals(-1, indexOfFolded("casa", "x"))
    }

    @Test fun `dentro un controller il nome dell'organizzazione trova tutte le sue reti`() {
        assertEquals(listOf("server", "stampanti"), known.getValue("c1").networks.filter { it.matchesHere("labor") }.map { it.name })
    }
}
