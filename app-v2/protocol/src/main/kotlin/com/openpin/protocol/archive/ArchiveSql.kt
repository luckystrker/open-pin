package com.openpin.protocol.archive

/**
 * The archive index.
 *
 * Room owns the entity tables; the full-text index is a virtual table created
 * with raw SQL, because FTS5 is not an entity. The statements live here so
 * the same SQL that ships in the app can be executed against a plain SQLite
 * on the JVM and asserted in a unit test.
 */
object ArchiveSql {

    const val FTS_TABLE = "archive_fts"

    const val CREATE_FTS = """
        CREATE VIRTUAL TABLE IF NOT EXISTS archive_fts USING fts5(
            kind, ref_id, session_id, text,
            tokenize = 'unicode61'
        )
    """

    const val INSERT = "INSERT INTO archive_fts(kind, ref_id, session_id, text) VALUES (?, ?, ?, ?)"

    const val DELETE_BY_REF = "DELETE FROM archive_fts WHERE kind = ? AND ref_id = ?"

    const val DELETE_BY_SESSION = "DELETE FROM archive_fts WHERE session_id = ?"

    const val SEARCH = """
        SELECT kind, ref_id, session_id, text, bm25(archive_fts) AS rank
        FROM archive_fts
        WHERE archive_fts MATCH ?
        ORDER BY rank
        LIMIT ?
    """

    const val COUNT = "SELECT count(*) FROM archive_fts"

    /** Kinds that are indexed. */
    const val KIND_TRANSCRIPT = "transcript"
    const val KIND_NOTE = "note"
    const val KIND_SUMMARY = "summary"
}

/** One row of the archive index. */
data class ArchiveHit(
    val kind: String,
    val refId: String,
    val sessionId: String?,
    val text: String,
    /** Lower is better; bm25 returns negative values. */
    val rank: Double,
)

/**
 * Question answering over the archive index.
 *
 * The retrieval path is: sanitise the question into an FTS5 MATCH expression,
 * run the search, then rank and cite. Only the question text and the hit list
 * ever leave this object; the answer itself is written by the cloud path,
 * which is given the cited rows as context.
 */
object ArchiveQuery {

    private val TOKEN = Regex("[\\p{L}\\p{N}]+")

    /**
     * Build an FTS5 MATCH expression from free text.
     *
     * Every term is quoted, so punctuation, operators and FTS syntax in the
     * question cannot change the meaning of the query or make it fail. Terms
     * are combined with OR and ranked by bm25, because a spoken question
     * rarely repeats the wording of the transcript.
     *
     * @return null when the question has no usable term.
     */
    fun matchExpression(question: String, maxTerms: Int = 12): String? {
        val terms = TOKEN.findAll(question.lowercase())
            .map { it.value }
            .filter { it.length >= 2 }
            .distinct()
            .take(maxTerms)
            .toList()
        if (terms.isEmpty()) return null
        return terms.joinToString(" OR ") { "\"$it\"" }
    }

    /** Distinct session ids cited by the hits, best first. */
    fun citations(hits: List<ArchiveHit>): List<String> =
        hits.mapNotNull { it.sessionId }.distinct()

    /** The context block handed to the answering model. */
    fun context(hits: List<ArchiveHit>, maxChars: Int = 2000): String {
        val sb = StringBuilder()
        for (hit in hits) {
            val line = "[${hit.kind} ${hit.refId}" +
                (hit.sessionId?.let { " session=$it" } ?: "") + "] " + hit.text + "\n"
            if (sb.length + line.length > maxChars) break
            sb.append(line)
        }
        return sb.toString()
    }
}
