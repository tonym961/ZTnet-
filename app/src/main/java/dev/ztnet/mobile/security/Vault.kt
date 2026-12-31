package dev.ztnet.mobile.security

import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class ControllerKind { ZTNET, CENTRAL }

/**
 * Un controller. Per ZTNET i cookie sono la sessione: password e codici 2FA non si salvano
 * mai. Per ZeroTier Central, e per ZTNET se si preferisce, c'è solo il token API.
 */
@Serializable
data class Controller(
    val id: String,
    val name: String,
    val baseUrl: String,
    val email: String,
    val cookies: Map<String, String> = emptyMap(),
    val userName: String = "",
    val isAdmin: Boolean = false,
    val kind: ControllerKind = ControllerKind.ZTNET,
    val token: String = "",
) {
    val usesToken: Boolean get() = token.isNotEmpty()
}

@Serializable
data class VaultData(
    val controllers: List<Controller> = emptyList(),
    /** Solo nella copia per i controlli ad app chiusa: "rete/dispositivo" già in attesa, per controller. */
    val seen: Map<String, Set<String>> = emptyMap(),
    /** Solo nella copia: controller di cui si è già detto che l'accesso non vale più. */
    val lost: Set<String> = emptySet(),
)

/**
 * Archivio cifrato dei controller.
 *
 * I dati sono cifrati con una chiave casuale (DEK), a sua volta cifrata da una chiave
 * del Keystore Android che funziona solo dopo l'impronta o il volto. Senza biometria i
 * file sul disco sono illeggibili: il blocco non e' solo una schermata davanti ai dati.
 *
 * Questa classe riceve i [Cipher] gia' sbloccati, cosi' si prova anche fuori da Android.
 */
class Vault(private val dir: File) {
    private val keyFile = File(dir, "vault.key")
    private val dataFile = File(dir, "vault.dat")
    private val json = Json { ignoreUnknownKeys = true }
    private var dek: ByteArray? = null

    private val _data = MutableStateFlow<VaultData?>(null)

    /** `null` quando l'archivio e' bloccato. */
    val data: StateFlow<VaultData?> = _data.asStateFlow()

    val exists: Boolean get() = keyFile.exists()

    /** IV con cui e' stata cifrata la DEK: serve per preparare il cipher di sblocco. */
    fun wrapIv(): ByteArray {
        val raw = keyFile.readBytes()
        return raw.copyOfRange(1, 1 + raw[0].toInt())
    }

    @Synchronized
    fun create(wrapCipher: Cipher) {
        val fresh = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val wrapped = wrapCipher.doFinal(fresh)
        val iv = wrapCipher.iv
        dataFile.delete()
        writeAtomic(keyFile, byteArrayOf(iv.size.toByte()) + iv + wrapped)
        dek = fresh
        save(VaultData())
    }

    @Synchronized
    fun unlock(unwrapCipher: Cipher) {
        val raw = keyFile.readBytes()
        val key = unwrapCipher.doFinal(raw, 1 + raw[0], raw.size - 1 - raw[0])
        val loaded = if (dataFile.exists()) decrypt(key, dataFile.readBytes()) else VaultData()
        dek = key
        _data.value = loaded
    }

    /** Modifica e salva. Restituisce false, senza fare nulla, se l'archivio e' bloccato. */
    @Synchronized
    fun update(change: (VaultData) -> VaultData): Boolean {
        val current = _data.value ?: return false
        val next = change(current)
        if (next != current) save(next)
        return true
    }

    @Synchronized
    fun lock() {
        dek?.fill(0)
        dek = null
        _data.value = null
    }

    @Synchronized
    fun wipe() {
        lock()
        keyFile.delete()
        dataFile.delete()
    }

    private fun save(next: VaultData) {
        val key = checkNotNull(dek) { "Archivio bloccato" }
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        cipher.updateAAD(AAD)
        val body = cipher.doFinal(json.encodeToString(next).toByteArray())
        writeAtomic(dataFile, cipher.iv + body)
        _data.value = next
    }

    private fun decrypt(key: ByteArray, raw: ByteArray): VaultData {
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, raw, 0, IV_SIZE))
        cipher.updateAAD(AAD)
        return json.decodeFromString(String(cipher.doFinal(raw, IV_SIZE, raw.size - IV_SIZE)))
    }

    private fun writeAtomic(target: File, bytes: ByteArray) {
        dir.mkdirs()
        val tmp = File(dir, target.name + ".tmp")
        FileOutputStream(tmp).use {
            it.write(bytes)
            it.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            target.delete()
            check(tmp.renameTo(target)) { "Impossibile salvare ${target.name}" }
        }
    }

    companion object {
        const val AES_GCM = "AES/GCM/NoPadding"
        private const val IV_SIZE = 12
        private val AAD = "ztnet-vault-1".toByteArray()
    }
}
