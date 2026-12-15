package com.openpin.protocol

import java.util.UUID

/**
 * The link state machine over an abstract [GattTransport].
 *
 * Sequence, and why it is in this order:
 *  1. connect and discover - allowed on an unbonded link;
 *  2. request MTU 247 and the 2M PHY - link-layer, still allowed unbonded;
 *  3. bond - the pin only accepts a new bond while its pairing window is open,
 *     so a refused bond is reported as "hold the button and retry" rather than
 *     retried silently;
 *  4. enable the CCCDs on AA01..AA05 - every custom characteristic rejects
 *     access unless the link is bonded and encrypted;
 *  5. present the saved token in `hello`. Only provision a fresh pin on TOKEN_REQUIRED.
 *  6. wait for the status push the pin sends after handling `hello`.
 *
 * The pin publishes its own `hello` as soon as the link is usable, which can
 * be before the CCCDs are enabled, so this client never waits for it.
 */
class PinGattClient(
    private val transport: GattTransport,
    private val tokenProvider: () -> ByteArray?,
    sink: PcmSink = PcmSink.Noop,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : GattListener {

    enum class Phase {
        IDLE, CONNECTING, DISCOVERING, NEGOTIATING, BONDING, NOTIFY_SETUP,
        AUTHENTICATING, READY, DEGRADED, DISCONNECTED, FAILED
    }

    data class Snapshot(
        val phase: Phase,
        val address: String? = null,
        val mtu: Int = 0,
        val phyTx: Int = GattPhy.LE_1M,
        val phyRx: Int = GattPhy.LE_1M,
        val bonded: Boolean = false,
        val authed: Boolean = false,
        val notifyRateHz: Double = 0.0,
        val droppedFrames: Long = 0,
        val gapEvents: Long = 0,
        val chunks: Long = 0,
        val pcmBytes: Long = 0,
        val recording: Boolean = false,
        val captureSessionId: String? = null,
        val detail: String = "",
    )

    interface Listener {
        fun onSnapshot(snapshot: Snapshot) = Unit
        fun onStatus(status: Op2Status.Status) = Unit
        fun onEnvelope(envelope: Op2Envelope.Envelope) = Unit
        fun onSyncFrame(frame: Op2Sync.Parsed) = Unit

        /** The raw AA05 notification, for a consumer that verifies the CRC itself. */
        fun onSyncNotification(data: ByteArray) = Unit
        fun onDeviceInfo(manufacturer: String?, model: String?, firmware: String?) = Unit
        fun onBatteryLevel(percent: Int) = Unit
        fun onError(code: String, message: String) = Unit
    }

    var listener: Listener? = null

    /** The uplink that reassembles AA01 into PCM and feeds [sink]. */
    val audio = AudioUplink(sink)

    private var address: String? = null
    private var phase = Phase.IDLE
    private var mtu = 0
    private var phyTx = GattPhy.LE_1M
    private var phyRx = GattPhy.LE_1M
    private var bonded = false
    private var authed = false
    private var detail = ""

    private var mtuDone = false
    private var phyDone = false
    private var negotiationHandled = false
    private var bondRequested = false
    private var cccdPending = mutableListOf<UUID>()
    private var cccdDone = 0
    private var liveDictation: String? = null
    private var helloSent = false
    private var manufacturer: String? = null
    private var model: String? = null
    private var firmware: String? = null

    init {
        transport.listener = this
    }

    // ------------------------------------------------------------- commands
    fun connect(address: String) {
        mtu = 0
        phyTx = GattPhy.LE_1M
        phyRx = GattPhy.LE_1M
        manufacturer = null
        model = null
        firmware = null
        this.address = address
        bonded = transport.isBonded(address)
        authed = false
        helloSent = false
        liveDictation = null
        mtuDone = false
        phyDone = false
        negotiationHandled = false
        bondRequested = false
        cccdDone = 0
        cccdPending.clear()
        audio.disconnect()
        setPhase(Phase.CONNECTING, "connecting")
        if (!transport.connect(address, false)) {
            fail("CONNECT_FAILED", "the platform refused the connection")
        }
    }

    fun disconnect() {
        audio.disconnect()
        transport.disconnect()
        authed = false
        setPhase(Phase.DISCONNECTED, "disconnected by the user")
    }

    /** Send a control envelope on AA02. */
    fun sendControl(json: String): Boolean {
        if (phase == Phase.IDLE || phase == Phase.DISCONNECTED) return false
        return transport.writeCharacteristic(
            Op2Uuids.CONTROL, json.toByteArray(Charsets.UTF_8), GattWriteType.DEFAULT
        )
    }

    /** One 244-byte TTS chunk on AA03, write-without-response. */
    fun sendTtsChunk(seq: Int, flags: Int, pcm: ByteArray): Boolean {
        val payload = Op2Frame.build(seq, flags, pcm)
        return transport.writeCharacteristic(
            Op2Uuids.TTS, payload, GattWriteType.NO_RESPONSE
        )
    }

    /** Write the 32-byte app token to AA06. */
    fun writeToken(token: ByteArray): Boolean {
        if (token.size != Op2Token.BYTES) return false
        val ok = transport.writeCharacteristic(
            Op2Uuids.TOKEN, token, GattWriteType.DEFAULT
        )
        if (ok) {
            authed = false
            helloSent = false
            setPhase(Phase.AUTHENTICATING, "saving app token")
        }
        return ok
    }

    /** Provisioning JSON on AA07. */
    fun sendProvisioning(json: String): Boolean =
        transport.writeCharacteristic(
            Op2Uuids.PROVISION, json.toByteArray(Charsets.UTF_8), GattWriteType.DEFAULT
        )

    fun snapshot(): Snapshot = Snapshot(
        phase = phase, address = address, mtu = mtu, phyTx = phyTx, phyRx = phyRx,
        bonded = bonded, authed = authed, notifyRateHz = audio.notifyRateHz,
        droppedFrames = audio.droppedFrames, gapEvents = audio.gapEvents,
        chunks = audio.chunks, pcmBytes = audio.bytes,
        recording = audio.recording, captureSessionId = audio.sessionId,
        detail = detail,
    )

    // -------------------------------------------------------------- callbacks
    override fun onConnected() {
        setPhase(Phase.DISCOVERING, "discovering services")
        if (!transport.discoverServices()) {
            fail("DISCOVER_FAILED", "service discovery could not be started")
        }
    }

    override fun onDisconnected(status: Int) {
        audio.disconnect()
        val wasBonding = phase == Phase.BONDING
        bonded = false
        authed = false
        setPhase(Phase.DISCONNECTED, if (wasBonding) {
            "the pin dropped the link while bonding - hold the button to open " +
                "the pairing window and retry"
        } else {
            "disconnected (status $status)"
        })
        if (wasBonding) {
            listener?.onError(
                "PAIRING_REFUSED",
                "pairing was refused. Hold the pin's button until the LED " +
                    "blinks, then connect again."
            )
        }
    }

    override fun onServicesDiscovered(services: List<GattService>) {
        val svc = services.firstOrNull { it.uuid == Op2Uuids.SERVICE }
        if (svc == null) {
            fail("SERVICE_MISSING", "the pin does not expose the v2 service")
            return
        }
        val present = svc.characteristics.map { it.uuid }.toSet()
        val required = listOf(
            Op2Uuids.AUDIO, Op2Uuids.CONTROL, Op2Uuids.TTS, Op2Uuids.STATUS,
            Op2Uuids.SYNC, Op2Uuids.TOKEN, Op2Uuids.PROVISION,
        )
        val missing = required.filterNot { present.contains(it) }
        if (missing.isNotEmpty()) {
            fail("CHARACTERISTIC_MISSING", "missing $missing")
            return
        }
        setPhase(Phase.NEGOTIATING, "requesting MTU 247 and the 2M PHY")
        if (!transport.requestMtu(Op2Link.MTU_REQUIRED)) {
            fail("MTU_FAILED", "could not request the audio MTU")
            return
        }
        if (!transport.requestPhy(GattPhy.LE_2M, GattPhy.LE_2M)) {
            onPhyChanged(GattPhy.LE_1M, GattPhy.LE_1M, -1)
        }
    }

    override fun onMtuChanged(mtu: Int, status: Int) {
        this.mtu = mtu
        mtuDone = true
        if (status != 0) {
            detail = "MTU request failed (status $status)"
        }
        afterNegotiation()
    }

    override fun onPhyChanged(txPhy: Int, rxPhy: Int, status: Int) {
        phyTx = txPhy
        phyRx = rxPhy
        phyDone = true
        afterNegotiation()
    }

    private fun afterNegotiation() {
        // A real stack can deliver more than one MTU or PHY callback; the
        // sequence below must run exactly once per connection.
        if (phase != Phase.NEGOTIATING || !mtuDone || !phyDone || negotiationHandled) return
        negotiationHandled = true
        val addr = address ?: return
        if (bonded || transport.isBonded(addr)) {
            bonded = true
            startNotifySetup()
        } else {
            setPhase(Phase.BONDING, "bonding - hold the pin's button")
            bondRequested = true
            if (!transport.createBond(addr)) {
                fail("PAIRING_REFUSED", "the platform refused to start pairing")
            }
        }
    }

    override fun onBondStateChanged(bonded: Boolean) {
        this.bonded = bonded
        if (!bonded && phase == Phase.BONDING) {
            fail("PAIRING_REFUSED", "Hold the button for five seconds and retry")
        } else if (bonded && phase == Phase.BONDING) {
            startNotifySetup()
        }
    }

    private fun startNotifySetup() {
        cccdPending = Op2Uuids.NOTIFY_CHARACTERISTICS.toMutableList()
        cccdDone = 0
        setPhase(Phase.NOTIFY_SETUP, "enabling notifications")
        enableNextNotification()
    }

    private fun enableNextNotification() {
        val uuid = cccdPending[cccdDone]
        if (!transport.setNotification(uuid, true) ||
            !transport.writeDescriptor(uuid, Op2Uuids.CCCD, byteArrayOf(1, 0))) {
            fail("CCCD_FAILED", "could not subscribe to $uuid")
        }
    }

    override fun onDescriptorWritten(characteristic: UUID, status: Int) {
        if (phase != Phase.NOTIFY_SETUP || characteristic != cccdPending.getOrNull(cccdDone)) return
        if (status != 0) {
            fail("CCCD_FAILED", "could not enable notifications on $characteristic")
            return
        }
        cccdDone++
        if (cccdDone < cccdPending.size) return enableNextNotification()
        readDeviceInformation()
        startAuthentication()
    }

    private fun readDeviceInformation() {
        transport.readCharacteristic(Op2Uuids.DIS_MANUFACTURER)
        transport.readCharacteristic(Op2Uuids.DIS_MODEL)
        transport.readCharacteristic(Op2Uuids.DIS_FIRMWARE)
        transport.readCharacteristic(Op2Uuids.BATTERY_LEVEL)
    }

    private fun startAuthentication() {
        setPhase(Phase.AUTHENTICATING, "authenticating")
        sendHello()
    }

    private fun sendHello() {
        if (helloSent) return
        helloSent = true
        if (!sendControl(Op2Envelope.hello(tokenProvider(), deviceId = "android"))) {
            fail("WRITE_FAILED", "could not send hello")
        }
    }

    override fun onCharacteristicWritten(characteristic: UUID, status: Int) {
        if (status != 0) {
            if (phase == Phase.AUTHENTICATING) fail("WRITE_FAILED", "authentication write failed")
            else listener?.onError("WRITE_FAILED", "write to $characteristic failed")
        } else if (characteristic == Op2Uuids.TOKEN && phase == Phase.AUTHENTICATING) {
            sendHello()
        }
    }

    override fun onCharacteristicRead(characteristic: UUID, value: ByteArray, status: Int) {
        if (status != 0) return
        when (characteristic) {
            Op2Uuids.DIS_MANUFACTURER -> manufacturer = String(value, Charsets.UTF_8)
            Op2Uuids.DIS_MODEL -> model = String(value, Charsets.UTF_8)
            Op2Uuids.DIS_FIRMWARE -> firmware = String(value, Charsets.UTF_8)
            Op2Uuids.BATTERY_LEVEL ->
                if (value.isNotEmpty()) listener?.onBatteryLevel(value[0].toInt() and 0xFF)
        }
        if (characteristic == Op2Uuids.DIS_FIRMWARE) {
            listener?.onDeviceInfo(manufacturer, model, firmware)
        }
    }

    override fun onCharacteristicChanged(characteristic: UUID, value: ByteArray) {
        if (phase == Phase.DISCONNECTED) return
        when (characteristic) {
            Op2Uuids.AUDIO -> audio.onNotify(value, clock())
            Op2Uuids.CONTROL -> onControl(value)
            Op2Uuids.STATUS -> onStatusBytes(value)
            Op2Uuids.SYNC -> onSyncBytes(value)
        }
        publish()
    }

    private fun onControl(value: ByteArray) {
        val result = Op2Envelope.parse(value)
        val env = result.envelope
        if (env == null) {
            listener?.onError(result.error.name, "malformed control envelope")
            return
        }
        when (env.type) {
            Op2Envelope.Type.AUDIO_START -> {
                liveDictation = env.sessionId.takeIf { env.mode == "dictation" }
                audio.startSession(env.sessionId, env.mode, env.trigger)
            }
            Op2Envelope.Type.AUDIO_END -> {
                audio.endSession(env.sessionId, env.reason, env.storedOffline == true)
                // Dictation has no spoken reply, even without a cloud provider.
                val id = liveDictation
                if (id != null && id == env.sessionId && env.storedOffline != true && env.reason != "error") {
                    sendControl(Op2Envelope.ttsEnd(id))
                }
                liveDictation = null
            }
            Op2Envelope.Type.HELLO -> {
                // The pin's own hello: answer with hello_ack so it can apply
                // our session limit.
                val max = env.maxSessionS ?: DEFAULT_MAX_SESSION_S
                sendControl(Op2Envelope.helloAck(ok = true, maxSessionS = max))
            }
            Op2Envelope.Type.ERROR -> {
                val code = env.code ?: "ERROR"
                if (code == "TOKEN_REQUIRED") {
                    authed = false
                    detail = "the pin has no app token yet"
                } else if (code == "BAD_TOKEN") {
                    authed = false
                    setPhase(Phase.FAILED, "app token mismatch")
                }
                listener?.onError(code, env.text ?: "")
            }
            else -> Unit
        }
        listener?.onEnvelope(env)
    }

    private fun onStatusBytes(value: ByteArray) {
        val status = Op2Status.unpack(value) ?: return
        listener?.onStatus(status)
        if (phase == Phase.AUTHENTICATING && helloSent && status.bonded && status.authenticated) {
            authed = true
            val params = Op2Link.Params(mtu, Op2Link.DLE_OCTETS, phyTx == GattPhy.LE_2M)
            if (Op2Link.liveAudioPossible(params)) {
                setPhase(Phase.READY, "live audio available")
            } else {
                setPhase(
                    Phase.DEGRADED,
                    "link degraded (${Op2Link.reasonString(params)}) - the pin " +
                        "will buffer offline instead of streaming"
                )
                listener?.onError(
                    "LINK_DEGRADED",
                    "MTU $mtu / PHY ${if (phyTx == GattPhy.LE_2M) "2M" else "1M"} " +
                        "cannot carry live audio"
                )
            }
        }
    }

    private fun onSyncBytes(value: ByteArray) {
        listener?.onSyncNotification(value)
        val frame = Op2Sync.parse(value) ?: return
        listener?.onSyncFrame(frame)
    }

    // ----------------------------------------------------------------- state
    private fun setPhase(next: Phase, detail: String) {
        phase = next
        this.detail = detail
        publish()
    }

    private fun fail(code: String, message: String) {
        phase = Phase.FAILED
        detail = message
        publish()
        listener?.onError(code, message)
    }

    private fun publish() {
        listener?.onSnapshot(snapshot())
    }

    companion object {
        const val DEFAULT_MAX_SESSION_S = 60L
    }
}
