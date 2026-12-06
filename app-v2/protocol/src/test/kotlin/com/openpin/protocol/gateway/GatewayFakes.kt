package com.openpin.protocol.gateway

import com.openpin.protocol.HttpClient
import com.openpin.protocol.HttpException
import com.openpin.protocol.HttpFailure
import com.openpin.protocol.HttpRequest
import com.openpin.protocol.HttpResponse
import com.openpin.protocol.MapSecretResolver

/** In-memory command and audit storage for the gateway tests. */
class InMemoryGatewayStore : GatewayStore {
    val commands = LinkedHashMap<String, Command>()
    val audit = ArrayList<AuditEntry>()

    override fun createCommand(command: Command): Command {
        commands[command.id] = command
        return command
    }

    override fun updateCommand(command: Command): Command {
        commands[command.id] = command
        return command
    }

    override fun getCommand(id: String): Command? = commands[id]

    override fun addAudit(entry: AuditEntry) {
        audit += entry
    }

    override fun listAudit(commandId: String): List<AuditEntry> =
        audit.filter { it.commandId == commandId }
}

/** Records every network call so "zero network" can be asserted. */
class RecordingHttpClient(
    private val responder: (HttpRequest) -> HttpResponse = {
        HttpResponse(200, "{}".toByteArray())
    }
) : HttpClient {
    val calls = ArrayList<HttpRequest>()
    var failWith: HttpFailure? = null

    override suspend fun execute(request: HttpRequest): HttpResponse {
        calls += request
        failWith?.let { throw HttpException(it, "simulated $it") }
        return responder(request)
    }
}

/** Records what the gateway asked the pin to do. */
class RecordingSink : GatewaySink {
    val confirmRequests = ArrayList<Triple<String, String, Int>>()
    val spoken = ArrayList<Pair<String, String>>()
    val updates = ArrayList<Command>()

    override fun sendConfirmRequest(commandId: String, prompt: String, timeoutS: Int): Boolean {
        confirmRequests += Triple(commandId, prompt, timeoutS)
        return true
    }

    override fun speak(text: String, reason: String): Boolean {
        spoken += text to reason
        return true
    }

    override fun onCommandUpdated(command: Command) {
        updates += command
    }
}

object GatewayFixtures {

    fun webhook(
        id: String = "hook-1",
        policy: ConfirmationPolicy? = ConfirmationPolicy.NONE,
        enabled: Boolean = true,
    ) = Endpoint(
        id = id,
        type = EndpointType.WEBHOOK,
        enabled = enabled,
        confirmation = policy,
        url = "https://agent.invalid/run",
        headers = mapOf("Content-Type" to "application/json"),
        auth = AuthConfig(AuthType.BEARER, tokenRef = "HOOK_TOKEN"),
        payloadTemplate = """{"text":"{{utterance}}","intent":"{{intent}}","args":{{args_json}}}""",
        resultExtract = "$.result.text",
    )

    fun agent(id: String = "agent-1", policy: ConfirmationPolicy? = null) = Endpoint(
        id = id,
        type = EndpointType.OPENAI_COMPATIBLE,
        confirmation = policy,
        baseUrl = "https://agent.invalid/v1",
        model = "gpt-4o-mini",
        apiKeyRef = "AGENT_KEY",
    )

    fun secrets() = MapSecretResolver(
        mapOf("HOOK_TOKEN" to "s3cret-token", "AGENT_KEY" to "agent-key")
    )

    fun gateway(
        http: RecordingHttpClient = RecordingHttpClient(),
        store: InMemoryGatewayStore = InMemoryGatewayStore(),
        sink: RecordingSink = RecordingSink(),
        clock: () -> Long = { 1_000L },
    ) = AgentGateway(http, secrets(), store, sink, clock)
}
