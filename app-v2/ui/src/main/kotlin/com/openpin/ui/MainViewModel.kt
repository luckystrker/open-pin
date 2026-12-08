package com.openpin.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.openpin.archive.SessionDetail
import com.openpin.archive.SessionEntity
import com.openpin.ble.CaptureState
import com.openpin.ble.CloudConfigStore
import com.openpin.ble.DiscoveredPin
import com.openpin.ble.HubServices
import com.openpin.ble.PinLinkManager
import com.openpin.ble.PinScanner
import com.openpin.protocol.Op2Status
import com.openpin.protocol.PinGattClient
import com.openpin.protocol.archive.ArchiveAnswer
import com.openpin.protocol.gateway.Command
import com.openpin.protocol.gateway.Endpoint
import com.openpin.protocol.sync.SyncSession
import com.openpin.service.PinLinkService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class UiMessage(val text: String, val error: Boolean = false)

data class CloudSettings(
    val baseUrl: String,
    val chatModel: String,
    val ttsModel: String,
    val ttsVoice: String,
    val sttModel: String,
    val sttCapability: String,
    val maskedKey: String,
    val configured: Boolean,
    val apiKeyRef: String,
)

/**
 * The single screen state for all five tabs. The link and the hub live in
 * process-wide objects; this class only projects their flows and wraps the
 * calls that change them.
 */
class MainViewModel(app: Application) : AndroidViewModel(app) {

    init {
        // Must run before the flow properties below so a demo-mode release and
        // rebuild does not leave the screen observing dead fallback flows.
        PinLinkManager.init(app)
    }

    private val scanner = PinScanner(app)

    private val hub: HubServices? get() = PinLinkManager.hub

    private val _pins = MutableStateFlow<List<DiscoveredPin>>(emptyList())
    val pins: StateFlow<List<DiscoveredPin>> = _pins.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _selected = MutableStateFlow<DiscoveredPin?>(null)
    val selected: StateFlow<DiscoveredPin?> = _selected.asStateFlow()

    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 32)
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    private val _asking = MutableStateFlow(false)
    val asking: StateFlow<Boolean> = _asking.asStateFlow()

    private val _summarizing = MutableStateFlow(false)
    val summarizing: StateFlow<Boolean> = _summarizing.asStateFlow()

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    val snapshot: StateFlow<PinGattClient.Snapshot> = PinLinkManager.snapshot.sample(250)
        .stateIn(viewModelScope, SharingStarted.Eagerly, PinLinkManager.snapshot.value)

    val status: StateFlow<Op2Status.Status?> = PinLinkManager.status
    val deviceInfo = PinLinkManager.deviceInfo
    val battery: StateFlow<Int> = PinLinkManager.battery

    private val _partial = MutableStateFlow("")
    val partial: StateFlow<String> = _partial.asStateFlow()

    private val _finalTranscript = MutableStateFlow("")
    val finalTranscript: StateFlow<String> = _finalTranscript.asStateFlow()

    val sessions: StateFlow<List<SessionEntity>> =
        hub?.sessions ?: MutableStateFlow(emptyList())
    val answer: StateFlow<ArchiveAnswer?> =
        hub?.answers ?: MutableStateFlow(null)
    val capture: StateFlow<CaptureState?> =
        hub?.capture ?: MutableStateFlow(null)
    val endpoints: StateFlow<List<Endpoint>> =
        hub?.endpoints ?: MutableStateFlow(emptyList())
    val commands: StateFlow<List<Command>> =
        hub?.commands ?: MutableStateFlow(emptyList())
    val pendingConfirm: StateFlow<Command?> =
        hub?.pendingConfirm ?: MutableStateFlow(null)
    val dryRun: StateFlow<Boolean> =
        hub?.dryRun ?: MutableStateFlow(false)
    val cloudConfigured: StateFlow<Boolean> =
        hub?.cloudConfigured ?: MutableStateFlow(false)
    val syncSessions: StateFlow<List<SyncSession>> =
        hub?.syncSessions ?: MutableStateFlow(emptyList())
    val syncProgress: StateFlow<Triple<String, Long, Long>?> =
        hub?.syncProgress ?: MutableStateFlow(null)

    init {
        viewModelScope.launch {
            PinLinkManager.errors.collect { (code, message) ->
                _messages.emit(UiMessage("$code: $message", error = true))
            }
        }
        viewModelScope.launch {
            hub?.stt?.events?.collect { event ->
                when (event) {
                    is com.openpin.protocol.stt.SttEvent.Partial -> _partial.value = event.text
                    is com.openpin.protocol.stt.SttEvent.Final -> onTranscript(event.text)
                    is com.openpin.protocol.stt.SttEvent.Error ->
                        _messages.emit(UiMessage("STT: ${event.code}", error = true))
                    else -> Unit
                }
            }
        }
        viewModelScope.launch {
            hub?.transcripts?.collect { onTranscript(it) }
        }
        viewModelScope.launch {
            hub?.speechErrors?.collect { _messages.emit(UiMessage(it, error = true)) }
        }
        viewModelScope.launch {
            hub?.syncAlerts?.collect { _messages.emit(UiMessage(it, error = true)) }
        }
        hub?.refreshSessions()
    }

    // ------------------------------------------------------------- scanning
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
                _messages.tryEmit(UiMessage("SCAN: $code", error = true))
            },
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
        PinLinkService.connect(getApplication(), pin.address)
    }

    fun disconnect() {
        PinLinkService.disconnect(getApplication())
        PinLinkManager.disconnect()
    }

    fun provisionToken() {
        val token = PinLinkManager.provisionToken()
        if (token == null) {
            _messages.tryEmit(UiMessage("Токен не выдан: нет связи с пином", error = true))
        } else {
            _messages.tryEmit(UiMessage(getApplication<Application>().getString(R.string.token_provisioned)))
        }
    }

    fun forgetToken() {
        PinLinkManager.clearToken()
        _messages.tryEmit(UiMessage(getApplication<Application>().getString(R.string.token_forgotten)))
    }

    fun hasToken(): Boolean = PinLinkManager.hasToken()

    // -------------------------------------------------------------- archive
    fun askArchive(question: String) {
        if (question.isBlank()) return
        _asking.value = true
        viewModelScope.launch {
            try {
                val services = hub ?: return@launch
                services.askArchive(question)
            } catch (e: Exception) {
                _messages.emit(UiMessage(e.message ?: "Ошибка архива", error = true))
            } finally {
                _asking.value = false
            }
        }
    }

    suspend fun sessionDetail(id: String): SessionDetail? = withContext(Dispatchers.IO) {
        hub?.archive?.detail(id)
    }

    suspend fun summarizeSession(id: String): String? {
        _summarizing.value = true
        return try {
            withContext(Dispatchers.IO) { hub?.summarizeSession(id) }
        } catch (e: Exception) {
            _messages.emit(UiMessage(e.message ?: "Ошибка резюме", error = true))
            null
        } finally {
            _summarizing.value = false
        }
    }

    suspend fun transcribeSession(id: String): String? = withContext(Dispatchers.IO) {
        hub?.transcribeSession(id)
    }

    fun deleteSession(id: String) {
        viewModelScope.launch {
            try {
                hub?.deleteSession(id)
                _messages.emit(UiMessage(getApplication<Application>().getString(R.string.session_deleted)))
            } catch (e: Exception) {
                _messages.emit(UiMessage(e.message ?: "Не удалось удалить", error = true))
            }
        }
    }

    // ------------------------------------------------------------- endpoints
    fun saveEndpoint(endpoint: Endpoint, secret: String?, password: String?) {
        hub?.saveEndpoint(endpoint, secret, password)
        _messages.tryEmit(UiMessage(getApplication<Application>().getString(R.string.endpoint_saved)))
    }

    fun deleteEndpoint(id: String) {
        hub?.deleteEndpoint(id)
        _messages.tryEmit(UiMessage(getApplication<Application>().getString(R.string.endpoint_deleted)))
    }

    fun setEndpointEnabled(id: String, enabled: Boolean) {
        hub?.setEndpointEnabled(id, enabled)
    }

    fun maskedSecret(endpoint: Endpoint): String =
        hub?.maskedEndpointSecret(endpoint).orEmpty()

    fun endpoint(id: String?): Endpoint? = endpoints.value.firstOrNull { it.id == id }

    suspend fun commandDetail(id: String): com.openpin.archive.CommandDetail? =
        withContext(Dispatchers.IO) { hub?.archive?.commandDetail(id) }

    // --------------------------------------------------------------- gateway
    fun setDryRun(enabled: Boolean) {
        hub?.setDryRun(enabled)
    }

    fun confirmPending() {
        pendingConfirm.value?.let { hub?.confirmCommand(it.id) }
    }

    fun cancelPending() {
        pendingConfirm.value?.let { hub?.cancelCommand(it.id) }
    }

    fun retryCommand(id: String) {
        hub?.retryCommand(id)
    }

    // ------------------------------------------------------------------ sync
    fun requestOfflineList() {
        hub?.requestOfflineList()
    }

    fun startSync(sessionId: String) {
        if (hub?.startSync(sessionId) != true) {
            _messages.tryEmit(UiMessage("Не удалось начать скачивание", error = true))
        }
    }

    // ----------------------------------------------------------------- cloud
    fun cloudSettings(): CloudSettings {
        val store: CloudConfigStore? = hub?.cloudConfig
        return CloudSettings(
            baseUrl = store?.baseUrl.orEmpty(),
            chatModel = store?.chatModel ?: "gpt-4o-mini",
            ttsModel = store?.ttsModel ?: "tts-1",
            ttsVoice = store?.ttsVoice ?: "alloy",
            sttModel = store?.sttModel ?: "whisper-1",
            sttCapability = store?.sttCapability ?: "batch",
            maskedKey = store?.maskedKey().orEmpty(),
            configured = store?.isConfigured == true,
            apiKeyRef = store?.apiKeyRef.orEmpty(),
        )
    }

    fun saveCloudSettings(
        baseUrl: String,
        apiKey: String,
        chatModel: String,
        ttsModel: String,
        ttsVoice: String,
        sttModel: String,
        sttCapability: String,
    ) {
        val services = hub ?: return
        services.saveCloudSettings(
            baseUrl, apiKey, chatModel, ttsModel, ttsVoice, sttModel, sttCapability
        )
        _messages.tryEmit(UiMessage(getApplication<Application>().getString(R.string.cloud_saved)))
    }

    fun forgetCloudKey() {
        hub?.forgetCloudKey()
        _messages.tryEmit(
            UiMessage(getApplication<Application>().getString(R.string.cloud_key_forgotten))
        )
    }

    fun onTranscript(text: String) {
        _finalTranscript.value = text
        _partial.value = ""
    }

    fun refreshArchive() {
        hub?.refreshSessions()
    }

    override fun onCleared() {
        scanner.stop()
        super.onCleared()
    }
}
