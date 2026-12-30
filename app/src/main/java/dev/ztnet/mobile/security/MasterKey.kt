package dev.ztnet.mobile.security

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Le impronte o il volto registrati sono cambiati: la chiave non e' piu' utilizzabile. */
class MasterKeyLostException : Exception()

/**
 * Chiave nel Keystore hardware che si usa solo con biometria forte, una volta per ogni
 * autenticazione. Se si registra una nuova impronta Android la invalida: chi aggiunge
 * il proprio dito al telefono non entra nell'app.
 */
object MasterKey {
    private const val STORE = "AndroidKeyStore"
    private const val ALIAS = "ztnet_master"

    /** Crea una chiave nuova e il cipher per cifrare la DEK. */
    fun createCipher(): Cipher {
        delete()
        val key = try {
            generate(strongBox = true)
        } catch (_: StrongBoxUnavailableException) {
            generate(strongBox = false)
        }
        return Cipher.getInstance(Vault.AES_GCM).apply { init(Cipher.ENCRYPT_MODE, key) }
    }

    fun unlockCipher(iv: ByteArray): Cipher {
        try {
            val key = store().getKey(ALIAS, null) as? SecretKey ?: throw MasterKeyLostException()
            return Cipher.getInstance(Vault.AES_GCM).apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            }
        } catch (_: KeyPermanentlyInvalidatedException) {
            throw MasterKeyLostException()
        } catch (_: UnrecoverableKeyException) {
            throw MasterKeyLostException()
        }
    }

    fun delete() {
        store().deleteEntry(ALIAS)
    }

    private fun store() = KeyStore.getInstance(STORE).apply { load(null) }

    private fun generate(strongBox: Boolean): SecretKey {
        val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        val spec = KeyGenParameterSpec.Builder(ALIAS, purposes)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
            .setIsStrongBoxBacked(strongBox)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            spec.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE)
            .apply { init(spec.build()) }
            .generateKey()
    }
}
