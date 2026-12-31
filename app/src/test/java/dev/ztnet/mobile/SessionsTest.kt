package dev.ztnet.mobile

import dev.ztnet.mobile.data.Sessions
import dev.ztnet.mobile.net.ZtException
import dev.ztnet.mobile.security.Controller
import dev.ztnet.mobile.security.ControllerKind
import dev.ztnet.mobile.security.Vault
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SessionsTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val casa = MockWebServer()
    @get:Rule val ufficio = MockWebServer()

    private val me = """{"result":{"data":{"json":{"name":"Prova","email":"a@example.org","role":"ADMIN"}}}}"""
    private val hours = 60 * 60 * 1000L

    private fun controller(id: String, server: MockWebServer) = Controller(
        id, id, "http://${server.hostName}:${server.port}", "a@example.org", mapOf("better-auth.session_token" to "gettone-$id"),
    )

    private fun vault(): Vault {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        return Vault(tmp.root).apply { create(Cipher.getInstance(Vault.AES_GCM).apply { init(Cipher.ENCRYPT_MODE, key) }) }
    }

    private fun sessions(vault: Vault) = Sessions(vault, "Mozilla/5.0 (Linux; Android 16; Telefono) ZTnet/test", "http://${casa.hostName}:${casa.port}/api/v1")

    @Test fun `il token di Central si salva solo se ha un utente, e non si rinnova`() = runBlocking {
        val vault = vault()
        val sessions = sessions(vault)
        casa.enqueue(MockResponse().setBody("""{"id":"central_status","user":null}"""))
        assertThrows(ZtException.TokenRejected::class.java) { runBlocking { sessions.loginCentral(null, "", "sbagliato") } }
        assertTrue(vault.data.value!!.controllers.isEmpty())

        casa.enqueue(MockResponse().setBody("""{"id":"central_status","user":{"id":"u1","displayName":"Prova","email":"a@example.org"}}"""))
        val id = sessions.loginCentral(null, "", "giusto")
        casa.takeRequest()
        val request = casa.takeRequest()
        assertEquals("token giusto", request.getHeader("Authorization"))
        assertEquals("il modello del telefono non si manda", "ZTnet/test", request.getHeader("User-Agent"))
        val saved = sessions.controller(id)!!
        assertEquals(ControllerKind.CENTRAL, saved.kind)
        assertEquals("ZeroTier Central", saved.name)

        sessions.renewAll()
        assertEquals(2, casa.requestCount)
    }

    @Test fun `passare al token API chiude la sessione vecchia e non rinnova più niente`() = runBlocking {
        val vault = vault()
        vault.update { it.copy(controllers = listOf(controller("casa", casa))) }
        val sessions = sessions(vault)
        val url = "http://${casa.hostName}:${casa.port}"

        // Un token rifiutato lascia tutto com'era.
        casa.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"Invalid token"}"""))
        assertThrows(ZtException.TokenRejected::class.java) { runBlocking { sessions.loginToken("casa", "casa", url, "sbagliato") } }
        assertEquals("gettone-casa", sessions.controller("casa")!!.cookies.values.single())
        casa.takeRequest()

        repeat(3) { casa.enqueue(MockResponse().setBody("[]")) }
        sessions.loginToken("casa", "casa", url, "giusto")
        assertEquals("giusto", casa.takeRequest().getHeader("x-ztnet-auth"))
        casa.takeRequest()
        val out = casa.takeRequest()
        assertEquals("/api/auth/sign-out", out.path)
        assertEquals("better-auth.session_token=gettone-casa", out.getHeader("Cookie"))
        val saved = sessions.controller("casa")!!
        assertEquals("giusto", saved.token)
        assertTrue(saved.cookies.isEmpty())
        assertEquals("a@example.org", saved.email)

        sessions.renewAll()
        assertEquals(4, casa.requestCount)
    }

    @Test fun `ogni sblocco rinnova tutti i controller, ciascuno con la sua sessione`() = runBlocking {
        val vault = vault()
        vault.update { it.copy(controllers = listOf(controller("casa", casa), controller("ufficio", ufficio))) }
        val sessions = sessions(vault)
        val now = 1_800_000_000_000L

        // Un controller guasto non impedisce il rinnovo dell'altro.
        casa.enqueue(MockResponse().setResponseCode(502).setBody("<html>"))
        ufficio.enqueue(MockResponse().setBody(me))
        sessions.renewAll(now)
        assertEquals("better-auth.session_token=gettone-casa", casa.takeRequest().getHeader("Cookie"))
        assertEquals("better-auth.session_token=gettone-ufficio", ufficio.takeRequest().getHeader("Cookie"))

        // Poco dopo si riprova solo quello non riuscito.
        casa.enqueue(MockResponse().setBody(me))
        sessions.renewAll(now + hours)
        assertEquals(2, casa.requestCount)
        assertEquals(1, ufficio.requestCount)

        // Il giorno dopo si rinnovano entrambi.
        casa.enqueue(MockResponse().setBody(me))
        ufficio.enqueue(MockResponse().setBody(me))
        sessions.renewAll(now + 24 * hours)
        assertEquals(3, casa.requestCount)
        assertEquals(2, ufficio.requestCount)
    }
}
