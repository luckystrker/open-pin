package com.openpin.ui.compose.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.List
import androidx.compose.material.icons.outlined.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import com.openpin.ui.compose.design.BProgressBar
import com.openpin.ui.compose.design.BSecondaryButton
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openpin.ui.R
import com.openpin.ui.compose.AppViewModel
import com.openpin.ui.compose.Format
import com.openpin.ui.compose.RecordingListItem
import com.openpin.ui.compose.design.BBottomBar
import com.openpin.ui.compose.design.BEmptyState
import com.openpin.ui.compose.design.BSpacing
import com.openpin.ui.compose.design.BTextField
import com.openpin.ui.compose.design.BTopBar
import com.openpin.ui.compose.design.BType
import com.openpin.ui.compose.design.LocalBColors
import kotlinx.coroutines.delay

@Composable
fun RecordingsScreen(
    vm: AppViewModel,
    onTab: (String) -> Unit,
    onOpenRecording: (String, String) -> Unit,
) {
    val colors = LocalBColors.current
    val analyzing by vm.analyzing.collectAsStateWithLifecycle()
    val transcribing by vm.transcribing.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var applied by remember { mutableStateOf(query.trim()) }
    var limit by rememberSaveable { mutableStateOf(50) }
    LaunchedEffect(query) {
        if (query.isNotBlank()) delay(220)
        if (query.trim() != applied) {
            limit = 50
            applied = query.trim()
        }
    }
    val rows by androidx.compose.runtime.key(applied) {
        remember(applied, limit) { vm.recordings(applied, limit) }
            .collectAsStateWithLifecycle(initialValue = null)
    }
    val visible = rows.orEmpty()
    val total = visible.firstOrNull()?.total ?: 0
    val pending = rows == null || query.trim() != applied
    val groups = remember(visible) { visible.groupBy { Format.dayKey(it.startedAtMs) } }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .statusBarsPadding().navigationBarsPadding(),
    ) {
        BTopBar(title = stringResource(R.string.tab_recordings))
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = BSpacing.xxl),
        ) {
            item {
                Column(Modifier.padding(horizontal = BSpacing.screen, vertical = BSpacing.md)) {
                    BTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = stringResource(R.string.recordings_search_label),
                        placeholder = stringResource(R.string.recordings_search_hint),
                        trailingIcon = if (query.isEmpty()) null else ({
                            androidx.compose.material3.IconButton(onClick = { query = "" }) {
                                androidx.compose.material3.Icon(
                                    Icons.Outlined.Close, stringResource(R.string.clear_search)
                                )
                            }
                        }),
                    )
                    Spacer(Modifier.height(BSpacing.sm))
                    if (pending) BProgressBar(null) else androidx.compose.material3.Text(
                        pluralStringResource(R.plurals.recordings_count, total, total),
                        style = BType.caption,
                        color = colors.muted,
                    )
                }
            }
            if (visible.isEmpty() && !pending) {
                item {
                    BEmptyState(
                        title = if (query.isBlank()) {
                            stringResource(R.string.recordings_empty_title)
                        } else {
                            stringResource(R.string.recordings_no_hits)
                        },
                        body = if (query.isBlank()) {
                            stringResource(R.string.recordings_empty_body)
                        } else {
                            stringResource(R.string.recordings_no_hits_body, query)
                        },
                        icon = Icons.Outlined.List,
                    )
                }
            } else {
                groups.forEach { (dayKey, daySessions) ->
                    item(key = "day-$dayKey") {
                        DayHeader(
                            firstAtMs = daySessions.first().startedAtMs,
                            count = if (visible.size == total) daySessions.size else null,
                        )
                    }
                    items(daySessions, key = { it.id }) { session ->
                        RecordingListItem(
                            startedAtMs = session.startedAtMs,
                            durationMs = session.durationMs,
                            transcript = session.preview,
                            cardTitle = session.title,
                            summary = session.tldr,
                            taskCount = session.taskCount,
                            transcribing = session.id in transcribing,
                            analyzing = session.id in analyzing,
                            search = applied,
                            match = session.excerpt,
                            onClick = { onOpenRecording(session.id, applied) },
                        )
                    }
                }
                if (total > visible.size) item {
                    BSecondaryButton(
                        stringResource(R.string.recordings_more),
                        { limit += 50 },
                        Modifier.fillMaxWidth().padding(BSpacing.screen),
                        enabled = !pending && visible.size == limit,
                    )
                }
            }
        }
        BBottomBar(selected = "recordings", onSelect = onTab)
    }
}

@Composable
private fun DayHeader(firstAtMs: Long, count: Int?) {
    val colors = LocalBColors.current
    val label = when (Format.relativeDay(firstAtMs)) {
        Format.RelativeDay.TODAY -> stringResource(R.string.day_today)
        Format.RelativeDay.YESTERDAY -> stringResource(R.string.day_yesterday)
        Format.RelativeDay.OTHER -> Format.dayLabel(firstAtMs)
    }
    androidx.compose.foundation.layout.Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = BSpacing.screen, end = BSpacing.screen, top = BSpacing.lg, bottom = 2.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
    ) {
        androidx.compose.material3.Text(
            label,
            style = BType.title.copy(fontSize = 14.sp),
            color = colors.ink,
        )
        if (count != null) androidx.compose.material3.Text(
            pluralStringResource(R.plurals.recordings_count, count, count),
            style = BType.caption,
            color = colors.muted,
        )
    }
}
