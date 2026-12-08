package com.openpin.archive

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openpin.protocol.archive.ArchiveSql
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ArchiveRepositoryInstrumentedTest {

    private lateinit var context: Context
    private lateinit var databaseName: String
    private lateinit var db: OpenPinDatabase
    private lateinit var repo: ArchiveRepository

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        databaseName = "archive-repo-${UUID.randomUUID()}.db"
        db = OpenPinDatabase.build(context, databaseName)
        repo = ArchiveRepository(db)
    }

    @After
    fun tearDown() {
        if (::db.isInitialized) db.close()
        if (::context.isInitialized && ::databaseName.isInitialized) {
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun summaryIsStoredAndIndexed() {
        seedSession("s1", "we agreed to move the review")
        repo.saveSummary("s1", "review moved", "test-model")

        val detail = repo.detail("s1")
        assertNotNull(detail)
        assertEquals("review moved", detail!!.summaries.single().text)
        val hits = repo.search("review moved")
        assertTrue(hits.any { it.kind == ArchiveSql.KIND_SUMMARY && it.text == "review moved" })
    }

    @Test
    fun deletingASessionAlsoRemovesItsTextCommandsAndAudit() {
        seedSession("s1", "secret conversation")
        db.commandDao().upsert(
            CommandEntity(
                id = "c1", sessionId = "s1", endpointId = "hook",
                utterance = "do it", intent = "command", argsJson = "{}",
                transcript = "secret conversation", policy = "APP",
                status = "SUCCESS", prompt = "", result = "ok", error = null,
                dispatchCount = 1, createdAtMs = 1L,
            )
        )
        db.auditDao().insert(
            AuditEntryEntity(
                id = "a1", commandId = "c1", endpointId = "hook",
                action = "DISPATCH", outcome = "ok", statusCode = 200,
                latencyMs = 5, request = "secret", response = "ok",
                detail = null, createdAtMs = 2L,
            )
        )
        db.noteDao().upsert(NoteEntity("n1", "s1", 3L, "secret note"))
        ArchiveIndex(db).insert(
            ArchiveSql.KIND_TRANSCRIPT, "s1:final", "s1", "secret conversation"
        )
        ArchiveIndex(db).insert(ArchiveSql.KIND_NOTE, "n1", "s1", "secret note")

        val audioPath = "/tmp/${UUID.randomUUID()}.wav"
        db.sessionDao().upsert(db.sessionDao().byId("s1")!!.copy(audioPath = audioPath))
        assertEquals(audioPath, repo.deleteSession("s1"))

        assertNull(repo.session("s1"))
        assertNull(repo.detail("s1"))
        assertTrue(db.commandDao().recent().isEmpty())
        assertTrue(db.auditDao().forCommand("c1").isEmpty())
        assertTrue(db.noteDao().recent().isEmpty())
        assertEquals(0, ArchiveIndex(db).count())
    }

    private fun seedSession(id: String, text: String) {
        db.sessionDao().upsert(
            SessionEntity(
                id = id, deviceId = null, startedAtMs = 1L, endedAtMs = 2L,
                mode = "dictation", trigger = "button", durationMs = 1L,
                chunks = 1L, storedOffline = false, synced = true, transcript = text,
            )
        )
        ArchiveIndex(db).insert(ArchiveSql.KIND_TRANSCRIPT, "$id:final", id, text)
    }
}
