package com.openpin.ble

import android.content.Context
import android.content.pm.ApplicationInfo
import com.openpin.protocol.GattTransport
import com.openpin.protocol.HttpClient
import com.openpin.protocol.HttpRequest
import com.openpin.protocol.HttpResponse
import com.openpin.protocol.gateway.ConfirmationPolicy
import com.openpin.protocol.gateway.Endpoint
import com.openpin.protocol.gateway.EndpointType
import com.openpin.protocol.stt.SttTransport
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

object DemoMode {
    var scenario: String? = null
        private set

    fun configure(context: Context, requested: String?): Boolean {
        val next = requested?.takeIf {
            context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 &&
                it in setOf("scan", "status", "capture", "all", "gateway", "confirm", "sync", "degraded")
        }
        if (next == scenario) return false
        scenario = next
        return true
    }

    fun pins(): List<DiscoveredPin>? = scenario?.let {
        listOf(DiscoveredPin("DE:AD:BE:EF:00:01", "open-pin demo", -54, false))
    }

    fun gattTransport(): GattTransport? = scenario?.let { DemoGattTransport(it) }
    fun sttTransport(): SttTransport? = scenario?.let { DemoSttTransport() }
    fun httpClient(): HttpClient? = scenario?.let {
        object : HttpClient {
            override suspend fun execute(request: HttpRequest) =
                HttpResponse(200, "{\"result\":\"Demo completed locally\"}".toByteArray())
        }
    }

    fun prepare(hub: HubServices) {
        val scenario = scenario ?: return
        hub.setDryRun(true)
        hub.setDemoEndpoints(listOf(
            Endpoint(
                id = "desk-lamp",
                name = "Desk lamp",
                type = EndpointType.WEBHOOK,
                confirmation = if (scenario == "confirm") ConfirmationPolicy.APP else ConfirmationPolicy.NONE,
                url = "https://example.invalid/desk-lamp",
                ttsResult = false,
            ),
        ))
        if (scenario in setOf("all", "gateway", "confirm")) {
            hub.scope.launch {
                delay(8000)
                hub.gateway.submit("Turn on the desk lamp", "desk-lamp")
                hub.gateway.pump()
            }
        }
    }

    fun onOfflineList(hub: HubServices) {
        if (scenario !in setOf("all", "sync")) return
        hub.scope.launch {
            delay(6000)
            hub.syncSessions.value.firstOrNull { !it.synced && !it.corrupt }?.let {
                hub.sync.startSession(it.sessionId)
            }
        }
    }
}
