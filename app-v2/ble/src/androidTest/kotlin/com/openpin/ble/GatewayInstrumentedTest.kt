package com.openpin.ble

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openpin.archive.OpenPinDatabase
import com.openpin.archive.RoomGatewayStore
import com.openpin.protocol.HttpClient
import com.openpin.protocol.HttpRequest
import com.openpin.protocol.HttpResponse
import com.openpin.protocol.MapSecretResolver
import com.openpin.protocol.gateway.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GatewayInstrumentedTest {
    @Test fun placeholdersCompileAndEscapeCorrectlyOnAndroidRegex() {
        val rendered = GatewayHelpers.renderPayload(
            """{"text":"{{ utterance }}","args":{{args_json}}}""",
            "a \"quoted\" command", "command", mapOf("enabled" to true), null, "",
        )
        assertEquals("""{"text":"a \"quoted\" command","args":{"enabled":true}}""", rendered)
    }

    @Test fun dryRunPersistsTheCommandWithoutAnHttpRequest() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = RoomGatewayStore(OpenPinDatabase.get(context))
        val gateway = AgentGateway(object : HttpClient {
            override suspend fun execute(request: HttpRequest): HttpResponse =
                error("Dry run must not access the network")
        }, MapSecretResolver(emptyMap()), store)
        gateway.dryRun = true
        gateway.setEndpoints(listOf(Endpoint(
            id = "desk-lamp",
            type = EndpointType.WEBHOOK,
            confirmation = ConfirmationPolicy.NONE,
            url = "https://example.invalid/desk-lamp",
            ttsResult = false,
        )))
        val command = gateway.submit("Turn on the desk lamp", "desk-lamp")
        assertEquals(CommandStatus.QUEUED, command.status)
        assertEquals(CommandStatus.DRY_RUN, gateway.pump()?.status)
        assertEquals(CommandStatus.DRY_RUN, store.getCommand(command.id)?.status)
        assertTrue(store.listAudit(command.id).any { it.action == AuditAction.DRY_RUN })
    }
}
