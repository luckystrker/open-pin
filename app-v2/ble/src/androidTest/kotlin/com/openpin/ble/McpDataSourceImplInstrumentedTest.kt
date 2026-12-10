package com.openpin.ble

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openpin.archive.ArchiveRepository
import com.openpin.archive.DailyDigestEntity
import com.openpin.archive.MeetingCardEntity
import com.openpin.archive.MemoryEntity
import com.openpin.archive.OpenPinDatabase
import com.openpin.archive.SessionEntity
import com.openpin.protocol.Json
import com.openpin.protocol.JsonValue
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class McpDataSourceImplInstrumentedTest {

    private lateinit var context: Context
    private lateinit var name: String
    private lateinit var db: OpenPinDatabase
    private lateinit var repo: ArchiveRepository
    private lateinit var source: McpDataSourceImpl

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        name = "mcp-source-${UUID.randomUUID()}.db"
        db = OpenPinDatabase.build(context, name)
        repo = ArchiveRepository(db)
        source = McpDataSourceImpl(repo)
    }

    @After
    fun tearDown() {
        db.close()
        context.deleteDatabase(name)
    }

    @Test
    fun dateFilterIsAppliedBeforeLimit() {
        seedSession("new", "2026-12-10")
        seedSession("old", "2026-12-09")
        val result = Json.parse(
            source.call(
                "list_recordings",
                Json.parse("""{"from":"2026-12-09","to":"2026-12-10","limit":1}"""),
            )
        ).asObjectOrNull()!!
        val recordings = result.entries["recordings"]!!.asArrayOrNull()!!
        assertEquals(1, recordings.items.size)
        assertEquals(
            "old",
            recordings.items[0].asObjectOrNull()!!
                .entries["id"]!!.asStringOrNull(),
        )
    }

    @Test
    fun dayDigestUsesTopLevelContractShape() {
        repo.saveDigest(
            DailyDigestEntity(
                dayKey = "2026-12-09",
                headline = "Launch day",
                summary = "Release set.",
                highlightsJson = "[]",
                openTasksJson = "[]",
                model = "test",
                createdAtMs = 1L,
            )
        )
        val result = Json.parse(
            source.call("get_day_digest", Json.parse("""{"date":"2026-12-09"}"""))
        ).asObjectOrNull()!!
        assertEquals("2026-12-09", result.entries["dayKey"]!!.asStringOrNull())
        assertEquals("Launch day", result.entries["headline"]!!.asStringOrNull())
        assertFalse(result.entries.containsKey("digest"))
    }

    @Test
    fun suggestedMemoryIsNotSearchableUntilSaved() {
        seedSession("s1", "2026-12-09")
        val memory = MemoryEntity(
            id = "m1",
            text = "Bring the secret mockups",
            kind = "promise",
            sourceSessionId = "s1",
            sourceQuote = null,
            status = "SUGGESTED",
            remindAtMs = null,
            createdAtMs = 1L,
        )
        repo.saveAnalysis(
            MeetingCardEntity(
                sessionId = "s1",
                title = "Launch",
                tldr = "Summary",
                keyPointsJson = "[]",
                decisionsJson = "[]",
                questionsJson = "[]",
                topicsJson = "[]",
                model = "test",
                createdAtMs = 1L,
            ),
            emptyList(),
            listOf(memory),
        )
        assertTrue(search("secret mockups").isEmpty())

        repo.setMemoryStatus("m1", "SAVED")
        assertTrue(search("secret mockups").isNotEmpty())
    }

    private fun search(query: String): List<String> {
        val result = Json.parse(
            source.call("search_archive", Json.parse("""{"query":"$query"}"""))
        ).asObjectOrNull()!!
        return result.entries["hits"]!!.asArrayOrNull()!!.items.mapNotNull {
            it.asObjectOrNull()?.entries?.get("kind")?.asStringOrNull()
        }
    }

    private fun seedSession(id: String, date: String) {
        val start = LocalDate.parse(date)
            .atStartOfDay(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
        db.sessionDao().upsert(
            SessionEntity(
                id = id,
                deviceId = null,
                startedAtMs = start,
                endedAtMs = start + 60_000,
                mode = "dictation",
                trigger = "button",
                durationMs = 60_000,
                chunks = 250,
                storedOffline = false,
                synced = true,
                transcript = "text $id",
            )
        )
    }
}
