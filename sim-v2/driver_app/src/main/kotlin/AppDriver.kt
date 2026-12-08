package openpin.sim

import com.openpin.protocol.HttpClient
import com.openpin.protocol.HttpException
import com.openpin.protocol.HttpFailure
import com.openpin.protocol.HttpRequest
import com.openpin.protocol.HttpResponse
import com.openpin.protocol.Json
import com.openpin.protocol.JsonValue
import com.openpin.protocol.Op2Envelope
import com.openpin.protocol.Op2Frame
import com.openpin.protocol.Op2Link
import com.openpin.protocol.Op2SeqTracker
import com.openpin.protocol.Op2Status
import com.openpin.protocol.Op2Sync
import com.openpin.protocol.Op2Token
import com.openpin.protocol.PcmSink
import com.openpin.protocol.SecretResolver
import com.openpin.protocol.cloud.CloudClient
import com.openpin.protocol.cloud.CloudConfig
import com.openpin.protocol.cloud.TtsDownlink
import com.openpin.protocol.cloud.TtsLink
import com.openpin.protocol.gateway.AgentGateway
import com.openpin.protocol.gateway.AuditAction
import com.openpin.protocol.gateway.AuditEntry
import com.openpin.protocol.gateway.Command
import com.openpin.protocol.gateway.CommandStatus
import com.openpin.protocol.gateway.ConfirmationPolicy
import com.openpin.protocol.gateway.Endpoint
import com.openpin.protocol.gateway.EndpointType
import com.openpin.protocol.gateway.GatewaySink
import com.openpin.protocol.gateway.GatewayStore
import com.openpin.protocol.gateway.AuthConfig
import com.openpin.protocol.gateway.AuthType
import com.openpin.protocol.stt.OpenAiCompatibleSttAdapter
import com.openpin.protocol.stt.SttAdapter
import com.openpin.protocol.stt.SttCapability
import com.openpin.protocol.stt.SttEvent
import com.openpin.protocol.stt.SttStream
import com.openpin.protocol.stt.SttTransport
import com.openpin.protocol.sync.SyncConsumer
import com.openpin.protocol.sync.SyncLink
import com.openpin.protocol.sync.SyncListener
import com.openpin.protocol.sync.SyncSession
import com.openpin.protocol.sync.SyncStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * The phone side of the loopback harness.
 *
 * It speaks the same line protocol as `driver_fw.c` and drives the real app
 * protocol classes from `app-v2/protocol`, so the harness can send identical
 * inputs to both implementations and compare the answers.
 */

/** JDK-only HTTP client; counts every call so "zero network" is provable. */
class CountingHttpClient(var baseUrl: String? = null) : HttpClient {
    val calls = ArrayList<HttpRequest>()
    var failWith: HttpFailure? = null

    override suspend fun execute(request: HttpRequest): HttpResponse {
        calls += request
        failWith?.let { throw HttpException(it, "simulated") }
        val url = URL(baseUrl?.let { request.url.replace("https://cloud.invalid", it) }
            ?: request.url)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = request.method
            connectTimeout = request.timeoutMs
            readTimeout = request.timeoutMs
            doOutput = request.body.isNotEmpty()
            request.headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        if (request.body.isNotEmpty()) {
            conn.outputStream.use { it.write(request.body) }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.readBytes() ?: ByteArray(0)
        conn.disconnect()
        return HttpResponse(code, body)
    }
}

class MemGatewayStore : GatewayStore {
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

class MemSyncStore : SyncStore {
    val sessions = LinkedHashMap<String, SyncSession>()
    val payloads = LinkedHashMap<String, java.io.ByteArrayOutputStream>()
    override fun load(sessionId: String): SyncSession? = sessions[sessionId]
    override fun inFlight(): SyncSession? =
        sessions.values.firstOrNull { it.offset > 0 && !it.synced && !it.corrupt }

    override fun save(session: SyncSession) {
        sessions[session.sessionId] = session
    }

    override fun appendPayload(sessionId: String, offset: Long, bytes: ByteArray) {
        payloads.getOrPut(sessionId) { java.io.ByteArrayOutputStream() }.write(bytes)
    }

    override fun payload(sessionId: String): ByteArray =
        payloads[sessionId]?.toByteArray() ?: ByteArray(0)

    override fun clearPayload(sessionId: String) {
        payloads.remove(sessionId)
    }

    override fun delete(sessionId: String) {
        sessions.remove(sessionId)
        payloads.remove(sessionId)
    }
}

class RecordingSink : GatewaySink {
    val confirms = ArrayList<Triple<String, String, Int>>()
    val spoken = ArrayList<Pair<String, String>>()
    override fun sendConfirmRequest(commandId: String, prompt: String, timeoutS: Int): Boolean {
        confirms += Triple(commandId, prompt, timeoutS)
        return true
    }

    override fun speak(text: String, reason: String): Boolean {
        spoken += text to reason
        return true
    }

    override fun onCommandUpdated(command: Command) = Unit
}

class LoopbackSyncLink : SyncLink {
    val control = ArrayList<String>()
    val resumes = ArrayList<Pair<ByteArray, Long>>()
    override fun sendControl(json: String): Boolean {
        control += json
        return true
    }

    override fun sendResumeRequest(sessionId: ByteArray, offset: Long): Boolean {
        resumes += sessionId to offset
        return true
    }
}

class RecordingSyncListener : SyncListener {
    val synced = ArrayList<String>()
    val corrupt = ArrayList<String>()
    val errors = ArrayList<Pair<String, String>>()
    val progress = ArrayList<Triple<String, Long, Long>>()
    override fun onProgress(sessionId: String, received: Long, total: Long) {
        progress += Triple(sessionId, received, total)
    }

    override fun onSynced(sessionId: String) {
        synced += sessionId
    }

    override fun onCorrupt(sessionId: String) {
        corrupt += sessionId
    }

    override fun onError(code: String, message: String) {
        errors += code to message
    }
}

/** A transport that fakes a streaming provider with a scripted transcript. */
class ScriptedSttTransport(private val finalText: String) : SttTransport {
    var batchCalls = 0
    var streamOpened = false
    override suspend fun openStream(lang: String, sampleRate: Int): SttStream {
        streamOpened = true
        val flow = kotlinx.coroutines.flow.MutableSharedFlow<SttEvent>(
            replay = 16, extraBufferCapacity = 16
        )
        return object : SttStream {
            override val events: kotlinx.coroutines.flow.Flow<SttEvent> = flow
            override suspend fun send(pcm: ByteArray) {
                flow.tryEmit(SttEvent.Partial("partial", false))
            }

            override suspend fun close(): String {
                flow.tryEmit(SttEvent.Final(finalText))
                return finalText
            }
        }
    }

    override suspend fun transcribeBatch(wav: ByteArray, lang: String): String {
        batchCalls++
        return finalText
    }
}

fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }

fun unhex(s: String): ByteArray {
    if (s == "-") return ByteArray(0)
    require(s.length % 2 == 0) { "odd hex" }
    return ByteArray(s.length / 2) {
        s.substring(it * 2, it * 2 + 2).toInt(16).toByte()
    }
}

fun main() {
    val out = System.out
    val reader = BufferedReader(InputStreamReader(System.`in`))
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // uplink
    val pcmSeen = java.io.ByteArrayOutputStream()
    val gaps = ArrayList<Long>()
    val uplink = com.openpin.protocol.AudioUplink(object : PcmSink {
        override fun onPcm(pcm: ByteArray) {
            pcmSeen.write(pcm)
        }

        override fun onGap(lostFrames: Long) {
            gaps += lostFrames
        }

        override fun onSessionStart(sessionId: String?) = Unit
        override fun onSessionStart(sessionId: String?, mode: String?, trigger: String?) = Unit
        override fun onSessionEnd(sessionId: String?, reason: String?, storedOffline: Boolean) = Unit
    })

    // sync
    val syncStore = MemSyncStore()
    val syncLink = LoopbackSyncLink()
    val syncListener = RecordingSyncListener()
    val sync = SyncConsumer(syncLink, syncStore, syncListener)

    // gateway
    val gwStore = MemGatewayStore()
    val gwSink = RecordingSink()
    val gwHttp = CountingHttpClient()
    var gwClock = 1_000L
    val gwSecrets = object : SecretResolver {
        val values = HashMap<String, String>()
        override fun resolve(ref: String?): String? = ref?.let { values[it] }
    }
    val gateway = AgentGateway(gwHttp, gwSecrets, gwStore, gwSink, { gwClock })

    // stt / cloud
    var sttTransport = ScriptedSttTransport("hello world")
    var stt: SttAdapter = OpenAiCompatibleSttAdapter(sttTransport, SttCapability.BATCH, scope)
    val cloudHttp = CountingHttpClient()
    var cloudBase = "http://127.0.0.1:8765/v1"
    val cloudSecrets = object : SecretResolver {
        override fun resolve(ref: String?): String? = if (ref == "CLOUD_KEY") "stub-key" else null
    }
    var cloud = CloudClient(cloudHttp, cloudSecrets, CloudConfig(cloudBase, "CLOUD_KEY"))

    val ttsFrames = ArrayList<ByteArray>()
    val ttsControl = ArrayList<String>()
    val tts = TtsDownlink(object : TtsLink {
        override fun sendControl(json: String): Boolean {
            ttsControl += json
            return true
        }

        override fun writeChunk(frame: ByteArray): Boolean {
            ttsFrames += frame
            return true
        }
    })

    fun emit(s: String) {
        out.println(s)
        out.flush()
    }

    fun ok(vararg fields: String) = emit("ok " + fields.joinToString(" "))

    while (true) {
        val line = reader.readLine() ?: break
        val parts = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.isEmpty()) continue
        val op = parts[0]
        try {
            when (op) {
                "frame_build" -> {
                    val pcm = unhex(parts[3])
                    ok(hex(Op2Frame.build(parts[1].toInt(), parts[2].toInt(), pcm)))
                }
                "frame_parse" -> {
                    val p = Op2Frame.parse(unhex(parts[1]))
                    if (p == null) emit("err size")
                    else ok(p.seq.toString(), p.flags.toString(), hex(p.pcm))
                }
                "seq_run" -> {
                    val t = Op2SeqTracker()
                    val bits = StringBuilder()
                    for (i in 2 until parts.size) {
                        bits.append(if (t.accept(parts[i].toInt())) '1' else '0')
                    }
                    ok(
                        bits.toString(), t.frames.toString(), t.gapEvents.toString(),
                        t.lostFrames.toString(), t.duplicates.toString()
                    )
                }
                "status_pack" -> {
                    val s = Op2Status.Status(
                        state = Op2Status.State.fromCode(parts[1].toInt()),
                        batteryMv = parts[2].toInt(),
                        batteryPct = parts[3].toInt(),
                        bufferUsedPct = parts[4].toInt(),
                        flags = parts[5].toInt(),
                        fwMajor = parts[6].toInt(),
                        fwMinor = parts[7].toInt(),
                        uptimeS = parts[8].toLong(),
                        reserved = parts[9].toInt(),
                    )
                    ok(hex(Op2Status.pack(s)))
                }
                "status_unpack" -> {
                    val s = Op2Status.unpack(unhex(parts[1]))
                    if (s == null) emit("err size")
                    else ok(
                        s.state.code.toString(), s.batteryMv.toString(),
                        s.batteryPct.toString(), s.bufferUsedPct.toString(),
                        s.flags.toString(), s.fwMajor.toString(), s.fwMinor.toString(),
                        s.uptimeS.toString(), s.reserved.toString()
                    )
                }
                "msg_parse" -> {
                    val json = String(unhex(parts[1]), Charsets.UTF_8)
                    val r = Op2Envelope.parse(json)
                    val e = r.envelope
                    if (e == null) emit("err " + r.error.name)
                    else {
                        fun s(v: String?) = if (v.isNullOrEmpty()) "-" else v
                        fun n(v: Long?) = (v ?: 0L).toString()
                        fun b(v: Boolean?) = (v ?: false).let { if (it) "1" else "0" }
                        ok(
                            e.type.wire,
                            "session_id=" + s(e.sessionId),
                            "id=" + s(e.id),
                            "device_id=" + s(e.deviceId),
                            "reason=" + s(e.reason),
                            "code=" + s(e.code),
                            "board=" + s(e.board),
                            "fw=" + s(e.fw),
                            "offset=" + n(e.offset),
                            "next=" + n(e.next),
                            "received_bytes=" + n(e.receivedBytes),
                            "chunks=" + n(e.chunks),
                            "duration_ms=" + n(e.durationMs),
                            "timeout_s=" + n(e.timeoutS),
                            "max_session_s=" + n(e.maxSessionS),
                            "battery_mv=" + n(e.batteryMv),
                            "buffer_used_pct=" + n(e.bufferUsedPct),
                            "ok=" + b(e.ok),
                            "accepted=" + b(e.accepted),
                            "crc_ok=" + b(e.crcOk),
                            "stored_offline=" + b(e.storedOffline),
                            "has_ok=" + b(e.hasOk),
                            "has_token=" + b(e.token != null),
                            "used_pct=" + n(e.usedPct),
                            "token=" + (e.token?.let { hex(it) } ?: "-")
                        )
                    }
                }
                "sync_build" -> {
                    val payload = unhex(parts[3])
                    val h = Op2Sync.Header(unhex(parts[1]), parts[2].toLong(), payload.size, 0)
                    val f = Op2Sync.build(h, payload, 512)
                    if (f == null) emit("err toobig") else ok(hex(f))
                }
                "sync_parse" -> {
                    val p = Op2Sync.parse(unhex(parts[1]), parts[2] != "0")
                    if (p == null) emit("err frame")
                    else ok(
                        hex(p.header.sessionId), p.header.offset.toString(),
                        p.header.len.toString(), p.header.crc32.toString(), hex(p.payload)
                    )
                }
                "crc32" -> ok(Op2Sync.crc32(unhex(parts[1])).toString())
                "link_eval" -> {
                    val p = Op2Link.Params(parts[1].toInt(), Op2Link.DLE_OCTETS, parts[2] != "0")
                    val r = Op2Link.eval(p)
                    val name = when (r) {
                        Op2Link.DegradeReason.NONE -> "none"
                        Op2Link.DegradeReason.MTU_SMALL -> "mtu_small"
                        Op2Link.DegradeReason.PHY_1M -> "phy_1m"
                    }
                    val reason = Op2Link.reasonString(p).ifEmpty { "-" }
                    val fits = if (Op2Link.notifyFits(p, Op2Link.NOTIFY_PAYLOAD_MAX)) "1" else "0"
                    ok(name, reason, fits)
                }
                "bond_hello" -> {
                    val prov = if (parts[1] == "-") null else unhex(parts[1])
                    val pres = if (parts[2] == "-") null else unhex(parts[2])
                    val gate = Op2Token.helloGate(prov, pres)
                    ok(gate.name.lowercase())
                }
                "bond_access" -> {
                    val allowed = parts[1] != "0" && parts[2] != "0" && parts[3] != "0"
                    ok(if (allowed) "1" else "0")
                }
                "uuid_str" -> ok(Op2Token.uuidToString(unhex(parts[1])))
                "uuid_parse" -> {
                    val b = Op2Token.uuidFromString(parts[1])
                    if (b == null) emit("err uuid") else ok(hex(b))
                }
                "resume_build" -> ok(hex(Op2Sync.resumeRequest(unhex(parts[1]), parts[2].toLong())))
                "resume_parse" -> {
                    val h = Op2Sync.parseResumeRequest(unhex(parts[1]))
                    if (h == null) emit("err size")
                    else ok(hex(h.sessionId), h.offset.toString())
                }

                // ---- uplink
                "uplink_reset" -> {
                    uplink.reset()
                    pcmSeen.reset()
                    gaps.clear()
                    ok("1")
                }
                "uplink_feed" -> {
                    val accepted = uplink.onNotify(unhex(parts[1]), parts.getOrNull(2)?.toLong() ?: 0L)
                    ok(
                        if (accepted) "1" else "0",
                        "chunks=" + uplink.chunks,
                        "bytes=" + uplink.bytes,
                        "gaps=" + uplink.gapEvents,
                        "lost=" + uplink.lostFrames(),
                        "dups=" + uplink.duplicateFrames(),
                        "dropped=" + uplink.droppedFrames,
                        "pcm=" + hex(pcmSeen.toByteArray())
                    )
                }

                // ---- sync
                "sync_reset" -> {
                    syncStore.sessions.clear()
                    syncStore.payloads.clear()
                    syncLink.control.clear()
                    syncLink.resumes.clear()
                    syncListener.synced.clear()
                    syncListener.corrupt.clear()
                    syncListener.errors.clear()
                    ok("1")
                }
                "sync_seed" -> {
                    val s = SyncSession(
                        sessionId = parts[1], codec = "ima-adpcm",
                        bytes = parts[2].toLong(), durationMs = parts[3].toLong(),
                        crc32 = parts[4].toLong(),
                    )
                    syncStore.save(s)
                    ok("1")
                }
                "sync_list" -> {
                    sync.requestList(parts.getOrNull(1)?.toLong() ?: 0L)
                    ok("control=" + (syncLink.control.lastOrNull() ?: "-"))
                }
                "sync_reply" -> {
                    val json = String(unhex(parts[1]), Charsets.UTF_8)
                    val e = Op2Envelope.parse(json).envelope
                    if (e == null) emit("err envelope")
                    else {
                        val page = sync.onListReply(e)
                        ok(
                            "listed=" + page.size,
                            "crc=" + (page.firstOrNull()?.crc32 ?: -1L),
                            "codec=" + (page.firstOrNull()?.codec ?: "-"),
                            "bytes=" + (page.firstOrNull()?.bytes ?: -1L),
                            "control=" + (syncLink.control.lastOrNull() ?: "-")
                        )
                    }
                }
                "sync_start" -> {
                    val started = sync.startSession(parts[1])
                    ok(
                        if (started) "1" else "0",
                        "resumes=" + syncLink.resumes.size,
                        "offset=" + (syncLink.resumes.lastOrNull()?.second ?: -1L)
                    )
                }
                "sync_resume" -> {
                    val started = sync.resume()
                    ok(
                        if (started) "1" else "0",
                        "offset=" + (syncLink.resumes.lastOrNull()?.second ?: -1L)
                    )
                }
                "sync_frame" -> {
                    val accepted = sync.onBulkFrame(unhex(parts[1]))
                    val st = syncStore.load(parts.getOrNull(2) ?: "") ?: syncStore.sessions.values.lastOrNull()
                    ok(
                        if (accepted) "1" else "0",
                        "offset=" + (st?.offset ?: -1L),
                        "failures=" + (st?.failures ?: -1),
                        "synced=" + (st?.synced ?: false),
                        "corrupt=" + (st?.corrupt ?: false),
                        "synced_events=" + syncListener.synced.size,
                        "corrupt_events=" + syncListener.corrupt.size,
                        "delete_sent=" + syncLink.control.count { it.contains("delete_session") },
                        "ack_sent=" + syncLink.control.count { it.contains("sync_ack") }
                    )
                }
                "sync_control" -> ok("control=" + syncLink.control.joinToString("|"))
                "sync_resume_hex" -> ok(
                    syncLink.resumes.lastOrNull()?.let { hex(Op2Sync.resumeRequest(it.first, it.second)) }
                        ?: "-"
                )
                "sync_state" -> {
                    val st = syncStore.sessions.values.lastOrNull()
                    ok(
                        "offset=" + (st?.offset ?: -1L),
                        "synced=" + (st?.synced ?: false),
                        "corrupt=" + (st?.corrupt ?: false),
                        "failures=" + (st?.failures ?: -1),
                        "synced_events=" + syncListener.synced.size
                    )
                }
                "sync_disconnect" -> {
                    sync.onDisconnect()
                    ok("1")
                }

                // ---- gateway
                "gw_reset" -> {
                    gwStore.commands.clear()
                    gwStore.audit.clear()
                    gwSink.confirms.clear()
                    gwSink.spoken.clear()
                    gwHttp.calls.clear()
                    gateway.dryRun = false
                    gwClock = 1_000L
                    gwSecrets.values["HOOK_TOKEN"] = "s3cret"
                    gwSecrets.values["AGENT_KEY"] = "agent-key"
                    gateway.setEndpoints(
                        listOf(
                            Endpoint(
                                id = "hook-1",
                                type = EndpointType.WEBHOOK,
                                confirmation = ConfirmationPolicy.NONE,
                                url = "https://cloud.invalid/hook",
                                headers = mapOf("Content-Type" to "application/json"),
                                auth = AuthConfig(AuthType.BEARER, tokenRef = "HOOK_TOKEN"),
                                payloadTemplate =
                                """{"text":"{{utterance}}","args":{{args_json}}}""",
                                resultExtract = "\$.result.text",
                            ),
                            Endpoint(
                                id = "app-1",
                                type = EndpointType.WEBHOOK,
                                confirmation = ConfirmationPolicy.APP,
                                url = "https://cloud.invalid/app",
                                headers = mapOf("Content-Type" to "application/json"),
                                auth = AuthConfig(AuthType.BEARER, tokenRef = "HOOK_TOKEN"),
                            ),
                            Endpoint(
                                id = "voice-1",
                                type = EndpointType.OPENAI_COMPATIBLE,
                                baseUrl = "https://cloud.invalid/v1",
                                apiKeyRef = "AGENT_KEY",
                            ),
                        )
                    )
                    ok("1")
                }
                "gw_dryrun" -> {
                    gateway.dryRun = parts[1] != "0"
                    ok(if (gateway.dryRun) "1" else "0")
                }
                "gw_base" -> {
                    gwHttp.baseUrl = parts[1]
                    ok("1")
                }
                "gw_clock" -> {
                    gwClock = parts[1].toLong()
                    ok(gwClock.toString())
                }
                "gw_submit" -> {
                    val cmd = gateway.submit(
                        utterance = parts[1],
                        endpointId = parts.getOrNull(2)?.takeIf { it != "-" },
                        args = parts.getOrNull(3)?.let {
                            Json.parse(String(unhex(it), Charsets.UTF_8))
                                .asObjectOrNull()?.entries
                                ?.mapValues { (_, v) ->
                                    when (v) {
                                        is JsonValue.Str -> v.value
                                        is JsonValue.Bool -> v.value
                                        is JsonValue.Num -> v.value
                                        else -> null
                                    }
                                }
                        },
                        transcript = parts.getOrNull(4) ?: "",
                    )
                    ok(
                        cmd.id, "status=" + cmd.status.name, "policy=" + cmd.policy.name,
                        "confirms=" + gwSink.confirms.size
                    )
                }
                "gw_device_confirm" -> {
                    val c = gateway.deviceConfirm(parts[1], parts[2] != "0")
                    ok("status=" + (c?.status?.name ?: "none"))
                }
                "gw_app_confirm" -> {
                    val c = gateway.appConfirm(parts[1])
                    ok("status=" + c.status.name)
                }
                "gw_app_cancel" -> {
                    val c = gateway.appCancel(parts[1])
                    ok("status=" + c.status.name)
                }
                "gw_pump" -> {
                    val c = runBlocking { gateway.pump() }
                    ok(
                        "status=" + (c?.status?.name ?: "none"),
                        "result=" + (c?.result ?: "-"),
                        "calls=" + gwHttp.calls.size,
                        "queue=" + gateway.queueDepth()
                    )
                }
                "gw_retry" -> {
                    val c = gateway.retry(parts[1])
                    ok("status=" + c.status.name, "policy=" + c.policy.name)
                }
                "gw_link_drop" -> {
                    val cancelled = gateway.onLinkDropped()
                    ok("cancelled=" + cancelled.size, "queue=" + gateway.queueDepth())
                }
                "gw_tick" -> {
                    val expired = gateway.tick()
                    ok("expired=" + expired.size)
                }
                "gw_audit" -> {
                    val entries = gwStore.audit
                    ok(
                        "count=" + entries.size,
                        "actions=" + entries.joinToString(",") { it.action.name },
                        "outcomes=" + entries.joinToString(",") { it.outcome },
                        "requests=" + entries.mapNotNull { it.request }
                            .joinToString("|").ifEmpty { "-" }
                    )
                }
                "gw_calls" -> ok("calls=" + gwHttp.calls.size)
                "gw_state" -> ok(
                    "queue=" + gateway.queueDepth(),
                    "pending=" + gateway.pendingIds().size,
                    "commands=" + gwStore.commands.size,
                    "statuses=" + gwStore.commands.values.joinToString(",") { it.status.name },
                    "clock=" + gwClock
                )
                "gw_command" -> {
                    val c = gwStore.getCommand(parts[1])
                    ok("status=" + (c?.status?.name ?: "none"))
                }

                // ---- stt / cloud / tts
                "stt_reset" -> {
                    val cap = if (parts[1] == "streaming") SttCapability.STREAMING
                    else SttCapability.BATCH
                    sttTransport = ScriptedSttTransport(parts.getOrNull(2) ?: "hello world")
                    stt = OpenAiCompatibleSttAdapter(sttTransport, cap, scope)
                    ok("1")
                }
                "stt_start" -> {
                    runBlocking { stt.startSession() }
                    ok("1")
                }
                "stt_push" -> {
                    runBlocking { stt.pushAudio(unhex(parts[1])) }
                    ok("1")
                }
                "stt_end" -> {
                    val text = runBlocking { stt.endSession() }
                    ok("text=" + text, "batch_calls=" + sttTransport.batchCalls,
                        "stream=" + (if (sttTransport.streamOpened) "1" else "0"))
                }
                "cloud_base" -> {
                    cloudBase = parts[1]
                    cloud = CloudClient(cloudHttp, cloudSecrets, CloudConfig(cloudBase, "CLOUD_KEY"))
                    ok("1")
                }
                "cloud_chat" -> {
                    val text = runBlocking { cloud.chatCompletion(parts[1], parts[2]) }
                    ok("text=" + text, "calls=" + cloudHttp.calls.size)
                }
                "cloud_speech" -> {
                    val pcm = runBlocking { cloud.speech(parts[1]) }
                    ok("bytes=" + pcm.size, "pcm=" + hex(pcm))
                }
                "tts_play" -> {
                    ttsFrames.clear()
                    ttsControl.clear()
                    val r = tts.play(parts[1], unhex(parts[2]))
                    ok(
                        "chunks=" + r.chunks, "bytes=" + r.bytes,
                        "frames=" + ttsFrames.size,
                        "control=" + ttsControl.joinToString("|")
                    )
                }
                "quit" -> return
                else -> emit("err op")
            }
        } catch (e: Exception) {
            emit("err exception:" + (e.message ?: e.javaClass.simpleName))
        }
    }
}
