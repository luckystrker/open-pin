package com.openpin.archive

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openpin.protocol.archive.ArchiveSql
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
    fun replacingTranscriptKeepsSummariesAndHonoursDeletion() {
        seedSession("s1", "first")
        repo.saveSummary("s1", "review moved", "test-model")
        assertTrue(repo.saveTranscript("s1", "second", 100))
        db.sessionDao().upsert(checkNotNull(db.sessionDao().byId("s1")).copy(audioPath = "s1.wav"))
        assertEquals("second", db.transcriptDao().forSession("s1").single().text)
        assertEquals("review moved", db.summaryDao().forSession("s1").single().text)
        repo.deleteSession("s1")
        assertTrue(!repo.saveTranscript("s1", "late", 100))
        assertNull(repo.detail("s1"))
        assertTrue(repo.search("late").isEmpty())
    }

    @Test
    fun offlineProjectionAndFullTextContext() = runBlocking {
        val text = "запись ".repeat(120) + "встреча вечером"
        seedSession("offline", text)
        val session = checkNotNull(repo.session("offline"))
        db.sessionDao().upsert(session.copy(storedOffline = true, audioPath = "offline.wav"))
        val row = repo.recordings("встреча", 50).first().single()
        assertTrue(row.excerpt.orEmpty().contains("встреча вечером"))
        assertEquals(1, row.total)
        assertTrue(repo.offline().first().single().hasAudio)
        assertEquals(text.toByteArray().size.toLong(), repo.textBytes())
    }

    @Test
    fun cuesAreRelativeToTheSavedSessionAndAreReplacedTogether() {
        seedSession("timed", "early")
        val cues = listOf(
            com.openpin.protocol.stt.SpeechCue(0L, "First"),
            com.openpin.protocol.stt.SpeechCue(2300L, "second"),
        )
        assertTrue(repo.saveTranscript("timed", "First second", 9000L, cues))
        val detail = checkNotNull(repo.detail("timed"))
        assertEquals(listOf(1L, 2301L), detail.segments.map { it.startedAtMs })
        assertEquals("First second", detail.session.transcript)
        assertEquals(1, repo.search("second").size)
        assertTrue(repo.saveTranscript("timed", "Replacement", 1L))
        assertEquals("Replacement", db.transcriptDao().forSession("timed").single().text)
        assertTrue(repo.search("second").isEmpty())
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
    fun reanalysisPreservesDoneTasksAndSavedMemories() {
        seedSession("s1", "Anna will send the mockups by Friday")
        val firstCard = card("s1", "Launch")
        val firstTask = task("t1", "s1", "Anna: send mockups")
        val firstMemory = memory("m1", "s1", "Anna sends mockups by Friday", "SUGGESTED")
        repo.saveAnalysis(firstCard, listOf(firstTask), listOf(firstMemory))

        repo.saveTask(firstTask.copy(status = "DONE"))
        repo.setMemoryStatus("m1", "SAVED")

        val secondTask = task("t2", "s1", "Anna: send mockups")
        val newTask = task("t3", "s1", "Book a review")
        val secondMemory = memory("m2", "s1", "Anna sends mockups by Friday", "SUGGESTED")
        val newMemory = memory("m3", "s1", "Review is booked", "SUGGESTED")
        repo.saveAnalysis(
            card("s1", "Launch v2"),
            listOf(secondTask, newTask),
            listOf(secondMemory, newMemory),
        )

        val tasks = repo.tasks("s1").associateBy { it.text }
        assertEquals("DONE", tasks["Anna: send mockups"]!!.status)
        assertEquals("t1", tasks["Anna: send mockups"]!!.id)
        assertTrue(tasks.containsKey("Book a review"))

        val memories = repo.memories("s1").filter { it.text == "Anna sends mockups by Friday" }
        assertEquals(1, memories.size)
        assertEquals("SAVED", memories.single().status)
        assertEquals(1, repo.memories("s1").count { it.text == "Review is booked" })
    }

    @Test
    fun analysisDoesNotResurrectADeletedSession() {
        seedSession("s1", "temporary conversation")
        repo.deleteSession("s1")

        repo.saveAnalysis(
            card("s1", "Deleted"),
            listOf(task("t1", "s1", "orphan task")),
            listOf(memory("m1", "s1", "orphan memory", "SUGGESTED")),
        )

        assertNull(repo.card("s1"))
        assertTrue(repo.tasks("s1").isEmpty())
        assertTrue(repo.memories("s1").isEmpty())
        assertEquals(0, ArchiveIndex(db).count())
    }

    @Test
    fun deleteSessionRemovesDerivedRowsAndSearchRows() {
        seedSession("s1", "launch notes")
        repo.saveAnalysis(
            card("s1", "Launch"),
            listOf(task("t1", "s1", "Ship it")),
            listOf(memory("m1", "s1", "Ship Friday", "SUGGESTED")),
        )
        repo.setMemoryStatus("m1", "SAVED")
        assertTrue(ArchiveIndex(db).search("Ship").isNotEmpty())

        repo.deleteSession("s1")

        assertNull(repo.card("s1"))
        assertTrue(repo.tasks("s1").isEmpty())
        assertTrue(repo.memories("s1").isEmpty())
        assertEquals(0, ArchiveIndex(db).count())
    }

    @Test
    fun chatIsIndexedAndCleared() {
        repo.saveChatMessage(
            ChatMessageEntity(
                id = "chat1",
                role = "user",
                text = "remember the secret password",
                citationsJson = "[]",
                createdAtMs = 1L,
            )
        )
        assertTrue(repo.search("secret password").any { it.kind == ArchiveSql.KIND_CHAT })
        repo.clearChat()
        assertTrue(repo.search("secret password").isEmpty())
    }

    @Test
    fun deletingSessionInvalidatesItsDayDigest() {
        seedSession("s1", "launch notes")
        val dayKey = java.time.Instant.ofEpochMilli(1L)
            .atZone(java.time.ZoneId.systemDefault())
            .toLocalDate()
            .toString()
        repo.saveDigest(
            DailyDigestEntity(
                dayKey = dayKey,
                headline = "Launch",
                summary = "Summary",
                highlightsJson = "[]",
                openTasksJson = "[]",
                model = "test",
                createdAtMs = 1L,
            )
        )
        assertNotNull(repo.digest(dayKey))
        repo.deleteSession("s1")
        assertNull(repo.digest(dayKey))
    }

    @Test
    fun onlySavedMemoriesAreSearchable() {
        val memory = memory("m1", "s1", "bring the signed contract", "SAVED")
        repo.saveMemory(memory)
        assertTrue(repo.search("signed contract").any { it.kind == ArchiveSql.KIND_MEMORY })
        repo.setMemoryStatus("m1", "ARCHIVED")
        assertTrue(repo.search("signed contract").isEmpty())
    }

    @Test
    fun upcomingRemindersContainOnlySavedMemories() {
        val now = System.currentTimeMillis()
        repo.saveMemory(memory("m1", "s1", "saved future", "SAVED").copy(remindAtMs = now + 60_000))
        repo.saveMemory(memory("m2", "s1", "suggested future", "SUGGESTED").copy(remindAtMs = now + 60_000))
        repo.saveMemory(memory("m3", "s1", "archived future", "ARCHIVED").copy(remindAtMs = now + 60_000))
        repo.saveMemory(memory("m4", "s1", "saved past", "SAVED").copy(remindAtMs = now - 60_000))

        assertEquals(listOf("m1"), repo.upcomingReminders(now).map { it.id })
    }

    @Test
    fun assistantRetrievalExcludesChatBeforeTheLimit() {
        seedSession("s1", "the launch is Friday")
        repeat(12) { index ->
            repo.saveChatMessage(
                ChatMessageEntity(
                    id = "chat-$index",
                    role = "user",
                    text = "launch chat message $index",
                    citationsJson = "[]",
                    createdAtMs = 10L + index,
                )
            )
        }

        assertTrue(repo.search("launch", limit = 20).any { it.kind == ArchiveSql.KIND_CHAT })

        val assistantHits = repo.search("launch", limit = 1, excludeChat = true)
        assertEquals(1, assistantHits.size)
        assertEquals(ArchiveSql.KIND_TRANSCRIPT, assistantHits.single().kind)
    }

    @Test
    fun memoryUpdateDoesNotResurrectADeletedRow() {
        repo.saveMemory(memory("m1", "s1", "delete me", "SAVED"))
        repo.deleteMemory("m1")

        assertNull(repo.updateMemory("m1") { it.copy(status = "ARCHIVED") })
        assertNull(repo.memory("m1"))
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

    private fun card(sessionId: String, title: String) = MeetingCardEntity(
        sessionId = sessionId,
        title = title,
        tldr = "summary",
        keyPointsJson = "[]",
        decisionsJson = "[]",
        questionsJson = "[]",
        topicsJson = "[]",
        model = "test",
        createdAtMs = 1L,
    )

    private fun task(id: String, sessionId: String, text: String) = TaskEntity(
        id = id,
        sessionId = sessionId,
        text = text,
        owner = null,
        dueAtMs = null,
        dueText = null,
        status = "OPEN",
        source = "analysis",
        createdAtMs = 1L,
    )

    private fun memory(
        id: String,
        sessionId: String,
        text: String,
        status: String,
    ) = MemoryEntity(
        id = id,
        text = text,
        kind = "promise",
        sourceSessionId = sessionId,
        sourceQuote = null,
        status = status,
        remindAtMs = null,
        createdAtMs = 1L,
    )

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
