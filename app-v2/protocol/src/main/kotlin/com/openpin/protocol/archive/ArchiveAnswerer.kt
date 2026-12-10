package com.openpin.protocol.archive

/** One answer to a question over the local archive. */
data class ArchiveAnswer(
    val text: String,
    val citations: List<String>,
    val grounded: Boolean,
    val error: String? = null,
)

/**
 * Localized copy for the voice Q&A path. The protocol module has no resources,
 * so the caller supplies the strings for the active app language.
 */
data class ArchiveAnswerStrings(
    val systemPrompt: String,
    val noHits: String,
    val emptyAnswerReason: String,
    /** (reason, excerpt) -> user-facing fallback with the retrieved fragments. */
    val failure: (String, String) -> String,
)

/** Russian defaults keep the existing protocol tests and CLI callers intact. */
val RussianArchiveAnswerStrings = ArchiveAnswerStrings(
    systemPrompt = ArchiveAnswerer.RUSSIAN_SYSTEM_PROMPT,
    noHits = "В архиве нет записей по этому вопросу.",
    emptyAnswerReason = "модель вернула пустой ответ",
    failure = { reason, excerpt ->
        "Не удалось получить ответ от модели ($reason). Вот найденные фрагменты:\n$excerpt"
    },
)

/**
 * Q&A over FTS hits.
 *
 * Retrieval already happened before this object is called: only ranked context
 * rows are sent to the provider. The model is told to answer only from that
 * context and to name the session ids it used, so a generated sentence can
 * never be presented as if it came from a recording that was not retrieved.
 */
object ArchiveAnswerer {

    const val RUSSIAN_SYSTEM_PROMPT =
        "Ты — ассистент личного архива записей open-pin. Отвечай по-русски, " +
            "кратко и только по предоставленному контексту. Если в контексте нет " +
            "ответа, так и скажи. В конце ответа перечисли id сессий, на которые " +
            "ты опирался, в формате [session=...]. Не придумывай новые id."

    /** Kept for older callers; new callers pass their localized strings. */
    const val SYSTEM_PROMPT = RUSSIAN_SYSTEM_PROMPT

    suspend fun answer(
        question: String,
        hits: List<ArchiveHit>,
        strings: ArchiveAnswerStrings = RussianArchiveAnswerStrings,
        chat: suspend (system: String, user: String) -> String,
    ): ArchiveAnswer {
        val clean = question.trim()
        val citations = ArchiveQuery.citations(hits)
        if (clean.isEmpty() || hits.isEmpty()) {
            return ArchiveAnswer(
                text = strings.noHits,
                citations = emptyList(),
                grounded = false,
            )
        }
        val context = ArchiveQuery.context(hits, maxChars = 4000)
        val user = buildString {
            append("Question: ").append(clean).append("\n\n")
            append("Context:\n").append(context)
        }
        return try {
            val text = chat(strings.systemPrompt, user).trim()
            if (text.isEmpty()) {
                fallback(hits, citations, strings.emptyAnswerReason, strings)
            } else {
                ArchiveAnswer(text = text, citations = citations, grounded = true)
            }
        } catch (e: Exception) {
            fallback(hits, citations, e.message ?: "provider unavailable", strings)
        }
    }

    private fun fallback(
        hits: List<ArchiveHit>,
        citations: List<String>,
        reason: String,
        strings: ArchiveAnswerStrings,
    ): ArchiveAnswer {
        val excerpt = hits.take(3).joinToString("\n") { hit ->
            val session = hit.sessionId?.let { " (session=$it)" }.orEmpty()
            "• " + hit.text.take(200) + session
        }
        return ArchiveAnswer(
            text = strings.failure(reason, excerpt),
            citations = citations,
            grounded = false,
            error = reason,
        )
    }
}
