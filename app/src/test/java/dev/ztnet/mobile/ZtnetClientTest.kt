package dev.ztnet.mobile

import dev.ztnet.mobile.net.Link
import dev.ztnet.mobile.net.NetMath
import dev.ztnet.mobile.net.Route
import dev.ztnet.mobile.net.ZtException
import dev.ztnet.mobile.net.ZtnetClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ZtnetClientTest {
    private val server = MockWebServer()
    private var saved: Map<String, String>? = null

    @Before fun start() = server.start()
    @After fun stop() = server.shutdown()

    private fun origin() = "http://${server.hostName}:${server.port}"
    private fun client(cookies: Map<String, String> = emptyMap()) =
        ZtnetClient(origin(), cookies, OkHttpClient(), "ZTnet/test") { saved = it }

    private fun reply(code: Int, body: String, vararg cookies: String) = MockResponse().setResponseCode(code)
        .setHeader("Content-Type", "application/json").setBody(body)
        .apply { cookies.forEach { addHeader("Set-Cookie", it) } }

    private fun data(json: String) = reply(200, """{"result":{"data":{"json":$json,"meta":{"values":{}}}}}""")

    private val detailJson = """{"network":{"nwid":"abcdef0123456789","name":"rete","private":true,"dns":[],
        "v4AssignMode":{"zt":true},"ipAssignmentPools":[{"ipRangeStart":"10.1.1.1","ipRangeEnd":"10.1.1.254"}],
        "routes":[{"id":"r1","target":"10.1.1.0/24","via":null,"notes":null}],"organizationId":"org1"},
        "memberCount":2,"authorizedMemberCount":1,"memberLimit":null,"zombieMembers":[],
        "canChangeNetworkConfig":true,"canManageNetwork":true,"canAuthorizeMembers":true}"""

    @Test fun `accesso in due tempi con codice nell'header`() = runBlocking {
        server.enqueue(reply(403, """{"message":"second-factor-required"}"""))
        server.enqueue(
            reply(
                200, """{"user":{}}""",
                "__Secure-better-auth.session_token=abc.def; Path=/; HttpOnly; SameSite=Lax; Max-Age=2592000",
                "next-auth.did-token=dev1; Path=/; HttpOnly; Max-Age=31536000",
            ),
        )
        val c = client()
        assertThrows(ZtException.SecondFactorRequired::class.java) { runBlocking { c.signIn("a@example.org", "pw", null) } }
        c.signIn("a@example.org", "pw", "123456")

        val first = server.takeRequest()
        assertEquals("/api/auth/sign-in/email", first.path)
        assertNull(first.getHeader("x-totp-code"))
        assertEquals(origin(), first.getHeader("Origin"))
        val second = server.takeRequest()
        assertEquals("123456", second.getHeader("x-totp-code"))
        assertFalse("il codice non va nel corpo", second.body.readUtf8().contains("123456"))
        assertEquals(setOf("__Secure-better-auth.session_token", "next-auth.did-token"), saved!!.keys)
    }

    @Test fun `un nuovo accesso tiene il dispositivo ma non la vecchia sessione`() = runBlocking {
        server.enqueue(reply(200, "{}", "better-auth.session_token=nuovo; Path=/; Max-Age=100"))
        client(mapOf("better-auth.session_token" to "vecchio", "next-auth.did-token" to "dev1")).signIn("a", "b", null)
        assertEquals("next-auth.did-token=dev1", server.takeRequest().getHeader("Cookie"))
        assertEquals("nuovo", saved!!["better-auth.session_token"])
    }

    @Test fun `errori di accesso distinti`() {
        val cases = listOf(
            reply(401, """{"message":"incorrect-two-factor-code"}""") to ZtException.WrongSecondFactor::class.java,
            reply(401, """{"code":"INVALID_EMAIL_OR_PASSWORD","message":"Invalid email or password"}""") to ZtException.WrongCredentials::class.java,
            reply(429, """{"message":"Too many failed attempts. Please try again later."}""") to ZtException.TooManyAttempts::class.java,
            reply(403, """{"code":"INVALID_ORIGIN","message":"Invalid origin"}""") to ZtException.WrongOrigin::class.java,
            reply(403, """{"code":"account-expired","message":"account-expired"}""") to ZtException.AccountExpired::class.java,
            reply(404, "<html>nginx</html>") to ZtException.NotZtnet::class.java,
        )
        for ((response, type) in cases) {
            server.enqueue(response)
            assertThrows(type) { runBlocking { client().signIn("a", "b", "123456") } }
        }
    }

    @Test fun `un redirect non porta la password altrove`() {
        val other = MockWebServer().apply { start() }
        server.enqueue(MockResponse().setResponseCode(301).setHeader("Location", "http://${other.hostName}:${other.port}/api"))
        val e = assertThrows(ZtException.Moved::class.java) { runBlocking { client().signIn("a", "b", null) } }
        assertEquals("http://${other.hostName}:${other.port}", e.to)
        assertEquals(0, other.requestCount)
        other.shutdown()
    }

    @Test fun `sessione scaduta diversa da permesso negato`() {
        server.enqueue(reply(401, """{"error":{"json":{"message":"UNAUTHORIZED","code":-32001,"data":{"code":"UNAUTHORIZED","httpStatus":401}}}}"""))
        assertThrows(ZtException.SessionExpired::class.java) { runBlocking { client().organizations() } }
        server.enqueue(reply(401, """{"error":{"json":{"message":"You do not have permission","code":-32001,"data":{"code":"UNAUTHORIZED"}}}}"""))
        val e = assertThrows(ZtException.Server::class.java) { runBlocking { client().organizations() } }
        assertEquals("You do not have permission", e.message)
    }

    @Test fun `rete e membri con campi anomali`() = runBlocking {
        server.enqueue(data(detailJson))
        val n = client().network("abcdef0123456789")
        assertEquals("", n.dnsDomain)
        assertTrue(n.isPrivate && n.autoAssignV4 && n.canConfigure)
        assertEquals("org1", n.organizationId)
        assertNull(n.routes.single().via)

        server.enqueue(
            data(
                """{"members":[{"id":"aabbccddee","name":null,"authorized":null,"ipAssignments":["10.1.1.5"],"conStatus":2,
                "vMajor":1,"vMinor":14,"vRev":2,"lastSeen":"2026-12-30T10:00:00.000Z","peers":{}},
                {"id":"1122334455","name":"nas","authorized":true,"conStatus":0,"vMajor":-1}],"totalCount":2,"authorizedCount":1}""",
            ),
        )
        val (pending, nas) = client().members("abcdef0123456789")
        assertEquals("aabbccddee", pending.title)
        assertFalse(pending.authorized)
        assertEquals(Link.DIRECT_LAN, pending.link)
        assertEquals("1.14.2", pending.version)
        assertEquals("", nas.version)
        assertTrue(nas.matches("NAS") && !nas.matches("10.1"))
    }

    @Test fun `permessi assenti nelle versioni vecchie, rispettati nelle nuove`() = runBlocking {
        server.enqueue(data("""{"network":{"nwid":"a","routes":[]},"canChangeNetworkConfig":false}"""))
        val old = client().network("a")
        assertTrue(old.canManage && old.canAuthorize)
        assertFalse(old.canConfigure)
        server.enqueue(data("""{"network":{"nwid":"a","routes":[]},"canManageNetwork":false,"canAuthorizeMembers":true}"""))
        val new = client().network("a")
        assertFalse(new.canManage)
        assertTrue(new.canAuthorize)
    }

    @Test fun `le modifiche usano la busta di ZTNET`() = runBlocking {
        server.enqueue(data(detailJson))
        val c = client()
        val n = c.network("abcdef0123456789")
        server.takeRequest()

        server.enqueue(data("null"))
        c.setAuthorized(n, "aabbccddee", true)
        val update = server.takeRequest()
        assertEquals("/api/trpc/networkMember.Update", update.path)
        val input = Json.parseToJsonElement(update.body.readUtf8()).jsonObject["json"]!!.jsonObject
        assertEquals("aabbccddee", input["memberId"]!!.jsonPrimitive.content)
        assertEquals("org1", input["organizationId"]!!.jsonPrimitive.content)
        assertEquals("""{"authorized":true}""", input["updateParams"].toString())

        server.enqueue(data("null"))
        c.setRoutes(n, n.routes + Route(null, "10.9.0.0/16", "10.1.1.2", ""))
        val routes = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["json"]!!.jsonObject["updateParams"]
        assertEquals("""{"routes":[{"target":"10.1.1.0/24","via":null},{"target":"10.9.0.0/16","via":"10.1.1.2"}]}""", routes.toString())
    }

    @Test fun `indirizzo del controller`() {
        assertEquals("https://zt.example.org", ZtnetClient.normalizeUrl(" zt.example.org/auth/login ", false))
        assertEquals("https://zt.example.org:8443", ZtnetClient.normalizeUrl("https://zt.example.org:8443", false))
        assertNull(ZtnetClient.normalizeUrl("http://zt.example.org", false))
        assertNull(ZtnetClient.normalizeUrl("", false))
    }

    @Test fun `controlli sugli indirizzi`() {
        listOf("10.0.0.0/8", "0.0.0.0/0", "fd00::/8", "2001:db8::1/128").forEach { assertTrue(it, NetMath.isCidr(it)) }
        listOf("10.0.0.0", "10.0.0/8", "10.0.0.0/33", "256.0.0.1/24", "01.2.3.4/8", "fd00:::/8", "/24").forEach { assertFalse(it, NetMath.isCidr(it)) }
        assertTrue(NetMath.isIp("::1") && NetMath.isIp("::ffff:10.0.0.1") && !NetMath.isIp("1:2:3"))
        assertTrue(NetMath.isRange("10.0.0.1", "10.0.0.9") && !NetMath.isRange("10.0.0.9", "10.0.0.1") && !NetMath.isRange("10.0.0.1", "::1"))
        assertTrue(NetMath.isDomain("casa.lan") && !NetMath.isDomain("-x.lan") && !NetMath.isDomain(""))
        assertTrue(NetMath.isNodeId("aabbccddee") && !NetMath.isNodeId("AABBCCDDEE") && !NetMath.isNodeId("xyz"))
    }
}
