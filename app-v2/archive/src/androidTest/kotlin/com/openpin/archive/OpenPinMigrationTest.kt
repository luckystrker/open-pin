package com.openpin.archive

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class OpenPinMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        OpenPinDatabase::class.java,
    )

    @Test
    fun migratesV2ToV3AndPreservesExistingRows() {
        val name = "migration-${UUID.randomUUID()}.db"
        val v2 = helper.createDatabase(name, 2)
        try {
            v2.execSQL(
                "INSERT INTO sessions " +
                    "(id, deviceId, startedAtMs, endedAtMs, mode, trigger, durationMs, " +
                    "chunks, storedOffline, synced, transcript, audioPath) " +
                    "VALUES ('s1', NULL, 1000, 2000, 'dictation', 'button', 1000, 1, 0, 1, " +
                    "'kept transcript', NULL)"
            )
            v2.execSQL(
                "INSERT INTO transcript_segments " +
                    "(id, sessionId, ordinal, startedAtMs, text, isFinal) " +
                    "VALUES ('s1:final', 's1', 0, 1000, 'kept transcript', 1)"
            )
            v2.execSQL(
                "INSERT INTO summaries (id, sessionId, createdAtMs, text, model) " +
                    "VALUES ('sum1', 's1', 1500, 'kept summary', 'test')"
            )
        } finally {
            v2.close()
        }

        val v3 = helper.runMigrationsAndValidate(name, 3, true, OpenPinDatabase.MIGRATION_2_3)
        try {
            v3.query("SELECT transcript FROM sessions WHERE id = 's1'").use { cursor ->
                cursor.moveToFirst()
                assertEquals("kept transcript", cursor.getString(0))
            }
            v3.query("SELECT count(*) FROM transcript_segments WHERE sessionId = 's1'").use {
                it.moveToFirst()
                assertEquals(1, it.getInt(0))
            }
            v3.query("SELECT text FROM summaries WHERE sessionId = 's1'").use {
                it.moveToFirst()
                assertEquals("kept summary", it.getString(0))
            }
            v3.query("SELECT count(*) FROM meeting_cards").use {
                it.moveToFirst()
                assertEquals(0, it.getInt(0))
            }
            v3.execSQL(
                "INSERT INTO tasks (id, sessionId, text, owner, dueAtMs, dueText, status, source, createdAtMs) " +
                    "VALUES ('t1', 's1', 'test task', NULL, NULL, NULL, 'OPEN', 'analysis', 3000)"
            )
            v3.query("SELECT count(*) FROM tasks").use {
                it.moveToFirst()
                assertEquals(1, it.getInt(0))
            }
        } finally {
            v3.close()
        }
    }
}
