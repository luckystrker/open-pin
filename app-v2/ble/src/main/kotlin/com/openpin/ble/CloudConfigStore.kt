package com.openpin.ble

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.openpin.protocol.SecretResolver
import com.openpin.protocol.cloud.CloudConfig

/**
 * The cloud provider configuration.
 *
 * The base URL is ordinary configuration; the API key is encrypted with an
 * Android Keystore key and never leaves this class in clear text. The UI shows
 * a mask only, and nothing here is ever logged or sent to the pin.
 */
class CloudConfigStore(private val context: Context) : SecretResolver {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    val baseUrl: String get() = prefs.getString(KEY_BASE_URL, "") ?: ""
    val chatModel: String get() = prefs.getString(KEY_CHAT_MODEL, "gpt-4o-mini") ?: "gpt-4o-mini"
    val ttsModel: String get() = prefs.getString(KEY_TTS_MODEL, "tts-1") ?: "tts-1"
    val ttsVoice: String get() = prefs.getString(KEY_TTS_VOICE, "alloy") ?: "alloy"
    val sttModel: String get() = prefs.getString(KEY_STT_MODEL, "whisper-1") ?: "whisper-1"
    val sttCapability: String get() = prefs.getString(KEY_STT_CAPABILITY, "batch") ?: "batch"

    /** Structured summaries are opt-in. The UI asks once after provider setup. */
    val autoAnalyze: Boolean get() = prefs.getBoolean(KEY_AUTO_ANALYZE, false)

    fun setAutoAnalyze(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_ANALYZE, enabled).apply()
    }

    val isConfigured: Boolean get() = baseUrl.isNotEmpty() && hasKey()

    /** The reference the gateway stores for agent endpoints. */
    val apiKeyRef: String get() = KEY_API_KEY

    fun hasKey(): Boolean = prefs.contains(KEY_API_KEY)

    /** Removes only the provider key; endpoint secrets stay untouched. */
    fun clearApiKey() {
        prefs.edit().remove(KEY_API_KEY).apply()
    }

    /** The masked form the UI shows; the real key is never returned. */
    fun maskedKey(): String {
        val raw = loadSecret(KEY_API_KEY) ?: return ""
        val tail = raw.takeLast(4)
        return "****" + tail
    }

    fun save(
        baseUrl: String,
        apiKey: String,
        chatModel: String,
        ttsModel: String,
        voice: String,
        sttModel: String = "whisper-1",
    ) {
        val target = baseUrl.trim().trimEnd('/')
        val changed = target != this.baseUrl.trimEnd('/')
        require(!changed || apiKey.isNotBlank() || !hasKey())
        val editor = prefs.edit()
            .putString(KEY_BASE_URL, target)
            .putString(KEY_CHAT_MODEL, chatModel)
            .putString(KEY_TTS_MODEL, ttsModel)
            .putString(KEY_TTS_VOICE, voice)
            .putString(KEY_STT_MODEL, sttModel)
        // Publish the new provider and its key in the same preference edit.
        if (apiKey.isNotBlank()) editor.putString(KEY_API_KEY, encrypt(apiKey.trim()))
        editor.apply()
    }

    fun setSttCapability(capability: String) {
        prefs.edit().putString(KEY_STT_CAPABILITY, capability).apply()
    }

    /** Stores an endpoint secret (webhook token, agent key) under a stable ref. */
    fun saveNamedSecret(ref: String, value: String) {
        if (ref.isBlank() || value.isBlank()) return
        prefs.edit().putString(ref, encrypt(value)).apply()
    }

    fun hasNamedSecret(ref: String?): Boolean =
        ref != null && prefs.contains(ref)

    fun deleteNamedSecret(ref: String?) {
        if (ref.isNullOrBlank()) return
        prefs.edit().remove(ref).apply()
    }

    fun maskedNamedSecret(ref: String?): String {
        if (ref == null) return ""
        val raw = loadSecret(ref) ?: return ""
        return "****" + raw.takeLast(4)
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    fun config(): CloudConfig = CloudConfig(
        baseUrl = baseUrl,
        apiKeyRef = KEY_API_KEY,
        chatModel = chatModel,
        ttsModel = ttsModel,
        ttsVoice = ttsVoice,
    )

    /** Resolves a secret reference at call time, never at configuration time. */
    override fun resolve(ref: String?): String? = ref?.let { loadSecret(it) }

    private fun encrypt(value: String): String {
        val cipher = javax.crypto.Cipher.getInstance(TRANSFORMATION)
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, secretKey())
        val body = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val blob = cipher.iv + body
        return Base64.encodeToString(blob, Base64.NO_WRAP)
    }

    private fun loadSecret(name: String): String? {
        val blob = prefs.getString(name, null) ?: return null
        val raw = runCatching { Base64.decode(blob, Base64.NO_WRAP) }.getOrNull() ?: return null
        if (raw.size <= NONCE_BYTES) return null
        return try {
            val cipher = javax.crypto.Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                javax.crypto.Cipher.DECRYPT_MODE, secretKey(),
                javax.crypto.spec.GCMParameterSpec(TAG_BITS, raw.copyOfRange(0, NONCE_BYTES))
            )
            String(
                cipher.doFinal(raw.copyOfRange(NONCE_BYTES, raw.size)),
                Charsets.UTF_8
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun secretKey(): javax.crypto.SecretKey {
        val ks = java.security.KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val existing = ks.getEntry(KEY_ALIAS, null) as? java.security.KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey
        val generator = javax.crypto.KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, KEYSTORE
        )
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
        const val PREFS = "openpin_cloud"
        const val KEY_BASE_URL = "base_url"
        const val KEY_CHAT_MODEL = "chat_model"
        const val KEY_TTS_MODEL = "tts_model"
        const val KEY_TTS_VOICE = "tts_voice"
        const val KEY_STT_MODEL = "stt_model"
        const val KEY_STT_CAPABILITY = "stt_capability"
        const val KEY_AUTO_ANALYZE = "auto_analyze"
        const val KEY_API_KEY = "api_key"
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "openpin_cloud_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128

        /** Stable secret reference used by [CloudConfig.apiKeyRef]. */
        const val API_KEY_REF = KEY_API_KEY
    }
}
