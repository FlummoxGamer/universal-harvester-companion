package app.harvester.companion.browser.tabs

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import app.harvester.companion.UHLog
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Hardware-backed Android Keystore AES-GCM helper for Private Tab Lock biometric unlock.
 * Each encryption operation requires fresh strong biometric authentication so unlocking
 * is cryptographically gated rather than a UI-only callback.
 */
internal object PrivateLockCrypto {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "uh_private_lock_key_v1"
    private const val TRANSFORMATION =
        "${KeyProperties.KEY_ALGORITHM_AES}/${KeyProperties.BLOCK_MODE_GCM}/${KeyProperties.ENCRYPTION_PADDING_NONE}"

    private val secureRandom = SecureRandom()

    fun createAuthCipher(): Cipher? {
        return try {
            initEncryptCipher(getOrCreateSecretKey())
        } catch (_: KeyPermanentlyInvalidatedException) {
            // Biometric enrollment changed; rotate key and retry once.
            deleteKeySilently()
            try {
                initEncryptCipher(createSecretKey())
            } catch (e: Exception) {
                UHLog.w("private_lock", "Unable to re-initialize Keystore cipher: ${e.message}")
                null
            }
        } catch (e: Exception) {
            UHLog.w("private_lock", "Keystore cipher unavailable; falling back: ${e.message}")
            null
        }
    }

    /**
     * Proves the TEE/StrongBox unlocked the biometric-bound key by encrypting a fresh random nonce.
     */
    fun verifyAuthenticatedCipher(cipher: Cipher?): Boolean {
        if (cipher == null) return false
        return try {
            val challenge = ByteArray(16)
            secureRandom.nextBytes(challenge)
            val encrypted: ByteArray? = cipher.doFinal(challenge)
            encrypted != null && encrypted.isNotEmpty()
        } catch (e: Exception) {
            UHLog.w("private_lock", "Biometric crypto verification failed: ${e.message}")
            false
        }
    }

    private fun initEncryptCipher(secretKey: SecretKey): Cipher {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        return cipher
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        return existing ?: createSecretKey()
    }

    private fun createSecretKey(): SecretKey {
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val builder = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }

        keyGenerator.init(builder.build())
        return keyGenerator.generateKey()
    }

    private fun deleteKeySilently() {
        runCatching {
            val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) {
                keyStore.deleteEntry(KEY_ALIAS)
            }
        }
    }
}
