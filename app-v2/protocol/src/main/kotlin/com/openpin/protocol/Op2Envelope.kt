package com.openpin.protocol

import java.util.Locale

/**
 * The v:2 control envelopes on AA02, with the firmware's field rules.
 *
 * Every envelope is a JSON object with `"v":2` and a `"type"` string. The pin
 * owns `hello`, `audio_start`, `audio_end`, `command_confirm`, the
 * `offline_list` reply, `buffer_full`, `link_degraded` and `error`; the phone
 * owns `hello_ack`, `confirm_request`, `tts_start`, `tts_end`, the
 * `offline_list` request, `sync_request`, `sync_ack` and `delete_session`.
 *
 * Deviations from the written contract that the firmware implements and this
 * module therefore follows:
 *  - `hello` may carry `token` (64 hex chars) and must carry it once a token
 *    has been provisioned; it also publishes `low_battery_mv` and `refuse_mv`;
 *  - `offline_list` is paginated with `offset` / `next`;
 *  - `tts_end.ok` is optional — absent means a normal end.
 */
object Op2Envelope {

    const val PROTO_VERSION = 2
    const val MAX_ENVELOPE_BYTES = 1024
    const val TOKEN_BYTES = 32
    const val TOKEN_HEX_LEN = TOKEN_BYTES * 2
    const val ID_LEN = 40
    const val TEXT_LEN = 256
    const val SHORT_LEN = 32
    const val CTRL_MAX_BYTES = 244
    const val ERROR_MSG_MAX = 96

    enum class Type(val wire: String) {
        HELLO("hello"),
        HELLO_ACK("hello_ack"),
        AUDIO_START("audio_start"),
        AUDIO_END("audio_end"),
        COMMAND_CONFIRM("command_confirm"),
        CONFIRM_REQUEST("confirm_request"),
        TTS_START("tts_start"),
        TTS_END("tts_end"),
        OFFLINE_LIST("offline_list"),
        SYNC_REQUEST("sync_request"),
        SYNC_ACK("sync_ack"),
        DELETE_SESSION("delete_session"),
        BUFFER_FULL("buffer_full"),
        LINK_DEGRADED("link_degraded"),
        ERROR("error");

        companion object {
            fun fromWire(name: String): Type? = values().firstOrNull { it.wire == name }
        }
    }

    enum class ParseError {
        OK, BAD_JSON, TOO_LONG, BAD_VERSION, BAD_TYPE, BAD_FIELD
    }

    /** One offline session as listed by the pin. */
    data class SessionInfo(
        val sessionId: String,
        val codec: String,
        val bytes: Long,
        val durationMs: Long,
        val crc32: Long,
        val synced: Boolean,
    )

    data class Envelope(
        val type: Type,
        val sessionId: String? = null,
        val id: String? = null,
        val deviceId: String? = null,
        val text: String? = null,
        val reason: String? = null,
        val code: String? = null,
        val board: String? = null,
        val fw: String? = null,
        val mode: String? = null,
        val trigger: String? = null,
        val transport: String? = null,
        val action: String? = null,
        val oldestSession: String? = null,
        val offset: Long? = null,
        val next: Long? = null,
        val receivedBytes: Long? = null,
        val chunks: Long? = null,
        val durationMs: Long? = null,
        val timeoutS: Long? = null,
        val maxSessionS: Long? = null,
        val batteryMv: Long? = null,
        val bufferUsedPct: Long? = null,
        val usedPct: Long? = null,
        val lowBatteryMv: Long? = null,
        val refuseMv: Long? = null,
        val ok: Boolean? = null,
        val accepted: Boolean? = null,
        val crcOk: Boolean? = null,
        val storedOffline: Boolean? = null,
        val hasOk: Boolean = false,
        val token: ByteArray? = null,
        val sessions: List<SessionInfo>? = null,
    )

    // ------------------------------------------------------------ decoding
    class ParseResult(val error: ParseError, val envelope: Envelope?)

    fun parse(bytes: ByteArray): ParseResult = parse(String(bytes, Charsets.UTF_8))

    fun parse(json: String): ParseResult {
        if (json.isEmpty()) return ParseResult(ParseError.BAD_JSON, null)
        if (json.toByteArray(Charsets.UTF_8).size > MAX_ENVELOPE_BYTES) {
            return ParseResult(ParseError.TOO_LONG, null)
        }
        val root = try {
            Json.parse(json)
        } catch (e: JsonException) {
            return ParseResult(ParseError.BAD_JSON, null)
        }
        val obj = root.asObjectOrNull() ?: return ParseResult(ParseError.BAD_JSON, null)

        val v = obj.entries["v"]
        if (v == null || v.asLongOrNull() != PROTO_VERSION.toLong()) {
            return ParseResult(ParseError.BAD_VERSION, null)
        }
        val typeName = obj.entries["type"]?.asStringOrNull()
            ?: return ParseResult(ParseError.BAD_TYPE, null)
        val type = Type.fromWire(typeName) ?: return ParseResult(ParseError.BAD_TYPE, null)

        // Common optional fields, accepted on any type. A present field of the
        // wrong JSON type is always a protocol error, exactly like the firmware.
        val sessionId = str(obj, "session_id", max = ID_LEN) ?: return bad()
        val deviceId = str(obj, "device_id", max = ID_LEN) ?: return bad()
        val reason = str(obj, "reason", max = SHORT_LEN) ?: return bad()
        val code = str(obj, "code", max = SHORT_LEN) ?: return bad()
        val board = str(obj, "board", max = SHORT_LEN) ?: return bad()
        val fw = str(obj, "fw", max = SHORT_LEN) ?: return bad()

        var env = Envelope(
            type = type, sessionId = sessionId, deviceId = deviceId,
            reason = reason, code = code, board = board, fw = fw,
        )

        when (type) {
            Type.HELLO -> {
                val tok = obj.entries["token"]
                var token: ByteArray? = null
                if (tok != null) {
                    val s = tok.asStringOrNull() ?: return bad()
                    if (s.length != TOKEN_HEX_LEN) return bad()
                    token = Op2Token.hexDecode(s) ?: return bad()
                }
                val batteryMv = u32(obj, "battery_mv") ?: return bad()
                val bufferPct = u32(obj, "buffer_used_pct") ?: return bad()
                env = env.copy(
                    token = token,
                    batteryMv = batteryMv,
                    bufferUsedPct = bufferPct,
                    transport = str(obj, "transport"),
                    lowBatteryMv = u32(obj, "low_battery_mv"),
                    refuseMv = u32(obj, "refuse_mv"),
                )
            }

            Type.HELLO_ACK -> {
                val ok = bool(obj, "ok", required = true) ?: return bad()
                var maxSessionS: Long? = null
                val cfg = obj.entries["config"]
                if (cfg != null) {
                    val c = cfg.asObjectOrNull() ?: return bad()
                    maxSessionS = u32(c, "max_session_s") ?: return bad()
                }
                env = env.copy(ok = ok, maxSessionS = maxSessionS)
            }

            Type.AUDIO_START -> {
                val mode = str(obj, "mode") ?: return bad()
                val trigger = str(obj, "trigger") ?: return bad()
                env = env.copy(mode = mode, trigger = trigger)
            }

            Type.AUDIO_END -> {
                val chunks = u32(obj, "chunks") ?: return bad()
                val duration = u32(obj, "duration_ms") ?: return bad()
                val stored = bool(obj, "stored_offline", required = false)
                    ?: return bad()
                env = env.copy(chunks = chunks, durationMs = duration,
                    storedOffline = stored)
            }

            Type.COMMAND_CONFIRM -> {
                val id = str(obj, "command_id", required = true, max = ID_LEN) ?: return bad()
                val accepted = bool(obj, "accepted", required = true) ?: return bad()
                env = env.copy(id = id, accepted = accepted)
            }

            Type.CONFIRM_REQUEST -> {
                val id = str(obj, "command_id", required = true, max = ID_LEN) ?: return bad()
                val prompt = str(obj, "prompt_ru", max = TEXT_LEN) ?: return bad()
                val timeout = u32(obj, "timeout_s") ?: return bad()
                env = env.copy(id = id, text = prompt, timeoutS = timeout)
            }

            Type.TTS_START -> {
                val id = str(obj, "playback_id", required = true, max = ID_LEN) ?: return bad()
                val hasOk = obj.entries.containsKey("ok")
                val ok = if (hasOk) bool(obj, "ok", required = true) ?: return bad() else null
                env = env.copy(id = id, ok = ok, hasOk = hasOk)
            }

            Type.TTS_END -> {
                val id = str(obj, "playback_id", required = true, max = ID_LEN) ?: return bad()
                // "ok" is optional: an absent field means a normal end.
                val hasOk = obj.entries.containsKey("ok")
                val ok = if (hasOk) bool(obj, "ok", required = true) ?: return bad() else null
                env = env.copy(id = id, ok = ok, hasOk = hasOk)
            }

            Type.OFFLINE_LIST -> {
                var sessions: List<SessionInfo>? = null
                val arr = obj.entries["sessions"]
                if (arr != null) {
                    val a = arr.asArrayOrNull() ?: return bad()
                    sessions = a.items.map { item ->
                        val o = item.asObjectOrNull() ?: return bad()
                        SessionInfo(
                            sessionId = str(o, "session_id", required = true,
                                max = ID_LEN) ?: return bad(),
                            codec = str(o, "codec") ?: "",
                            bytes = u32(o, "bytes") ?: 0L,
                            durationMs = u32(o, "duration_ms") ?: 0L,
                            // required: the whole-session CRC check depends on
                            // it, so a missing or unreadable value is an error
                            // rather than a silent zero
                            crc32 = u32OrHex(o, "crc32", required = true)
                                ?: return bad(),
                            synced = bool(o, "synced", required = false) ?: false,
                        )
                    }
                }
                env = env.copy(
                    sessions = sessions,
                    offset = u32(obj, "offset") ?: return bad(),
                    next = u32(obj, "next") ?: return bad(),
                )
            }

            Type.SYNC_REQUEST -> {
                val sid = str(obj, "session_id", required = true, max = ID_LEN) ?: return bad()
                val offset = u32(obj, "offset", required = true) ?: return bad()
                env = env.copy(sessionId = sid, offset = offset)
            }

            Type.SYNC_ACK -> {
                val sid = str(obj, "session_id", required = true, max = ID_LEN) ?: return bad()
                val received = u32(obj, "received_bytes", required = true)
                    ?: return bad()
                val crcOk = bool(obj, "crc_ok", required = true) ?: return bad()
                env = env.copy(sessionId = sid, receivedBytes = received,
                    crcOk = crcOk)
            }

            Type.DELETE_SESSION -> {
                val sid = str(obj, "session_id", required = true, max = ID_LEN) ?: return bad()
                env = env.copy(sessionId = sid)
            }

            Type.BUFFER_FULL -> {
                val used = u32(obj, "used_pct") ?: return bad()
                env = env.copy(usedPct = used,
                    oldestSession = str(obj, "oldest_session"))
            }

            Type.LINK_DEGRADED -> {
                val r = str(obj, "reason", required = true, max = SHORT_LEN) ?: return bad()
                val action = str(obj, "action") ?: return bad()
                env = env.copy(reason = r, action = action)
            }

            Type.ERROR -> {
                val c = str(obj, "code", required = true, max = SHORT_LEN) ?: return bad()
                val msg = str(obj, "message", required = true, max = TEXT_LEN) ?: return bad()
                env = env.copy(code = c, text = msg)
            }
        }
        return ParseResult(ParseError.OK, env)
    }

    private fun bad() = ParseResult(ParseError.BAD_FIELD, null)

    private fun str(
        obj: JsonValue.Obj,
        key: String,
        required: Boolean = false,
        max: Int = TEXT_LEN,
    ): String? {
        val v = obj.entries[key] ?: return if (required) null else ""
        val s = v.asStringOrNull() ?: return null
        // The firmware copies into a fixed buffer and truncates; a long field
        // is therefore accepted, not rejected.
        return if (s.length > max) s.substring(0, max) else s
    }

    private fun u32(obj: JsonValue.Obj, key: String, required: Boolean = false): Long? {
        val v = obj.entries[key] ?: return if (required) null else 0L
        val n = v.asLongOrNull() ?: return null
        if (n < 0 || n > 4294967295L) return null
        return n
    }

    /**
     * A u32 that may arrive as a JSON number or, from a pin that predates the
     * numeric form, as an 8-hex-digit string. Anything else is an error.
     */
    private fun u32OrHex(obj: JsonValue.Obj, key: String, required: Boolean): Long? {
        val v = obj.entries[key] ?: return if (required) null else 0L
        val n = v.asLongOrNull()
        if (n != null) return if (n in 0L..4294967295L) n else null
        val text = v.asStringOrNull() ?: return null
        if (text.length != 8) return null
        if (!text.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }) return null
        val parsed = text.toLongOrNull(16) ?: return null
        return if (parsed in 0L..0xFFFFFFFFL) parsed else null
    }

    private fun bool(obj: JsonValue.Obj, key: String, required: Boolean): Boolean? {
        val v = obj.entries[key] ?: return if (required) null else false
        return v.asBoolOrNull()
    }

    // ------------------------------------------------------------ encoding
    private fun base(type: Type): LinkedHashMap<String, JsonValue> {
        val m = LinkedHashMap<String, JsonValue>()
        m["v"] = JsonValue.Num(PROTO_VERSION.toDouble())
        m["type"] = JsonValue.Str(type.wire)
        return m
    }

    private fun encode(m: Map<String, JsonValue>): String = Json.write(JsonValue.Obj(m))

    /** Phone -> pin hello. The token is required once the pin is provisioned. */
    fun hello(token: ByteArray?, deviceId: String = ""): String {
        val m = base(Type.HELLO)
        m["device_id"] = JsonValue.Str(deviceId)
        if (token != null) {
            require(token.size == TOKEN_BYTES) { "token must be $TOKEN_BYTES bytes" }
            m["token"] = JsonValue.Str(Op2Token.hexEncode(token))
        }
        return encode(m)
    }

    fun helloAck(ok: Boolean, maxSessionS: Long? = null): String {
        val m = base(Type.HELLO_ACK)
        m["ok"] = JsonValue.Bool(ok)
        if (maxSessionS != null) {
            val cfg = LinkedHashMap<String, JsonValue>()
            cfg["max_session_s"] = JsonValue.Num(maxSessionS.toDouble())
            m["config"] = JsonValue.Obj(cfg)
        }
        return encode(m)
    }

    fun confirmRequest(commandId: String, prompt: String, timeoutS: Long): String {
        val m = base(Type.CONFIRM_REQUEST)
        m["command_id"] = JsonValue.Str(commandId)
        m["prompt_ru"] = JsonValue.Str(prompt)
        m["timeout_s"] = JsonValue.Num(timeoutS.toDouble())
        return encode(m)
    }

    fun ttsStart(playbackId: String, reason: String = "reply"): String {
        val m = base(Type.TTS_START)
        m["playback_id"] = JsonValue.Str(playbackId)
        m["reason"] = JsonValue.Str(reason)
        return encode(m)
    }

    /** [ok] null omits the field, which the pin reads as a normal end. */
    fun ttsEnd(playbackId: String, ok: Boolean? = null): String {
        val m = base(Type.TTS_END)
        m["playback_id"] = JsonValue.Str(playbackId)
        if (ok != null) m["ok"] = JsonValue.Bool(ok)
        return encode(m)
    }

    fun offlineListRequest(offset: Long = 0): String {
        val m = base(Type.OFFLINE_LIST)
        m["offset"] = JsonValue.Num(offset.toDouble())
        return encode(m)
    }

    fun syncRequest(sessionId: String, offset: Long): String {
        val m = base(Type.SYNC_REQUEST)
        m["session_id"] = JsonValue.Str(sessionId)
        m["offset"] = JsonValue.Num(offset.toDouble())
        return encode(m)
    }

    fun syncAck(sessionId: String, receivedBytes: Long, crcOk: Boolean): String {
        val m = base(Type.SYNC_ACK)
        m["session_id"] = JsonValue.Str(sessionId)
        m["received_bytes"] = JsonValue.Num(receivedBytes.toDouble())
        m["crc_ok"] = JsonValue.Bool(crcOk)
        return encode(m)
    }

    fun deleteSession(sessionId: String): String {
        val m = base(Type.DELETE_SESSION)
        m["session_id"] = JsonValue.Str(sessionId)
        return encode(m)
    }

    /** Phone -> pin error report; the pin treats it as a pipeline failure. */
    fun error(code: String, message: String, sessionId: String? = null): String {
        val m = base(Type.ERROR)
        m["code"] = JsonValue.Str(code)
        m["message"] = JsonValue.Str(
            if (message.length > ERROR_MSG_MAX) message.substring(0, ERROR_MSG_MAX)
            else message
        )
        if (sessionId != null) m["session_id"] = JsonValue.Str(sessionId)
        return encode(m)
    }

    /** True when the envelope must fit a single notification. */
    fun fitsNotification(json: String): Boolean =
        json.toByteArray(Charsets.UTF_8).size <= CTRL_MAX_BYTES

    /** Short label for logs and the UI. */
    fun describe(e: Envelope): String = buildString {
        append(e.type.wire)
        e.sessionId?.takeIf { it.isNotEmpty() }?.let { append(" session=").append(it) }
        e.id?.takeIf { it.isNotEmpty() }?.let { append(" id=").append(it) }
        e.code?.takeIf { it.isNotEmpty() }?.let { append(" code=").append(it) }
        e.reason?.takeIf { it.isNotEmpty() }?.let { append(" reason=").append(it) }
    }

    /** Locale-independent hex helper used by the tests. */
    fun hex(bytes: ByteArray): String =
        bytes.joinToString("") { String.format(Locale.US, "%02x", it) }
}
