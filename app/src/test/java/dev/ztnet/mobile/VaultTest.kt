package dev.ztnet.mobile

import dev.ztnet.mobile.security.Controller
import dev.ztnet.mobile.security.Vault
import dev.ztnet.mobile.security.VaultData
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VaultTest {
    @get:Rule val tmp = TemporaryFolder()

    private val master: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun wrap() = Cipher.getInstance(Vault.AES_GCM).apply { init(Cipher.ENCRYPT_MODE, master) }
    private fun unwrap(v: Vault, key: SecretKey = master) =
        Cipher.getInstance(Vault.AES_GCM).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, v.wrapIv())) }

    private val sample = Controller("1", "Casa", "https://zt.example.org", "a@example.org", mapOf("s" to "SEGRETO"))

    @Test fun `i dati tornano solo dopo lo sblocco`() {
        val v = Vault(tmp.root).apply { create(wrap()) }
        v.update { it.copy(controllers = listOf(sample)) }
        v.lock()
        assertNull(v.data.value)
        assertFalse(v.update { it.copy(controllers = emptyList()) })

        val reopened = Vault(tmp.root)
        assertNull(reopened.data.value)
        reopened.unlock(unwrap(reopened))
        assertEquals(listOf(sample), reopened.data.value?.controllers)
    }

    @Test fun `sul disco non resta nulla in chiaro`() {
        val v = Vault(tmp.root).apply { create(wrap()) }
        v.update { it.copy(controllers = listOf(sample)) }
        val raw = tmp.root.listFiles()!!.joinToString("") { String(it.readBytes(), Charsets.ISO_8859_1) }
        listOf("SEGRETO", "example.org", "Casa").forEach { assertFalse(raw.contains(it)) }
    }

    @Test fun `una chiave diversa non apre l'archivio`() {
        val v = Vault(tmp.root).apply { create(wrap()); lock() }
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertThrows(AEADBadTagException::class.java) { v.unlock(unwrap(v, other)) }
        assertNull(v.data.value)
    }

    @Test fun `la cancellazione riporta al primo avvio`() {
        val v = Vault(tmp.root).apply { create(wrap()); wipe() }
        assertFalse(v.exists)
        assertEquals(0, tmp.root.listFiles()!!.size)
    }

    @Test fun `i controller salvati dalla 0 1 0 restano ZTNET`() {
        val old = """{"controllers":[{"id":"1","name":"casa","baseUrl":"https://zt.example.org","email":"a@example.org","cookies":{"s":"v"},"isAdmin":true}]}"""
        val c = kotlinx.serialization.json.Json.decodeFromString<VaultData>(old).controllers.single()
        assertEquals(dev.ztnet.mobile.security.ControllerKind.ZTNET, c.kind)
        assertEquals(mapOf("s" to "v"), c.cookies)
    }
}
