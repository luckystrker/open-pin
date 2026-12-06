package com.openpin.ble

import android.content.Context
import com.openpin.archive.OpenPinDatabase
import com.openpin.archive.RoomGatewayStore
import com.openpin.archive.RoomSyncStore
import com.openpin.protocol.HttpClient
import com.openpin.protocol.Op2Envelope
import com.openpin.protocol.PcmSink
import com.openpin.protocol.cloud.CloudClient
import com.openpin.protocol.cloud.TtsDownlink
import com.openpin.protocol.cloud.TtsLink
import com.openpin.protocol.gateway.AgentGateway
import com.openpin.protocol.gateway.Command
import com.openpin.protocol.gateway.GatewaySink
import com.openpin.protocol.stt.OpenAiCompatibleSttAdapter
import com.openpin.protocol.stt.SttAdapter
import com.openpin.protocol.stt.SttCapability
import com.openpin.protocol.sync.SyncConsumer
import com.openpin.protocol.sync.SyncListener
import com.openpin.protocol.sync.SyncSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The hub services the phone owns: the cloud client, the speech-to-text
 * adapter, the agent gateway and the offline-sync consumer.
 *
 * They are built lazily from the process context so the link manager stays
 * usable when the archive or the cloud configuration is missing.
 */
class HubServices(private val context: Context) {

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val cloudConfig by lazy { CloudConfigStore(context) }
    val http: HttpClient by lazy { OkHttpHttpClient() }
    private val db by lazy { OpenPinDatabase.get(context) }

    val cloud: CloudClient by lazy { CloudClient(http, cloudConfig, cloudConfig.config()) }

    val stt: SttAdapter by lazy {
        val capability = if (cloudConfig.sttCapability == "streaming") {
            SttCapability.STREAMING
        } else {
            SttCapability.BATCH
        }
        OpenAiCompatibleSttAdapter(OkHttpSttTransport(cloudConfig, http), capability, scope)
    }

    /** Feeds the reassembled PCM into the speech-to-text adapter. */
    val pcmSink: PcmSink = object : PcmSink {
        override fun onPcm(pcm: ByteArray) {
            scope.launch { runCatching { stt.pushAudio(pcm) } }
        }

        override fun onGap(lostFrames: Long) = Unit

        override fun onSessionStart(sessionId: String?) {
            scope.launch { runCatching { stt.startSession() } }
        }

        override fun onSessionEnd(sessionId: String?, reason: String?, storedOffline: Boolean) {
            scope.launch {
                val text = runCatching { stt.endSession() }.getOrDefault("")
                if (text.isNotEmpty()) _transcripts.tryEmit(text)
            }
        }
    }

    private val _transcripts = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val transcripts: SharedFlow<String> = _transcripts.asSharedFlow()

    // ------------------------------------------------------------- gateway
    private val _commands = MutableStateFlow<List<Command>>(emptyList())
    val commands: StateFlow<List<Command>> = _commands.asStateFlow()

    private val _pendingConfirm = MutableStateFlow<Command?>(null)
    val pendingConfirm: StateFlow<Command?> = _pendingConfirm.asStateFlow()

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
                    PinLinkManager.sendControl(
                        Op2Envelope.ttsStart(java.util.UUID.randomUUID().toString(), reason)
                    )

                override fun onCommandUpdated(command: Command) {
                    _commands.value = _commands.value.filterNot { it.id == command.id } + command
                    _pendingConfirm.value =
                        if (command.status.name == "PENDING_CONFIRM") command else null
                }
            },
        )
    }

    /** The pin's button decision; the only accept path for a voice policy. */
    fun onDeviceConfirm(commandId: String, accepted: Boolean) {
        gateway.deviceConfirm(commandId, accepted)
    }

    // ---------------------------------------------------------------- sync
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
            store = RoomSyncStore(db),
            listener = object : SyncListener {
                override fun onListed(sessions: List<SyncSession>) {
                    _syncSessions.value = sessions
                }

                override fun onProgress(sessionId: String, received: Long, total: Long) {
                    _syncProgress.value = Triple(sessionId, received, total)
                }

                override fun onSynced(sessionId: String) {
                    _syncSessions.value = _syncSessions.value.filterNot {
                        it.sessionId == sessionId
                    }
                    _syncProgress.value = null
                }

                override fun onCorrupt(sessionId: String) {
                    scope.launch { _syncAlerts.emit("session $sessionId is corrupt") }
                }

                override fun onError(code: String, message: String) {
                    scope.launch { _syncAlerts.emit("$code: $message") }
                }
            },
        )
    }

    // ------------------------------------------------------------------ tts
    val tts: TtsDownlink by lazy {
        TtsDownlink(object : TtsLink {
            override fun sendControl(json: String): Boolean =
                PinLinkManager.sendControl(json)

            override fun writeChunk(frame: ByteArray): Boolean =
                PinLinkManager.sendTtsFrame(frame)
        })
    }
}
