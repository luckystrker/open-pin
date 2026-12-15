package com.openpin.ble

import android.app.NotificationManager
import android.content.Context
import com.openpin.archive.ArchiveRepository
import com.openpin.archive.CommandEntity
import com.openpin.archive.MemoryEntity
import com.openpin.archive.OpenPinDatabase
import com.openpin.archive.RoomGatewayStore
import com.openpin.archive.RoomSyncStore
import com.openpin.archive.SessionEntity
import com.openpin.archive.toModel
import com.openpin.protocol.HttpClient
import com.openpin.protocol.Op2Envelope
import com.openpin.protocol.PcmSink
import com.openpin.protocol.archive.ArchiveAnswer
import com.openpin.protocol.archive.ArchiveAnswerStrings
import com.openpin.protocol.archive.ArchiveAnswerer
import com.openpin.protocol.audio.Adpcm
import com.openpin.protocol.reminder.ReminderRules
import com.openpin.protocol.cloud.CloudClient
import com.openpin.protocol.cloud.TtsDownlink
import com.openpin.protocol.cloud.TtsLink
import com.openpin.protocol.gateway.AgentGateway
import com.openpin.protocol.gateway.Command
import com.openpin.protocol.gateway.CommandStatus
import com.openpin.protocol.gateway.Endpoint
import com.openpin.protocol.gateway.GatewaySink
import com.openpin.protocol.gateway.RouteKind
import com.openpin.protocol.gateway.TranscriptRouter
import com.openpin.protocol.stt.OpenAiCompatibleSttAdapter
import com.openpin.protocol.stt.PcmTranscript
import com.openpin.protocol.stt.SttAdapter
import com.openpin.speech.SpeechRouter
import com.openpin.protocol.stt.SttCapability
import com.openpin.protocol.stt.SttPcmSink
import com.openpin.protocol.stt.Wav
import com.openpin.protocol.sync.SyncConsumer
import com.openpin.protocol.sync.SyncListener
import com.openpin.protocol.sync.SyncSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** The microphone state shown on the capture screen. */
data class CaptureState(
    val sessionId: String,
    val mode: String,
    val trigger: String,
    val startedAtMs: Long,
)

/**
 * The hub services the phone owns: the cloud client, speech-to-text, the agent
 * gateway, the archive and the offline-sync consumer.
 *
 * Everything here is built lazily from the process context so the link manager
 * stays usable when the archive or the cloud configuration is missing. The
 * screen layer only ever observes flows and calls the small methods below.
 */
class HubServices(private val context: Context) {

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val cloudConfig by lazy { CloudConfigStore(context) }
    val appPrefs by lazy { AppPrefs(context) }
    val mcpConfig by lazy { McpConfigStore(context, cloudConfig) }
    private val strings by lazy { BleStrings(context) }
    val http: HttpClient by lazy { DemoMode.httpClient() ?: OkHttpHttpClient() }
    private val db by lazy { OpenPinDatabase.get(context) }
    private val endpointStore by lazy { EndpointStore(context) }
    private val audioDir by lazy { File(context.filesDir, "archive").apply { mkdirs() } }
    private val syncPayloadDir by lazy {
        File(context.filesDir, "sync").apply { mkdirs() }
    }

    val archive: ArchiveRepository by lazy { ArchiveRepository(db) }

    val cloud: CloudClient by lazy {
        CloudClient(http, cloudConfig) { cloudConfig.config() }
    }

    val smart: SmartAnalysisService by lazy {
        SmartAnalysisService(
            archive,
            cloud,
            cloudConfig,
            scope,
            strings,
            language = { appPrefs.language },
        )
    }

    val reminders: ReminderScheduler by lazy { ReminderScheduler(context, archive) }

    val chat: ArchiveChatService by lazy {
        ArchiveChatService(
            archive = archive,
            cloud = cloud,
            config = cloudConfig,
            language = { appPrefs.language },
            strings = strings,
            scope = scope,
        )
    }

    val meetingCards get() = smart.cards
    val smartTasks get() = smart.tasks
    val smartMemories get() = smart.memories
    val dailyDigests get() = smart.digests
    private val _transcribing = MutableStateFlow<Set<String>>(emptySet())
    val transcribing = _transcribing.asStateFlow()

    @Synchronized
    private fun beginTranscription(id: String): Boolean {
        if (id in _transcribing.value) return false
        _transcribing.value += id
        return true
    }

    @Synchronized
    private fun endTranscription(id: String) {
        _transcribing.value -= id
    }

    val analyzing get() = smart.analyzing
    val smartErrors get() = smart.errors
    val chatMessages get() = chat.messages
    val chatTyping get() = chat.typing
    val chatErrors get() = chat.errors

    val mcpController by lazy {
        McpController(archive, mcpConfig, AndroidNetworkPolicy(context), scope, strings)
    }
    val mcpState get() = mcpController.state
    val mcpCalls get() = mcpController.calls

    fun startMcp(): Boolean = mcpController.start()
    fun stopMcp() = mcpController.stop()
    fun rotateMcpToken() = mcpController.rotateToken()
    fun refreshMcpCalls() = mcpController.refreshCalls()
    fun setMcpPort(port: Int) = mcpConfig.setPort(port)
    fun mcpPort(): Int = mcpConfig.port

    /**
     * The real setup snippet for the clipboard. The token is read here and
     * never exposed to a screen; the UI only shows [maskedMcpToken].
     */
    fun mcpSetupJson(): String? {
        val state = mcpState.value
        val host = state.host ?: return null
        val port = state.port
        val token = mcpConfig.token()
        if (token.isBlank()) return null
        return buildString {
            appendLine("{")
            appendLine("  \"mcpServers\": {")
            appendLine("    \"open-pin\": {")
            appendLine("      \"url\": \"http://$host:$port/mcp\",")
            appendLine("      \"headers\": { \"Authorization\": \"Bearer $token\" }")
            appendLine("    }")
            appendLine("  }")
            append('}')
        }
    }

    fun mcpEndpointUrl(): String? {
        val state = mcpState.value
        val host = state.host ?: return null
        return "http://$host:${state.port}/mcp"
    }

    // ------------------------------------------------------------- speech
    private val phoneSpeech = PhoneSpeech(
        context, scope, preferPhone = !cloudConfig.isConfigured && DemoMode.scenario == null
    )
    val phoneSpeechState get() = phoneSpeech.state
    private val router = SpeechRouter(
        scope,
        usePhone = { phoneSpeech.selected },
        phone = { phoneSpeech.engine },
        provider = ::buildStt,
        phoneFile = { wav, _ -> phoneSpeech.engine.transcribe(wav) },
        providerFile = { wav, lang -> OkHttpSttTransport(cloudConfig, http).transcribeBatch(wav, lang) },
    )
    val stt: SttAdapter get() = router

    private fun canTranscribe() = if (phoneSpeech.selected) phoneSpeechState.value.installed
        else cloudConfig.isConfigured || DemoMode.pins() != null

    private fun editSpeech(action: () -> Unit) = router.configure {
        check(_capture.value == null && !PinLinkManager.snapshot.value.recording)
        action()
    }

    suspend fun testPhoneSpeech(wav: ByteArray): String {
        check(phoneSpeechState.value.installed && _capture.value == null)
        return router.transcribe(wav, appPrefs.language, phoneOnly = true).text
    }

    fun selectPhoneSpeech(enabled: Boolean) = editSpeech { phoneSpeech.select(enabled) }
    fun installPhoneSpeech() = editSpeech { phoneSpeech.install() }
    fun cancelPhoneDownload() { phoneSpeech.cancel() }
    fun removePhoneSpeech() = editSpeech { phoneSpeech.remove() }

    private fun buildStt(): SttAdapter {
        val demo = DemoMode.sttTransport()
        val capability = if (demo != null || cloudConfig.sttCapability == "streaming") {
            SttCapability.STREAMING
        } else {
            SttCapability.BATCH
        }
        return OpenAiCompatibleSttAdapter(
            demo ?: OkHttpSttTransport(cloudConfig, http),
            capability,
            scope,
        )
    }

    val pcmSink: PcmSink by lazy { buildPcmSink() }

    private fun buildPcmSink(): PcmSink {
        val sttSink = SttPcmSink(
            adapter = stt,
            scope = scope,
            onTranscript = { result -> handleTranscript(result) },
            onError = { error ->
                _speechErrors.tryEmit(error.message ?: strings.get(R.string.ble_stt_error))
            },
            onCaptureStarted = { id, mode, trigger, startedAt ->
                _capture.value = CaptureState(id, mode, trigger, startedAt)
            },
            language = { appPrefs.language },
            canTranscribe = ::canTranscribe,
            onCommandSkipped = ::finishSilentCommand,
            onFinalizing = { id, active ->
                if (active) beginTranscription(id) else endTranscription(id)
            },
            onCaptureEnded = { _, _ -> _capture.value = null },
        )
        return CaptureArchiveSink(
            delegate = sttSink,
            directory = audioDir,
            onSaved = { entity ->
                runBlocking { withContext(Dispatchers.IO) { db.runInTransaction { mergeSession(entity) } } }
                refreshSessions()
            },
            onError = { error ->
                _speechErrors.tryEmit(
                    strings.get(R.string.ble_audio_save_failed, error.message ?: strings.get(R.string.ble_unknown_error))
                )
            },
        )
    }

    /** Inserts a session row without wiping a transcript or an audio path that
     * the other half of the pipeline has already written. */
    private fun mergeSession(incoming: SessionEntity) {
        val existing = db.sessionDao().byId(incoming.id)
        val row = if (existing == null) {
            incoming
        } else {
            existing.copy(
                transcript = incoming.transcript ?: existing.transcript,
                audioPath = incoming.audioPath ?: existing.audioPath,
                endedAtMs = incoming.endedAtMs ?: existing.endedAtMs,
                durationMs = maxOf(incoming.durationMs, existing.durationMs),
                chunks = maxOf(incoming.chunks, existing.chunks),
                storedOffline = incoming.storedOffline || existing.storedOffline,
                synced = incoming.synced || existing.synced,
            )
        }
        db.sessionDao().upsert(row)
    }

    private val _capture = MutableStateFlow<CaptureState?>(null)
    val capture: StateFlow<CaptureState?> = _capture.asStateFlow()

    private val _speechErrors = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val speechErrors: SharedFlow<String> = _speechErrors.asSharedFlow()

    private val _transcripts = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val transcripts: SharedFlow<String> = _transcripts.asSharedFlow()

    private val _answers = MutableStateFlow<ArchiveAnswer?>(null)
    val answers: StateFlow<ArchiveAnswer?> = _answers.asStateFlow()

    private val _cloudConfigured = MutableStateFlow(false)
    val cloudConfigured: StateFlow<Boolean> = _cloudConfigured.asStateFlow()

    /** The final transcript is archived, then a command-mode capture is routed. */
    private suspend fun handleTranscript(result: PcmTranscript) {
        val saved = withContext(Dispatchers.IO) {
            archive.saveTranscript(result.sessionId, result.text, result.startedAtMs, result.cues)
        }
        if (!saved) {
            if (result.mode == "command") finishSilentCommand(result.sessionId)
            return
        }
        _transcripts.emit(result.text)
        refreshSessions()
        if (result.mode == "command") {
            routeCommand(result)
        } else {
            maybeAutoAnalyze(result.sessionId, result.mode)
        }
    }

    private fun maybeAutoAnalyze(sessionId: String, mode: String) {
        if (mode == "command") return
        if (!cloudConfig.isConfigured || !cloudConfig.autoAnalyze) return
        if (!appPrefs.analysisConsent) return
        scope.launch { smart.analyze(sessionId) }
    }

    /** Manual structured analysis; the UI shows the analyzing flow. */
    suspend fun analyzeSession(sessionId: String, force: Boolean = false) =
        smart.analyze(sessionId, force)

    /** Builds the day recap for a local day range. */
    suspend fun generateDayRecap(dayKey: String, startMs: Long, endMs: Long) =
        smart.generateDigest(dayKey, startMs, endMs)

    fun toggleTask(id: String, done: Boolean) = smart.toggleTask(id, done)

    /**
     * The single place that keeps Room and AlarmManager in agreement. A saved
     * memory with a future time is armed; every other state clears the alarm,
     * any posted notification and the stale timestamp.
     */
    fun setMemoryStatus(id: String, status: String) {
        scope.launch(Dispatchers.IO) {
            val changed = memoryMutex.withLock {
                val now = System.currentTimeMillis()
                val updated = archive.updateMemory(id) { memory ->
                    if (status == "SAVED") {
                        memory.copy(
                            status = status,
                            remindAtMs = ReminderRules.normalize(memory.remindAtMs, now),
                        )
                    } else {
                        memory.copy(status = status, remindAtMs = null)
                    }
                }
                if (updated != null) {
                    reconcileAlarm(updated)
                }
                updated != null
            }
            if (changed) smart.refresh()
        }
    }

    fun deleteMemory(id: String) {
        scope.launch(Dispatchers.IO) {
            memoryMutex.withLock {
                reminders.clear(id)
                cancelReminderNotification(id)
                archive.deleteMemory(id)
            }
            smart.refresh()
        }
    }

    /** Saves a memory and (for a future time) arms the inexact alarm. */
    fun setMemoryReminder(id: String, atMs: Long?) {
        scope.launch(Dispatchers.IO) {
            val changed = memoryMutex.withLock {
                val now = System.currentTimeMillis()
                val remindAt = ReminderRules.normalize(atMs, now)
                val updated = archive.updateMemory(id) { memory ->
                    val status = if (memory.status == "SUGGESTED" && remindAt != null) {
                        "SAVED"
                    } else {
                        memory.status
                    }
                    memory.copy(
                        status = status,
                        remindAtMs = remindAt.takeIf { status == "SAVED" },
                    )
                }
                if (updated != null) {
                    reconcileAlarm(updated)
                }
                updated != null
            }
            if (changed) smart.refresh()
        }
    }

    /** Arms or clears both the alarm and any posted notification for one row. */
    private fun reconcileAlarm(memory: MemoryEntity) {
        if (memory.status == "SAVED" && memory.remindAtMs != null) {
            reminders.schedule(memory)
        } else {
            reminders.clear(memory.id)
            cancelReminderNotification(memory.id)
        }
    }

    fun addMemory(text: String, kind: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        val memory = MemoryEntity(
            id = UUID.randomUUID().toString(),
            text = clean.take(500),
            kind = if (kind in MEMORY_KINDS) kind else "fact",
            sourceSessionId = null,
            sourceQuote = null,
            status = "SAVED",
            remindAtMs = null,
            createdAtMs = System.currentTimeMillis(),
        )
        scope.launch(Dispatchers.IO) {
            archive.saveMemory(memory)
            smart.refresh()
        }
        return true
    }

    fun rescheduleReminders() {
        scope.launch(Dispatchers.IO) { reminders.rescheduleAll() }
    }

    fun cancelReminderNotification(memoryId: String) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancel(ReminderRules.requestCode(memoryId))
    }

    fun refreshSmart() = smart.refresh()

    fun setAutoAnalyze(enabled: Boolean) {
        cloudConfig.setAutoAnalyze(enabled)
    }

    fun autoAnalyze(): Boolean = cloudConfig.autoAnalyze

    fun analysisConsent(): Boolean = appPrefs.analysisConsent

    fun analysisConsentAsked(): Boolean = appPrefs.analysisConsentAsked

    fun setAnalysisConsent(granted: Boolean) {
        appPrefs.analysisConsent = granted
        appPrefs.analysisConsentAsked = true
        cloudConfig.setAutoAnalyze(granted)
    }

    fun dismissAnalysisConsent() {
        appPrefs.analysisConsentAsked = true
    }

    fun setAppLanguage(tag: String) {
        appPrefs.setLanguage(tag)
    }

    fun setAppTheme(value: String) {
        appPrefs.setTheme(value)
    }

    fun sendChat(question: String) {
        scope.launch { chat.send(question) }
    }

    fun clearChat() = chat.clear()

    fun refreshChat() = chat.refresh()

    private fun finishSilentCommand(id: String) {
        val link = PinLinkManager.snapshot.value
        if (link.authed && !link.recording && link.captureSessionId == id) {
            PinLinkManager.sendControl(Op2Envelope.ttsEnd(id))
        }
    }

    private suspend fun routeCommand(result: PcmTranscript) {
        fun stillCurrent(): Boolean = PinLinkManager.snapshot.value.let {
            it.authed && !it.recording && it.captureSessionId == result.sessionId
        }
        if (!stillCurrent()) return
        val endpoints = _endpoints.value.filter { it.enabled }
        if (endpoints.isEmpty()) {
            finishSilentCommand(result.sessionId)
            _speechErrors.emit(strings.get(R.string.ble_command_no_endpoints))
            return
        }
        try {
            val router = TranscriptRouter { system, user -> cloud.chatCompletion(system, user) }
            val decision = router.route(result.text, endpoints)
            if (!stillCurrent()) return
            when (decision.kind) {
                RouteKind.COMMAND -> {
                    val command = gateway.submit(
                        utterance = decision.utterance,
                        endpointId = decision.endpointId,
                        args = decision.args,
                        sessionId = result.sessionId,
                        transcript = result.text,
                        intent = "command",
                    )
                    noteCommand(command)
                }
                RouteKind.QUESTION -> askArchive(result.text, speak = true)
                RouteKind.NOTE -> finishSilentCommand(result.sessionId)
            }
        } catch (e: Exception) {
            finishSilentCommand(result.sessionId)
            val raw = e.message.orEmpty()
            val message = when {
                raw.contains("no API key", ignoreCase = true) ->
                    strings.get(R.string.ble_command_no_provider)
                else -> raw.ifBlank { strings.get(R.string.ble_command_parse_failed) }
            }
            _speechErrors.emit(message)
        }
    }

    // -------------------------------------------------------------- cloud
    fun saveCloudSettings(
        baseUrl: String,
        apiKey: String,
        chatModel: String,
        ttsModel: String,
        ttsVoice: String,
        sttModel: String,
        sttCapability: String,
    ) {
        editSpeech {
            cloudConfig.save(baseUrl, apiKey, chatModel, ttsModel, ttsVoice, sttModel)
            cloudConfig.setSttCapability(sttCapability)
            _cloudConfigured.value = cloudConfig.isConfigured
        }
    }

    fun forgetCloudKey() {
        cloudConfig.clearApiKey()
        _cloudConfigured.value = cloudConfig.isConfigured
    }

    /** Q&A over the local archive; optionally spoken on the pin. */
    suspend fun askArchive(question: String, speak: Boolean = true): ArchiveAnswer {
        val hits = withContext(Dispatchers.IO) {
            archive.search(question, excludeChat = true)
        }
        val answer = ArchiveAnswerer.answer(
            question = question,
            hits = hits,
            strings = answerStrings(),
            chat = { system, user -> cloud.chatCompletion(system, user) },
        )
        _answers.value = answer
        if (speak && answer.text.isNotBlank() && cloudConfig.isConfigured) {
            speakText(answer.text, "answer")
        }
        return answer
    }

    private fun answerStrings(): ArchiveAnswerStrings {
        val missing = strings.get(R.string.qa_provider_missing)
        return ArchiveAnswerStrings(
            systemPrompt = strings.get(R.string.qa_system_prompt),
            noHits = strings.get(R.string.qa_no_hits),
            emptyAnswerReason = strings.get(R.string.qa_empty_reason),
            failure = { reason, excerpt ->
                val friendly = when {
                    reason.contains("no API key", ignoreCase = true) ||
                        reason.contains("NO_API_KEY", ignoreCase = true) -> missing
                    else -> reason
                }
                strings.get(R.string.qa_failure, friendly, excerpt)
            },
        )
    }

    /**
     * Transcribes a locally stored WAV that has no transcript yet. This is the
     * path for a capture made before a provider was configured and for audio
     * fetched from the pin's offline ring.
     */
    suspend fun transcribeSession(sessionId: String): String? = withContext(Dispatchers.IO) {
        if (!beginTranscription(sessionId)) return@withContext null
        try {
            val session = archive.session(sessionId) ?: return@withContext null
            session.transcript?.takeIf { it.isNotBlank() }?.let { return@withContext it }
            val path = session.audioPath ?: return@withContext null
            val wav = File(path).readBytes()
            if (wav.size <= 44) return@withContext null
            val result = router.transcribe(wav, appPrefs.language)
            val text = result.text.trim()
            if (text.isEmpty()) return@withContext null
            if (!archive.saveTranscript(sessionId, text, session.startedAtMs, result.cues)) return@withContext null
            _transcripts.emit(text)
            _sessions.value = archive.recentSessions()
            maybeAutoAnalyze(sessionId, session.mode)
            text
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null // The caller displays a single retry notice.
        } finally {
            endTranscription(sessionId)
        }
    }

    /** A short summary of one session, stored in the archive and full-text index. */
    suspend fun summarizeSession(sessionId: String): String? = withContext(Dispatchers.IO) {        val session = archive.session(sessionId) ?: return@withContext null
        val transcript = session.transcript?.takeIf { it.isNotBlank() } ?: return@withContext null
        try {
            val summary = cloud.chatCompletion(
                strings.get(R.string.ble_summary_prompt),
                transcript.take(12_000),
            ).trim()
            if (summary.isEmpty()) return@withContext null
            archive.saveSummary(sessionId, summary, cloudConfig.chatModel)
            summary
        } catch (e: Exception) {
            _speechErrors.tryEmit(e.message ?: strings.get(R.string.ble_summary_failed))
            null
        }
    }

    // ---------------------------------------------------------------- tts
    private val ttsMutex = Mutex()
    private val memoryMutex = Mutex()

    private fun speakText(text: String, reason: String): Boolean {
        val clean = text.trim().take(300)
        if (clean.isEmpty()) return false
        if (!cloudConfig.isConfigured) {
            _speechErrors.tryEmit(strings.get(R.string.ble_tts_unavailable))
            return false
        }
        scope.launch {
            ttsMutex.withLock {
                try {
                    val pcm = TtsDownlink.from24kHz(cloud.speech(clean))
                    val result = tts.play(UUID.randomUUID().toString(), pcm, reason)
                    check(result.started && result.ended && result.bytes == pcm.size) { "Bluetooth" }
                } catch (e: Exception) {
                    _speechErrors.tryEmit(
                        strings.get(R.string.ble_tts_failed, e.message ?: strings.get(R.string.ble_unknown_error))
                    )
                }
            }
        }
        return true
    }

    fun speak(text: String, reason: String = "answer"): Boolean = speakText(text, reason)

    // ------------------------------------------------------------------ tts
    val tts: TtsDownlink by lazy {
        TtsDownlink(object : TtsLink {
            override fun sendControl(json: String): Boolean =
                PinLinkManager.sendControl(json)

            // This runs on Dispatchers.IO. Pace at the speaker clock instead
            // of dumping seconds of PCM into Android's BLE buffers at once.
            override fun writeChunk(frame: ByteArray): Boolean {
                if (!PinLinkManager.sendTtsFrame(frame)) return false
                java.util.concurrent.locks.LockSupport.parkNanos(7_500_000L)
                return true
            }
        })
    }

    // ------------------------------------------------------------- archive
    private val _sessions = MutableStateFlow<List<SessionEntity>>(emptyList())
    val sessions: StateFlow<List<SessionEntity>> = _sessions.asStateFlow()

    fun refreshSessions() {
        scope.launch {
            _sessions.value = withContext(Dispatchers.IO) { archive.recentSessions() }
        }
    }

    data class Storage(val audio: Long, val transfers: Long, val text: Long, val model: Long)

    suspend fun storage() = withContext(Dispatchers.IO) {
        fun size(dir: File) = dir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
        Storage(size(audioDir), size(syncPayloadDir), archive.textBytes(), phoneSpeech.modelBytes())
    }

    suspend fun removeAudio(id: String) = withContext(Dispatchers.IO) {
        db.runInTransaction {
            val row = checkNotNull(archive.session(id))
            check(!row.transcript.isNullOrBlank() && id !in transcribing.value &&
                _capture.value?.sessionId != id && _syncProgress.value?.first != id)
            val file = File(checkNotNull(row.audioPath)).canonicalFile
            check(file.parentFile == audioDir.canonicalFile && file.extension == "wav")
            db.sessionDao().upsert(row.copy(audioPath = null))
            check(file.delete())
        }
        _sessions.value = archive.recentSessions()
    }

    suspend fun deleteSession(id: String): Boolean = withContext(Dispatchers.IO) {
        val path = memoryMutex.withLock {
            val reminderIds = archive.memories(id).map { it.id }
            val deleted = archive.deleteSession(id)
            reminderIds.forEach {
                reminders.clear(it)
                cancelReminderNotification(it)
            }
            deleted
        }
        path?.let { runCatching { File(it).delete() } }
        runCatching { File(syncPayloadDir, "$id.adpcm").delete() }
        _sessions.value = archive.recentSessions()
        smart.refresh()
        true
    }

    // ------------------------------------------------------------ endpoints
    private val _endpoints = MutableStateFlow<List<Endpoint>>(emptyList())
    val endpoints: StateFlow<List<Endpoint>> = _endpoints.asStateFlow()

    fun setEndpoints(endpoints: List<Endpoint>) {
        gateway.setEndpoints(endpoints)
        endpointStore.save(endpoints)
        _endpoints.value = endpoints
    }

    /** Demo-only override: never persists the scripted endpoint list. */
    fun setDemoEndpoints(endpoints: List<Endpoint>) {
        gateway.setEndpoints(endpoints)
        _endpoints.value = endpoints
    }

    /**
     * Adds or replaces an endpoint and stores the supplied secret values under
     * Keystore-backed references. A blank secret keeps the existing one, so the
     * editor never has to show a token just to change a URL.
     */
    fun saveEndpoint(endpoint: Endpoint, secret: String?, password: String?) {
        val old = _endpoints.value.firstOrNull { it.id == endpoint.id }
        var ep = endpoint
        val auth = ep.auth
        if (auth == null || auth.type == com.openpin.protocol.gateway.AuthType.NONE) {
            old?.auth?.tokenRef?.let { cloudConfig.deleteNamedSecret(it) }
            old?.auth?.passwordRef?.let { cloudConfig.deleteNamedSecret(it) }
            ep = ep.copy(auth = null)
        } else {
            val tokenRef = auth.tokenRef?.takeIf { it.isNotBlank() }
                ?: "endpoint:${ep.id}:token"
            if (!secret.isNullOrEmpty()) cloudConfig.saveNamedSecret(tokenRef, secret)
            var passwordRef = auth.passwordRef?.takeIf { it.isNotBlank() }
            if (auth.type == com.openpin.protocol.gateway.AuthType.BASIC) {
                if (passwordRef == null) passwordRef = "endpoint:${ep.id}:password"
                if (!password.isNullOrEmpty()) {
                    cloudConfig.saveNamedSecret(passwordRef, password)
                }
            } else {
                old?.auth?.passwordRef?.let { cloudConfig.deleteNamedSecret(it) }
                passwordRef = null
            }
            ep = ep.copy(auth = auth.copy(tokenRef = tokenRef, passwordRef = passwordRef))
        }
        setEndpoints(_endpoints.value.filterNot { it.id == ep.id } + ep)
    }

    fun deleteEndpoint(id: String) {
        val old = _endpoints.value.firstOrNull { it.id == id } ?: return
        old.auth?.tokenRef?.let { cloudConfig.deleteNamedSecret(it) }
        old.auth?.passwordRef?.let { cloudConfig.deleteNamedSecret(it) }
        setEndpoints(_endpoints.value.filterNot { it.id == id })
    }

    fun setEndpointEnabled(id: String, enabled: Boolean) {
        setEndpoints(_endpoints.value.map {
            if (it.id == id) it.copy(enabled = enabled) else it
        })
    }

    fun maskedEndpointSecret(endpoint: Endpoint): String =
        when (endpoint.auth?.type) {
            com.openpin.protocol.gateway.AuthType.BASIC ->
                cloudConfig.maskedNamedSecret(endpoint.auth?.passwordRef)
            else ->
                cloudConfig.maskedNamedSecret(endpoint.auth?.tokenRef)
        }

    /** Mask for a write-only endpoint secret reference. */
    fun maskedSecret(ref: String?): String = cloudConfig.maskedNamedSecret(ref)

    // -------------------------------------------------------------- gateway
    private val _commands = MutableStateFlow<List<Command>>(emptyList())
    val commands: StateFlow<List<Command>> = _commands.asStateFlow()

    private val _commandsLoaded = MutableStateFlow(false)
    val commandsLoaded: StateFlow<Boolean> = _commandsLoaded.asStateFlow()

    private val _pendingConfirm = MutableStateFlow<Command?>(null)
    val pendingConfirm: StateFlow<Command?> = _pendingConfirm.asStateFlow()

    private val _dryRun = MutableStateFlow(false)
    val dryRun = _dryRun.asStateFlow()

    private fun noteCommand(command: Command) {
        _commands.value = (_commands.value.filterNot { it.id == command.id } + command)
            .sortedByDescending { it.createdAtMs }
    }

    fun refreshCommands() {
        scope.launch {
            _commands.value = withContext(Dispatchers.IO) {
                archive.recentCommands().map { it.toModel() }
            }
            _commandsLoaded.value = true
        }
    }

    val gateway: AgentGateway by lazy {
        AgentGateway(
            http = http,
            secrets = cloudConfig,
            store = RoomGatewayStore(db),
            sink = object : GatewaySink {
                override fun sendConfirmRequest(
                    commandId: String,
                    prompt: String,
                    timeoutS: Int,
                ): Boolean = PinLinkManager.sendControl(
                    Op2Envelope.confirmRequest(commandId, prompt, timeoutS.toLong())
                )

                override fun speak(text: String, reason: String): Boolean =
                    speakText(text, reason)

                override fun onCommandUpdated(command: Command) {
                    noteCommand(command)
                    _pendingConfirm.value =
                        if (command.status == CommandStatus.PENDING_CONFIRM) command else null
                }
            },
        )
    }

    fun setDryRun(enabled: Boolean) {
        gateway.dryRun = enabled
        _dryRun.value = enabled
    }

    fun confirmCommand(id: String) {
        scope.launch {
            try {
                val command = gateway.appConfirm(id)
                noteCommand(command)
                gateway.pump()
            } catch (e: Exception) {
                _speechErrors.tryEmit(e.message ?: strings.get(R.string.ble_confirm_failed))
            }
        }
    }

    fun cancelCommand(id: String) {
        scope.launch {
            try {
                noteCommand(gateway.appCancel(id))
            } catch (e: Exception) {
                _speechErrors.tryEmit(e.message ?: strings.get(R.string.ble_cancel_failed))
            }
        }
    }

    fun retryCommand(id: String) {
        scope.launch {
            try {
                val command = gateway.retry(id)
                noteCommand(command)
                gateway.pump()
            } catch (e: Exception) {
                _speechErrors.tryEmit(e.message ?: strings.get(R.string.ble_retry_failed))
            }
        }
    }

    /** The pin's button decision; the only accept path for a voice policy. */
    fun onDeviceConfirm(commandId: String, accepted: Boolean) {
        gateway.deviceConfirm(commandId, accepted)
    }

    // ---------------------------------------------------------------- sync
    private val syncStore by lazy { RoomSyncStore(db, syncPayloadDir) }

    private val _syncSessions = MutableStateFlow<List<SyncSession>>(emptyList())
    val syncSessions: StateFlow<List<SyncSession>> = _syncSessions.asStateFlow()

    private val _syncProgress = MutableStateFlow<Triple<String, Long, Long>?>(null)
    val syncProgress: StateFlow<Triple<String, Long, Long>?> = _syncProgress.asStateFlow()

    // True while paging, false once loaded, null when the user can retry.
    private val _listing = MutableStateFlow<Boolean?>(false)
    val listing = _listing.asStateFlow()
    private var watchdog: kotlinx.coroutines.Job? = null

    private fun watchSync() {
        watchdog?.cancel()
        watchdog = scope.launch {
            delay(15_000)
            sync.onDisconnect()
            _listing.value = null
            _syncProgress.value = null
        }
    }

    fun receiveSync(operation: SyncConsumer.() -> Unit) {
        try {
            sync.operation()
        } catch (_: Exception) {
            // Room or file errors must never crash the Bluetooth callback.
            // No ACK is sent. The next list request reloads the durable offset.
            syncDisconnected()
            _listing.value = null
        }
    }

    fun syncDisconnected() {
        watchdog?.cancel()
        sync.onDisconnect()
        _syncProgress.value = null
        _syncSessions.value = emptyList()
        _listing.value = false
    }

    private val _syncAlerts = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val syncAlerts: SharedFlow<String> = _syncAlerts.asSharedFlow()

    val sync: SyncConsumer by lazy {
        SyncConsumer(
            link = object : com.openpin.protocol.sync.SyncLink {
                override fun sendControl(json: String): Boolean =
                    PinLinkManager.sendControl(json)

                override fun sendResumeRequest(sessionId: ByteArray, offset: Long): Boolean =
                    PinLinkManager.sendResumeRequest(sessionId, offset)
            },
            store = syncStore,
            listener = object : SyncListener {
                override fun onListed(sessions: List<SyncSession>) {
                    watchSync()
                    val known = _syncSessions.value.associateBy { it.sessionId }
                    val merged = sessions.map { incoming ->
                        val old = known[incoming.sessionId]
                        if (old != null) incoming.copy(
                            offset = maxOf(old.offset, incoming.offset),
                            failures = old.failures,
                            corrupt = old.corrupt,
                        ) else incoming
                    }
                    _syncSessions.value = (_syncSessions.value + merged)
                        .distinctBy { it.sessionId }
                }

                override fun onListComplete() {
                    watchdog?.cancel()
                    _listing.value = false
                }

                override fun onProgress(sessionId: String, received: Long, total: Long) {
                    watchSync()
                    _syncProgress.value = Triple(sessionId, received, total)
                }

                override fun onSynced(sessionId: String) {
                    val state = syncStore.load(sessionId)
                    val payload = syncStore.payload(sessionId)
                    runBlocking { archiveSyncedSession(sessionId, state, payload) }
                    _syncSessions.value = _syncSessions.value.filterNot {
                        it.sessionId == sessionId
                    }
                    watchdog?.cancel()
                    _syncProgress.value = null
                }

                override fun onCorrupt(sessionId: String) {
                    _syncSessions.value = _syncSessions.value.map {
                        if (it.sessionId == sessionId) it.copy(corrupt = true) else it
                    }
                    scope.launch {
                        _syncAlerts.emit(strings.get(R.string.ble_sync_corrupt, sessionId))
                    }
                }

                override fun onError(code: String, message: String) {
                    if (code in setOf("LINK", "CORRUPT", "ARCHIVE", "IO")) {
                        watchdog?.cancel()
                        _syncProgress.value = null
                        _listing.value = if (code == "CORRUPT") false else null
                    }
                    scope.launch { _syncAlerts.emit("$code: $message") }
                }
            },
        )
    }

    fun requestOfflineList() {
        if (_syncProgress.value != null || _listing.value == true) return
        _listing.value = true
        _syncSessions.value = emptyList()
        watchSync()
        sync.requestList()
    }

    fun startSync(sessionId: String): Boolean {
        if (_listing.value != false || !PinLinkManager.snapshot.value.authed) return false
        val row = _syncSessions.value.firstOrNull { it.sessionId == sessionId } ?: return false
        if (!_syncProgress.compareAndSet(null, Triple(sessionId, if (row.corrupt) 0L else row.offset, row.bytes))) return false
        watchSync()
        val started = runCatching {
            if (row.corrupt) sync.retryCorrupt(sessionId) else sync.startSession(sessionId)
        }.getOrDefault(false)
        if (started) {
            if (row.corrupt) _syncSessions.value = _syncSessions.value.map {
                if (it.sessionId == sessionId) it.copy(offset = 0, failures = 0, corrupt = false) else it
            }
            return true
        }
        watchdog?.cancel()
        _syncProgress.value = null
        return false
    }

    /** Saves a synced ADPCM session as a playable WAV and transcribes it. */
    private suspend fun archiveSyncedSession(
        sessionId: String,
        state: SyncSession?,
        adpcm: ByteArray,
    ) {
        require(adpcm.isNotEmpty())
        val pcm = Adpcm.decodeToPcm16Le(adpcm)
        val wav = Wav.wrap(pcm)
        val file = File(audioDir, "$sessionId.wav")
        withContext(Dispatchers.IO) {
            val tmp = File(audioDir, "$sessionId.wav.tmp")
            tmp.outputStream().use { it.write(wav); it.fd.sync() }
            check(tmp.renameTo(file)) { "Failed to commit recording" }
        }

        val duration = state?.durationMs?.takeIf { it > 0 }
            ?: (pcm.size / 32L) // 32 000 B/s = 32 bytes per millisecond
        val ended = System.currentTimeMillis()
        val entity = SessionEntity(
            id = sessionId,
            deviceId = null,
            startedAtMs = ended - duration,
            endedAtMs = ended,
            mode = "offline",
            trigger = "sync",
            durationMs = duration,
            chunks = pcm.size / 240L,
            storedOffline = true,
            synced = true,
            transcript = null,
            audioPath = file.absolutePath,
        )
        withContext(Dispatchers.IO) { db.runInTransaction { mergeSession(entity) } }
        refreshSessions()

        // A previous ACK may have been lost. Do not send the same audio twice.
        if (!canTranscribe() || !archive.session(sessionId)?.transcript.isNullOrBlank() ||
            !beginTranscription(sessionId)) return
        scope.launch {
            try {
                val result = router.transcribe(wav, appPrefs.language)
                val text = result.text.trim()
                if (text.isNotEmpty()) {
                    val saved = withContext(Dispatchers.IO) {
                        archive.saveTranscript(sessionId, text, entity.startedAtMs, result.cues)
                    }
                    if (!saved) return@launch
                    _transcripts.emit(text)
                    refreshSessions()
                    maybeAutoAnalyze(sessionId, "offline")
                }
            } catch (e: Exception) {
                _speechErrors.tryEmit(
                    strings.get(
                        R.string.ble_offline_transcribe_failed,
                        e.message ?: strings.get(R.string.ble_unknown_error),
                    )
                )
            } finally {
                endTranscription(sessionId)
            }
        }
    }

    // ---------------------------------------------------------------- init
    init {
        _cloudConfigured.value = cloudConfig.isConfigured
        if (!appPrefs.analysisConsent && cloudConfig.autoAnalyze) {
            cloudConfig.setAutoAnalyze(false)
        }
        val stored = endpointStore.load()
        gateway.setEndpoints(stored)
        _endpoints.value = stored
        refreshSessions()
        refreshCommands()
        scope.launch {
            // Recover alarms lost to a force-stop or an OEM task cleaner.
            withContext(Dispatchers.IO) { reminders.rescheduleAll() }
        }
        scope.launch {
            while (isActive) {
                delay(1_000)
                runCatching { gateway.tick() }
            }
        }
    }

    fun close() {
        scope.cancel()
    }

    companion object {
        val MEMORY_KINDS = setOf("fact", "promise", "decision", "idea", "contact", "date")
    }
}
