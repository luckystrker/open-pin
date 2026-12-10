package com.openpin.ui.compose

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Formatting helpers shared by the screens. All times are local. */
object Format {

    fun date(ms: Long): LocalDate =
        Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()

    fun dayKey(ms: Long): String = date(ms).toString()

    fun clock(ms: Long): String =
        Instant.ofEpochMilli(ms)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault()))

    fun dayLabel(ms: Long): String =
        Instant.ofEpochMilli(ms)
            .atZone(ZoneId.systemDefault())
            .format(localizedPattern("EEE, MMM d", "EEE, d MMM"))

    fun fullDate(ms: Long): String =
        Instant.ofEpochMilli(ms)
            .atZone(ZoneId.systemDefault())
            .format(localizedPattern("EEEE, MMMM d", "EEEE, d MMMM"))

    fun dateTime(ms: Long): String =
        Instant.ofEpochMilli(ms)
            .atZone(ZoneId.systemDefault())
            .format(localizedPattern("MMM d, HH:mm", "d MMM, HH:mm"))

    private fun localizedPattern(english: String, russian: String): DateTimeFormatter =
        DateTimeFormatter.ofPattern(
            if (Locale.getDefault().language == "ru") russian else english,
            Locale.getDefault(),
        )

    /** `m:ss`, or `h:mm:ss` past an hour. */
    fun duration(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        val hours = total / 3600
        val minutes = (total % 3600) / 60
        val seconds = total % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    fun elapsed(startedAtMs: Long, nowMs: Long): String =
        duration((nowMs - startedAtMs).coerceAtLeast(0))

    fun startOfDay(ms: Long): Long =
        date(ms).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    fun startOfNextDay(ms: Long): Long =
        date(ms).plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    fun isToday(ms: Long, nowMs: Long = System.currentTimeMillis()): Boolean =
        date(ms) == date(nowMs)

    fun relativeDay(ms: Long, nowMs: Long = System.currentTimeMillis()): RelativeDay =
        when (date(ms)) {
            date(nowMs) -> RelativeDay.TODAY
            date(nowMs).minusDays(1) -> RelativeDay.YESTERDAY
            else -> RelativeDay.OTHER
        }

    enum class RelativeDay { TODAY, YESTERDAY, OTHER }
}
