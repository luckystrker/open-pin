package com.openpin.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.openpin.ble.DiscoveredPin
import com.openpin.ble.PinLinkManager
import com.openpin.ble.PinScanner
import com.openpin.protocol.Op2Envelope
import com.openpin.protocol.Op2Status
import com.openpin.protocol.PinGattClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Screen state for the four panels: scan and pair, device status, capture and
 * link quality.
 *
 * The link itself lives in [PinLinkManager] so that the foreground service and
 * the screens observe the same source.
 */
class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val scanner = PinScanner(app)

    private val _pins = MutableStateFlow<List<DiscoveredPin>>(emptyList())
    val pins: StateFlow<List<DiscoveredPin>> = _pins.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _selected = MutableStateFlow<DiscoveredPin?>(null)
    val selected: StateFlow<DiscoveredPin?> = _selected.asStateFlow()

    private val _captureSession = MutableStateFlow<String?>(null)
    val captureSession: StateFlow<String?> = _captureSession.asStateFlow()

    private val _captureRecording = MutableStateFlow(false)
    val captureRecording: StateFlow<Boolean> = _captureRecording.asStateFlow()

    private val _chunks = MutableStateFlow(0L)
    val chunks: StateFlow<Long> = _chunks.asStateFlow()

    private val _bytes = MutableStateFlow(0L)
    val bytes: StateFlow<Long> = _bytes.asStateFlow()

    private val _lastError = MutableStateFlow<Pair<String, String>?>(null)
    val lastError: StateFlow<Pair<String, String>?> = _lastError.asStateFlow()

    val snapshot: StateFlow<PinGattClient.Snapshot> = PinLinkManager.snapshot
    val status: StateFlow<Op2Status.Status?> = PinLinkManager.status
    val deviceInfo = PinLinkManager.deviceInfo

    init {
        PinLinkManager.init(app)
    }

    fun startScan() {
        if (_scanning.value) return
        _pins.value = emptyList()
        _scanning.value = true
        scanner.start(
            onResult = { pin ->
                val current = _pins.value
                if (current.none { it.address == pin.address }) {
                    _pins.value = current + pin
                }
            },
            onError = { code ->
                _scanning.value = false
                _lastError.value = "SCAN" to "scan failed ($code)"
            }
        )
    }

    fun stopScan() {
        scanner.stop()
        _scanning.value = false
    }

    fun select(pin: DiscoveredPin) {
        _selected.value = pin
    }

    fun connectSelected() {
        val pin = _selected.value ?: return
        stopScan()
        PinLinkManager.connect(pin.address)
    }

    fun disconnect() {
        PinLinkManager.disconnect()
    }

    fun provisionToken() {
        PinLinkManager.provisionToken()
    }

    /** Called from the envelope stream so the capture panel follows the pin. */
    fun onEnvelope(envelope: Op2Envelope.Envelope) {
        when (envelope.type) {
            Op2Envelope.Type.AUDIO_START -> {
                _captureRecording.value = true
                _captureSession.value = envelope.sessionId
                _chunks.value = 0
                _bytes.value = 0
            }
            Op2Envelope.Type.AUDIO_END -> {
                _captureRecording.value = false
                _chunks.value = envelope.chunks ?: _chunks.value
            }
            else -> Unit
        }
    }

    fun onError(code: String, message: String) {
        _lastError.value = code to message
    }

    fun clearError() {
        _lastError.value = null
    }

    override fun onCleared() {
        scanner.stop()
        super.onCleared()
    }
}
