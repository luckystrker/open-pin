package com.openpin.protocol.gateway

import com.openpin.protocol.HttpClient
import com.openpin.protocol.HttpException
import com.openpin.protocol.HttpRequest
import com.openpin.protocol.Json
import com.openpin.protocol.JsonValue
import com.openpin.protocol.SecretResolver
import java.util.UUID

/**
 * The on-phone agent gateway.
 *
 * Every safety rule is enforced here and nowhere else, so the UI and the
 * service cannot bypass one:
 *
 *  1. allowlist - the endpoint must exist and be enabled; the router can never
 *     invent a URL, an unknown id is rejected with a spoken phrase;
 *  2. confirmation policy - `none | app | voice`, default `voice` for any
 *     endpoint that does not state one;
 *  3. global dry-run - the intended request is logged with the auth masked and
 *     **zero** network calls are made;
 *  4. rate limit - one dispatch per 5 s per endpoint;
 *  5. queue depth 1 and one concurrent command;
 *  6. no automatic retries - a failed command is only re-run by an explicit
 *     [retry], which re-runs the confirmation policy;
 *  7. sanitised arguments, transcript truncated to 2000 characters;
 *  8. redacted audit entries for every submit, decision and dispatch;
 *  9. a link drop during a confirmation cancels it and it is never
 *     auto-dispatched on reconnect.
 *
 * The model is synchronous on purpose: a phone has one command at a time, and
 * a deterministic state machine is far easier to test than a worker loop.
 */
class AgentGateway(
    private val http: HttpClient,
    private val secrets: SecretResolver,
    private val store: GatewayStore,
    private val sink: GatewaySink? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {

    /** Global dry-run switch. */
    var dryRun: Boolean = false

    private val endpoints = LinkedHashMap<String, Endpoint>()
    private val pending = LinkedHashMap<String, Pending>()
    private val lastDispatch = HashMap<String, Long>()
    private var queued: String? = null
    private var dispatching = false

    private class Pending(val policy: ConfirmationPolicy, val expiresAtMs: Long)

    // ------------------------------------------------------------ endpoints
    fun setEndpoints(list: List<Endpoint>) {
        endpoints.clear()
        list.forEach { endpoints[it.id] = it }
    }

    fun endpoint(id: String?): Endpoint? = id?.let { endpoints[it] }

    fun listEndpoints(): List<Endpoint> = endpoints.values.toList()

    /** The stored command, for the UI and the tests. */
    fun command(id: String): Command? = store.getCommand(id)

    // -------------------------------------------------------------- submit
    /**
     * Submit a routed command.
     *
     * @return the created command; its status says what happened next.
     */
    fun submit(
        utterance: String,
        endpointId: String?,
        args: Map<String, Any?>? = null,
        sessionId: String? = null,
        transcript: String = "",
        intent: String = "command",
    ): Command {
        val now = clock()
        val cleanUtterance = utterance.trim().take(GatewayLimits.UTTERANCE_CHARS)
        val cleanTranscript = transcript.take(GatewayLimits.TRANSCRIPT_CHARS)
        val cleanArgs = GatewayHelpers.sanitizeArgs(args)

        if (cleanUtterance.isEmpty()) {
            sink?.speak(SpokenPhrases.NOT_HEARD, "error")
            val cmd = newCommand(
                sessionId, endpointId, cleanUtterance, intent, cleanArgs,
                cleanTranscript, ConfirmationPolicy.NONE, CommandStatus.FAILED, ""
            )
            return store.createCommand(
                cmd.copy(error = SpokenPhrases.NOT_HEARD)
            )
        }

        val ep = endpoint(endpointId)
        if (ep == null || !ep.enabled) {
            val cmd = store.createCommand(
                newCommand(
                    sessionId, endpointId, cleanUtterance, intent, cleanArgs,
                    cleanTranscript, ConfirmationPolicy.NONE, CommandStatus.FAILED, ""
                ).copy(error = SpokenPhrases.NOT_CONFIGURED)
            )
            audit(cmd, AuditAction.REJECTED, "unknown_endpoint", detail = SpokenPhrases.NOT_CONFIGURED)
            sink?.speak(SpokenPhrases.NOT_CONFIGURED, "error")
            sink?.onCommandUpdated(cmd)
            return cmd
        }

        val policy = ep.effectivePolicy
        val prompt = SpokenPhrases.CONFIRM_PREFIX + cleanUtterance.take(120)
        val status = if (policy == ConfirmationPolicy.NONE) {
            CommandStatus.QUEUED
        } else {
            CommandStatus.PENDING_CONFIRM
        }
        val cmd = store.createCommand(
            newCommand(
                sessionId, ep.id, cleanUtterance, intent, cleanArgs,
                cleanTranscript, policy, status, prompt
            )
        )
        audit(cmd, AuditAction.SUBMITTED, policy.name, detail = "utterance=${cleanUtterance.take(200)}")

        if (policy == ConfirmationPolicy.NONE) {
            if (!enqueue(cmd.id)) {
                val rejected = store.updateCommand(
                    cmd.copy(status = CommandStatus.REJECTED, error = "queue is full")
                )
                audit(rejected, AuditAction.REJECTED, "queue_full")
                sink?.onCommandUpdated(rejected)
                return rejected
            }
            sink?.onCommandUpdated(cmd)
            return cmd
        }

        val timeoutS = if (policy == ConfirmationPolicy.VOICE) {
            GatewayLimits.VOICE_CONFIRM_TIMEOUT_S
        } else {
            GatewayLimits.APP_CONFIRM_TIMEOUT_S
        }
        pending[cmd.id] = Pending(policy, now + timeoutS * 1000L)
        sink?.onCommandUpdated(cmd)
        if (policy == ConfirmationPolicy.VOICE) {
            // The request goes out before the prompt so the pin is already in
            // confirm_wait when the prompt starts playing.
            sink?.sendConfirmRequest(cmd.id, prompt, timeoutS)
            sink?.speak(prompt, "confirm_prompt")
        }
        return cmd
    }

    // ---------------------------------------------------------- decisions
    /** The pin's button decision; the only accept path for a voice policy. */
    fun deviceConfirm(commandId: String, accepted: Boolean): Command? {
        val p = pending[commandId] ?: return null
        val cmd = store.getCommand(commandId) ?: return null
        if (cmd.status != CommandStatus.PENDING_CONFIRM) return null
        if (p.policy != ConfirmationPolicy.VOICE) return null
        return resolve(cmd, accepted, "device")
    }

    /** In-app confirmation, only for the app policy. */
    fun appConfirm(commandId: String): Command {
        val cmd = requirePending(commandId)
        if (cmd.policy != ConfirmationPolicy.APP) {
            throw GatewayException("WRONG_POLICY", "this command is confirmed on the pin")
        }
        return resolve(cmd, true, "app")
    }

    fun appCancel(commandId: String): Command {
        val cmd = store.getCommand(commandId)
            ?: throw GatewayException("NOT_FOUND", "no such command")
        return when (cmd.status) {
            CommandStatus.PENDING_CONFIRM -> resolve(cmd, false, "app")
            CommandStatus.QUEUED -> cancel(cmd, "user_cancel")
            else -> throw GatewayException("BAD_STATE", "cannot cancel in ${cmd.status}")
        }
    }

    private fun resolve(cmd: Command, accepted: Boolean, source: String): Command {
        pending.remove(cmd.id)
        audit(
            cmd, AuditAction.CONFIRM_DECISION,
            if (accepted) "accepted" else "cancelled", detail = "source=$source"
        )
        if (!accepted) {
            val cancelled = cancel(cmd, "${source}_cancel")
            sink?.speak(SpokenPhrases.CANCELLED, "error")
            return cancelled
        }
        val queued = store.updateCommand(cmd.copy(status = CommandStatus.QUEUED))
        if (!enqueue(queued.id)) {
            val rejected = store.updateCommand(
                queued.copy(status = CommandStatus.REJECTED, error = "queue is full")
            )
            audit(rejected, AuditAction.REJECTED, "queue_full")
            sink?.onCommandUpdated(rejected)
            return rejected
        }
        sink?.onCommandUpdated(queued)
        return queued
    }

    private fun cancel(cmd: Command, reason: String): Command {
        pending.remove(cmd.id)
        val cancelled = store.updateCommand(
            cmd.copy(status = CommandStatus.CANCELLED, error = "cancelled: $reason")
        )
        audit(cancelled, AuditAction.CANCELLED, reason)
        sink?.onCommandUpdated(cancelled)
        return cancelled
    }

    /** Expire pending confirmations; call from a timer. */
    fun tick(): List<Command> {
        val now = clock()
        val expired = pending.filterValues { it.expiresAtMs <= now }.keys.toList()
        return expired.mapNotNull { id ->
            val cmd = store.getCommand(id) ?: return@mapNotNull null
            pending.remove(id)
            val cancelled = store.updateCommand(
                cmd.copy(status = CommandStatus.CANCELLED, error = "cancelled: timeout")
            )
            audit(cancelled, AuditAction.CANCELLED, "timeout")
            sink?.onCommandUpdated(cancelled)
            cancelled
        }
    }

    /**
     * A link drop cancels every voice confirmation. Nothing is ever
     * auto-dispatched on reconnect.
     */
    fun onLinkDropped(reason: String = "device_disconnected"): List<Command> {
        val ids = pending.filterValues { it.policy == ConfirmationPolicy.VOICE }.keys.toList()
        return ids.mapNotNull { id ->
            val cmd = store.getCommand(id) ?: return@mapNotNull null
            pending.remove(id)
            val cancelled = store.updateCommand(
                cmd.copy(status = CommandStatus.CANCELLED, error = "cancelled: $reason")
            )
            audit(cancelled, AuditAction.CANCELLED, reason)
            sink?.onCommandUpdated(cancelled)
            cancelled
        }
    }

    // -------------------------------------------------------------- retry
    /** Manual retry only; it re-runs the endpoint's current policy. */
    fun retry(commandId: String): Command {
        val cmd = store.getCommand(commandId)
            ?: throw GatewayException("NOT_FOUND", "no such command")
        if (cmd.status != CommandStatus.FAILED &&
            cmd.status != CommandStatus.CANCELLED &&
            cmd.status != CommandStatus.REJECTED
        ) {
            throw GatewayException("BAD_STATE", "retry is only possible after a failure")
        }
        val ep = endpoint(cmd.endpointId)
        if (ep == null || !ep.enabled) {
            throw GatewayException("NOT_CONFIGURED", SpokenPhrases.NOT_CONFIGURED)
        }
        audit(cmd, AuditAction.RETRY, "requested")
        val policy = ep.effectivePolicy
        val reset = store.updateCommand(
            cmd.copy(
                policy = policy,
                status = if (policy == ConfirmationPolicy.NONE) {
                    CommandStatus.QUEUED
                } else {
                    CommandStatus.PENDING_CONFIRM
                },
                result = null,
                error = null,
            )
        )
        if (policy == ConfirmationPolicy.NONE) {
            if (!enqueue(reset.id)) {
                val rejected = store.updateCommand(
                    reset.copy(status = CommandStatus.REJECTED, error = "queue is full")
                )
                audit(rejected, AuditAction.REJECTED, "queue_full")
                return rejected
            }
            sink?.onCommandUpdated(reset)
            return reset
        }
        val timeoutS = if (policy == ConfirmationPolicy.VOICE) {
            GatewayLimits.VOICE_CONFIRM_TIMEOUT_S
        } else {
            GatewayLimits.APP_CONFIRM_TIMEOUT_S
        }
        pending[reset.id] = Pending(policy, clock() + timeoutS * 1000L)
        sink?.onCommandUpdated(reset)
        if (policy == ConfirmationPolicy.VOICE) {
            sink?.sendConfirmRequest(reset.id, reset.prompt, timeoutS)
            sink?.speak(reset.prompt, "confirm_prompt")
        }
        return reset
    }

    // ----------------------------------------------------------- dispatch
    /**
     * Dispatch the queued command, if the rate window allows it.
     *
     * @return the command that was dispatched, or null when nothing was.
     */
    suspend fun pump(): Command? {
        if (dispatching) return null          // one concurrent command
        val id = queued ?: return null
        val cmd = store.getCommand(id) ?: run {
            queued = null
            return null
        }
        if (cmd.status != CommandStatus.QUEUED) {
            queued = null
            return null
        }
        val ep = endpoint(cmd.endpointId)
        if (ep == null || !ep.enabled) {
            queued = null
            val failed = store.updateCommand(
                cmd.copy(status = CommandStatus.FAILED, error = SpokenPhrases.NOT_CONFIGURED)
            )
            audit(failed, AuditAction.DISPATCH, "unknown_endpoint")
            sink?.onCommandUpdated(failed)
            return failed
        }
        val now = clock()
        val last = lastDispatch[ep.id]
        if (last != null && now - last < GatewayLimits.RATE_INTERVAL_MS) {
            return null                      // still inside the rate window
        }
        queued = null
        lastDispatch[ep.id] = now
        dispatching = true
        try {
            return dispatch(cmd, ep)
        } finally {
            dispatching = false
        }
    }

    private suspend fun dispatch(cmd: Command, ep: Endpoint): Command {
        val started = store.updateCommand(
            cmd.copy(status = CommandStatus.DISPATCHING, dispatchCount = cmd.dispatchCount + 1)
        )
        sink?.onCommandUpdated(started)

        val built = try {
            buildRequest(started, ep)
        } catch (e: GatewayException) {
            val failed = store.updateCommand(
                started.copy(status = CommandStatus.FAILED, error = e.message)
            )
            audit(failed, AuditAction.DISPATCH, "request_error", detail = e.message)
            finish(failed, ep, failed = true)
            return failed
        }

        if (dryRun) {
            // Zero network: log the intended request with the auth masked.
            val simulated = "dry run: no request was sent to ${ep.id}"
            val done = store.updateCommand(
                started.copy(status = CommandStatus.DRY_RUN, result = simulated)
            )
            audit(
                done, AuditAction.DRY_RUN, "simulated",
                request = built.redactedPreview(), response = simulated
            )
            finish(done, ep, failed = false)
            return done
        }

        val t0 = clock()
        val response = try {
            http.execute(built.request)
        } catch (e: HttpException) {
            val latency = (clock() - t0).toInt()
            val failed = store.updateCommand(
                started.copy(status = CommandStatus.FAILED, error = e.kind.name)
            )
            audit(
                failed, AuditAction.DISPATCH, e.kind.name.lowercase(),
                latencyMs = latency, request = built.redactedPreview()
            )
            finish(failed, ep, failed = true)
            return failed
        }
        val latency = (clock() - t0).toInt()
        if (!response.isSuccess) {
            val failed = store.updateCommand(
                started.copy(status = CommandStatus.FAILED, error = "HTTP ${response.statusCode}")
            )
            audit(
                failed, AuditAction.DISPATCH, "http_error", statusCode = response.statusCode,
                latencyMs = latency, request = built.redactedPreview(),
                response = response.text.take(4000)
            )
            finish(failed, ep, failed = true)
            return failed
        }
        val result = extractResult(ep, response.text)
        val done = store.updateCommand(
            started.copy(status = CommandStatus.SUCCESS, result = result)
        )
        audit(
            done, AuditAction.DISPATCH, "success", statusCode = response.statusCode,
            latencyMs = latency, request = built.redactedPreview(),
            response = response.text.take(4000)
        )
        finish(done, ep, failed = false)
        return done
        // No automatic retry: a failure stays failed until the user retries.
    }

    private fun finish(cmd: Command, ep: Endpoint, failed: Boolean) {
        sink?.onCommandUpdated(cmd)
        if (!ep.ttsResult) return
        if (failed) {
            sink?.speak(SpokenPhrases.FAILED, "error")
        } else if (!cmd.result.isNullOrEmpty()) {
            sink?.speak(cmd.result.take(GatewayLimits.TTS_RESULT_CHARS), "answer")
        }
    }

    private fun enqueue(id: String): Boolean {
        if (queued != null) return false       // queue depth 1
        queued = id
        return true
    }

    private fun requirePending(id: String): Command {
        val cmd = store.getCommand(id)
            ?: throw GatewayException("NOT_FOUND", "no such command")
        if (cmd.status != CommandStatus.PENDING_CONFIRM) {
            throw GatewayException("BAD_STATE", "the command is not waiting for a decision")
        }
        return cmd
    }

    // ------------------------------------------------------------ requests
    private class Built(val request: HttpRequest, val redacted: Map<String, String>) {
        fun redactedPreview(): String = Json.write(
            JsonValue.Obj(
                linkedMapOf(
                    "method" to JsonValue.Str(request.method),
                    "url" to JsonValue.Str(request.url),
                    "headers" to JsonValue.Obj(
                        redacted.mapValues { JsonValue.Str(it.value) }
                    ),
                    "body" to JsonValue.Str(String(request.body, Charsets.UTF_8)),
                )
            )
        )
    }

    private fun buildRequest(cmd: Command, ep: Endpoint): Built {
        val args = GatewayHelpers.sanitizeArgs(parseArgs(cmd.argsJson))
        val transcript = cmd.transcript.take(GatewayLimits.TRANSCRIPT_CHARS)
        val headers = LinkedHashMap(ep.headers)

        if (ep.type == EndpointType.WEBHOOK) {
            val auth = ep.auth ?: AuthConfig()
            val authHeaders = resolveAuth(auth)
            headers.putAll(authHeaders)
            val body = GatewayHelpers.renderPayload(
                ep.payloadTemplate, cmd.utterance, cmd.intent, args, cmd.sessionId, transcript
            )
            val ctype = headers.entries.firstOrNull { it.key.equals("content-type", true) }
                ?.value.orEmpty()
            if (ctype.contains("json", true) && !GatewayHelpers.isJsonObject(body)) {
                throw GatewayException("BAD_TEMPLATE", "the payload template is not valid JSON")
            }
            return Built(
                HttpRequest(
                    method = ep.method,
                    url = ep.url,
                    headers = headers,
                    body = body.toByteArray(Charsets.UTF_8),
                    timeoutMs = ep.timeoutMs,
                ),
                GatewayHelpers.redactHeaders(headers, auth)
            )
        }

        // openai_compatible
        val key = secrets.resolve(ep.apiKeyRef)
            ?: throw GatewayException("NO_SECRET", "no API key is configured for ${ep.id}")
        headers["Authorization"] = "Bearer $key"
        headers["Content-Type"] = "application/json"
        val userContent = if (transcript.isNotEmpty() && transcript != cmd.utterance) {
            "${cmd.utterance}\n\nSession context: ${transcript.take(500)}"
        } else {
            cmd.utterance
        }
        val body = Json.write(
            JsonValue.Obj(
                linkedMapOf(
                    "model" to JsonValue.Str(ep.model),
                    "messages" to JsonValue.Arr(
                        listOf(
                            JsonValue.Obj(
                                linkedMapOf(
                                    "role" to JsonValue.Str("system"),
                                    "content" to JsonValue.Str(
                                        ep.systemPrompt
                                            ?: "You are a task executor. Reply with a short result summary."
                                    ),
                                )
                            ),
                            JsonValue.Obj(
                                linkedMapOf(
                                    "role" to JsonValue.Str("user"),
                                    "content" to JsonValue.Str(userContent),
                                )
                            ),
                        )
                    ),
                )
            )
        )
        val url = ep.baseUrl.trimEnd('/') + "/chat/completions"
        return Built(
            HttpRequest(
                method = "POST",
                url = url,
                headers = headers,
                body = body.toByteArray(Charsets.UTF_8),
                timeoutMs = ep.timeoutMs,
            ),
            GatewayHelpers.redactHeaders(headers, AuthConfig(AuthType.BEARER))
        )
    }

    /** Auth is resolved at dispatch time; a missing secret fails closed. */
    private fun resolveAuth(auth: AuthConfig): Map<String, String> = when (auth.type) {
        AuthType.NONE -> emptyMap()
        AuthType.BEARER -> {
            val v = secrets.resolve(auth.tokenRef)
                ?: throw GatewayException("NO_SECRET", "the bearer secret is not set")
            mapOf("Authorization" to "Bearer $v")
        }
        AuthType.HEADER -> {
            val name = auth.headerName
            val v = secrets.resolve(auth.tokenRef)
            if (name.isNullOrEmpty() || v == null) {
                throw GatewayException("NO_SECRET", "the header secret is not set")
            }
            mapOf(name to v)
        }
        AuthType.BASIC -> {
            val pw = secrets.resolve(auth.passwordRef ?: auth.tokenRef)
                ?: throw GatewayException("NO_SECRET", "the basic secret is not set")
            val raw = "${auth.user.orEmpty()}:$pw".toByteArray(Charsets.UTF_8)
            mapOf("Authorization" to "Basic " + java.util.Base64.getEncoder().encodeToString(raw))
        }
    }

    private fun extractResult(ep: Endpoint, body: String): String {
        val cap = GatewayLimits.RESULT_CHARS
        val data = try {
            Json.parse(body)
        } catch (e: Exception) {
            return body.take(cap)
        }
        if (ep.type == EndpointType.OPENAI_COMPATIBLE) {
            val content = runCatching {
                data.asObjectOrNull()?.entries?.get("choices")?.asArrayOrNull()
                    ?.items?.firstOrNull()?.asObjectOrNull()
                    ?.entries?.get("message")?.asObjectOrNull()
                    ?.entries?.get("content")?.asStringOrNull()
            }.getOrNull()
            return (content ?: body).take(cap)
        }
        val extract = ep.resultExtract
        if (!extract.isNullOrEmpty()) {
            val v = runCatching { GatewayHelpers.jsonPathGet(data, extract) }.getOrNull()
            if (v != null) {
                return when (v) {
                    is JsonValue.Str -> v.value.take(cap)
                    else -> Json.write(v).take(cap)
                }
            }
        }
        return body.take(cap)
    }

    private fun parseArgs(json: String): Map<String, Any?> {
        if (json.isEmpty()) return emptyMap()
        val obj = runCatching { Json.parse(json).asObjectOrNull() }.getOrNull() ?: return emptyMap()
        return obj.entries.mapValues { (_, v) ->
            when (v) {
                is JsonValue.Str -> v.value
                is JsonValue.Bool -> v.value
                is JsonValue.Num -> v.value
                else -> null
            }
        }
    }

    // -------------------------------------------------------------- audit
    private fun audit(
        cmd: Command,
        action: AuditAction,
        outcome: String,
        statusCode: Int? = null,
        latencyMs: Int? = null,
        request: String? = null,
        response: String? = null,
        detail: String? = null,
    ) {
        store.addAudit(
            AuditEntry(
                id = UUID.randomUUID().toString(),
                commandId = cmd.id,
                endpointId = cmd.endpointId,
                action = action,
                outcome = outcome,
                statusCode = statusCode,
                latencyMs = latencyMs,
                request = request,
                response = response,
                detail = detail,
                createdAtMs = clock(),
            )
        )
    }

    private fun newCommand(
        sessionId: String?,
        endpointId: String?,
        utterance: String,
        intent: String,
        args: Map<String, Any>,
        transcript: String,
        policy: ConfirmationPolicy,
        status: CommandStatus,
        prompt: String,
    ) = Command(
        id = UUID.randomUUID().toString(),
        sessionId = sessionId,
        endpointId = endpointId,
        utterance = utterance,
        intent = intent,
        argsJson = GatewayHelpers.argsToJson(args),
        transcript = transcript,
        policy = policy,
        status = status,
        prompt = prompt,
        createdAtMs = clock(),
    )

    /** The queue is exposed so the UI can show that it is full. */
    fun queueDepth(): Int = if (queued != null) 1 else 0

    fun pendingIds(): List<String> = pending.keys.toList()
}
