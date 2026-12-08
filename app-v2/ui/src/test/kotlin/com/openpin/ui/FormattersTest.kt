package com.openpin.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FormattersTest {

    @Test
    fun clockFormatsMinutesAndSeconds() {
        assertEquals("0:07", Formatters.clock(7_400))
        assertEquals("12:34", Formatters.clock(754_000))
        assertEquals("1:02:03", Formatters.clock(3_723_000))
        assertEquals("0:00", Formatters.clock(-5))
    }

    @Test
    fun durationUsesHumanUnits() {
        assertEquals("7 с", Formatters.duration(7_400))
        assertEquals("3 мин 20 с", Formatters.duration(200_000))
        assertEquals("2 ч 01 мин", Formatters.duration(7_260_000))
    }

    @Test
    fun bytesUseBinaryPrefixes() {
        assertEquals("512 Б", Formatters.bytes(512))
        assertEquals("1,0 КБ", Formatters.bytes(1024))
        assertEquals("1,5 МБ", Formatters.bytes(1024 * 1024 + 512 * 1024))
    }

    @Test
    fun shortIdKeepsTheFirstEightCharacters() {
        assertEquals("030a1118…", Formatters.shortId("030a1118-1f26-4d34-bb42-4950575e656c"))
        assertEquals("short", Formatters.shortId("short"))
    }
}
