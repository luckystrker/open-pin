package com.openpin.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import com.openpin.protocol.archive.ArchiveQuery
import com.openpin.ui.compose.design.LocalBColors

internal fun readingBlocks(text: String): List<String> {
    val result = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
        val end = minOf(start + 480, text.length)
        val stop = if (end == text.length) end else {
            val space = text.lastIndexOf(' ', end)
            if (space > start) space + 1 else end
        }
        result += text.substring(start, stop)
        start = stop
    }
    return result
}

internal fun matchesSearch(text: String, query: String) =
    query.isNotBlank() && ArchiveQuery.highlights(text, query).isNotEmpty()

@Composable
internal fun highlighted(text: String, query: String): androidx.compose.ui.text.AnnotatedString {
    val colors = LocalBColors.current
    return buildAnnotatedString {
        append(text)
        if (query.isNotBlank()) ArchiveQuery.highlights(text, query).forEach {
            addStyle(SpanStyle(color = colors.red, background = colors.softRed,
                fontWeight = FontWeight.SemiBold), it.first, it.last + 1)
        }
    }
}
