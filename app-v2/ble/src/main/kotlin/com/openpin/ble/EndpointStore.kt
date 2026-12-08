package com.openpin.ble

import android.content.Context
import com.openpin.protocol.gateway.Endpoint
import com.openpin.protocol.gateway.EndpointJson

/**
 * The persistent endpoint allowlist.
 *
 * It holds configuration only; auth values live in the Keystore-backed
 * [CloudConfigStore] under `endpoint:<id>:token` / `:password` references.
 * A corrupt JSON blob is treated as "no endpoints" rather than crashing the
 * gateway at startup, and the next save replaces it.
 */
class EndpointStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(): List<Endpoint> {
        val json = prefs.getString(KEY_LIST, null) ?: return emptyList()
        return try {
            EndpointJson.decode(json)
        } catch (e: IllegalArgumentException) {
            emptyList()
        }
    }

    fun save(endpoints: List<Endpoint>) {
        prefs.edit().putString(KEY_LIST, EndpointJson.encode(endpoints)).apply()
    }

    private companion object {
        const val PREFS = "openpin_endpoints"
        const val KEY_LIST = "endpoints_json"
    }
}
