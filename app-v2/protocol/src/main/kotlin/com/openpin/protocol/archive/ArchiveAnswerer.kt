package com.openpin.protocol.archive

/**
 * The answer to a question over the local archive.
 *
 * [citations] are session ids that the retrieval step found, best first. The
 * answer text is produced from those rows only; when the provider is not
 * configured or fails, [text] is a deterministic excerpt of the same rows and
 * [error] explains what happened.
 */
data class ArchiveAnswer(
    val text: String,
    val citations: List<String>,
    val grounded: Boolean,
    val error: String? = null,
)

/**
 * Q&A over FTS hits.
 *
 * Retrieval already happened before this object is called: the question is
 * normalised and searched by [ArchiveQuery], and only the ranked context rows
 * are sent to the provider. The model is told to answer only from that context
 * and to name the session ids it used, so a generated sentence can never be
 * presented as if it came from a recording that was not retrieved.
 */
object ArchiveAnswerer {

    const val SYSTEM_PROMPT =
        "Ты — ассистент личного архива записей open-pin. Отвечай по-русски, " +
            "кратко и только по предоставленному контексту. Если в контексте нет " +
            "ответа, так и скажи. В конце ответа перечисли id сессий, на которые " +
            "ты опирался, в формате [session=...]. Не придумывай новые id."

    suspend fun answer(
        question: String,
        hits: List<ArchiveHit>,
        chat: suspend (system: String, user: String) -> String,
    ): ArchiveAnswer {
        val clean = question.trim()
        val citations = ArchiveQuery.citations(hits)
        if (clean.isEmpty() || hits.isEmpty()) {
            return ArchiveAnswer(
                text = "В архиве нет записей по этому вопросу.",
                citations = emptyList(),
                grounded = false,
            )
        }
        val context = ArchiveQuery.context(hits, maxChars = 4000)
        val user = buildString {
            append("Вопрос: ").append(clean).append("\n\n")
            append("Контекст:\n").append(context)
        }
        return try {
            val text = chat(SYSTEM_PROMPT, user).trim()
            if (text.isEmpty()) {
                fallback(hits, citations, "модель вернула пустой ответ")
            } else {
                ArchiveAnswer(text = text, citations = citations, grounded = true)
            }
        } catch (e: Exception) {
            fallback(hits, citations, e.message ?: "облачный провайдер недоступен")
        }
    }

    private fun fallback(
        hits: List<ArchiveHit>,
        citations: List<String>,
        reason: String,
    ): ArchiveAnswer {
        val friendly = when {
            reason.contains("no API key", ignoreCase = true) -> "облачный ключ не настроен"
            reason.contains("NO_API_KEY", ignoreCase = true) -> "облачный ключ не настроен"
            else -> reason
        }
        val excerpt = hits.take(3).joinToString("\n") { hit ->
            val session = hit.sessionId?.let { " (session=$it)" }.orEmpty()
            "• " + hit.text.take(200) + session
        }
        return ArchiveAnswer(
            text = "Не удалось получить ответ от модели ($friendly). " +
                "Вот найденные фрагменты:\n$excerpt",
            citations = citations,
            grounded = false,
            error = reason,
        )
    }
}
