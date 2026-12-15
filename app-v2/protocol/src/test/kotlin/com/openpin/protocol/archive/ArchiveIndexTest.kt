package com.openpin.protocol.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/**
 * The archive index, exercised against a real in-memory SQLite.
 *
 * The same statements the app ships in [ArchiveSql] are executed here, so the
 * FTS4 schema, the insert and the ranked search are proven to work; only the
 * Room entity tables need an Android runtime.
 */
class ArchiveIndexTest {

    private lateinit var db: Connection

    @Before
    fun setUp() {
        db = DriverManager.getConnection("jdbc:sqlite::memory:")
        db.createStatement().use { it.executeUpdate(ArchiveSql.CREATE_FTS) }
    }

    @After
    fun tearDown() {
        if (::db.isInitialized) db.close()
    }

    private fun insert(kind: String, refId: String, sessionId: String?, text: String) {
        db.prepareStatement(ArchiveSql.INSERT).use { ps ->
            ps.setString(1, kind)
            ps.setString(2, refId)
            ps.setString(3, sessionId)
            ps.setString(4, text)
            ps.executeUpdate()
        }
    }

    private fun search(question: String, limit: Int = 10): List<ArchiveHit> {
        val expr = ArchiveQuery.matchExpression(question) ?: return emptyList()
        val out = ArrayList<ArchiveHit>()
        db.prepareStatement(ArchiveSql.SEARCH).use { ps ->
            ps.setString(1, expr)
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    out += ArchiveHit(
                        kind = rs.getString("kind"),
                        refId = rs.getString("ref_id"),
                        sessionId = rs.getString("session_id"),
                        text = rs.getString("text"),
                        rank = ArchiveRank.score(rs.getBytes("mi")),
                    )
                }
            }
        }
        return ArchiveQuery.rank(out, limit)
    }

    @Test fun recordingsSearchIncludesOlderMatchesAndCountsEachSessionOnce() {
        db.createStatement().use { sql ->
            sql.execute("CREATE TABLE sessions (id TEXT PRIMARY KEY, startedAtMs INTEGER, durationMs INTEGER, transcript TEXT)")
            sql.execute("CREATE TABLE tasks (sessionId TEXT)")
            sql.execute("CREATE TABLE meeting_cards (sessionId TEXT, title TEXT, tldr TEXT)")
            for (i in 0..120) sql.execute("INSERT INTO sessions VALUES ('s$i', $i, 123, 'preview')")
            sql.execute("INSERT INTO meeting_cards VALUES ('s0', 'old', 'summary')")
            sql.execute("INSERT INTO tasks VALUES ('s0')")
        }
        insert("transcript", "1", "s0", "запись ".repeat(100) + "встреча вечером")
        assertEquals(listOf(0..6), ArchiveQuery.highlights("Встреча вечером", "ВСТРЕЧА"))
        assertTrue(ArchiveQuery.highlights("встречались", "встреча").isEmpty())
        insert("task", "2", "s0", "встреча")
        insert("chat", "3", "s110", "встреча")
        db.prepareStatement(ArchiveSql.recordings(true)).use { ps ->
            ps.setString(1, ArchiveQuery.matchExpression("встреча"))
            ps.setInt(2, 50)
            ps.executeQuery().use { rows ->
                assertTrue(rows.next())
                assertEquals("s0", rows.getString("id"))
                assertTrue(rows.getString("excerpt").contains("встреча вечером"))
                assertEquals(1, rows.getInt("total"))
                assertEquals(1, rows.getInt("taskCount"))
                assertEquals("old", rows.getString("title"))
                assertFalse(rows.next())
            }
        }
        db.prepareStatement(ArchiveSql.recordings(false)).use { ps ->
            ps.setInt(1, 1)
            ps.executeQuery().use { rows ->
                assertTrue(rows.next())
                assertEquals(121, rows.getInt("total"))
                assertEquals("s120", rows.getString("id"))
                assertFalse(rows.next())
            }
        }
    }

    @Test
    fun aTranscriptIsFoundByAQuestion() {
        insert(ArchiveSql.KIND_TRANSCRIPT, "seg-1", "session-a", "we discussed the quarterly budget")
        insert(ArchiveSql.KIND_TRANSCRIPT, "seg-2", "session-b", "the weather was nice")

        val hits = search("what did we say about the budget")
        assertTrue(hits.isNotEmpty())
        // the row that actually mentions the budget ranks first
        assertEquals("seg-1", hits[0].refId)
        assertEquals("session-a", hits[0].sessionId)
    }

    @Test
    fun notesAndSummariesAreIndexedToo() {
        insert(ArchiveSql.KIND_NOTE, "note-1", "session-a", "remember the supplier call")
        insert(ArchiveSql.KIND_SUMMARY, "sum-1", "session-a", "summary of the supplier call")
        val hits = search("supplier")
        assertEquals(2, hits.size)
        assertTrue(hits.any { it.kind == ArchiveSql.KIND_NOTE })
        assertTrue(hits.any { it.kind == ArchiveSql.KIND_SUMMARY })
    }

    @Test
    fun anyTermMatchesAndRankingDecides() {
        insert(ArchiveSql.KIND_TRANSCRIPT, "seg-1", "s", "budget review")
        assertTrue(search("budget review").isNotEmpty())
        assertTrue(search("budget unrelated").isNotEmpty())
        assertTrue(search("nothing matches here").isEmpty())
    }

    @Test
    fun punctuationInTheQuestionCannotBreakTheQuery() {
        insert(ArchiveSql.KIND_TRANSCRIPT, "seg-1", "s", "the meeting was about the budget")
        val hits = search("\"budget\"; DROP TABLE archive_fts; --")
        assertEquals(1, hits.size)
    }

    @Test
    fun aQuestionWithoutUsableTermsReturnsNoExpression() {
        assertNull(ArchiveQuery.matchExpression(""))
        assertNull(ArchiveQuery.matchExpression("?!"))
        assertNull(ArchiveQuery.matchExpression("a"))
    }

    @Test
    fun theExpressionQuotesEveryTerm() {
        val expr = ArchiveQuery.matchExpression("Budget review 2026")!!
        assertEquals("\"budget\" OR \"review\" OR \"2026\"", expr)
    }

    @Test
    fun decomposedUnicodeQuestionMatchesTheIndexedWord() {
        insert(ArchiveSql.KIND_NOTE, "note-1", null, "résumé café")
        assertEquals("\"résumé\"", ArchiveQuery.matchExpression("re\u0301sume\u0301"))
        assertEquals("note-1", search("re\u0301sume\u0301").single().refId)
        assertEquals("note-1", search("RESUME").single().refId)
    }

    @Test
    fun citationsAreTheDistinctSessions() {
        val hits = listOf(
            ArchiveHit(ArchiveSql.KIND_TRANSCRIPT, "1", "a", "x", -1.0),
            ArchiveHit(ArchiveSql.KIND_NOTE, "2", "a", "y", -2.0),
            ArchiveHit(ArchiveSql.KIND_SUMMARY, "3", "b", "z", -3.0),
        )
        assertEquals(listOf("a", "b"), ArchiveQuery.citations(hits))
    }

    @Test
    fun theContextBlockIsCappedAndCarriesTheRefs() {
        val hits = listOf(
            ArchiveHit(ArchiveSql.KIND_TRANSCRIPT, "seg-1", "a", "x".repeat(50), -1.0),
            ArchiveHit(ArchiveSql.KIND_NOTE, "note-1", "b", "y".repeat(5000), -2.0),
        )
        val context = ArchiveQuery.context(hits, maxChars = 200)
        assertTrue(context.length <= 200)
        assertTrue(context.contains("seg-1"))
    }

    @Test
    fun rowsCanBeRemovedByReferenceAndBySession() {
        insert(ArchiveSql.KIND_TRANSCRIPT, "seg-1", "s1", "one")
        insert(ArchiveSql.KIND_TRANSCRIPT, "seg-2", "s1", "two")
        insert(ArchiveSql.KIND_NOTE, "note-1", "s2", "three")

        db.prepareStatement(ArchiveSql.DELETE_BY_REF).use { ps ->
            ps.setString(1, ArchiveSql.KIND_TRANSCRIPT)
            ps.setString(2, "seg-1")
            ps.executeUpdate()
        }
        db.prepareStatement(ArchiveSql.DELETE_BY_SESSION).use { ps ->
            ps.setString(1, "s1")
            ps.executeUpdate()
        }
        db.createStatement().executeQuery(ArchiveSql.COUNT).use { rs ->
            rs.next()
            assertEquals(1, rs.getInt(1))
        }
        assertTrue(search("three").isNotEmpty())
        assertFalse(search("one").isNotEmpty())
    }

    @Test
    fun theSearchIsRankedAndLimited() {
        repeat(20) { i ->
            insert(ArchiveSql.KIND_TRANSCRIPT, "seg-$i", "s", "budget budget budget $i")
        }
        val hits = search("budget", limit = 5)
        assertEquals(5, hits.size)
    }

    @Test
    fun theIndexIsFts4BecauseAndroidHasNoFts5() {
        val create = ArchiveSql.CREATE_FTS.lowercase()
        assertTrue(create.contains("using fts4"))
        assertFalse(create.contains("fts5"))
        assertTrue(create.contains("tokenize = unicode61"))
        // and the ranking has to come from matchinfo, not bm25
        assertFalse(ArchiveSql.SEARCH.lowercase().contains("bm25"))
        assertTrue(ArchiveSql.SEARCH.contains("matchinfo"))
    }

    @Test
    fun aMatchingRowScoresAboveZeroAndAnUnrelatedOneIsNotReturned() {
        insert(ArchiveSql.KIND_TRANSCRIPT, "seg-1", "s1", "the budget review is on thursday")
        val hits = search("budget")
        assertEquals(1, hits.size)
        assertTrue("a matching row must score above zero", hits[0].rank > 0.0)
    }

    @Test
    fun theRarerTermOutranksTheCommonOne() {
        insert(ArchiveSql.KIND_TRANSCRIPT, "seg-1", "s1", "we talked about the budget")
        insert(ArchiveSql.KIND_TRANSCRIPT, "seg-2", "s2", "we talked about the weather")
        insert(ArchiveSql.KIND_TRANSCRIPT, "seg-3", "s3", "we talked about the kettle")

        // "we" is in every row, "budget" in one: the budget row must win
        val hits = search("we talked about the budget")
        assertEquals("seg-1", hits[0].refId)
        assertTrue(hits[0].rank > hits[1].rank)
    }

    @Test
    fun aRowThatRepeatsTheTermOutranksOneThatMentionsItOnce() {
        insert(ArchiveSql.KIND_TRANSCRIPT, "seg-1", "s1", "budget")
        insert(ArchiveSql.KIND_TRANSCRIPT, "seg-2", "s2", "budget budget budget")
        val hits = search("budget")
        assertEquals("seg-2", hits[0].refId)
    }

    @Test
    fun anEmptyOrTruncatedMatchinfoBlobScoresZero() {
        assertEquals(0.0, ArchiveRank.score(ByteArray(0)), 0.0)
        assertEquals(0.0, ArchiveRank.score(ByteArray(4)), 0.0)
    }
}
