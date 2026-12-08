package com.openpin.archive

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openpin.protocol.archive.ArchiveHit
import com.openpin.protocol.archive.ArchiveQuery
import com.openpin.protocol.archive.ArchiveSql
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import kotlin.math.ln

@RunWith(AndroidJUnit4::class)
class ArchiveIndexInstrumentedTest {

    private lateinit var context: Context
    private lateinit var databaseName: String
    private lateinit var db: OpenPinDatabase
    private lateinit var index: ArchiveIndex

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        databaseName = "archive-test-${UUID.randomUUID()}.db"
        openDatabase()
    }

    @After
    fun tearDown() {
        if (::db.isInitialized) db.close()
        if (::context.isInitialized && ::databaseName.isInitialized) {
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun productionDatabaseCreatesRoomTablesAndPlatformFts4() {
        assertEquals(0, index.count())
        assertTrue(context.getDatabasePath(databaseName).isFile)
        assertFts4Schema()
        assertTrue(db.sessionDao().recent().isEmpty())
        assertTrue(db.transcriptDao().forSession("missing").isEmpty())
        assertTrue(db.summaryDao().forSession("missing").isEmpty())
        assertTrue(db.noteDao().recent().isEmpty())
        assertTrue(db.commandDao().recent().isEmpty())
        assertTrue(db.auditDao().forCommand("missing").isEmpty())
        assertTrue(db.deviceDao().all().isEmpty())
        assertNull(db.syncStateDao().byId("missing"))
    }

    @Test
    fun insertsAllKindsAndRanksBeforeApplyingLimit() {
        repeat(22) { i ->
            index.insert(ArchiveSql.KIND_TRANSCRIPT, "seg-$i", "session-$i", "budget")
        }
        index.insert(ArchiveSql.KIND_NOTE, "best", null, "budget budget budget budget")
        index.insert(ArchiveSql.KIND_SUMMARY, "second", "session-summary", "budget budget")
        index.insert(ArchiveSql.KIND_NOTE, "unrelated", null, "weather")

        val hits = search("budget", limit = 100)
        assertEquals(25, index.count())
        assertEquals(24, hits.size)
        assertEquals("best", hits[0].refId)
        assertEquals(ArchiveSql.KIND_NOTE, hits[0].kind)
        assertNull(hits[0].sessionId)
        assertEquals("budget budget budget budget", hits[0].text)
        assertEquals("second", hits[1].refId)
        assertEquals(ArchiveSql.KIND_SUMMARY, hits[1].kind)
        assertTrue(hits.drop(2).all { it.kind == ArchiveSql.KIND_TRANSCRIPT })
        assertTrue(hits.all { it.rank.isFinite() && it.rank > 0.0 })
        assertTrue(hits[0].rank > hits[1].rank)
        assertTrue(hits[1].rank > hits[2].rank)
        val idf = ln(1.0 + (25 - 24 + 0.5) / (24 + 0.5))
        assertEquals(idf * 4 * 2.2 / 5.2, hits[0].rank, 1e-10)
        assertEquals(hits.take(1), search("budget", limit = 1))
        assertEquals(hits.take(5), search("budget", limit = 5))
        assertEquals(hits.take(20), index.search(ArchiveQuery.matchExpression("budget")!!))
        assertTrue(search("budget", limit = 0).isEmpty())
        assertTrue(search("absent").isEmpty())
    }

    @Test
    fun rareTermOutranksCommonTermWithEqualFrequency() {
        repeat(3) { i ->
            index.insert(ArchiveSql.KIND_TRANSCRIPT, "seg-$i", "session-$i", "common")
        }
        index.insert(ArchiveSql.KIND_NOTE, "rare", null, "unicorn")

        val hits = search("common unicorn")
        assertEquals(4, hits.size)
        assertEquals("rare", hits.first().refId)
        assertTrue(hits.first().rank > hits.last().rank)
        assertEquals(ln(1.0 + 3.5 / 1.5), hits.first().rank, 1e-10)
        assertEquals(ln(1.0 + 1.5 / 3.5), hits.last().rank, 1e-10)
    }

    @Test
    fun unicodeQueriesAndFreeTextCannotBecomeFtsOrSqlSyntax() {
        index.insert(ArchiveSql.KIND_TRANSCRIPT, "cyrillic", "session-a", "Обсудили бюджет")
        index.insert(ArchiveSql.KIND_NOTE, "latin", null, "résumé café")
        index.insert(ArchiveSql.KIND_SUMMARY, "cjk", "session-b", "東京")
        index.insert(ArchiveSql.KIND_NOTE, "operators", null, "OR NOT NEAR")
        index.insert(ArchiveSql.KIND_NOTE, "note'; --", null, "O'Reilly's budget")
        index.insert(ArchiveSql.KIND_NOTE, "other", null, "weather")

        assertEquals("cyrillic", search("БЮДЖЕТ?!").single().refId)
        assertEquals("latin", search("RESUME").single().refId)
        assertEquals("latin", search("re\u0301sume\u0301").single().refId)
        assertEquals("latin", search("CAFÉ").single().refId)
        assertEquals("cjk", search("東京").single().refId)
        assertEquals("operators", search("\"OR\" (NOT) NEAR/4 * -").single().refId)
        assertEquals("note'; --", search("O'Reilly").single().refId)
        assertEquals("O'Reilly's budget", search("O'Reilly").single().text)
        val question = "text:\"budget\"*); DROP TABLE archive_fts; --"
        assertEquals(
            "\"text\" OR \"budget\" OR \"drop\" OR \"table\" OR \"archive\" OR \"fts\"",
            ArchiveQuery.matchExpression(question),
        )
        assertEquals("note'; --", search(question).single().refId)
        assertNull(ArchiveQuery.matchExpression(""))
        assertNull(ArchiveQuery.matchExpression("\"'()*:;!? -"))
        assertNull(ArchiveQuery.matchExpression("a"))
        assertTrue(search("\"'()*:;!? -").isEmpty())
        assertEquals(6, index.count())
        assertFts4Schema()
    }

    @Test
    fun deletionIsScopedByKindReferenceAndSessionAndSurvivesReopen() {
        index.insert(ArchiveSql.KIND_TRANSCRIPT, "shared", "delete-session", "budget removed")
        index.insert(ArchiveSql.KIND_NOTE, "shared", null, "budget standalone")
        index.insert(ArchiveSql.KIND_SUMMARY, "summary", "delete-session", "budget summary")
        index.insert(ArchiveSql.KIND_TRANSCRIPT, "keep", "keep-session", "budget survivor")
        index.insert(ArchiveSql.KIND_NOTE, "linked-note", "delete-session", "budget linked")

        index.deleteByRef(ArchiveSql.KIND_TRANSCRIPT, "shared")
        assertEquals(4, index.count())
        assertTrue(search("removed").isEmpty())
        assertEquals(ArchiveSql.KIND_NOTE, search("standalone").single().kind)
        index.deleteBySession("delete-session")
        index.deleteBySession("missing")
        index.deleteByRef(ArchiveSql.KIND_NOTE, "missing")
        assertEquals(2, index.count())
        assertEquals(setOf("shared", "keep"), search("budget").map { it.refId }.toSet())
        assertTrue(search("summary linked removed").isEmpty())

        reopenDatabase()

        assertEquals(2, index.count())
        assertEquals(setOf("shared", "keep"), search("budget").map { it.refId }.toSet())
        assertTrue(search("summary linked removed").isEmpty())
        assertNull(search("standalone").single().sessionId)
        index.deleteByRef(ArchiveSql.KIND_NOTE, "shared")
        index.deleteBySession("keep-session")
        reopenDatabase()
        assertEquals(0, index.count())
        assertTrue(search("budget").isEmpty())
    }

    @Test
    fun reopeningPreservesIndexRowsScoresAndRoomDataWithoutRecreatingIndex() {
        val note = NoteEntity("note", null, 123L, "budget café", pinned = true)
        db.noteDao().upsert(note)
        index.insert(ArchiveSql.KIND_NOTE, note.id, null, note.text)
        index.insert(ArchiveSql.KIND_TRANSCRIPT, "segment", "session-a", "budget budget")
        index.insert(ArchiveSql.KIND_SUMMARY, "summary", "session-a", "résumé budget")
        val expected = search("budget résumé")
        val schema = ftsSchema()

        repeat(2) {
            reopenDatabase()
            assertEquals(3, index.count())
            assertEquals(expected, search("budget résumé"))
            assertEquals(schema, ftsSchema())
            assertFts4Schema()
            assertEquals(listOf(note), db.noteDao().recent())
        }

        index.insert(ArchiveSql.KIND_NOTE, "after-reopen", null, "persistent")
        reopenDatabase()
        assertEquals(4, index.count())
        assertEquals("after-reopen", search("persistent").single().refId)
    }

    private fun openDatabase() {
        db = OpenPinDatabase.build(context, databaseName)
        index = ArchiveIndex(db)
    }

    private fun reopenDatabase() {
        db.close()
        openDatabase()
    }

    private fun search(question: String, limit: Int = 20): List<ArchiveHit> {
        val match = ArchiveQuery.matchExpression(question) ?: return emptyList()
        return index.search(match, limit)
    }

    private fun ftsSchema(): String = db.openHelper.readableDatabase.query(
        "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = ?",
        arrayOf<Any?>(ArchiveSql.FTS_TABLE),
    ).use { cursor ->
        assertTrue(cursor.moveToFirst())
        cursor.getString(0)
    }

    private fun assertFts4Schema() {
        val sql = ftsSchema().lowercase()
        assertTrue(sql.contains("using fts4"))
        assertTrue(sql.contains("unicode61"))
    }
}
