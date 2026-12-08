package com.openpin.ble

import android.content.Context
import com.openpin.protocol.GattTransport
import com.openpin.protocol.HttpClient
import com.openpin.protocol.stt.SttTransport

object DemoMode {
    val scenario: String? = null
    fun configure(context: Context, requested: String?): Boolean = false
    fun pins(): List<DiscoveredPin>? = null
    fun gattTransport(): GattTransport? = null
    fun sttTransport(): SttTransport? = null
    fun httpClient(): HttpClient? = null
    fun prepare(hub: HubServices) = Unit
    fun onOfflineList(hub: HubServices) = Unit
}
