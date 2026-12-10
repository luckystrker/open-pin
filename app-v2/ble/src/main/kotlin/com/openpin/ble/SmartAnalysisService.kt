package com.openpin.ble

import com.openpin.archive.ArchiveRepository
import com.openpin.archive.DailyDigestEntity
import com.openpin.archive.MeetingCardEntity
import com.openpin.archive.MemoryEntity
import com.openpin.archive.TaskEntity
import com.openpin.protocol.Json
import com.openpin.protocol.JsonValue
import com.openpin.protocol.cloud.CloudClient
import com.openpin.protocol.smart.DailyDigestParser
import com.openpin.protocol.smart.MeetingAnalysis
import com.openpin.protocol.smart.MeetingAnalysisParser
import com.openpin.protocol.smart.SmartPrompts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Turns a transcript into a structured card, tasks and suggested memories.
 * The service owns no UI state; it projects Room rows and analysis status into
 * flows for the screens. All network calls go through the user's provider.
 */
class SmartAnalysisService(
    private val archive: ArchiveRepository,
    private val cloud: CloudClient,
    private val config: CloudConfigStore,
    private val scope: CoroutineScope,
) {

    private val _cards = MutableStateFlow<List<MeetingCardEntity>>(emptyList())
    val cards: StateFlow<List<MeetingCardEntity>> = _cards.asStateFlow()

    private val _tasks = MutableStateFlow<List<TaskEntity>>(emptyList())
    val tasks: StateFlow<List<TaskEntity>> = _tasks.asStateFlow()

    private val _memories = MutableStateFlow<List<MemoryEntity>>(emptyList())
    val memories: StateFlow<List<MemoryEntity>> = _memories.asStateFlow()

    private val _digests = MutableStateFlow<List<DailyDigestEntity>>(emptyList())
    val digests: StateFlow<List<DailyDigestEntity>> = _digests.asStateFlow()

    private val _analyzing = MutableStateFlow<Set<String>>(emptySet())
    val analyzing: StateFlow<Set<String>> = _analyzing.asStateFlow()
    private val inFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    init {
        refresh()
    }

    fun refresh() {
        scope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                Snapshot(
                    cards = archive.recentCards(),
                    tasks = archive.recentTasks(),
                    memories = archive.recentMemories(),
                    digests = archive.recentDigests(),
                )
            }
            _cards.value = snapshot.cards
            _tasks.value = snapshot.tasks
            _memories.value = snapshot.memories
            _digests.value = snapshot.digests
        }
    }

    /**
     * @return the parsed analysis, or null when the provider/transcript is
     * missing or the existing card was kept.
     */
    suspend fun analyze(sessionId: String, force: Boolean = false): MeetingAnalysis? {
        if (!config.isConfigured) {
            _errors.tryEmit("AI provider is not configured.")
            return null
        }
        val session = withContext(Dispatchers.IO) { archive.session(sessionId) } ?: return null
        val transcript = session.transcript?.trim().orEmpty()
        if (transcript.isBlank()) {
            _errors.tryEmit("This recording has no transcript yet.")
            return null
        }
        if (!inFlight.add(sessionId)) return null
        _analyzing.value = inFlight.toSet()

        try {
            if (!force && withContext(Dispatchers.IO) { archive.card(sessionId) } != null) {
                return null
            }
            val language = outputLanguage()
            val raw = cloud.chatCompletion(
                SmartPrompts.analysisSystem(language),
                SmartPrompts.analysisUser(transcript.take(16_000), session.startedAtMs, language),
            )
            val analysis = MeetingAnalysisParser.parse(raw)
            val now = System.currentTimeMillis()
            val title = analysis.title.ifBlank {
                val prefix = if (language == "Russian") "Запись" else "Recording"
                "$prefix " + formatDate(session.startedAtMs)
            }
            val tldr = analysis.tldr.ifBlank {
                analysis.keyPoints.firstOrNull().orEmpty()
            }
            val card = MeetingCardEntity(
                sessionId = sessionId,
                title = title,
                tldr = tldr,
                keyPointsJson = jsonArray(analysis.keyPoints),
                decisionsJson = jsonArray(analysis.decisions),
                questionsJson = jsonArray(analysis.openQuestions),
                topicsJson = jsonArray(analysis.topics),
                model = config.chatModel,
                createdAtMs = now,
            )
            val tasks = analysis.tasks.map {
                TaskEntity(
                    id = UUID.randomUUID().toString(),
                    sessionId = sessionId,
                    text = it.text,
                    owner = it.owner,
                    dueAtMs = it.dueAtMs,
                    dueText = it.dueText,
                    status = "OPEN",
                    source = "analysis",
                    createdAtMs = now,
                )
            }
            val memories = analysis.memories.map {
                MemoryEntity(
                    id = UUID.randomUUID().toString(),
                    text = it.text,
                    kind = it.kind,
                    sourceSessionId = sessionId,
                    sourceQuote = null,
                    status = "SUGGESTED",
                    remindAtMs = it.remindAtMs,
                    createdAtMs = now,
                )
            }
            val persisted = withContext(Dispatchers.IO) {
                archive.saveAnalysis(card, tasks, memories)
            }
            if (!persisted) {
                _errors.tryEmit("The recording was deleted before analysis finished.")
                return null
            }
            refresh()
            return analysis
        } catch (e: Exception) {
            _errors.tryEmit(
                "Could not analyze this recording: " +
                    (e.message ?: "provider error")
            )
            return null
        } finally {
            inFlight.remove(sessionId)
            _analyzing.value = inFlight.toSet()
        }
    }

    /** Builds and stores one day recap from the day's cards/transcripts. */
    suspend fun generateDigest(dayKey: String, startMs: Long, endMs: Long): String? {
        if (!config.isConfigured) {
            _errors.tryEmit("AI provider is not configured.")
            return null
        }
        val sessions = withContext(Dispatchers.IO) { archive.sessionsBetween(startMs, endMs) }
        if (sessions.isEmpty()) {
            _errors.tryEmit("No recordings on this day.")
            return null
        }
        val cards = withContext(Dispatchers.IO) {
            sessions.associate { it.id to archive.card(it.id) }
        }
        val material = buildString {
            sessions.take(20).forEach { session ->
                val card = cards[session.id]
                appendLine("Recording ${formatDate(session.startedAtMs)}")
                if (card != null) {
                    appendLine(card.title)
                    appendLine(card.tldr)
                    appendLine(card.decisionsJson)
                } else {
                    appendLine(session.transcript.orEmpty().take(1_500))
                }
                appendLine()
                if (length > 12_000) return@buildString
            }
        }.trim()
        if (material.isBlank()) {
            _errors.tryEmit("The day has no text to recap yet.")
            return null
        }
        return try {
            val language = outputLanguage()
            val raw = cloud.chatCompletion(
                SmartPrompts.digestSystem(language),
                SmartPrompts.digestUser(dayKey, material, language),
            )
            val digest = DailyDigestParser.parse(raw)
            withContext(Dispatchers.IO) {
                archive.saveDigest(
                    DailyDigestEntity(
                        dayKey = dayKey,
                        headline = digest.headline.ifBlank { "Day recap" },
                        summary = digest.summary,
                        highlightsJson = jsonArray(digest.highlights),
                        openTasksJson = jsonArray(digest.openTasks),
                        model = config.chatModel,
                        createdAtMs = System.currentTimeMillis(),
                    )
                )
            }
            refresh()
            digest.summary
        } catch (e: Exception) {
            _errors.tryEmit("Could not build the day recap: " + (e.message ?: "provider error"))
            null
        }
    }

    fun toggleTask(id: String, done: Boolean) {
        scope.launch(Dispatchers.IO) {
            val task = archive.task(id) ?: return@launch
            archive.saveTask(task.copy(status = if (done) "DONE" else "OPEN"))
            refresh()
        }
    }

    fun setMemoryStatus(id: String, status: String) {
        scope.launch(Dispatchers.IO) {
            archive.setMemoryStatus(id, status)
            refresh()
        }
    }

    fun deleteMemory(id: String) {
        scope.launch(Dispatchers.IO) {
            archive.deleteMemory(id)
            refresh()
        }
    }

    fun saveManualMemory(memory: MemoryEntity) {
        scope.launch(Dispatchers.IO) {
            archive.saveMemory(memory)
            refresh()
        }
    }

    fun refreshTaskAndMemoryFlows() {
        refresh()
    }

    private fun outputLanguage(): String =
        if (Locale.getDefault().language == "ru") "Russian" else "English"

    private fun jsonArray(values: List<String>): String =
        Json.write(JsonValue.Arr(values.map { JsonValue.Str(it) }))

    private fun formatDate(ms: Long): String {
        val format = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
        format.timeZone = TimeZone.getDefault()
        return format.format(Date(ms))
    }

    private data class Snapshot(
        val cards: List<MeetingCardEntity>,
        val tasks: List<TaskEntity>,
        val memories: List<MemoryEntity>,
        val digests: List<DailyDigestEntity>,
    )
}
