package dev.ztnet.mobile

import dev.ztnet.mobile.net.CentralClient
import dev.ztnet.mobile.net.IpPool
import dev.ztnet.mobile.net.Link
import dev.ztnet.mobile.net.NetworkDetail
import dev.ztnet.mobile.net.Route
import dev.ztnet.mobile.net.ZtException
import dev.ztnet.mobile.net.needsLogin
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CentralClientTest {
    @get:Rule val server = MockWebServer()

    private val status = """{"id":"central_status","user":{"id":"u1","displayName":"Prova","email":"a@example.org"}}"""
    private val nwid = "8056c2e21c000001"

    private fun client() = CentralClient("http://${server.hostName}:${server.port}/api/v1", "gettone", OkHttpClient(), "ZTnet/test")
    private fun reply(body: String, code: Int = 200) = server.enqueue(MockResponse().setResponseCode(code).setBody(body))

    private fun network(owner: String = "u1", permissions: String = "{}") = """
        {"id":"$nwid","description":"casa","ownerId":"$owner","permissions":$permissions,"totalMemberCount":3,"authorizedMemberCount":2,
         "config":{"name":"famiglia","private":true,"mtu":2800,"dns":{"domain":"lan.example","servers":["10.1.1.1"]},"v4AssignMode":{"zt":true},
          "routes":[{"target":"10.1.1.0/24","via":null},{"target":"10.9.0.0/16","via":"10.1.1.1"}],
          "ipAssignmentPools":[{"ipRangeStart":"10.1.1.1","ipRangeEnd":"10.1.1.254"}]}}"""

    private fun detail(): NetworkDetail = runBlocking {
        reply(status); reply(network())
        client().network(nwid).also { server.takeRequest(); server.takeRequest() }
    }

    /** Percorso e corpo di una modifica. */
    private fun sent(change: suspend CentralClient.(NetworkDetail) -> Unit): Pair<String, String> {
        val n = detail()
        reply("{}")
        runBlocking { client().change(n) }
        val r = server.takeRequest()
        return "${r.method} ${r.path}" to r.body.readUtf8()
    }

    @Test fun `legge una rete e i suoi permessi`() = runBlocking {
        val n = detail()
        assertEquals("famiglia", n.name)
        assertEquals("casa", n.description)
        assertEquals(listOf(Route(null, "10.1.1.0/24", null, ""), Route(null, "10.9.0.0/16", "10.1.1.1", "")), n.routes)
        assertEquals(listOf(IpPool("10.1.1.1", "10.1.1.254")), n.pools)
        assertEquals("lan.example", n.dnsDomain)
        assertTrue(n.canManage && n.canAuthorize && n.canConfigure)

        // Rete di un altro, condivisa solo per autorizzare.
        reply(status); reply(network("altro", """{"u1":{"r":true,"a":true,"m":false,"d":false}}"""))
        val shared = client().network(nwid)
        assertTrue(shared.canAuthorize)
        assertFalse(shared.canManage || shared.canConfigure)
    }

    @Test fun `stato dei membri secondo l'orologio del server`() = runBlocking {
        val clock = 1_800_000_000_000L
        fun m(id: String, seen: Long, extra: String = "") =
            """{"nodeId":"$id","name":"$id","clock":$clock,"lastSeen":$seen,"clientVersion":"1.14.2"$extra,"config":{"authorized":true,"ipAssignments":["10.1.1.5"]}}"""
        reply("[${m("vicino", clock - 60_000)},${m("lontano", clock - 3_600_000)},${m("mai", 0)},${m("tolto", 0, ""","hidden":true""")}]")
        val (near, far, never, hidden) = client().members(nwid)
        assertEquals(Link.ONLINE, near.link)
        assertEquals("1.14.2", near.version)
        assertEquals(listOf("10.1.1.5"), near.ips)
        assertEquals(Link.OFFLINE, far.link)
        assertEquals(null, never.lastSeen)
        assertTrue(hidden.removed)
        assertFalse(near.removed)
    }

    @Test fun `ogni modifica manda solo il campo che cambia`() {
        val net = "POST /api/v1/network/$nwid"
        assertEquals(net to """{"config":{"name":"nuova"}}""", sent { setName(it, "nuova") })
        assertEquals(net to """{"description":"testo"}""", sent { setDescription(it, "testo") })
        assertEquals(net to """{"config":{"private":false}}""", sent { setPrivate(it, false) })
        assertEquals(net to """{"config":{"v4AssignMode":{"zt":false}}}""", sent { setAutoAssignV4(it, false) })
        assertEquals(net to """{"config":{"routes":[{"target":"10.2.0.0/24","via":null}]}}""", sent { setRoutes(it, listOf(Route(null, "10.2.0.0/24", null, ""))) })
        assertEquals(net to """{"config":{"ipAssignmentPools":[]}}""", sent { setPools(it, emptyList()) })
        assertEquals(net to """{"config":{"dns":{"domain":"","servers":[]}}}""", sent { setDns(it, "", emptyList()) })

        val member = "$net/member/a1b2c3d4e5"
        assertEquals(member to """{"config":{"authorized":true}}""", sent { setAuthorized(it, "a1b2c3d4e5", true) })
        assertEquals(member to """{"name":"pc"}""", sent { renameMember(it, "a1b2c3d4e5", "pc") })
        assertEquals(member to """{"config":{"ipAssignments":["10.1.1.9"]}}""", sent { setMemberIps(it, "a1b2c3d4e5", listOf("10.1.1.9")) })
        assertEquals(member to """{"hidden":true,"config":{"authorized":false,"ipAssignments":[]}}""", sent { stashMember(it, "a1b2c3d4e5") })
        assertEquals(member to """{"hidden":false}""", sent { restoreMember(it, "a1b2c3d4e5") })
        assertEquals("DELETE /api/v1/network/$nwid" to "", sent { deleteNetwork(it) })
    }

    @Test fun `aggiungere un membro che c'e' gia' non gli toglie l'accesso`() {
        val n = detail()
        reply("""[{"nodeId":"a1b2c3d4e5","config":{"authorized":true}}]""")
        assertThrows(ZtException.Server::class.java) { runBlocking { client().addMember(n, "a1b2c3d4e5") } }
        assertEquals("GET", server.takeRequest().method)
        assertEquals(3, server.requestCount)
    }

    @Test fun `una rete nuova nasce privata con rotta e intervallo coerenti`() = runBlocking {
        reply("[${network()}]"); reply("{}")
        client().createNetwork(null, "ufficio")
        server.takeRequest()
        val config = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["config"]!!.jsonObject
        assertEquals("ufficio", config["name"]!!.jsonPrimitive.content)
        assertEquals("true", config["private"]!!.jsonPrimitive.content)
        val prefix = config["routes"]!!.jsonArray[0].jsonObject["target"]!!.jsonPrimitive.content.removeSuffix(".0/24")
        assertEquals("$prefix.1", config["ipAssignmentPools"]!!.jsonArray[0].jsonObject["ipRangeStart"]!!.jsonPrimitive.content)
        assertEquals("$prefix.254", config["ipAssignmentPools"]!!.jsonArray[0].jsonObject["ipRangeEnd"]!!.jsonPrimitive.content)
    }

    @Test fun `un 403 distingue il token revocato dal permesso che manca`() {
        reply("forbidden", 403); reply("""{"user":null}""")
        val revoked = assertThrows(ZtException.TokenRejected::class.java) { runBlocking { client().personalNetworks() } }
        assertTrue(revoked.needsLogin)

        reply("forbidden", 403); reply(status)
        val denied = assertThrows(ZtException.Server::class.java) { runBlocking { client().personalNetworks() } }
        assertFalse(denied.needsLogin)

        // Un 403 anche su /status non deve girare a vuoto.
        reply("forbidden", 403)
        assertThrows(ZtException.TokenRejected::class.java) { runBlocking { client().me() } }
    }
}
