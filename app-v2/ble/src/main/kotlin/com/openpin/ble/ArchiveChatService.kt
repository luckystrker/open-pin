package com.openpin.ble

import com.openpin.archive.ArchiveRepository
import com.openpin.archive.ChatMessageEntity
import com.openpin.archive.MeetingCardEntity
import com.openpin.archive.SessionEntity
import com.openpin.protocol.Json
import com.openpin.protocol.JsonValue
import com.openpin.protocol.archive.ArchiveChat
import com.openpin.protocol.cloud.CloudClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/** One source the assistant used; tapping it opens the recording. */
data class ChatCitation(
    val sessionId: String,
    val title: String,
    val startedAtMs: Long,
)

/** A chat row as the UI sees it, with citations already parsed. */
data class ChatEntry(
    val id: String,
    val role: String,
    val text: String,
    val citations: List<ChatCitation>,
    val createdAtMs: Long,
) {
    val isUser: Boolean get() = role == "user"
}

/**
 * The archive assistant.
 *
 * Retrieval is local FTS; only the question, the cited rows and a short slice
 * of the conversation reach the user's provider. Every message is persisted,
 * so history survives a restart and the archive remains the source of truth.
 */
class ArchiveChatService(
    private val archive: ArchiveRepository,
    private val cloud: CloudClient,
    private val config: CloudConfigStore,
    private val language: () -> String,
    private val strings: BleStrings,
    private val scope: CoroutineScope,
) {

    private val _messages = MutableStateFlow<List<ChatEntry>>(emptyList())
    val messages: StateFlow<List<ChatEntry>> = _messages.asStateFlow()

    private val _typing = MutableStateFlow(false)
    val typing: StateFlow<Boolean> = _typing.asStateFlow()

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    private val sendLock = Mutex()

    init {
        refresh()
    }

    fun refresh() {
        scope.launch {
            _messages.value = withContext(Dispatchers.IO) {
                archive.chatMessages().mapNotNull(::toEntry)
            }
        }
    }

    /** @return true when an assistant answer was stored. */
    suspend fun send(question: String): Boolean {
        val text = question.trim()
        if (text.isEmpty()) return false
        if (!config.isConfigured) {
            _errors.tryEmit(strings.get(R.string.analysis_provider_missing))
            return false
        }
        return sendLock.withLock {
            val now = System.currentTimeMillis()
            val userEntry = ChatEntry(
                id = UUID.randomUUID().toString(),
                role = "user",
                text = text.take(4_000),
                citations = emptyList(),
                createdAtMs = now,
            )
            persist(userEntry)
            _typing.value = true
            try {
                val history = withContext(Dispatchers.IO) {
                    archive.chatMessages()
                        .mapNotNull(::toEntry)
                        .filter { it.id != userEntry.id }
                        .takeLast(6)
                        .map { it.role to it.text }
                }
                val hits = withContext(Dispatchers.IO) {
                    archive.search(text, limit = 12, excludeChat = true)
                }
                if (hits.isEmpty()) {
                    persist(
                        assistant(strings.get(R.string.chat_no_matches))
                    )
                    return@withLock true
                }
                val request = ArchiveChat.build(
                    question = text,
                    hits = hits,
                    history = history,
                    language = if (language() == "ru") "Russian" else "English",
                )
                val citations = withContext(Dispatchers.IO) {
                    citationDetails(request.citations)
                }
                val answer = cloud.chatCompletion(request.system, request.user).trim()
                val stored = if (answer.isEmpty()) {
                    strings.get(R.string.chat_empty_answer)
                } else {
                    answer.take(8_000)
                }
                persist(assistant(stored, citations))
                true
            } catch (e: Exception) {
                _errors.tryEmit(
                    strings.get(R.string.chat_provider_error, e.message ?: strings.get(R.string.ble_unknown_error))
                )
                persist(
                    assistant(strings.get(R.string.chat_provider_failed))
                )
                false
            } finally {
                _typing.value = false
            }
        }
    }

    fun clear() {
        scope.launch {
            sendLock.withLock {
                withContext(Dispatchers.IO) { archive.clearChat() }
                _messages.value = emptyList()
                _typing.value = false
            }
        }
    }

    private fun assistant(text: String, citations: List<ChatCitation> = emptyList()) =
        ChatEntry(
            id = UUID.randomUUID().toString(),
            role = "assistant",
            text = text,
            citations = citations,
            createdAtMs = System.currentTimeMillis(),
        )

    private suspend fun persist(entry: ChatEntry) {
        val citationsJson = Json.write(
            JsonValue.Arr(
                entry.citations.map { citation ->
                    JsonValue.Obj(
                        linkedMapOf(
                            "sessionId" to JsonValue.Str(citation.sessionId),
                            "title" to JsonValue.Str(citation.title),
                            "startedAtMs" to JsonValue.Num(citation.startedAtMs.toDouble()),
                        )
                    )
                }
            )
        )
        val entity = ChatMessageEntity(
            id = entry.id,
            role = entry.role,
            text = entry.text,
            citationsJson = citationsJson,
            createdAtMs = entry.createdAtMs,
        )
        val updated = withContext(Dispatchers.IO) {
            archive.saveChatMessage(entity)
            archive.chatMessages().mapNotNull(::toEntry)
        }
        _messages.value = updated
    }

    private fun citationDetails(ids: List<String>): List<ChatCitation> {
        if (ids.isEmpty()) return emptyList()
        val sessions = ids.mapNotNull { id -> archive.session(id)?.let { id to it } }.toMap()
        val cards = archive.cardsForSessions(sessions.keys.toList())
        return ids.take(4).mapNotNull { id ->
            val session = sessions[id] ?: return@mapNotNull null
            ChatCitation(
                sessionId = id,
                title = cards[id]?.title ?: defaultTitle(session, cards[id]),
                startedAtMs = session.startedAtMs,
            )
        }
    }

    private fun defaultTitle(session: SessionEntity, card: MeetingCardEntity?): String {
        if (card != null) return card.title
        val pattern = if (Locale.getDefault().language == "ru") "d MMM, HH:mm" else "MMM d, HH:mm"
        val formatter = SimpleDateFormat(pattern, Locale.getDefault())
        formatter.timeZone = TimeZone.getDefault()
        return formatter.format(Date(session.startedAtMs))
    }

    private fun toEntry(entity: ChatMessageEntity): ChatEntry? {
        if (entity.role != "user" && entity.role != "assistant") return null
        return ChatEntry(
            id = entity.id,
            role = entity.role,
            text = entity.text,
            citations = parseCitations(entity.citationsJson),
            createdAtMs = entity.createdAtMs,
        )
    }

    private fun parseCitations(raw: String): List<ChatCitation> {
        if (raw.isBlank()) return emptyList()
        return try {
            val array = Json.parse(raw).asArrayOrNull() ?: return emptyList()
            array.items.mapNotNull { item ->
                val obj = item.asObjectOrNull() ?: return@mapNotNull null
                val id = obj.entries["sessionId"]?.asStringOrNull() ?: return@mapNotNull null
                ChatCitation(
                    sessionId = id,
                    title = obj.entries["title"]?.asStringOrNull().orEmpty(),
                    startedAtMs = obj.entries["startedAtMs"]?.asLongOrNull() ?: 0L,
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
}