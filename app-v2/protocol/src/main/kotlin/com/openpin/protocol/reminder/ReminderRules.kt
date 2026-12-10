package com.openpin.protocol.reminder

/**
 * The pure rules behind local reminders. Scheduling itself uses Android's
 * inexact AlarmManager; these helpers keep the policy testable on the JVM.
 */
object ReminderRules {

    /** A reminder more than a minute in the past is never scheduled. */
    const val MIN_LEAD_MS = 60_000L

    /** Stable request code for a memory row. Range is PendingIntent-safe. */
    fun requestCode(memoryId: String): Int =
        (memoryId.hashCode() and 0x7FFF_FFFF).let { if (it == 0) 1 else it }

    fun shouldSchedule(atMs: Long?, nowMs: Long): Boolean =
        atMs != null && atMs > nowMs + 1_000L

    /** Keeps a future timestamp, drops a stale one. */
    fun normalize(atMs: Long?, nowMs: Long): Long? =
        atMs?.takeIf { it > nowMs + 1_000L }

    /** The next reminder timestamp worth arming, or null when none. */
    fun nextAlarm(candidates: List<Long?>, nowMs: Long): Long? =
        candidates.filterNotNull()
            .filter { it > nowMs + 1_000L }
            .minOrNull()
}
