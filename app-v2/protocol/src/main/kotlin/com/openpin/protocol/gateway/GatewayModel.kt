package com.openpin.protocol.gateway

/**
 * Gateway model types. The safety rules live in [AgentGateway]; these are the
 * values it reasons about.
 */

enum class ConfirmationPolicy { NONE, APP, VOICE }

enum class EndpointType { WEBHOOK, OPENAI_COMPATIBLE }

enum class AuthType { NONE, BEARER, HEADER, BASIC }

data class AuthConfig(
    val type: AuthType = AuthType.NONE,
    val tokenRef: String? = null,
    val headerName: String? = null,
    val user: String? = null,
    val passwordRef: String? = null,
)

/**
 * One configured agent endpoint.
 *
 * [confirmation] is nullable on purpose: an endpoint that does not state a
 * policy gets [ConfirmationPolicy.VOICE], the safety default.
 */
data class Endpoint(
    val id: String,
    val name: String = "",
    val type: EndpointType,
    val enabled: Boolean = true,
    val confirmation: ConfirmationPolicy? = null,
    val method: String = "POST",
    val url: String = "",
    val headers: Map<String, String> = emptyMap(),
    val auth: AuthConfig? = null,
    val payloadTemplate: String? = null,
    val resultExtract: String? = null,
    val baseUrl: String = "",
    val model: String = "gpt-4o-mini",
    val systemPrompt: String? = null,
    val apiKeyRef: String? = null,
    val timeoutMs: Int = 8000,
    val ttsResult: Boolean = true,
) {
    val effectivePolicy: ConfirmationPolicy get() = confirmation ?: ConfirmationPolicy.VOICE
}

enum class CommandStatus {
    PENDING_CONFIRM, QUEUED, DISPATCHING, SUCCESS, FAILED, CANCELLED, REJECTED, DRY_RUN
}

data class Command(
    val id: String,
    val sessionId: String?,
    val endpointId: String?,
    val utterance: String,
    val intent: String,
    val argsJson: String,
    val transcript: String,
    val policy: ConfirmationPolicy,
    val status: CommandStatus,
    val prompt: String,
    val result: String? = null,
    val error: String? = null,
    val dispatchCount: Int = 0,
    val createdAtMs: Long = 0,
)

enum class AuditAction {
    SUBMITTED, CONFIRM_DECISION, CANCELLED, DISPATCH, DRY_RUN, REJECTED, RETRY
}

/** One audit row. Auth values are always masked before they get here. */
data class AuditEntry(
    val id: String,
    val commandId: String,
    val endpointId: String?,
    val action: AuditAction,
    val outcome: String,
    val statusCode: Int? = null,
    val latencyMs: Int? = null,
    val request: String? = null,
    val response: String? = null,
    val detail: String? = null,
    val createdAtMs: Long = 0,
)

/** Persistence seam; the Room implementation lives in `:archive`. */
interface GatewayStore {
    fun createCommand(command: Command): Command
    fun updateCommand(command: Command): Command
    fun getCommand(id: String): Command?
    fun addAudit(entry: AuditEntry)
    fun listAudit(commandId: String): List<AuditEntry>
}

/** What the gateway needs from the pin and the UI. */
interface GatewaySink {
    /** Voice policy: ask the pin to speak the prompt and wait for a decision. */
    fun sendConfirmRequest(commandId: String, prompt: String, timeoutS: Int): Boolean

    /** Speak a phrase on the pin. */
    fun speak(text: String, reason: String): Boolean

    /** A command changed state. */
    fun onCommandUpdated(command: Command)
}

/** Spoken phrases. English only. */
object SpokenPhrases {
    const val NOT_HEARD = "I did not catch that. Please say it again."
    const val NOT_CONFIGURED = "That command is not set up."
    const val FAILED = "I could not run that command."
    const val CONFIRM_PREFIX = "Confirm: "
    const val CANCELLED = "Cancelled."
}

/** The limits the rules are stated in. */
object GatewayLimits {
    const val RATE_INTERVAL_MS = 5_000L
    const val QUEUE_DEPTH = 1
    const val MAX_CONCURRENT = 1
    const val TRANSCRIPT_CHARS = 2000
    const val UTTERANCE_CHARS = 2000
    const val ARG_STRING_CHARS = 512
    const val ARG_FIELDS = 16
    const val RESULT_CHARS = 500
    const val TTS_RESULT_CHARS = 300
    const val VOICE_CONFIRM_TIMEOUT_S = 15
    const val APP_CONFIRM_TIMEOUT_S = 60
    const val DEFAULT_TIMEOUT_MS = 8000
    const val MAX_FAILED_ACKS = 3
}
