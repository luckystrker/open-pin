package com.openpin.ble

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.openpin.protocol.Op2Token
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The 32-byte app token, encrypted with an Android Keystore key.
 *
 * The key never leaves the Keystore: only the ciphertext and the GCM nonce are
 * stored, in the app's private preferences. A factory reset of the pin clears
 * the token on the device; this store is cleared with [clear].
 */
class TokenStore(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun hasToken(): Boolean = prefs.contains(KEY_TOKEN)

    /** The stored token, or null when nothing is provisioned yet. */
    fun load(): ByteArray? {
        val blob = prefs.getString(KEY_TOKEN, null) ?: return null
        val raw = runCatching { Base64.decode(blob, Base64.NO_WRAP) }.getOrNull() ?: return null
        if (raw.size <= NONCE_BYTES) return null
        val nonce = raw.copyOfRange(0, NONCE_BYTES)
        val body = raw.copyOfRange(NONCE_BYTES, raw.size)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, nonce))
            val out = cipher.doFinal(body)
            if (out.size == Op2Token.BYTES) out else null
        } catch (e: Exception) {
            null
        }
    }

    fun store(token: ByteArray) {
        require(token.size == Op2Token.BYTES) { "token must be 32 bytes" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val body = cipher.doFinal(token)
        val blob = cipher.iv + body
        prefs.edit()
            .putString(KEY_TOKEN, Base64.encodeToString(blob, Base64.NO_WRAP))
            .apply()
    }

    fun clear() {
        prefs.edit().remove(KEY_TOKEN).apply()
    }

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val existing = ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val PREFS = "openpin_token"
        const val KEY_TOKEN = "app_token"
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "openpin_app_token"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
    }
}
