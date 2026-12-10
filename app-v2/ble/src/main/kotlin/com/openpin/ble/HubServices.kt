package com.openpin.ble

import android.content.Context
import com.openpin.archive.ArchiveRepository
import com.openpin.archive.CommandEntity
import com.openpin.archive.OpenPinDatabase
import com.openpin.archive.RoomGatewayStore
import com.openpin.archive.RoomSyncStore
import com.openpin.archive.SessionEntity
import com.openpin.archive.toModel
import com.openpin.protocol.HttpClient
import com.openpin.protocol.Op2Envelope
import com.openpin.protocol.PcmSink
import com.openpin.protocol.archive.ArchiveAnswer
import com.openpin.protocol.archive.ArchiveAnswerer
import com.openpin.protocol.audio.Adpcm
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
    val mcpConfig by lazy { McpConfigStore(context, cloudConfig) }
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
        SmartAnalysisService(archive, cloud, cloudConfig, scope)
    }

    val meetingCards get() = smart.cards
    val smartTasks get() = smart.tasks
    val smartMemories get() = smart.memories
    val dailyDigests get() = smart.digests
    val analyzing get() = smart.analyzing
    val smartErrors get() = smart.errors

    val mcpController by lazy {
        McpController(archive, mcpConfig, AndroidNetworkPolicy(context), scope)
    }
    val mcpState get() = mcpController.state
    val mcpCalls get() = mcpController.calls

    fun startMcp(): Boolean = mcpController.start()
    fun stopMcp() = mcpController.stop()
    fun rotateMcpToken() = mcpController.rotateToken()
    fun refreshMcpCalls() = mcpController.refreshCalls()
    fun setMcpPort(port: Int) = mcpConfig.setPort(port)
    fun mcpPort(): Int = mcpConfig.port
    fun maskedMcpToken(): String = mcpConfig.maskedToken()

    // ------------------------------------------------------------- speech
    @Volatile
    private var sttAdapter: SttAdapter? = null

    @Volatile
    private var speechSink: PcmSink? = null

    val stt: SttAdapter
        get() = sttAdapter ?: synchronized(this) {
            sttAdapter ?: buildStt().also { sttAdapter = it }
        }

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

    val pcmSink: PcmSink
        get() = speechSink ?: synchronized(this) {
            speechSink ?: buildPcmSink().also { speechSink = it }
        }

    private fun buildPcmSink(): PcmSink {
        val sttSink = SttPcmSink(
            adapter = stt,
            scope = scope,
            onTranscript = { result -> handleTranscript(result) },
            onError = { error ->
                _speechErrors.tryEmit(error.message ?: "Ошибка распознавания речи")
            },
            onCaptureStarted = { id, mode, trigger, startedAt ->
                _capture.value = CaptureState(id, mode, trigger, startedAt)
            },
            onCaptureEnded = { _, _ -> _capture.value = null },
        )
        return CaptureArchiveSink(
            delegate = sttSink,
            directory = audioDir,
            onSaved = { entity ->
                runBlocking { withContext(Dispatchers.IO) { mergeSession(entity) } }
                refreshSessions()
            },
            onError = { error ->
                _speechErrors.tryEmit(
                    "Не удалось сохранить аудио: " + (error.message ?: "ошибка файла")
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

    /** Rebuilds the speech path after the cloud settings change. */
    @Synchronized
    fun reloadSpeech() {
        val next = buildStt()
        sttAdapter = next
        val sink = buildPcmSink()
        speechSink = sink
        PinLinkManager.setPcmSink(sink)
        _cloudConfigured.value = cloudConfig.isConfigured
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
        withContext(Dispatchers.IO) {
            db.runInTransaction {
                mergeSession(
                    SessionEntity(
                        id = result.sessionId,
                        deviceId = null,
                        startedAtMs = result.startedAtMs,
                        endedAtMs = result.endedAtMs,
                        mode = result.mode,
                        trigger = result.trigger,
                        durationMs = result.endedAtMs - result.startedAtMs,
                        chunks = result.chunks,
                        storedOffline = result.storedOffline,
                        synced = true,
                        transcript = result.text,
                    )
                )
            }
            archive.saveTranscript(result.sessionId, result.text, result.startedAtMs)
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
        scope.launch { smart.analyze(sessionId) }
    }

    /** Manual structured analysis; the UI shows the analyzing flow. */
    suspend fun analyzeSession(sessionId: String, force: Boolean = false) =
        smart.analyze(sessionId, force)

    /** Builds the day recap for a local day range. */
    suspend fun generateDayRecap(dayKey: String, startMs: Long, endMs: Long) =
        smart.generateDigest(dayKey, startMs, endMs)

    fun toggleTask(id: String, done: Boolean) = smart.toggleTask(id, done)

    fun setMemoryStatus(id: String, status: String) = smart.setMemoryStatus(id, status)

    fun deleteMemory(id: String) = smart.deleteMemory(id)

    fun refreshSmart() = smart.refresh()

    fun setAutoAnalyze(enabled: Boolean) {
        cloudConfig.setAutoAnalyze(enabled)
    }

    fun autoAnalyze(): Boolean = cloudConfig.autoAnalyze

    private suspend fun routeCommand(result: PcmTranscript) {
        val endpoints = _endpoints.value.filter { it.enabled }
        if (endpoints.isEmpty()) {
            _speechErrors.emit("Команда распознана, но endpoint'ы не настроены")
            return
        }
        try {
            val router = TranscriptRouter { system, user -> cloud.chatCompletion(system, user) }
            val decision = router.route(result.text, endpoints)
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
                RouteKind.NOTE -> Unit
            }
        } catch (e: Exception) {
            val raw = e.message.orEmpty()
            val message = when {
                raw.contains("no API key", ignoreCase = true) ->
                    "Команда распознана, но облачный провайдер не настроен"
                else -> raw.ifBlank { "Не удалось разобрать команду" }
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
        cloudConfig.save(baseUrl, apiKey, chatModel, ttsModel, ttsVoice, sttModel)
        cloudConfig.setSttCapability(sttCapability)
        reloadSpeech()
    }

    fun forgetCloudKey() {
        cloudConfig.clearApiKey()
        _cloudConfigured.value = cloudConfig.isConfigured
    }

    /** Q&A over the local archive; optionally spoken on the pin. */
    suspend fun askArchive(question: String, speak: Boolean = true): ArchiveAnswer {
        val hits = withContext(Dispatchers.IO) { archive.search(question) }
        val answer = ArchiveAnswerer.answer(question, hits) { system, user ->
            cloud.chatCompletion(system, user)
        }
        _answers.value = answer
        if (speak && answer.text.isNotBlank() && cloudConfig.isConfigured) {
            speakText(answer.text, "answer")
        }
        return answer
    }

    /**
     * Transcribes a locally stored WAV that has no transcript yet. This is the
     * path for a capture made before a provider was configured and for audio
     * fetched from the pin's offline ring.
     */
    suspend fun transcribeSession(sessionId: String): String? = withContext(Dispatchers.IO) {
        val session = archive.session(sessionId) ?: return@withContext null
        val path = session.audioPath ?: return@withContext null
        val wav = runCatching { File(path).readBytes() }.getOrNull()
            ?: return@withContext null
        if (wav.size <= 44) return@withContext null
        try {
            val text = OkHttpSttTransport(cloudConfig, http)
                .transcribeBatch(wav, "ru")
                .trim()
            if (text.isEmpty()) return@withContext null
            archive.saveTranscript(sessionId, text, session.startedAtMs)
            _transcripts.emit(text)
            _sessions.value = archive.recentSessions()
            maybeAutoAnalyze(sessionId, session.mode)
            text
        } catch (e: Exception) {
            _speechErrors.tryEmit(
                "Не удалось распознать запись: " + (e.message ?: "провайдер недоступен")
            )
            null
        }
    }

    /** A short summary of one session, stored in the archive and full-text index. */
    suspend fun summarizeSession(sessionId: String): String? = withContext(Dispatchers.IO) {        val session = archive.session(sessionId) ?: return@withContext null
        val transcript = session.transcript?.takeIf { it.isNotBlank() } ?: return@withContext null
        try {
            val summary = cloud.chatCompletion(
                "Сделай краткое резюме записи по-русски: 3–5 пунктов, только факты из текста.",
                transcript.take(12_000),
            ).trim()
            if (summary.isEmpty()) return@withContext null
            archive.saveSummary(sessionId, summary, cloudConfig.chatModel)
            summary
        } catch (e: Exception) {
            _speechErrors.tryEmit(e.message ?: "Не удалось получить резюме")
            null
        }
    }

    // ---------------------------------------------------------------- tts
    private val ttsMutex = Mutex()

    private fun speakText(text: String, reason: String): Boolean {
        val clean = text.trim().take(300)
        if (clean.isEmpty()) return false
        if (!cloudConfig.isConfigured) {
            _speechErrors.tryEmit("Озвучка недоступна: настройте облачный провайдер")
            return false
        }
        scope.launch {
            ttsMutex.withLock {
                try {
                    val pcm = cloud.speech(clean)
                    tts.play(UUID.randomUUID().toString(), pcm, reason)
                } catch (e: Exception) {
                    _speechErrors.tryEmit(
                        "Озвучка не удалась: " + (e.message ?: "провайдер недоступен")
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

            override fun writeChunk(frame: ByteArray): Boolean =
                PinLinkManager.sendTtsFrame(frame)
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

    suspend fun deleteSession(id: String): Boolean = withContext(Dispatchers.IO) {
        val path = archive.deleteSession(id)
        path?.let { runCatching { File(it).delete() } }
        runCatching { File(syncPayloadDir, "$id.adpcm").delete() }
        _sessions.value = archive.recentSessions()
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
        cloudConfig.maskedNamedSecret(endpoint.auth?.tokenRef)

    // -------------------------------------------------------------- gateway
    private val _commands = MutableStateFlow<List<Command>>(emptyList())
    val commands: StateFlow<List<Command>> = _commands.asStateFlow()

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
                _speechErrors.tryEmit(e.message ?: "Не удалось подтвердить команду")
            }
        }
    }

    fun cancelCommand(id: String) {
        scope.launch {
            try {
                noteCommand(gateway.appCancel(id))
            } catch (e: Exception) {
                _speechErrors.tryEmit(e.message ?: "Не удалось отменить команду")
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
                _speechErrors.tryEmit(e.message ?: "Не удалось повторить команду")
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

                override fun onProgress(sessionId: String, received: Long, total: Long) {
                    _syncProgress.value = Triple(sessionId, received, total)
                }

                override fun onSynced(sessionId: String) {
                    val state = syncStore.load(sessionId)
                    val payload = syncStore.payload(sessionId)
                    _syncSessions.value = _syncSessions.value.filterNot {
                        it.sessionId == sessionId
                    }
                    _syncProgress.value = null
                    // Persist the WAV and the archive row before the pin is
                    // allowed to delete its copy. This is one short file write;
                    // losing a recording to an asynchronous race is worse.
                    runBlocking { archiveSyncedSession(sessionId, state, payload) }
                }

                override fun onCorrupt(sessionId: String) {
                    _syncSessions.value = _syncSessions.value.map {
                        if (it.sessionId == sessionId) it.copy(corrupt = true) else it
                    }
                    scope.launch { _syncAlerts.emit("Сессия $sessionId повреждена") }
                }

                override fun onError(code: String, message: String) {
                    scope.launch { _syncAlerts.emit("$code: $message") }
                }
            },
        )
    }

    fun requestOfflineList() {
        _syncSessions.value = emptyList()
        sync.requestList()
    }

    fun startSync(sessionId: String): Boolean = sync.startSession(sessionId)

    /** Saves a synced ADPCM session as a playable WAV and transcribes it. */
    private suspend fun archiveSyncedSession(
        sessionId: String,
        state: SyncSession?,
        adpcm: ByteArray,
    ) {
        if (adpcm.isEmpty()) return
        val pcm = Adpcm.decodeToPcm16Le(adpcm)
        val wav = Wav.wrap(pcm)
        val file = File(audioDir, "$sessionId.wav")
        withContext(Dispatchers.IO) { file.writeBytes(wav) }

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
        withContext(Dispatchers.IO) { db.sessionDao().upsert(entity) }
        refreshSessions()

        if (!cloudConfig.isConfigured) return
        scope.launch {
            try {
                val text = OkHttpSttTransport(cloudConfig, http)
                    .transcribeBatch(wav, "ru")
                    .trim()
                if (text.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        archive.saveTranscript(sessionId, text, entity.startedAtMs)
                    }
                    _transcripts.emit(text)
                    refreshSessions()
                    maybeAutoAnalyze(sessionId, "offline")
                }
            } catch (e: Exception) {
                _speechErrors.tryEmit(
                    "Офлайн-запись сохранена, но распознать её не удалось: " +
                        (e.message ?: "ошибка провайдера")
                )
            }
        }
    }

    // ---------------------------------------------------------------- init
    init {
        _cloudConfigured.value = cloudConfig.isConfigured
        val stored = endpointStore.load()
        gateway.setEndpoints(stored)
        _endpoints.value = stored
        refreshSessions()
        refreshCommands()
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
}
