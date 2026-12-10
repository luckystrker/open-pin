package com.openpin.ui.compose

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class FormatTest {

    @Test
    fun `duration is m ss under an hour`() {
        assertEquals("0:00", Format.duration(0))
        assertEquals("0:09", Format.duration(9_400))
        assertEquals("4:12", Format.duration(252_000))
        assertEquals("59:59", Format.duration(3_599_000))
    }

    @Test
    fun `duration adds hours past sixty minutes`() {
        assertEquals("1:00:00", Format.duration(3_600_000))
        assertEquals("2:03:04", Format.duration(7_384_000))
    }

    @Test
    fun `day keys are local calendar days`() {
        val zone = ZoneId.systemDefault()
        val noon = LocalDate.of(2026, 12, 9)
            .atTime(12, 0)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        assertEquals("2026-12-09", Format.dayKey(noon))
        assertEquals(
            LocalDate.of(2026, 12, 10).atStartOfDay(zone).toInstant().toEpochMilli(),
            Format.startOfNextDay(noon),
        )
    }

    @Test
    fun `relative day recognises today and yesterday`() {
        val zone = ZoneId.systemDefault()
        val now = LocalDate.of(2026, 12, 9).atTime(18, 0).atZone(zone)
            .toInstant().toEpochMilli()
        val yesterday = LocalDate.of(2026, 12, 8).atTime(9, 0).atZone(zone)
            .toInstant().toEpochMilli()
        val older = LocalDate.of(2026, 12, 1).atTime(9, 0).atZone(zone)
            .toInstant().toEpochMilli()
        assertEquals(Format.RelativeDay.TODAY, Format.relativeDay(now, now))
        assertEquals(Format.RelativeDay.YESTERDAY, Format.relativeDay(yesterday, now))
        assertEquals(Format.RelativeDay.OTHER, Format.relativeDay(older, now))
    }

    @Test
    fun `russian date puts the day before the month`() {
        val previous = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ru-RU"))
            val zone = ZoneId.systemDefault()
            val at = LocalDate.of(2026, 12, 10).atTime(3, 40).atZone(zone)
                .toInstant().toEpochMilli()
            assertEquals("10 дек., 03:40", Format.dateTime(at))
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }
}
