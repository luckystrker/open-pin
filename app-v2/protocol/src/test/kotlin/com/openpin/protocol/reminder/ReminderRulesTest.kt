package com.openpin.protocol.reminder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderRulesTest {

    @Test
    fun `future reminder is scheduled`() {
        assertTrue(ReminderRules.shouldSchedule(3_000, 1_000))
    }

    @Test
    fun `past and missing reminders are not scheduled`() {
        assertFalse(ReminderRules.shouldSchedule(500, 1_000))
        assertFalse(ReminderRules.shouldSchedule(null, 1_000))
        assertFalse(ReminderRules.shouldSchedule(1_000, 1_000))
    }

    @Test
    fun `request code is stable and positive`() {
        val id = "memory-42"
        assertEquals(ReminderRules.requestCode(id), ReminderRules.requestCode(id))
        assertTrue(ReminderRules.requestCode(id) > 0)
        assertNotEquals(ReminderRules.requestCode(id), ReminderRules.requestCode("memory-43"))
    }

    @Test
    fun `next alarm ignores past entries`() {
        val now = 10_000L
        assertEquals(15_000L, ReminderRules.nextAlarm(listOf(null, 5_000, 15_000, 20_000), now))
        assertEquals(null, ReminderRules.nextAlarm(listOf(null, 5_000), now))
    }

    @Test
    fun `normalize keeps only a future timestamp`() {
        val now = 10_000L
        assertEquals(20_000L, ReminderRules.normalize(20_000L, now))
        assertEquals(null, ReminderRules.normalize(5_000L, now))
        assertEquals(null, ReminderRules.normalize(null, now))
    }
}
