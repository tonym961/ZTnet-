package dev.ztnet.mobile

import dev.ztnet.mobile.net.Link
import dev.ztnet.mobile.net.Org
import dev.ztnet.mobile.net.Route
import dev.ztnet.mobile.net.ZtException
import dev.ztnet.mobile.net.ZtnetApiClient
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class ZtnetApiClientTest {
    @get:Rule val server = MockWebServer()
    private val replies = HashMap<String, MockResponse>()
    private val client by lazy {
        ZtnetApiClient("http://${server.hostName}:${server.port}", "iv:segreto", OkHttpClient(), "ZTnet/test")
    }

    private fun reply(route: String, body: String, code: Int = 200) {
        replies[route] = MockResponse().setResponseCode(code).setBody(body)
    }

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                replies["${request.method} ${request.path!!.removePrefix("/api/v1/")}"] ?: MockResponse().setResponseCode(404)
        }
        reply("GET network", """[{"id":"c0ffee0000000001","nwid":"c0ffee0000000001","name":"casa","memberCount":3}]""")
        reply("GET org", """[{"id":"org1","orgName":"Laboratorio"}]""")
        reply("GET org/org1/network", """[{"id":"c0ffee0000000002","name":"server-lab","memberCount":2}]""")
    }

    private fun requests() = generateSequence { if (server.requestCount > seen) server.takeRequest().also { seen++ } else null }.toList()
    private var seen = 0

    @Test fun `il token viaggia nel suo header e i conteggi mancanti non diventano zero`() = runBlocking {
        client.me()
        assertTrue(requests().all { it.getHeader("x-ztnet-auth") == "iv:segreto" && it.getHeader("Cookie") == null })
        val casa = client.personalNetworks().single()
        assertNull(casa.authorized)
        assertEquals(3, casa.total)
        assertEquals(0, casa.pending)
        assertEquals("server-lab", client.organizationNetworks(Org("org1", "Laboratorio")).single().name)
    }

    @Test fun `una rete personale lascia gestire solo i membri`() = runBlocking {
        reply("GET network/c0ffee0000000001", """{"name":"casa","private":true,"dns":[],"routes":[{"target":"10.5.0.0/24","via":null}],"memberCount":3}""")
        val n = client.network("c0ffee0000000001")
        assertFalse(n.canConfigure || n.canManage)
        assertTrue(n.canAuthorize && n.canManageMembers && n.canDescribeMembers)
        assertEquals("10.5.0.0/24", n.routes.single().target)
        requests()
        assertThrows(ZtException.Server::class.java) { runBlocking { client.setRoutes(n, emptyList()) } }
        assertThrows(ZtException.Server::class.java) { runBlocking { client.deleteNetwork(n) } }
        assertTrue("non deve partire nessuna richiesta", requests().isEmpty())
    }

    @Test fun `i membri personali hanno stato e rimossi, senza quelli cancellati per sempre`() = runBlocking {
        reply(
            "GET network/c0ffee0000000001/member",
            """[{"id":"a1b2c3d4e5","name":"nas","authorized":true,"online":true,"ipAssignments":["10.5.0.2"]},
                {"id":"b2c3d4e5f6","name":null,"authorized":false,"online":false},
                {"id":"c3d4e5f6a7","name":"vecchio","deleted":true},
                {"id":"d4e5f6a7b8","deleted":true,"permanentlyDeleted":true}]""",
        )
        val members = client.members("c0ffee0000000001")
        assertEquals(listOf(Link.ONLINE, Link.OFFLINE, Link.OFFLINE), members.map { it.link })
        assertEquals(listOf(false, false, true), members.map { it.removed })
    }

    @Test fun `le reti delle organizzazioni si configurano al loro indirizzo`() = runBlocking {
        reply("GET org/org1/network/c0ffee0000000002", """{"name":"server-lab","private":true}""")
        reply("POST org/org1/network/c0ffee0000000002", "{}")
        reply("DELETE org/org1/network/c0ffee0000000002/member/a1b2c3d4e5", "")
        // Aperta senza passare dall'elenco: l'organizzazione si trova da sola.
        val n = client.network("c0ffee0000000002")
        assertEquals("org1", n.organizationId)
        assertTrue(n.canConfigure && n.canManage)
        assertFalse(n.canDescribeMembers || n.removedAreListed)
        client.setRoutes(n, listOf(Route(null, "10.6.0.0/24", null, "")))
        assertEquals("""{"routes":[{"target":"10.6.0.0/24","via":null}]}""", requests().last().body.readUtf8())
        client.stashMember(n, "a1b2c3d4e5")
        assertEquals("DELETE", requests().last().method)
    }

    @Test fun `aggiungere un membro che c'è già non gli toglie l'accesso`() = runBlocking {
        reply("GET network/c0ffee0000000001", """{"name":"casa"}""")
        reply(
            "GET network/c0ffee0000000001/member",
            """[{"id":"a1b2c3d4e5","authorized":true},{"id":"c3d4e5f6a7","deleted":true}]""",
        )
        reply("POST network/c0ffee0000000001/member/c3d4e5f6a7", "{}")
        val n = client.network("c0ffee0000000001")
        assertThrows(ZtException.Server::class.java) { runBlocking { client.addMember(n, "a1b2c3d4e5") } }
        assertTrue(requests().none { it.method == "POST" })
        client.addMember(n, "c3d4e5f6a7")
        assertEquals("""{"authorized":false,"deleted":false}""", requests().last().body.readUtf8())
    }

    @Test fun `un token di un solo tipo funziona, uno revocato chiede di rifare l'accesso`() {
        reply("GET network", """{"error":"Invalid Authorization Type"}""", 401)
        runBlocking {
            client.me()
            assertTrue(client.personalNetworks().isEmpty())
            assertEquals("Laboratorio", client.organizations().single().name)
        }
        for (text in listOf("Invalid token", "Token expired", "Invalid or expired token")) {
            reply("GET network", """{"error":"$text"}""", 401)
            assertThrows(ZtException.TokenRejected::class.java) { runBlocking { client.me() } }
        }
        // Un permesso che manca non è un token scaduto.
        reply("GET network", """{"error":"Network not found or access denied."}""", 401)
        assertThrows(ZtException.Server::class.java) { runBlocking { client.me() } }
    }

    @Test fun `un sito che non è ZTNET si riconosce e il token non segue i redirect`() {
        for (body in listOf("<html>", "{}", "")) {
            reply("GET network", body)
            assertThrows(ZtException.NotZtnet::class.java) { runBlocking { client.me() } }
        }
        replies["GET network"] = MockResponse().setResponseCode(302).setHeader("Location", "https://altro.example.org/")
        val before = server.requestCount
        val e = assertThrows(ZtException.Moved::class.java) { runBlocking { client.me() } }
        assertEquals("https://altro.example.org", e.to)
        assertEquals(before + 1, server.requestCount)
    }
}
