package com.openpin.ui.compose

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.openpin.archive.ChatMessageEntity
import com.openpin.archive.CommandDetail
import com.openpin.archive.DailyDigestEntity
import com.openpin.archive.MeetingCardEntity
import com.openpin.archive.MemoryEntity
import com.openpin.archive.SessionDetail
import com.openpin.archive.SessionEntity
import com.openpin.archive.TaskEntity
import com.openpin.ble.AppPrefs
import com.openpin.ble.CaptureState
import com.openpin.ble.ChatEntry
import com.openpin.ble.DiscoveredPin
import com.openpin.ble.HubServices
import com.openpin.ble.McpRuntimeState
import com.openpin.ble.PinLinkManager
import com.openpin.ble.PinScanner
import com.openpin.protocol.Op2Status
import com.openpin.protocol.PinGattClient
import com.openpin.protocol.gateway.Command
import com.openpin.protocol.gateway.Endpoint
import com.openpin.protocol.sync.SyncSession
import com.openpin.service.McpService
import com.openpin.ui.R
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

/** Provider fields the Settings screen edits. The key itself is never read back. */
data class ProviderSettings(
    val baseUrl: String,
    val chatModel: String,
    val ttsModel: String,
    val ttsVoice: String,
    val sttModel: String,
    val sttCapability: String,
    val configured: Boolean,
    val apiKeyRef: String,
)

/**
 * The single state holder for the Compose app. It projects the process-wide
 * link and hub flows and wraps every mutation; screens never touch the radio,
 * Room or the provider directly.
 */
class AppViewModel(app: Application) : AndroidViewModel(app) {

    init {
        PinLinkManager.init(app)
    }

    private val scanner = PinScanner(app)
    private var scanTimeout: kotlinx.coroutines.Job? = null
    private val hub: HubServices? get() = PinLinkManager.hub
    private val prefs = AppPrefs(app)

    private val _messages = MutableSharedFlow<UiNotice>(extraBufferCapacity = 32)
    val messages: SharedFlow<UiNotice> = _messages.asSharedFlow()

    private val _language = MutableStateFlow(prefs.language)
    val language: StateFlow<String> = _language.asStateFlow()

    private val _theme = MutableStateFlow(prefs.theme)
    val theme: StateFlow<String> = _theme.asStateFlow()

    // ------------------------------------------------------------- link state
    val snapshot: StateFlow<PinGattClient.Snapshot> = PinLinkManager.snapshot.sample(250)
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            PinLinkManager.snapshot.value,
        )

    val status: StateFlow<Op2Status.Status?> = PinLinkManager.status
    val deviceInfo = PinLinkManager.deviceInfo
    val battery: StateFlow<Int> = PinLinkManager.battery

    private val _tokenPresent = MutableStateFlow(PinLinkManager.hasToken())
    val tokenPresent: StateFlow<Boolean> = _tokenPresent.asStateFlow()

    private val _pins = MutableStateFlow<List<DiscoveredPin>>(emptyList())
    val pins: StateFlow<List<DiscoveredPin>> = _pins.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    // ------------------------------------------------------------- archive
    val sessions: StateFlow<List<SessionEntity>> =
        hub?.sessions ?: MutableStateFlow(emptyList())
    val cards: StateFlow<List<MeetingCardEntity>> =
        hub?.meetingCards ?: MutableStateFlow(emptyList())
    val tasks: StateFlow<List<TaskEntity>> =
        hub?.smartTasks ?: MutableStateFlow(emptyList())
    val memories: StateFlow<List<MemoryEntity>> =
        hub?.smartMemories ?: MutableStateFlow(emptyList())
    val digests: StateFlow<List<DailyDigestEntity>> =
        hub?.dailyDigests ?: MutableStateFlow(emptyList())
    val transcribing = hub?.transcribing ?: MutableStateFlow(emptySet<String>())
    val analyzing: StateFlow<Set<String>> =
        hub?.analyzing ?: MutableStateFlow(emptySet())
    val capture: StateFlow<CaptureState?> =
        hub?.capture ?: MutableStateFlow(null)
    val cloudConfigured: StateFlow<Boolean> =
        hub?.cloudConfigured ?: MutableStateFlow(false)

    val phoneSpeech = hub?.phoneSpeechState ?: MutableStateFlow(com.openpin.ble.PhoneSpeechState())

    private fun changeSpeech(action: (HubServices) -> Unit) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { action(checkNotNull(hub)) }
                _partial.value = ""
            } catch (e: IllegalStateException) {
                _messages.emit(UiNotice(getString(R.string.stt_busy), error = true))
            }
        }
    }

    suspend fun testPhoneSpeech(uri: android.net.Uri): String = withContext(Dispatchers.IO) {
        val app = getApplication<Application>()
        val wav = checkNotNull(app.contentResolver.openInputStream(uri)).use { input ->
            val bytes = java.io.ByteArrayOutputStream()
            val block = ByteArray(16384)
            while (true) {
                val n = input.read(block)
                if (n < 0) break
                require(bytes.size() + n <= 44 + 60 * 32000)
                bytes.write(block, 0, n)
            }
            bytes.toByteArray()
        }
        val start = android.os.SystemClock.elapsedRealtime()
        val text = checkNotNull(hub).testPhoneSpeech(wav)
        val elapsed = android.os.SystemClock.elapsedRealtime() - start
        app.getString(R.string.stt_test_result, (wav.size - 44) / 32000.0, elapsed / 1000.0,
            text.ifBlank { app.getString(R.string.stt_test_empty) })
    }

    fun selectPhoneSpeech(enabled: Boolean) = changeSpeech { it.selectPhoneSpeech(enabled) }
    fun installPhoneSpeech() = changeSpeech { it.installPhoneSpeech() }
    fun removePhoneSpeech() = changeSpeech { it.removePhoneSpeech() }
    fun cancelPhoneDownload() { hub?.cancelPhoneDownload() }

    private val _partial = MutableStateFlow("")
    val partial: StateFlow<String> = _partial.asStateFlow()

    private val _finalTranscript = MutableStateFlow("")
    val finalTranscript: StateFlow<String> = _finalTranscript.asStateFlow()

    // ------------------------------------------------------------- assistant
    val chatMessages: StateFlow<List<ChatEntry>> =
        hub?.chatMessages ?: MutableStateFlow(emptyList())
    val chatTyping: StateFlow<Boolean> =
        hub?.chatTyping ?: MutableStateFlow(false)

    // ------------------------------------------------------------- gateway
    val endpoints: StateFlow<List<Endpoint>> =
        hub?.endpoints ?: MutableStateFlow(emptyList())
    val commands: StateFlow<List<Command>> =
        hub?.commands ?: MutableStateFlow(emptyList())
    val commandsLoaded: StateFlow<Boolean> =
        hub?.commandsLoaded ?: MutableStateFlow(true)
    val pendingConfirm: StateFlow<Command?> =
        hub?.pendingConfirm ?: MutableStateFlow(null)
    val dryRun: StateFlow<Boolean> =
        hub?.dryRun ?: MutableStateFlow(false)

    // ------------------------------------------------------------- sync
    val listing: StateFlow<Boolean?> = hub?.listing ?: MutableStateFlow(false)
    val offlineRecordings = hub?.archive?.offline()
        ?: kotlinx.coroutines.flow.flowOf(emptyList<com.openpin.archive.OfflineRecording>())
    val syncSessions: StateFlow<List<SyncSession>> =
        hub?.syncSessions ?: MutableStateFlow(emptyList())
    val syncProgress: StateFlow<Triple<String, Long, Long>?> =
        hub?.syncProgress ?: MutableStateFlow(null)

    // ------------------------------------------------------------- MCP
    val mcpState: StateFlow<McpRuntimeState> =
        hub?.mcpState ?: MutableStateFlow(McpRuntimeState())
    val mcpCalls = hub?.mcpCalls ?: MutableStateFlow(emptyList())

    private val _asking = MutableStateFlow(false)
    val asking: StateFlow<Boolean> = _asking.asStateFlow()

    private var speechObserver: kotlinx.coroutines.Job? = null

    private fun observeSpeech() {
        speechObserver?.cancel()
        speechObserver = viewModelScope.launch {
            hub?.stt?.events?.collect { event ->
                when (event) {
                    is com.openpin.protocol.stt.SttEvent.Partial -> _partial.value = event.text
                    is com.openpin.protocol.stt.SttEvent.Final -> {
                        _finalTranscript.value = event.text
                        _partial.value = ""
                    }
                    is com.openpin.protocol.stt.SttEvent.Error ->
                        _messages.emit(UiNotice("STT: ${event.code}", error = true))
                    else -> Unit
                }
            }
        }
    }

    init {
        viewModelScope.launch {
            var previous = false
            snapshot.collect {
                if (previous != it.authed) _tokenPresent.value = PinLinkManager.hasToken()
                previous = it.authed
            }
        }
        viewModelScope.launch {
            capture.collect {
                if (it != null) {
                    _partial.value = ""
                    _finalTranscript.value = ""
                }
            }
        }
        viewModelScope.launch {
            PinLinkManager.errors.collect { (code, message) ->
                val text = when (code) {
                    "BAD_TOKEN" -> getString(R.string.pair_key_mismatch)
                    "PAIRING_REFUSED" -> getString(R.string.pair_hint)
                    "LINK_DEGRADED" -> getString(R.string.pair_degraded_body)
                    "CONNECT_FAILED", "WRITE_FAILED", "CCCD_FAILED" -> getString(R.string.pair_failed)
                    else -> "$code: $message"
                }
                _messages.emit(UiNotice(text, error = code != "LINK_DEGRADED"))
            }
        }
        observeSpeech()
        viewModelScope.launch {
            hub?.transcripts?.collect {
                _finalTranscript.value = it
                _partial.value = ""
            }
        }
        viewModelScope.launch {
            hub?.speechErrors?.collect { _messages.emit(UiNotice(it, error = true)) }
        }
        viewModelScope.launch {
            hub?.syncAlerts?.collect { _messages.emit(UiNotice(it, error = true)) }
        }
        viewModelScope.launch {
            hub?.smartErrors?.collect { _messages.emit(UiNotice(it, error = true)) }
        }
        viewModelScope.launch {
            hub?.chatErrors?.collect { _messages.emit(UiNotice(it, error = true)) }
        }
        hub?.refreshSessions()
        hub?.refreshSmart()
        hub?.refreshChat()
    }

    // ------------------------------------------------------------- navigation
    fun isWelcomeSeen(): Boolean = prefs.welcomeSeen

    fun completeWelcome() {
        prefs.welcomeSeen = true
    }

    fun hasToken(): Boolean = _tokenPresent.value

    // ------------------------------------------------------------- scanning
    fun startScan() {
        if (_scanning.value) return
        _pins.value = emptyList()
        _scanning.value = true
        scanTimeout?.cancel()
        scanTimeout = viewModelScope.launch {
            kotlinx.coroutines.delay(15_000)
            stopScan()
        }
        scanner.start(
            onResult = { pin ->
                val current = _pins.value
                _pins.value = if (current.none { it.address == pin.address }) current + pin
                    else current.map { if (it.address == pin.address) pin else it }
            },
            onError = {
                stopScan()
                _messages.tryEmit(UiNotice(getString(R.string.pair_failed), error = true))
            },
        )
    }

    fun stopScan() {
        scanTimeout?.cancel()
        scanner.stop()
        _scanning.value = false
    }

    fun bluetoothEnabled(): Boolean = scanner.isBluetoothEnabled

    fun connect(address: String) {
        stopScan()
        com.openpin.service.PinLinkService.connect(getApplication(), address)
    }

    fun disconnect() {
        com.openpin.service.PinLinkService.disconnect(getApplication())
    }

    fun forgetToken() {
        disconnect()
        PinLinkManager.clearToken()
        _tokenPresent.value = false
        _messages.tryEmit(UiNotice(getString(R.string.notice_token_forgotten)))
    }

    // ------------------------------------------------------------- archive
    suspend fun sessionDetail(id: String): SessionDetail? = withContext(Dispatchers.IO) {
        hub?.archive?.detail(id)
    }

    suspend fun memory(id: String): MemoryEntity? = withContext(Dispatchers.IO) {
        hub?.archive?.memory(id)
    }

    suspend fun commandDetail(id: String): CommandDetail? = withContext(Dispatchers.IO) {
        hub?.archive?.commandDetail(id)
    }

    fun recordings(query: String, limit: Int) = hub?.archive?.recordings(query, limit)
        ?: kotlinx.coroutines.flow.flowOf(emptyList<com.openpin.archive.RecordingPreview>())

    fun observeTranscript(id: String) = hub?.archive?.observeTranscript(id)
        ?: kotlinx.coroutines.flow.flowOf(null)

    fun analyze(sessionId: String, force: Boolean = false) {
        viewModelScope.launch {
            try {
                hub?.analyzeSession(sessionId, force)
            } catch (e: Exception) {
                _messages.emit(UiNotice(e.message ?: getString(R.string.notice_analysis_failed), error = true))
            }
        }
    }

    fun transcribe(sessionId: String) {
        viewModelScope.launch {
            val text = hub?.transcribeSession(sessionId)
            if (text == null) {
                _messages.emit(UiNotice(getString(R.string.notice_transcribe_failed), error = true))
            }
        }
    }

    suspend fun storage() = hub?.storage()

    fun exportRecording(id: String, uri: android.net.Uri, audio: Boolean) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val session = checkNotNull(hub?.archive?.session(id))
                    val resolver = getApplication<Application>().contentResolver
                    val input = if (audio) java.io.File(checkNotNull(session.audioPath)).inputStream()
                        else checkNotNull(session.transcript).byteInputStream()
                    input.use { source ->
                        checkNotNull(resolver.openOutputStream(uri, "wt")).use { source.copyTo(it) }
                    }
                    true
                } catch (_: Exception) { false }
            }
            _messages.emit(UiNotice(getString(if (ok) R.string.export_ok else R.string.export_failed), error = !ok))
        }
    }

    fun removeAudio(id: String, onRemoved: () -> Unit) {
        viewModelScope.launch {
            try {
                checkNotNull(hub).removeAudio(id)
                onRemoved()
                showMessage(getString(R.string.audio_removed))
            } catch (_: Exception) {
                _messages.emit(UiNotice(getString(R.string.audio_remove_failed), error = true))
            }
        }
    }

    fun deleteSession(id: String, onDeleted: () -> Unit) {
        viewModelScope.launch {
            try {
                hub?.deleteSession(id)
                _messages.emit(UiNotice(getString(R.string.notice_recording_deleted)))
                onDeleted()
            } catch (e: Exception) {
                _messages.emit(UiNotice(e.message ?: getString(R.string.notice_delete_failed), error = true))
            }
        }
    }

    fun toggleTask(id: String, done: Boolean) {
        hub?.toggleTask(id, done)
    }

    fun setMemoryStatus(id: String, status: String) {
        hub?.setMemoryStatus(id, status)
    }

    fun deleteMemory(id: String, onDeleted: () -> Unit) {
        viewModelScope.launch {
            hub?.deleteMemory(id)
            onDeleted()
        }
    }

    fun addMemory(text: String, kind: String, onSaved: () -> Unit) {
        if (hub?.addMemory(text, kind) == true) onSaved()
    }

    fun setMemoryReminder(id: String, atMs: Long?) {
        hub?.setMemoryReminder(id, atMs)
    }

    fun generateRecap(dayKey: String, startMs: Long, endMs: Long) {
        viewModelScope.launch {
            hub?.generateDayRecap(dayKey, startMs, endMs)
        }
    }

    fun requestNotificationsPermissionHint() {
        _messages.tryEmit(UiNotice(getString(R.string.notice_reminder_permission)))
    }

    // ------------------------------------------------------------- provider
    fun providerSettings(): ProviderSettings {
        val store = hub?.cloudConfig
        return ProviderSettings(
            baseUrl = store?.baseUrl.orEmpty(),
            chatModel = store?.chatModel ?: "gpt-4o-mini",
            ttsModel = store?.ttsModel ?: "tts-1",
            ttsVoice = store?.ttsVoice ?: "alloy",
            sttModel = store?.sttModel ?: "whisper-1",
            sttCapability = store?.sttCapability ?: "batch",
            configured = store?.isConfigured == true,
            apiKeyRef = store?.apiKeyRef.orEmpty(),
        )
    }

    /** Keystore decrypt happens off the main thread. */
    suspend fun maskedProviderKey(): String = withContext(Dispatchers.IO) {
        hub?.cloudConfig?.maskedKey().orEmpty()
    }

    fun saveProvider(
        baseUrl: String,
        apiKey: String,
        chatModel: String,
        ttsModel: String,
        ttsVoice: String,
        sttModel: String,
        sttCapability: String,
        onSaved: (String) -> Unit = {},
    ) {
        val store = hub?.cloudConfig ?: return
        val changed = store.baseUrl.trimEnd('/') != baseUrl.trim().trimEnd('/')
        if ((changed || !store.hasKey()) && apiKey.isBlank()) {
            _messages.tryEmit(UiNotice(getString(R.string.settings_key_required), error = true))
            return
        }
        viewModelScope.launch {
            try {
                val mask = withContext(Dispatchers.IO) {
                    check(!PinLinkManager.snapshot.value.recording)
                    checkNotNull(hub).saveCloudSettings(
                        baseUrl.trim(), apiKey.trim(), chatModel.trim(), ttsModel.trim(),
                        ttsVoice.trim(), sttModel.trim(), sttCapability,
                    )
                    store.maskedKey()
                }
                observeSpeech()
                onSaved(mask)
                _messages.emit(UiNotice(getString(R.string.notice_provider_saved)))
            } catch (e: Exception) {
                _messages.emit(UiNotice(getString(R.string.settings_save_failed), error = true))
            }
        }
    }

    fun forgetProviderKey() {
        hub?.forgetCloudKey()
        _messages.tryEmit(UiNotice(getString(R.string.notice_provider_key_removed)))
    }

    fun autoAnalyze(): Boolean = hub?.autoAnalyze() == true

    fun setAutoAnalyze(enabled: Boolean) {
        hub?.setAutoAnalyze(enabled)
    }

    fun analysisConsent(): Boolean = hub?.analysisConsent() == true

    fun analysisConsentAsked(): Boolean = hub?.analysisConsentAsked() == true

    fun setAnalysisConsent(granted: Boolean) {
        hub?.setAnalysisConsent(granted)
    }

    fun dismissAnalysisConsent() {
        hub?.dismissAnalysisConsent()
    }

    // ------------------------------------------------------------- language
    fun setLanguage(tag: String) {
        prefs.setLanguage(tag)
        _language.value = prefs.language
        hub?.setAppLanguage(prefs.language)
    }

    fun setTheme(value: String) {
        prefs.setTheme(value)
        _theme.value = prefs.theme
        hub?.setAppTheme(prefs.theme)
    }

    // ------------------------------------------------------------- assistant
    fun sendChat(text: String) {
        if (text.isBlank()) return
        hub?.sendChat(text)
    }

    fun clearChat() {
        hub?.clearChat()
    }

    fun askArchive(question: String) {
        if (question.isBlank()) return
        _asking.value = true
        viewModelScope.launch {
            try {
                hub?.askArchive(question)
            } catch (e: Exception) {
                _messages.emit(UiNotice(e.message ?: getString(R.string.notice_archive_error), error = true))
            } finally {
                _asking.value = false
            }
        }
    }

    // ------------------------------------------------------------- MCP
    fun startMcp() {
        McpService.start(getApplication())
    }

    fun stopMcp() {
        McpService.stop(getApplication())
    }

    fun rotateMcpToken() {
        val notice = getString(R.string.notice_mcp_token_rotated)
        viewModelScope.launch(Dispatchers.IO) {
            hub?.rotateMcpToken()
            _messages.tryEmit(UiNotice(notice))
        }
    }

    fun refreshMcpCalls() {
        hub?.refreshMcpCalls()
    }

    fun mcpEndpointUrl(): String? = hub?.mcpEndpointUrl()

    /** Keystore decrypt happens off the main thread. */
    suspend fun mcpSetupJson(): String? = withContext(Dispatchers.IO) {
        hub?.mcpSetupJson()
    }

    /** Keystore decrypt happens off the main thread. */
    suspend fun maskedSecret(ref: String?): String = withContext(Dispatchers.IO) {
        hub?.maskedSecret(ref).orEmpty()
    }

    // ------------------------------------------------------------- gateway
    fun saveEndpoint(endpoint: Endpoint, secret: String?, password: String?) {
        val notice = getString(R.string.notice_endpoint_saved)
        viewModelScope.launch(Dispatchers.IO) {
            hub?.saveEndpoint(endpoint, secret, password)
            _messages.tryEmit(UiNotice(notice))
        }
    }

    fun deleteEndpoint(id: String) {
        val notice = getString(R.string.notice_endpoint_deleted)
        viewModelScope.launch(Dispatchers.IO) {
            hub?.deleteEndpoint(id)
            _messages.tryEmit(UiNotice(notice))
        }
    }

    fun setEndpointEnabled(id: String, enabled: Boolean) {
        hub?.setEndpointEnabled(id, enabled)
    }

    fun endpoint(id: String?): Endpoint? = endpoints.value.firstOrNull { it.id == id }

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

    fun refreshCommands() {
        hub?.refreshCommands()
    }

    // ------------------------------------------------------------- sync
    fun requestOfflineList() {
        hub?.requestOfflineList()
    }

    fun startSync(sessionId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            if (runCatching { hub?.startSync(sessionId) }.getOrNull() != true) {
                _messages.emit(UiNotice(getString(R.string.notice_sync_failed), error = true))
            }
        }
    }

    // ------------------------------------------------------------- misc
    fun showMessage(text: String) {
        _messages.tryEmit(UiNotice(text))
    }

    fun message(id: Int): String = getString(id)

    private fun getString(id: Int): String = getApplication<Application>().getString(id)

    override fun onCleared() {
        scanner.stop()
        super.onCleared()
    }
}

data class UiNotice(val text: String, val error: Boolean = false)
