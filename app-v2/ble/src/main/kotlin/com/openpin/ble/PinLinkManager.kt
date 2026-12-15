package com.openpin.ble

import android.content.Context
import com.openpin.protocol.GattTransport
import com.openpin.protocol.Op2Envelope
import com.openpin.protocol.Op2Status
import com.openpin.protocol.Op2Sync
import com.openpin.protocol.Op2Token
import com.openpin.protocol.PinGattClient
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide owner of the pin link.
 *
 * The foreground service keeps the process alive and the UI observes these
 * flows, so the link survives a configuration change and the screens never
 * touch the radio directly.
 */
object PinLinkManager {

    private var client: PinGattClient? = null
    private var transport: GattTransport? = null
    private var provisioning = false
    private var tokenStore: TokenStore? = null

    /** The cloud, gateway, speech-to-text and sync services. */
    var hub: HubServices? = null
        private set

    private val _snapshot = MutableStateFlow(PinGattClient.Snapshot(PinGattClient.Phase.IDLE))
    val snapshot: StateFlow<PinGattClient.Snapshot> = _snapshot.asStateFlow()

    private val _status = MutableStateFlow<Op2Status.Status?>(null)
    val status: StateFlow<Op2Status.Status?> = _status.asStateFlow()

    private val _envelopes = MutableSharedFlow<Op2Envelope.Envelope>(extraBufferCapacity = 32)
    val envelopes: SharedFlow<Op2Envelope.Envelope> = _envelopes.asSharedFlow()

    private val _errors = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 32)
    val errors: SharedFlow<Pair<String, String>> = _errors.asSharedFlow()

    private val _deviceInfo =
        MutableStateFlow<Triple<String?, String?, String?>?>(null)
    val deviceInfo: StateFlow<Triple<String?, String?, String?>?> = _deviceInfo.asStateFlow()

    private val _battery = MutableStateFlow(-1)
    val battery: StateFlow<Int> = _battery.asStateFlow()

    val audio: com.openpin.protocol.AudioUplink?
        get() = client?.audio

    fun init(context: Context) {
        if (client != null) return
        val app = context.applicationContext
        val store = TokenStore(app)
        tokenStore = store
        val hubServices = HubServices(app)
        hub = hubServices
        val t = DemoMode.gattTransport() ?: AndroidGattTransport(app)
        transport = t
        val c = PinGattClient(t, { store.load() }, sink = hubServices.pcmSink)
        c.listener = object : PinGattClient.Listener {
            override fun onSnapshot(s: PinGattClient.Snapshot) {
                if (s.authed || s.phase == PinGattClient.Phase.CONNECTING) provisioning = false
                if (s.phase == PinGattClient.Phase.DISCONNECTED || s.phase == PinGattClient.Phase.CONNECTING) {
                    _status.value = null
                    _deviceInfo.value = null
                    _battery.value = -1
                }
                _snapshot.value = s
                if (s.phase == PinGattClient.Phase.DISCONNECTED) {
                    // a link drop cancels a voice confirmation; it is never
                    // dispatched automatically on reconnect
                    hubServices.scope.launch { hubServices.gateway.onLinkDropped() }
                    hubServices.syncDisconnected()
                }
            }

            override fun onStatus(status: Op2Status.Status) {
                _status.value = status
                _battery.value = status.batteryPct
            }

            override fun onEnvelope(envelope: Op2Envelope.Envelope) {
                _envelopes.tryEmit(envelope)
                when (envelope.type) {
                    Op2Envelope.Type.OFFLINE_LIST -> {
                        hubServices.receiveSync { onListReply(envelope) }
                        DemoMode.onOfflineList(hubServices)
                    }
                    Op2Envelope.Type.COMMAND_CONFIRM -> hubServices.onDeviceConfirm(
                        envelope.id.orEmpty(), envelope.accepted ?: false
                    )
                    else -> Unit
                }
            }

            override fun onSyncFrame(frame: Op2Sync.Parsed) {
                // the parsed frame is available for a future audio archive
            }

            override fun onSyncNotification(data: ByteArray) {
                hubServices.receiveSync { onBulkFrame(data) }
            }

            override fun onDeviceInfo(
                manufacturer: String?,
                model: String?,
                firmware: String?,
            ) {
                _deviceInfo.value = Triple(manufacturer, model, firmware)
            }

            override fun onBatteryLevel(percent: Int) {
                if (_status.value == null) _battery.value = percent
            }

            override fun onError(code: String, message: String) {
                if (code == "TOKEN_REQUIRED" && !provisioning && provisionToken() != null) return
                _errors.tryEmit(code to message)
            }
        }
        client = c
        DemoMode.prepare(hubServices)
    }

    fun connect(address: String) {
        client?.connect(address)
    }

    fun disconnect() {
        if (_snapshot.value.phase != PinGattClient.Phase.DISCONNECTED) client?.disconnect()
    }

    fun sendControl(json: String): Boolean = client?.sendControl(json) ?: false

    /** Replaces the speech sink after the cloud configuration changes. */
    fun setPcmSink(sink: com.openpin.protocol.PcmSink) {
        client?.audio?.sink = sink
    }

    fun sendTtsChunk(seq: Int, flags: Int, pcm: ByteArray): Boolean =
        client?.sendTtsChunk(seq, flags, pcm) ?: false

    /** A pre-framed 244-byte TTS chunk, used by the downlink helper. */
    fun sendTtsFrame(frame: ByteArray): Boolean =
        transport?.writeCharacteristic(
            com.openpin.protocol.Op2Uuids.TTS, frame,
            com.openpin.protocol.GattWriteType.NO_RESPONSE
        ) ?: false

    /** The 20-byte binary resume request on AA05. */
    fun sendResumeRequest(sessionId: ByteArray, offset: Long): Boolean =
        transport?.writeCharacteristic(
            com.openpin.protocol.Op2Uuids.SYNC,
            com.openpin.protocol.Op2Sync.resumeRequest(sessionId, offset),
            com.openpin.protocol.GattWriteType.DEFAULT
        ) ?: false

    /** Provision a fresh token: store it, write it to AA06 and re-authenticate. */
    fun provisionToken(): ByteArray? {
        val store = tokenStore ?: return null
        if (provisioning || snapshot.value.phase != PinGattClient.Phase.AUTHENTICATING) return null
        val token = runCatching {
            store.load() ?: ByteArray(Op2Token.BYTES).also {
                java.security.SecureRandom().nextBytes(it)
                store.store(it)
            }
        }.getOrNull() ?: return null
        provisioning = client?.writeToken(token) == true
        return token.takeIf { provisioning }
    }

    fun hasToken(): Boolean = tokenStore?.hasToken() ?: false

    fun clearToken() {
        tokenStore?.clear()
    }

    fun release() {
        client?.listener = null
        transport?.listener = null
        (transport as? AndroidGattTransport)?.release() ?: transport?.disconnect()
        hub?.close()
        hub = null
        transport = null
        client = null
        tokenStore = null
        _status.value = null
        _deviceInfo.value = null
        _battery.value = -1
        _snapshot.value = PinGattClient.Snapshot(PinGattClient.Phase.IDLE)
    }
}
