package com.openpin.ui

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Small, pure formatters used by the screens and unit-tested on the JVM. */
object Formatters {

    private val locale = Locale("ru", "RU")
    private val dateTime = DateTimeFormatter.ofPattern("d MMM, HH:mm", locale)
    private val timeOnly = DateTimeFormatter.ofPattern("HH:mm", locale)

    /** 0:07, 12:34, 1:02:03. */
    fun clock(ms: Long): String {
        val total = (ms.coerceAtLeast(0) / 1000)
        val hours = total / 3600
        val minutes = (total % 3600) / 60
        val seconds = total % 60
        return if (hours > 0) {
            String.format(locale, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(locale, "%d:%02d", minutes, seconds)
        }
    }

    /** "3 мин 20 с" for cards and dialogs. */
    fun duration(ms: Long): String {
        val total = ms.coerceAtLeast(0) / 1000
        val hours = total / 3600
        val minutes = (total % 3600) / 60
        val seconds = total % 60
        return when {
            hours > 0 -> "$hours ч ${minutes.toString().padStart(2, '0')} мин"
            minutes > 0 -> "$minutes мин $seconds с"
            else -> "$seconds с"
        }
    }

    fun dateTime(ms: Long): String =
        Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(dateTime)

    fun time(ms: Long): String =
        Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(timeOnly)

    fun relative(ms: Long, now: Long = System.currentTimeMillis()): String {
        val then = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
        val prefix = when (today.toEpochDay() - then.toEpochDay()) {
            0L -> "сегодня"
            1L -> "вчера"
            else -> Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("d MMMM", locale))
        }
        return "$prefix, ${time(ms)}"
    }

    fun bytes(count: Long): String {
        if (count < 1024) return "$count Б"
        val kb = count / 1024.0
        if (kb < 1024) return String.format(locale, "%.1f КБ", kb)
        return String.format(locale, "%.1f МБ", kb / 1024.0)
    }

    fun shortId(id: String): String =
        if (id.length <= 8) id else id.take(8) + "…"

    fun percent(value: Int): String = "${value.coerceIn(0, 100)}%"
}
