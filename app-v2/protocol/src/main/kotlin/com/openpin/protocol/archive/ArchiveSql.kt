package com.openpin.protocol.archive

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer
import kotlin.math.ln
import kotlin.math.max

/** FTS4 runs on platform Android SQLite as well as the JVM test database. */
object ArchiveSql {

    const val FTS_TABLE = "archive_fts"

    const val CREATE_FTS = """
        CREATE VIRTUAL TABLE IF NOT EXISTS archive_fts USING fts4(
            kind, ref_id, session_id, text,
            tokenize = unicode61
        )
    """

    const val INSERT = "INSERT INTO archive_fts(kind, ref_id, session_id, text) VALUES (?, ?, ?, ?)"

    const val DELETE_BY_REF = "DELETE FROM archive_fts WHERE kind = ? AND ref_id = ?"

    const val DELETE_BY_SESSION = "DELETE FROM archive_fts WHERE session_id = ?"

    // Cap the scan before scoring in Kotlin; a common term must not load the
    // whole archive into memory for an MCP search.
    const val SEARCH = """
        SELECT kind, ref_id, session_id, text,
               matchinfo(archive_fts, 'pcxn') AS mi
        FROM archive_fts
        WHERE archive_fts MATCH ?
        LIMIT 1000
    """

    /** Assistant retrieval never lets chat rows crowd out real archive rows. */
    const val SEARCH_WITHOUT_CHAT = """
        SELECT kind, ref_id, session_id, text,
               matchinfo(archive_fts, 'pcxn') AS mi
        FROM archive_fts
        WHERE archive_fts MATCH ? AND kind <> 'chat'
        LIMIT 1000
    """

    // Search all indexed sessions before limiting the list. A recording can
    // have several matching segments, tasks and summaries, but only one row.
    fun recordings(search: Boolean): String {
        // FTS4 snippet() needs a live cursor, so first select a single matching
        // row per recording, then extract context for the visible results.
        val matches = if (search) """
            SELECT s.id, s.startedAtMs, h.hit
            FROM sessions s JOIN (
                SELECT session_id, min(rowid) AS hit FROM archive_fts
                WHERE text MATCH ?1 AND kind <> 'chat' GROUP BY session_id
            ) h ON s.id = h.session_id
        """ else "SELECT id, startedAtMs FROM sessions"
        val excerpt = if (search) """
            (SELECT snippet(archive_fts, '', '', '…', 3, 12) FROM archive_fts
             WHERE rowid = m.hit AND text MATCH ?1)
        """ else "NULL"
        return """
            WITH matches AS ($matches)
            SELECT s.id, s.startedAtMs, s.durationMs, substr(s.transcript, 1, 180) AS preview,
                   $excerpt AS excerpt,
                   c.title, c.tldr, (SELECT count(*) FROM tasks t WHERE t.sessionId = s.id) AS taskCount,
                   (SELECT count(*) FROM matches) AS total
            FROM matches m JOIN sessions s ON s.id = m.id
            LEFT JOIN meeting_cards c ON c.sessionId = m.id
            ORDER BY m.startedAtMs DESC, m.id DESC LIMIT ?
        """
    }

    const val COUNT = "SELECT count(*) FROM archive_fts"

    /** Kinds that are indexed. */
    const val KIND_TRANSCRIPT = "transcript"
    const val KIND_NOTE = "note"
    const val KIND_SUMMARY = "summary"
    const val KIND_CARD = "card"
    const val KIND_TASK = "task"
    const val KIND_MEMORY = "memory"
    const val KIND_CHAT = "chat"
}

/** One row of the archive index. */
data class ArchiveHit(
    val kind: String,
    val refId: String,
    val sessionId: String?,
    val text: String,
    /** Higher is better; see [ArchiveRank]. */
    val rank: Double,
)

/** IDF-weighted, saturated term frequency from native-order FTS4 `pcxn` statistics. */
object ArchiveRank {

    /** bm25's term-frequency saturation constant. */
    private const val K1 = 1.2

    /** The blob layout of `matchinfo(tbl, 'pcxn')`. */
    private const val GROUP_P = 0
    private const val GROUP_C = 1
    private const val GROUP_X = 2
    private const val X_STRIDE = 3

    fun score(matchinfo: ByteArray): Double {
        val v = decode(matchinfo)
        if (v.size < GROUP_X) return 0.0
        val phrases = v[GROUP_P].toInt()
        val cols = v[GROUP_C].toInt()
        if (phrases <= 0 || cols <= 0) return 0.0
        val rowsIndex = GROUP_X + phrases * cols * X_STRIDE
        if (v.size <= rowsIndex) return 0.0
        val rows = v[rowsIndex].toDouble()

        var score = 0.0
        for (phrase in 0 until phrases) {
            var tf = 0L
            var df = 0L
            for (col in 0 until cols) {
                val base = GROUP_X + (phrase * cols + col) * X_STRIDE
                tf += v[base]
                df = max(df, v[base + 2])
            }
            if (tf == 0L) continue
            val idf = ln(1.0 + (rows - df + 0.5) / (df + 0.5))
            score += idf * (tf * (K1 + 1.0)) / (tf + K1)
        }
        return score
    }

    /** 32-bit unsigned integers in the machine's native byte order. */
    private fun decode(matchinfo: ByteArray): LongArray {
        val count = matchinfo.size / Int.SIZE_BYTES
        val out = LongArray(count)
        val buffer = ByteBuffer.wrap(matchinfo).order(ByteOrder.nativeOrder())
        for (i in 0 until count) {
            out[i] = buffer.int.toLong() and 0xFFFFFFFFL
        }
        return out
    }
}

/**
 * Question answering over the archive index.
 *
 * The retrieval path is: sanitise the question into an FTS4 MATCH expression,
 * run the search, then rank and cite. Only the question text and the hit list
 * ever leave this object; the answer itself is written by the cloud path,
 * which is given the cited rows as context.
 */
object ArchiveQuery {

    private val TOKEN = Regex("[\\p{L}\\p{N}]+")

    private fun terms(question: String, maxTerms: Int = 12) =
        TOKEN.findAll(Normalizer.normalize(question, Normalizer.Form.NFC).lowercase())
            .map { it.value }
            .filter { it.length >= 2 }
            .distinct()
            .take(maxTerms)
            .toList()

    /**
     * Build an FTS4 MATCH expression from free text.
     *
     * Every term is quoted, so punctuation, operators and FTS syntax in the
     * question cannot change the meaning of the query or make it fail. Terms
     * are combined with OR and ranked by [ArchiveRank], because a spoken
     * question rarely repeats the wording of the transcript.
     *
     * @return null when the question has no usable term.
     */
    fun matchExpression(question: String, maxTerms: Int = 12): String? {
        val terms = terms(question, maxTerms)
        if (terms.isEmpty()) return null
        return terms.joinToString(" OR ") { "\"$it\"" }
    }

    fun highlights(text: String, query: String): List<IntRange> {
        val terms = terms(query).toSet()
        if (terms.isEmpty()) return emptyList()
        return TOKEN.findAll(text).filter { it.value.lowercase() in terms }.map { it.range }.toList()
    }

    /** Best first, then the caller's limit. */
    fun rank(hits: List<ArchiveHit>, limit: Int): List<ArchiveHit> =
        hits.sortedByDescending { it.rank }.take(limit)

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
