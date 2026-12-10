package com.openpin.app

import android.app.PendingIntent
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openpin.archive.ArchiveRepository
import com.openpin.archive.MemoryEntity
import com.openpin.archive.OpenPinDatabase
import com.openpin.ble.ReminderScheduler
import com.openpin.protocol.reminder.ReminderRules
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies the AlarmManager contract on a device: a future memory produces a
 * stable PendingIntent and cancelling removes it. This lives in `:app` because
 * only that module sees the real `ReminderReceiver` from `:service`.
 */
@RunWith(AndroidJUnit4::class)
class ReminderSchedulerInstrumentedTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: OpenPinDatabase
    private lateinit var repository: ArchiveRepository
    private lateinit var scheduler: ReminderScheduler

    @Before
    fun setUp() {
        context.deleteDatabase(NAME)
        db = OpenPinDatabase.build(context, NAME)
        repository = ArchiveRepository(db)
        scheduler = ReminderScheduler(context, repository)
    }

    @After
    fun tearDown() {
        futureIds.forEach { scheduler.clear(it) }
        context.deleteDatabase(NAME)
        db.close()
    }

    @Test
    fun futureReminderIsArmedAndCancelled() {
        val memory = memory("reminder-future", System.currentTimeMillis() + 120_000)
        repository.saveMemory(memory)

        scheduler.schedule(memory)
        assertNotNull(probe(memory.id))

        scheduler.clear(memory.id)
        assertNull(probe(memory.id))
    }

    @Test
    fun pastReminderIsNotArmed() {
        val memory = memory("reminder-past", System.currentTimeMillis() - 60_000)
        repository.saveMemory(memory)

        scheduler.schedule(memory)
        assertNull(probe(memory.id))
    }

    @Test
    fun bootRescheduleReArmsEveryFutureReminder() {
        val future = memory("reminder-boot", System.currentTimeMillis() + 180_000)
        val past = memory("reminder-old", System.currentTimeMillis() - 180_000)
        repository.saveMemory(future)
        repository.saveMemory(past)

        scheduler.rescheduleAll()

        assertNotNull(probe(future.id))
        assertNull(probe(past.id))
    }

    private val futureIds = mutableListOf<String>()

    private fun memory(id: String, atMs: Long): MemoryEntity {
        if (atMs > System.currentTimeMillis()) futureIds += id
        return MemoryEntity(
            id = id,
            text = "Call Anna about the launch",
            kind = "promise",
            sourceSessionId = null,
            sourceQuote = null,
            status = "SAVED",
            remindAtMs = atMs,
            createdAtMs = System.currentTimeMillis(),
        )
    }

    /** A null probe with the same identity proves the alarm PendingIntent exists. */
    private fun probe(memoryId: String): PendingIntent? {
        val receiver = Class.forName(ReminderScheduler.RECEIVER)
        val intent = Intent(context, receiver).putExtra(ReminderScheduler.EXTRA_MEMORY_ID, memoryId)
        return PendingIntent.getBroadcast(
            context,
            ReminderRules.requestCode(memoryId),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private companion object {
        const val NAME = "reminder-scheduler-test.db"
    }
}
