package com.openpin.ui.compose.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openpin.archive.MeetingCardEntity
import com.openpin.archive.SessionEntity
import com.openpin.ui.R
import com.openpin.ui.compose.AppViewModel
import com.openpin.ui.compose.Format
import com.openpin.ui.compose.RecordingListItem
import com.openpin.ui.compose.design.BBadge
import com.openpin.ui.compose.design.BBadgeTone
import com.openpin.ui.compose.design.BChip
import com.openpin.ui.compose.design.BDivider
import com.openpin.ui.compose.design.BEmptyState
import com.openpin.ui.compose.design.BPrimaryButton
import com.openpin.ui.compose.design.BSecondaryButton
import com.openpin.ui.compose.design.BSheet
import com.openpin.ui.compose.design.BSpacing
import com.openpin.ui.compose.design.BStatusDot
import com.openpin.ui.compose.design.BType
import com.openpin.ui.compose.design.BWaveform
import com.openpin.ui.compose.design.LocalBColors
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    vm: AppViewModel,
    onTab: (String) -> Unit,
    onOpenRecording: (String) -> Unit,
    onOpenAssistant: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenSettings: () -> Unit,
    onPair: () -> Unit = { onTab("pin") },
) {
    val colors = LocalBColors.current
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val cards by vm.cards.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val memories by vm.memories.collectAsStateWithLifecycle()
    val digests by vm.digests.collectAsStateWithLifecycle()
    val analyzing by vm.analyzing.collectAsStateWithLifecycle()
    val capture by vm.capture.collectAsStateWithLifecycle()
    val phone by vm.phoneSpeech.collectAsStateWithLifecycle()
    val partial by vm.partial.collectAsStateWithLifecycle()

    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val battery by vm.battery.collectAsStateWithLifecycle()
    val configured by vm.cloudConfigured.collectAsStateWithLifecycle()
    val paired by vm.tokenPresent.collectAsStateWithLifecycle()
    val transcribing by vm.transcribing.collectAsStateWithLifecycle()
    val speechReady = if (phone.selected) phone.installed else configured
    val liveAvailable = remember(capture?.startedAtMs, speechReady, phone.selected) {
        speechReady && (phone.selected || vm.providerSettings().sttCapability == "streaming")
    }
    val firstRun = !paired && sessions.isEmpty() && !snapshot.authed && capture == null

    val now = rememberNow(capture?.sessionId)
    val todayKey = Format.dayKey(now)
    val dayStart = Format.startOfDay(now)
    val dayEnd = Format.startOfNextDay(now)
    val todaySessions = sessions.filter { it.startedAtMs in dayStart until dayEnd }
    val cardsBySession = cards.associateBy { it.sessionId }
    val taskCounts = tasks.groupingBy { it.sessionId }.eachCount()
    val digest = digests.firstOrNull { it.dayKey == todayKey }
    val openTasks = tasks.count { it.status == "OPEN" }
    val savedPromises = memories.count { it.kind == "promise" && it.status == "SAVED" }
    val firstPromise = memories.firstOrNull { it.kind == "promise" && it.status == "SAVED" }
    var showLive by remember(capture?.sessionId) { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .statusBarsPadding().navigationBarsPadding()
            .testTag("screen_home"),
    ) {
        HomeTopBar(
            battery = battery,
            connected = snapshot.authed,
            recording = capture != null,
            onSettings = onOpenSettings,
        )
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = BSpacing.xxl),
        ) {
            item {
                TodayHeader()
            }
            if (capture != null) {
                item {
                    OnAirHero(
                        elapsed = Format.elapsed(capture!!.startedAtMs, now),
                        liveAvailable = liveAvailable,
                        speechReady = speechReady,
                        onClick = { showLive = true },
                    )
                }
            }
            if (firstRun) {
                item {
                    Column(
                        Modifier.padding(horizontal = BSpacing.screen, vertical = BSpacing.sm)
                            .fillMaxWidth().background(colors.surface, RoundedCornerShape(16.dp))
                            .padding(BSpacing.lg)
                    ) {
                        PinIllustration()
                        Text(stringResource(R.string.home_first_title), style = BType.h2, color = colors.ink)
                        Spacer(Modifier.height(BSpacing.sm))
                        Text(stringResource(R.string.pair_hint), style = BType.body, color = colors.muted)
                        Spacer(Modifier.height(BSpacing.lg))
                        BPrimaryButton(stringResource(R.string.pin_pair), onPair)
                    }
                }
            }
            if (capture == null && !speechReady) {
                item {
                    ProviderBanner(
                        message = stringResource(if (phone.selected && !phone.installed)
                            R.string.stt_missing else R.string.home_provider_missing),
                        onOpenSettings = onOpenSettings,
                    )
                }
            }
            if (!firstRun && !snapshot.authed && capture == null) {
                item {
                    OfflineBanner(
                        title = if (!paired && snapshot.phase == com.openpin.protocol.PinGattClient.Phase.IDLE) {
                            stringResource(R.string.home_pin_idle)
                        } else {
                            stringResource(R.string.home_offline_banner)
                        },
                        onReconnect = { onTab("pin") },
                    )
                }
            }
            if (!firstRun && (todaySessions.isNotEmpty() || capture == null)) item {
                SectionTitle(
                    title = stringResource(R.string.home_recordings),
                    action = stringResource(R.string.home_view_all),
                    onAction = { onTab("recordings") },
                )
            }
            if (todaySessions.isEmpty() && !firstRun && capture == null) {
                item {
                    BEmptyState(
                        title = stringResource(R.string.home_recordings_empty_title),
                        body = stringResource(R.string.home_recordings_empty_body),
                        icon = Icons.Outlined.Mic,
                    )
                }
            } else {
                items(todaySessions.take(4), key = { it.id }) { session ->
                    RecordingListItem(
                        startedAtMs = session.startedAtMs,
                        durationMs = session.durationMs,
                        transcript = session.transcript,
                        cardTitle = cardsBySession[session.id]?.title,
                        summary = cardsBySession[session.id]?.tldr,
                        transcribing = session.id in transcribing,
                        taskCount = taskCounts[session.id] ?: 0,
                        analyzing = session.id in analyzing,
                        onClick = { onOpenRecording(session.id) },
                    )
                }
            }
            if ((configured && todaySessions.isNotEmpty()) || digest != null) item {
                DayRecapSection(
                    digestExists = digest != null,
                    headline = digest?.headline.orEmpty(),
                    summary = digest?.summary.orEmpty(),
                    sourceCount = todaySessions.size,
                    hasSessions = todaySessions.isNotEmpty(),
                    configured = configured,
                    onBuild = {
                        vm.generateRecap(todayKey, dayStart, dayEnd)
                    },
                )
            }
            if (memories.isNotEmpty() || tasks.isNotEmpty()) item {
                MemorySummary(
                    openTasks = openTasks,
                    promises = savedPromises,
                    firstPromise = firstPromise?.text,
                    onOpenMemory = onOpenMemory,
                )
            }
            if (configured && sessions.isNotEmpty()) item {
                AskRow(onClick = onOpenAssistant)
            }
        }
        com.openpin.ui.compose.design.BBottomBar(
            selected = "home",
            onSelect = onTab,
        )
    }

    if (showLive && capture != null) {
        BSheet(onDismiss = { showLive = false }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BBadge(stringResource(R.string.home_on_air), BBadgeTone.LIVE)
                Spacer(Modifier.width(BSpacing.sm))
                Text(
                    Format.elapsed(capture!!.startedAtMs, now),
                    style = BType.h2,
                    color = colors.ink,
                )
                Spacer(Modifier.weight(1f))
                BChip(stringResource(R.string.common_close)) { showLive = false }
            }
            Spacer(Modifier.height(BSpacing.lg))
            Text(
                stringResource(if (phone.selected) R.string.stt_live else R.string.home_live_title),
                style = BType.title.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
                color = colors.ink,
            )
            Spacer(Modifier.height(BSpacing.sm))
            val live = partial
            Text(
                live.ifBlank {
                    stringResource(if (phone.selected && !phone.installed) R.string.stt_missing else R.string.home_live_empty)
                },
                style = BType.body.copy(fontSize = 15.sp, lineHeight = 23.sp),
                color = if (live.isBlank()) colors.muted else colors.ink,
                // Follow the newest line, while allowing a reader to scroll back.
                modifier = Modifier.heightIn(max = 220.dp)
                    .verticalScroll(rememberScrollState(), reverseScrolling = true),
            )
            Spacer(Modifier.height(BSpacing.lg))
            BWaveform(active = capture != null, tint = colors.red)
            Spacer(Modifier.height(BSpacing.md))
            Text(
                stringResource(R.string.home_live_hint),
                style = BType.caption,
                color = colors.muted,
            )
        }
    }
}

@Composable
private fun rememberNow(key: Any?): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(key) {
        while (true) {
            now = System.currentTimeMillis()
            delay(if (key != null) 1_000 else 30_000)
        }
    }
    return now
}

@Composable
private fun HomeTopBar(
    battery: Int,
    connected: Boolean,
    recording: Boolean,
    onSettings: () -> Unit,
) {
    val colors = LocalBColors.current
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = BSpacing.screen, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                stringResource(R.string.app_name),
                style = BType.title.copy(fontWeight = FontWeight.Bold, fontSize = 17.sp),
                color = colors.ink,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                BStatusDot(active = connected || recording, color = if (recording) colors.red else colors.blue)
                Spacer(Modifier.width(6.dp))
                Text(
                    when {
                        recording -> stringResource(R.string.home_recording)
                        connected && battery >= 0 -> stringResource(R.string.home_connected_battery, battery)
                        connected -> stringResource(R.string.home_connected)
                        else -> stringResource(R.string.home_disconnected)
                    },
                    style = BType.caption,
                    color = colors.muted,
                )
                Spacer(Modifier.width(10.dp))
                androidx.compose.material3.IconButton(onClick = onSettings) {
                    Icon(Icons.Outlined.Settings, stringResource(R.string.settings_title), tint = colors.ink)
                }
            }
        }
        BDivider()
    }
}

@Composable
private fun TodayHeader() {
    val colors = LocalBColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = BSpacing.screen)
            .padding(top = BSpacing.lg, bottom = BSpacing.sm),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(stringResource(R.string.home_today), style = BType.h1, color = colors.ink)
        Text(Format.dayLabel(System.currentTimeMillis()), style = BType.caption, color = colors.muted)
    }
}

@Composable
private fun OnAirHero(elapsed: String, liveAvailable: Boolean, speechReady: Boolean, onClick: () -> Unit) {
    val colors = LocalBColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.red)
            .then(if (liveAvailable) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = BSpacing.screen, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).background(colors.onRed, androidx.compose.foundation.shape.CircleShape))
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.home_on_air),
                    style = BType.micro.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.onRed,
                )
            }
            Text(
                stringResource(R.string.home_pin_is_recording),
                style = BType.micro,
                color = colors.onRed,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            elapsed,
            style = BType.display.copy(fontSize = 56.sp, lineHeight = 64.sp, letterSpacing = (-2).sp),
            color = colors.onRed,
        )
        Text(
            stringResource(when {
                liveAvailable -> R.string.home_tap_live
                speechReady -> R.string.stt_batch
                else -> R.string.common_audio
            }),
            style = BType.title.copy(fontSize = 16.sp),
            color = colors.onRed,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            stringResource(R.string.home_stop_on_pin),
            style = BType.caption,
            color = colors.onRed,
        )
        Spacer(Modifier.height(6.dp))
        BWaveform(active = true, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun ProviderBanner(message: String, onOpenSettings: () -> Unit) {
    val colors = LocalBColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = BSpacing.screen, vertical = BSpacing.sm)
            .border(1.dp, colors.line)
            .clickable(onClick = onOpenSettings)
            .padding(horizontal = BSpacing.md, vertical = BSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            message,
            style = BType.caption,
            color = colors.muted,
            modifier = Modifier.weight(1f),
        )
        Text(
            stringResource(R.string.home_open_settings),
            style = BType.caption.copy(fontWeight = FontWeight.Medium),
            color = colors.blue,
        )
    }
}

@Composable
private fun OfflineBanner(title: String, onReconnect: () -> Unit) {
    val colors = LocalBColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = BSpacing.screen, vertical = BSpacing.sm)
            .background(colors.surface)
            .border(1.dp, colors.line)
            .clickable(onClick = onReconnect)
            .padding(horizontal = BSpacing.md, vertical = BSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = BType.caption, color = colors.muted, modifier = Modifier.weight(1f))
        Text(
            stringResource(R.string.home_reconnect),
            style = BType.caption.copy(fontWeight = FontWeight.Medium),
            color = colors.blue,
        )
    }
}

@Composable
private fun SectionTitle(title: String, action: String, onAction: () -> Unit) {
    val colors = LocalBColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = BSpacing.screen, end = BSpacing.screen, top = BSpacing.xl, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(title, style = BType.title.copy(fontSize = 15.sp), color = colors.ink)
        Text(
            action,
            style = BType.caption,
            color = colors.blue,
            modifier = Modifier.clickable(onClick = onAction),
        )
    }
}

@Composable
private fun DayRecapSection(
    digestExists: Boolean,
    headline: String,
    summary: String,
    sourceCount: Int,
    hasSessions: Boolean,
    configured: Boolean,
    onBuild: () -> Unit,
) {
    val colors = LocalBColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = BSpacing.screen)
            .padding(top = BSpacing.xl),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                stringResource(R.string.home_recap),
                style = BType.title.copy(fontSize = 15.sp),
                color = colors.ink,
            )
            if (digestExists) {
                Text(
                    pluralStringResource(R.plurals.recordings_count, sourceCount, sourceCount),
                    style = BType.caption,
                    color = colors.muted,
                )
            }
        }
        Spacer(Modifier.height(BSpacing.sm))
        Column(
            Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .border(1.dp, colors.line)
                .padding(BSpacing.md),
        ) {
            when {
                digestExists -> {
                    Text(
                        headline,
                        style = BType.title.copy(fontSize = 13.sp),
                        color = colors.ink,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        summary,
                        style = BType.caption.copy(fontSize = 10.sp, lineHeight = 14.sp),
                        color = colors.muted,
                    )
                }
                !hasSessions -> {
                    Text(
                        stringResource(R.string.home_recap_empty_title),
                        style = BType.title.copy(fontSize = 13.sp),
                        color = colors.ink,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.home_recap_empty_body),
                        style = BType.caption.copy(fontSize = 10.sp, lineHeight = 14.sp),
                        color = colors.muted,
                    )
                }
                else -> {
                    Text(
                        stringResource(R.string.home_recap_ready_title),
                        style = BType.title.copy(fontSize = 13.sp),
                        color = colors.ink,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (configured) {
                            stringResource(R.string.home_recap_ready_body)
                        } else {
                            stringResource(R.string.home_recap_need_provider)
                        },
                        style = BType.caption.copy(fontSize = 10.sp, lineHeight = 14.sp),
                        color = colors.muted,
                    )
                    Spacer(Modifier.height(BSpacing.md))
                    BSecondaryButton(
                        text = stringResource(R.string.home_recap_build),
                        onClick = onBuild,
                        enabled = configured,
                    )
                }
            }
        }
    }
}

@Composable
private fun MemorySummary(
    openTasks: Int,
    promises: Int,
    firstPromise: String?,
    onOpenMemory: () -> Unit,
) {
    val colors = LocalBColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = BSpacing.screen)
            .padding(top = BSpacing.xl),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                stringResource(R.string.home_memory),
                style = BType.title.copy(fontSize = 15.sp),
                color = colors.ink,
            )
            Text(
                stringResource(R.string.home_memory_review),
                style = BType.caption,
                color = colors.blue,
                modifier = Modifier.clickable(onClick = onOpenMemory),
            )
        }
        Spacer(Modifier.height(BSpacing.sm))
        Column(
            Modifier
                .fillMaxWidth()
                .border(1.dp, colors.ink)
                .clickable(onClick = onOpenMemory)
                .padding(11.dp),
        ) {
            Text(
                buildString {
                    append(pluralStringResource(R.plurals.open_tasks_count, openTasks, openTasks))
                    append(" · ")
                    append(pluralStringResource(R.plurals.promises_count, promises, promises))
                },
                style = BType.title.copy(fontSize = 13.sp),
                color = colors.ink,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                firstPromise ?: stringResource(R.string.home_memory_empty),
                style = BType.caption.copy(fontSize = 10.sp, lineHeight = 14.sp),
                color = colors.muted,
            )
        }
    }
}

@Composable
private fun AskRow(onClick: () -> Unit) {
    val colors = LocalBColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = BSpacing.screen, vertical = 18.dp)
            .border(1.dp, colors.line)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Outlined.Search,
            contentDescription = null,
            tint = colors.ink,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(R.string.home_ask),
            style = BType.small,
            color = colors.muted,
            modifier = Modifier.weight(1f),
        )
        Icon(
            Icons.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.muted,
            modifier = Modifier.size(18.dp),
        )
    }
}
