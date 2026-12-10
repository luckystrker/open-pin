package com.openpin.protocol.archive

/**
 * One request to the archive chat model.
 *
 * [citations] are the distinct session ids the retrieval step found, best
 * first. The model sees only the cited context and a bounded slice of the
 * recent conversation; it never sees the full archive.
 */
data class ArchiveChatRequest(
    val system: String,
    val user: String,
    val citations: List<String>,
)

/**
 * Builds the bounded prompt for the assistant.
 *
 * The history is deliberately small: an archive question is grounded in the
 * retrieved rows, not in an unbounded transcript of the chat. The context is
 * capped as well, so a long recording cannot flood the provider request.
 */
object ArchiveChat {

    const val MAX_HISTORY_TURNS = 6
    const val MAX_HISTORY_CHARS = 2_400
    const val CONTEXT_CHARS = 4_000

    fun build(
        question: String,
        hits: List<ArchiveHit>,
        history: List<Pair<String, String>>,
        language: String,
        maxHistoryTurns: Int = MAX_HISTORY_TURNS,
        maxHistoryChars: Int = MAX_HISTORY_CHARS,
        maxContextChars: Int = CONTEXT_CHARS,
    ): ArchiveChatRequest {
        val clean = question.trim()
        val citations = ArchiveQuery.citations(hits)
        val system = """
            You are the assistant for open-pin, a private, local-first conversation archive.
            Answer only from the supplied archive context. If the context does not contain
            the answer, say so plainly. Do not invent people, dates, decisions or recordings.
            Keep the answer short and concrete. Write the answer in $language.
        """.trimIndent()
        val user = buildString {
            val recent = boundedHistory(history, maxHistoryTurns, maxHistoryChars)
            if (recent.isNotEmpty()) {
                appendLine("Recent conversation:")
                recent.forEach { (role, text) ->
                    appendLine("$role: ${text.replace('\n', ' ').take(400)}")
                }
                appendLine()
            }
            appendLine("Question: $clean")
            appendLine()
            appendLine("Archive context:")
            append(ArchiveQuery.context(hits, maxChars = maxContextChars))
        }.trim()
        return ArchiveChatRequest(system = system, user = user, citations = citations)
    }

    /** The last [turns] messages, oldest first, capped to [maxChars]. */
    fun boundedHistory(
        history: List<Pair<String, String>>,
        turns: Int = MAX_HISTORY_TURNS,
        maxChars: Int = MAX_HISTORY_CHARS,
    ): List<Pair<String, String>> {
        if (turns <= 0 || maxChars <= 0) return emptyList()
        val tail = history.takeLast(turns)
        val out = ArrayDeque<Pair<String, String>>()
        var used = 0
        for ((role, text) in tail.asReversed()) {
            val clean = text.trim().replace('\n', ' ')
            if (clean.isEmpty()) continue
            val remaining = maxChars - used
            if (remaining <= 0) break
            val clipped = clean.take(minOf(400, remaining))
            out.addFirst(role to clipped)
            used += clipped.length
        }
        return out.toList()
    }
}
