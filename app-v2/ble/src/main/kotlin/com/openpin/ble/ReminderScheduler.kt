package com.openpin.ble

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.openpin.archive.ArchiveRepository
import com.openpin.archive.MemoryEntity
import com.openpin.archive.OpenPinDatabase
import com.openpin.protocol.reminder.ReminderRules

/**
 * Inexact local reminders. We deliberately do not request
 * `SCHEDULE_EXACT_ALARM`: a reminder may arrive a few minutes late under Doze,
 * which is acceptable for a personal archive and avoids a sensitive permission.
 *
 * The alarm carries the memory id and a short text so the receiver does not
 * need to open the database just to draw a notification.
 */
class ReminderScheduler(
    private val context: Context,
    private val archive: ArchiveRepository,
) {

    fun schedule(memory: MemoryEntity) {
        val at = memory.remindAtMs
        if (!ReminderRules.shouldSchedule(at, System.currentTimeMillis())) {
            clear(memory.id)
            return
        }
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        manager.setAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP,
            at!!,
            pendingIntent(memory, PendingIntent.FLAG_UPDATE_CURRENT),
        )
    }

    fun clear(memoryId: String) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            context,
            ReminderRules.requestCode(memoryId),
            Intent(context, reminderReceiverClass(context)).putExtra(EXTRA_MEMORY_ID, memoryId),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        ) ?: return
        manager.cancel(pi)
        pi.cancel()
    }

    fun rescheduleAll() {
        val now = System.currentTimeMillis()
        archive.upcomingReminders(now).forEach { schedule(it) }
    }

    private fun pendingIntent(memory: MemoryEntity, flags: Int): PendingIntent {
        val intent = Intent(context, reminderReceiverClass(context)).apply {
            putExtra(EXTRA_MEMORY_ID, memory.id)
            putExtra(EXTRA_TEXT, memory.text.take(280))
            putExtra(EXTRA_KIND, memory.kind)
        }
        return PendingIntent.getBroadcast(
            context,
            ReminderRules.requestCode(memory.id),
            intent,
            flags or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * The receiver lives in `:service`, which this module must not depend on.
     * It is resolved by name at runtime; the manifest declares it. When the
     * receiver is missing (for example in a unit-test host), scheduling is a
     * no-op instead of a crash.
     */
    private fun reminderReceiverClass(context: Context): Class<*> = try {
        Class.forName(RECEIVER, false, context.classLoader)
    } catch (e: ClassNotFoundException) {
        ReminderFallbackReceiver::class.java
    }

    /** A receiver that exists only so Class.forName has a safe target. */
    class ReminderFallbackReceiver : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = Unit
    }

    companion object {
        const val RECEIVER = "com.openpin.service.ReminderReceiver"
        const val EXTRA_MEMORY_ID = "memory_id"
        const val EXTRA_TEXT = "text"
        const val EXTRA_KIND = "kind"
        const val CHANNEL_ID = "reminders"
    }
}

/** Boot/timezone entry point used by `:service` and tests. */
object ReminderBootstrap {

    fun reschedule(context: Context) {
        val db = OpenPinDatabase.get(context)
        ReminderScheduler(context, ArchiveRepository(db)).rescheduleAll()
    }
}
