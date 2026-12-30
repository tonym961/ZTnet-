package dev.ztnet.mobile

import dev.ztnet.mobile.data.Sessions
import dev.ztnet.mobile.security.Controller
import dev.ztnet.mobile.security.Vault
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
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

    @Test fun `ogni sblocco rinnova tutti i controller, ciascuno con la sua sessione`() = runBlocking {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val vault = Vault(tmp.root).apply { create(Cipher.getInstance(Vault.AES_GCM).apply { init(Cipher.ENCRYPT_MODE, key) }) }
        vault.update { it.copy(controllers = listOf(controller("casa", casa), controller("ufficio", ufficio))) }
        val sessions = Sessions(vault, "ZTnet/test")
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
