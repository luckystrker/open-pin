package com.openpin.ui.compose.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openpin.protocol.sync.SyncSession
import com.openpin.ui.R
import com.openpin.ui.compose.AppViewModel
import com.openpin.ui.compose.Format
import com.openpin.ui.compose.design.BBadge
import com.openpin.ui.compose.design.BBadgeTone
import com.openpin.ui.compose.design.BDivider
import com.openpin.ui.compose.design.BEmptyState
import com.openpin.ui.compose.design.BProgressBar
import com.openpin.ui.compose.design.BSecondaryButton
import com.openpin.ui.compose.design.BSpacing
import com.openpin.ui.compose.design.BTopBar
import com.openpin.ui.compose.design.BType
import com.openpin.ui.compose.design.LocalBColors

@Composable
fun SyncScreen(vm: AppViewModel, onBack: () -> Unit) {
    val colors = LocalBColors.current
    val sessions by vm.syncSessions.collectAsStateWithLifecycle()
    val progress by vm.syncProgress.collectAsStateWithLifecycle()

    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val listing by vm.listing.collectAsStateWithLifecycle()
    LaunchedEffect(snapshot.authed) {
        if (snapshot.authed) vm.requestOfflineList()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .statusBarsPadding().navigationBarsPadding(),
    ) {
        BTopBar(
            title = stringResource(R.string.sync_title),
            onBack = onBack,
        )
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = BSpacing.xxl),
        ) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = BSpacing.screen, vertical = BSpacing.md),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.sync_intro),
                        style = BType.caption,
                        color = colors.muted,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(BSpacing.sm))
                    BSecondaryButton(
                        text = stringResource(R.string.sync_refresh),
                        enabled = snapshot.authed && listing != true && progress == null,
                        onClick = vm::requestOfflineList,
                    )
                }
            }
            if (!snapshot.authed || listing != false) {
                item {
                    Text(
                        stringResource(when {
                            !snapshot.authed -> R.string.sync_link
                            listing == null -> R.string.sync_timeout
                            else -> R.string.sync_loading
                        }),
                        style = BType.body, color = colors.ink, modifier = Modifier.padding(BSpacing.screen),
                    )
                }
            } else if (sessions.isEmpty()) {
                item {
                    BEmptyState(
                        title = stringResource(R.string.sync_empty_title),
                        body = stringResource(R.string.sync_empty_body),
                        icon = Icons.Outlined.CloudDownload,
                    )
                }
            } else {
                items(sessions, key = { it.sessionId }) { session ->
                    SyncRow(
                        session = session,
                        canStart = progress == null,
                        progress = progress?.takeIf { it.first == session.sessionId },
                        onStart = { vm.startSync(session.sessionId) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SyncRow(
    session: SyncSession,
    canStart: Boolean,
    progress: Triple<String, Long, Long>?,
    onStart: () -> Unit,
) {
    val colors = LocalBColors.current
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = BSpacing.screen, vertical = BSpacing.md)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.sync_session, shortId(session.sessionId)),
                    style = BType.title,
                    color = colors.ink,
                    modifier = Modifier.weight(1f),
                )
                when {
                    session.corrupt -> BBadge(stringResource(R.string.sync_corrupt), BBadgeTone.LIVE)
                    progress != null -> BBadge(stringResource(R.string.sync_downloading), BBadgeTone.ACTION)
                    session.synced -> BBadge(stringResource(R.string.sync_done), BBadgeTone.SUCCESS)
                    session.offset > 0 -> BBadge(stringResource(R.string.sync_resume), BBadgeTone.NEUTRAL)
                    else -> BBadge(stringResource(R.string.sync_pending), BBadgeTone.NEUTRAL)
                }
            }
            Spacer(Modifier.height(4.dp))
            val retriesLabel = if (session.failures > 0) {
                stringResource(R.string.sync_retries, session.failures)
            } else {
                null
            }
            Text(
                buildString {
                    append(Format.duration(session.durationMs))
                    append(" · ")
                    append(sizeLabel(session.bytes))
                    if (retriesLabel != null) {
                        append(" · ")
                        append(retriesLabel)
                    }
                },
                style = BType.caption,
                color = colors.muted,
            )
            if (progress != null) {
                Spacer(Modifier.height(BSpacing.sm))
                val fraction = if (progress.third > 0) {
                    progress.second.toFloat() / progress.third
                } else {
                    0f
                }
                BProgressBar(progress = fraction)
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(
                        R.string.sync_progress,
                        sizeLabel(progress.second),
                        sizeLabel(progress.third),
                    ),
                    style = BType.caption,
                    color = colors.muted,
                )
            }
            if (canStart && !session.synced && !session.corrupt) {
                Spacer(Modifier.height(BSpacing.sm))
                BSecondaryButton(
                    text = stringResource(
                        if (session.offset > 0) R.string.sync_resume_action else R.string.sync_start
                    ),
                    onClick = onStart,
                )
            }
        }
        BDivider()
    }
}

private fun shortId(id: String): String = id.take(8)

private fun sizeLabel(bytes: Long): String = when {
    bytes >= 1_048_576 -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1_048_576.0)
    bytes >= 1_024 -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1_024.0)
    else -> "$bytes B"
}
