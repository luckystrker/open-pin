package com.openpin.ble

import android.content.Context
import java.security.SecureRandom
import java.util.Base64

/**
 * Local MCP configuration. The token is stored as a Keystore-backed secret in
 * [CloudConfigStore]; only its mask is ever shown to the UI.
 */
class McpConfigStore(
    context: Context,
    private val secrets: CloudConfigStore,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    val enabled: Boolean get() = prefs.getBoolean(KEY_ENABLED, false)
    val port: Int get() = prefs.getInt(KEY_PORT, DEFAULT_PORT).coerceIn(1024, 65535)

    fun setEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, value).apply()
    }

    fun setPort(value: Int) {
        prefs.edit().putInt(KEY_PORT, value.coerceIn(1024, 65535)).apply()
    }

    @Synchronized
    fun token(): String {
        val existing = secrets.resolve(TOKEN_REF)
        if (existing != null && existing.isNotBlank()) return existing
        return rotateToken()
    }

    @Synchronized
    fun rotateToken(): String {
        val token = newToken()
        secrets.saveNamedSecret(TOKEN_REF, token)
        return token
    }

    fun maskedToken(): String = secrets.maskedNamedSecret(TOKEN_REF)

    private fun newToken(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return "op_live_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    companion object {
        const val DEFAULT_PORT = 8765
        private const val PREFS = "openpin_mcp"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_PORT = "port"
        private const val TOKEN_REF = "mcp_token"
    }
}
