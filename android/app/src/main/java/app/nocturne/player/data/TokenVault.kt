package app.nocturne.player.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps the account token encrypted at rest (AES-256-GCM). The key lives in the Android Keystore:
 * it never leaves the phone and isn't in backups, so a backup restored elsewhere holds no usable token
 * (that phone simply asks you to sign in again).
 *
 * Stored form: "k1:" + base64(iv + ciphertext). Anything without the prefix is a token saved by an
 * older version in plain text; it still works and is re-saved encrypted.
 */
object TokenVault {
    private const val PREFIX = "k1:"
    private const val ALIAS = "nocturne-account"

    /** Swappable for tests, where there is no Android Keystore. */
    @Volatile var keyProvider: () -> SecretKey? = { runCatching { keystoreKey() }.getOrNull() }

    fun isSealed(stored: String) = stored.startsWith(PREFIX)

    /** Encrypted form of [token]; if the phone has no usable keystore, the token as it is. */
    fun seal(token: String): String {
        val key = keyProvider() ?: return token
        return runCatching {
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
            PREFIX + Base64.encodeToString(c.iv + c.doFinal(token.toByteArray()), Base64.NO_WRAP)
        }.getOrDefault(token)
    }

    /** The token, or null if it can't be read (for example a backup restored on another phone). */
    fun open(stored: String?): String? {
        if (stored.isNullOrBlank()) return null
        if (!isSealed(stored)) return stored
        val key = keyProvider() ?: return null
        return runCatching {
            val raw = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, raw, 0, 12)) }
            String(c.doFinal(raw, 12, raw.size - 12))
        }.getOrNull()
    }

    private fun keystoreKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }
}
