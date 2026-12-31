package dev.ztnet.mobile

import dev.ztnet.mobile.data.Sessions
import dev.ztnet.mobile.security.Controller
import dev.ztnet.mobile.security.ControllerKind
import dev.ztnet.mobile.security.Vault
import dev.ztnet.mobile.watch.Alert
import dev.ztnet.mobile.watch.Alerts
import dev.ztnet.mobile.watch.Checker
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CheckerTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val server = MockWebServer()

    /** Gli avvisi sullo schermo, e tutti quelli arrivati. */
    private val shown = LinkedHashMap<String, Alert>()
    private val sent = mutableListOf<String>()
    private val alerts = object : Alerts {
        override fun show(alert: Alert) { shown[alert.tag] = alert; sent += alert.title }
        override fun cancel(which: (tag: String) -> Boolean) { shown.keys.removeAll(which) }
    }

    /** Dispositivi della rete simulata: ID e se è autorizzato. */
    private val members = linkedMapOf("aaaaaaaaaa" to true, "bbbbbbbbbb" to false)
    private var tokenOk = true
    private var membersOk = true

    private val nwid = "8056c2e21c000001"
    private val account = Controller("c1", "Conto", "https://central.example.org", "a@example.org", kind = ControllerKind.CENTRAL, token = "t1")
    private lateinit var checker: Checker

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                !tokenOk -> MockResponse().setResponseCode(401)
                request.path == "/network" -> MockResponse().setBody(
                    """[{"id":"$nwid","config":{"name":"casa"},"totalMemberCount":${members.size},"authorizedMemberCount":${members.values.count { it }}}]""",
                )
                !membersOk -> MockResponse().setResponseCode(500)
                else -> MockResponse().setBody(
                    members.entries.joinToString(",", "[", "]") { (id, ok) -> """{"nodeId":"$id","name":"","config":{"authorized":$ok}}""" },
                )
            }
        }
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val copy = Vault(tmp.root).apply { create(Cipher.getInstance(Vault.AES_GCM).apply { init(Cipher.ENCRYPT_MODE, key) }) }
        checker = Checker(copy, Sessions(copy, "ZTnet/test", "http://${server.hostName}:${server.port}"), alerts)
        assertTrue(checker.follow(listOf(account)))
    }

    private fun check() = runBlocking { checker.check() }

    @Test fun `avvisa una volta sola, e solo di chi arriva dopo l'attivazione`() {
        assertTrue(check())
        assertFalse("il controller è già stato controllato", checker.follow(listOf(account)))
        assertTrue(sent.isEmpty())

        members["cccccccccc"] = false
        check()
        check()
        assertEquals(listOf("Nuovo dispositivo in casa"), sent)
        assertEquals("cccccccccc aspetta l'autorizzazione", shown.values.single().text)
        assertEquals(nwid, shown.values.single().nwid)

        // Autorizzato altrove: l'avviso sparisce da solo.
        members["cccccccccc"] = true
        check()
        assertTrue(shown.isEmpty())
    }

    @Test fun `chi si è già visto nell'app non fa arrivare avvisi`() {
        check()
        members["cccccccccc"] = false
        checker.looked("c1", nwid, listOf("bbbbbbbbbb", "cccccccccc"))
        check()
        assertTrue(sent.isEmpty())

        members["dddddddddd"] = false
        check()
        assertEquals(1, shown.size)
        checker.looked("c1", nwid, listOf("dddddddddd"))
        assertTrue(shown.isEmpty())
    }

    @Test fun `tanti insieme fanno un avviso solo, che resta finché ne aspetta uno`() {
        check()
        val many = (1..5).map { "$it".repeat(10) }
        many.forEach { members[it] = false }
        check()
        assertEquals(listOf("5 nuovi dispositivi in casa"), sent)
        many.drop(1).forEach { members[it] = true }
        check()
        assertEquals(1, shown.size)
        members.keys.toList().forEach { members[it] = true }
        check()
        assertTrue(shown.isEmpty())
    }

    @Test fun `un accesso non più valido si dice una volta, e si toglie quando torna`() {
        check()
        tokenOk = false
        assertFalse(check())
        check()
        assertEquals(listOf("Accesso a Conto non più valido"), sent)
        assertEquals(null, shown.values.single().nwid)

        tokenOk = true
        assertFalse(checker.follow(listOf(account.copy(token = "t2"))))
        assertTrue("rifatto l'accesso l'avviso non serve più", shown.isEmpty())
        members["cccccccccc"] = false
        check()
        assertEquals("quello che è arrivato nel frattempo si dice", 2, sent.size)
    }

    @Test fun `una rete che non risponde non inventa novità e non le perde`() {
        membersOk = false
        check()
        membersOk = true
        check()
        assertTrue("prima lettura della rete", sent.isEmpty())

        members["cccccccccc"] = false
        check()
        membersOk = false
        check()
        assertEquals("l'avviso resta", 1, shown.size)
        membersOk = true
        check()
        assertEquals(1, sent.size)
    }

    @Test fun `tolto il controller spariscono i suoi avvisi`() {
        check()
        members["cccccccccc"] = false
        check()
        checker.follow(emptyList())
        assertTrue(shown.isEmpty())
        assertFalse(check())
        assertTrue("rimesso, si ricomincia da capo", checker.follow(listOf(account)))
    }
}
