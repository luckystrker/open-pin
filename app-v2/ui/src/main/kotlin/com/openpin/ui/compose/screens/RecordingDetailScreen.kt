package com.openpin.ui.compose.screens

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import android.text.format.Formatter
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Share
import androidx.compose.foundation.text.selection.SelectionContainer
import com.openpin.ui.compose.design.BProgressBar
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openpin.archive.MeetingCardEntity
import com.openpin.archive.SessionDetail
import com.openpin.protocol.Json
import com.openpin.protocol.JsonValue
import com.openpin.ui.R
import com.openpin.ui.compose.AppViewModel
import com.openpin.ui.compose.Format
import com.openpin.ui.compose.highlighted
import com.openpin.ui.compose.readingBlocks
import com.openpin.ui.compose.matchesSearch
import com.openpin.ui.compose.MemoryListItem
import com.openpin.ui.compose.TaskListItem
import com.openpin.ui.compose.design.BBadge
import com.openpin.ui.compose.design.BBadgeTone
import com.openpin.ui.compose.design.BCollapsible
import com.openpin.ui.compose.design.BConfirmDialog
import com.openpin.ui.compose.design.BDivider
import com.openpin.ui.compose.design.BEmptyState
import com.openpin.ui.compose.design.BSecondaryButton
import com.openpin.ui.compose.design.BSkeleton
import com.openpin.ui.compose.design.BSpacing
import com.openpin.ui.compose.design.BTopBar
import com.openpin.ui.compose.design.BType
import com.openpin.ui.compose.design.LocalBColors
import kotlinx.coroutines.delay
import java.io.File

@Composable
fun RecordingDetailScreen(
    vm: AppViewModel,
    sessionId: String,
    onBack: () -> Unit,
    onOpenMemory: (String) -> Unit,
    onOpenSettings: () -> Unit,
    search: String = "",
) {
    val colors = LocalBColors.current
    val context = LocalContext.current
    val analyzing by vm.analyzing.collectAsStateWithLifecycle()
    var detail by remember { mutableStateOf<SessionDetail?>(null) }
    var loading by remember { mutableStateOf(true) }
    val transcript by remember(sessionId) { vm.observeTranscript(sessionId) }
        .collectAsStateWithLifecycle(initialValue = null)
    val transcribing by vm.transcribing.collectAsStateWithLifecycle()
    val phone by vm.phoneSpeech.collectAsStateWithLifecycle()
    val configured by vm.cloudConfigured.collectAsStateWithLifecycle()
    val ready = if (phone.selected) phone.installed else configured
    var transcriptOpen by remember(sessionId) { mutableStateOf<Boolean?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmAudio by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    val exportWav = rememberLauncherForActivityResult(CreateDocument("audio/wav")) { uri ->
        if (uri != null) vm.exportRecording(sessionId, uri, true)
    }
    val exportText = rememberLauncherForActivityResult(CreateDocument("text/plain")) { uri ->
        if (uri != null) vm.exportRecording(sessionId, uri, false)
    }
    var confirmDelete by remember { mutableStateOf(false) }
    var localTasks by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    LaunchedEffect(sessionId, revision, transcript, sessionId in analyzing, sessionId in transcribing) {
        loading = detail == null
        val loaded = vm.sessionDetail(sessionId)
        detail = loaded
        localTasks = emptyMap()
        loading = false
    }

    val card = detail?.card
    val words = detail?.transcriptText()
    val title = card?.title ?: stringResource(R.string.common_untitled)
    val audioPath = detail?.session?.audioPath
    val hasAudio = audioPath != null && File(audioPath).exists()

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .statusBarsPadding().navigationBarsPadding(),
    ) {
        BTopBar(
            title = stringResource(R.string.detail_title),
            onBack = onBack,
            actions = {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(
                        Icons.Outlined.MoreVert,
                        contentDescription = stringResource(R.string.action_more),
                        tint = colors.ink,
                        modifier = Modifier.size(20.dp),
                    )
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                ) {
                    if (words != null || card != null) DropdownMenuItem(
                        text = { Text(stringResource(R.string.detail_share), style = BType.small) },
                        leadingIcon = { Icon(Icons.Outlined.Share, null, Modifier.size(18.dp)) },
                        onClick = {
                            menuOpen = false
                            share(context, detail)
                        },
                    )
                    if (hasAudio) DropdownMenuItem(
                        text = { Text(stringResource(R.string.export_wav), style = BType.small) },
                        onClick = {
                            menuOpen = false
                            exportWav.launch("open-pin-$sessionId.wav")
                        },
                    )
                    if (!detail?.session?.transcript.isNullOrBlank()) DropdownMenuItem(
                        text = { Text(stringResource(R.string.export_text), style = BType.small) },
                        onClick = {
                            menuOpen = false
                            exportText.launch("open-pin-$sessionId.txt")
                        },
                    )
                    if (hasAudio && !detail?.session?.transcript.isNullOrBlank()) DropdownMenuItem(
                        text = { Text(stringResource(R.string.audio_remove), style = BType.small) },
                        enabled = sessionId !in transcribing,
                        onClick = {
                            menuOpen = false
                            confirmAudio = true
                        },
                    )
                    if (card != null && configured) DropdownMenuItem(
                        text = { Text(stringResource(R.string.detail_reanalyze), style = BType.small) },
                        onClick = {
                            menuOpen = false
                            vm.analyze(sessionId, force = true)
                        },
                        enabled = sessionId !in analyzing && !detail?.session?.transcript.isNullOrBlank(),
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(R.string.detail_delete),
                                style = BType.small,
                                color = colors.red,
                            )
                        },
                        leadingIcon = {
                            Icon(Icons.Outlined.Delete, null, Modifier.size(18.dp), tint = colors.red)
                        },
                        onClick = {
                            menuOpen = false
                            confirmDelete = true
                        },
                    )
                }
            },
        )
        if (loading) {
            Column(Modifier.padding(BSpacing.screen)) {
                BSkeleton(lines = 6)
            }
            return@Column
        }
        val loaded = detail
        if (loaded == null) {
            BEmptyState(
                title = stringResource(R.string.detail_missing_title),
                body = stringResource(R.string.detail_missing_body),
                action = stringResource(R.string.action_back),
                onAction = onBack,
            )
            return@Column
        }

        val timed = loaded.segments.firstOrNull()?.id == "$sessionId:cue:0"
        val parts = remember(loaded.segments, words) {
            if (timed) loaded.segments.map { it.text } else readingBlocks(words.orEmpty())
        }
        val offsets = remember(loaded.segments) {
            if (timed) loaded.segments.map { (it.startedAtMs - loaded.session.startedAtMs).coerceAtLeast(0L) }
            else emptyList()
        }
        val hits = remember(parts, search) {
            if (search.isBlank()) -1 else parts.indexOfFirst { matchesSearch(it, search) }
        }
        val expanded = transcriptOpen ?: (card == null || hits >= 0)
        val scroll = rememberLazyListState()
        var jump by remember(audioPath) { mutableStateOf<Pair<Int, Long>?>(null) }
        var playhead by remember(audioPath) { mutableStateOf(-1L) }
        val active by remember(offsets, audioPath) {
            derivedStateOf {
                val index = offsets.binarySearch(playhead)
                if (index >= 0) index else -index - 2
            }
        }
        if (hasAudio) {
            AudioPlayer(audioPath!!, context, jump, loaded.session.durationMs) { playhead = it }
            BDivider()
        }
        var positioned by androidx.compose.runtime.saveable.rememberSaveable(sessionId, search) { mutableStateOf(false) }
        LaunchedEffect(hits, expanded) {
            if (!positioned && expanded && hits >= 0) {
                val before = 2 + (if (card != null) 1 else 0) + (if (sessionId in analyzing) 1 else 0)
                scroll.scrollToItem(before + hits)
                positioned = true
            }
        }
        LazyColumn(
            state = scroll,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = BSpacing.xxl),
        ) {
            item {
                RecordingBand(
                    title = title,
                    startedAtMs = loaded.session.startedAtMs,
                    durationMs = loaded.session.durationMs,
                )
            }
            if (sessionId in analyzing) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = BSpacing.screen, vertical = BSpacing.md),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BBadge(stringResource(R.string.common_analyzing), BBadgeTone.LIVE)
                        Spacer(Modifier.width(BSpacing.sm))
                        Text(
                            stringResource(R.string.detail_analyzing_body),
                            style = BType.caption,
                            color = colors.muted,
                        )
                    }
                }
            }
            if (card != null) item { CardBody(card) }
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = BSpacing.screen, vertical = BSpacing.md)) {
                    when {
                        words != null -> {
                            if (card == null && configured && sessionId !in analyzing &&
                                !loaded.session.transcript.isNullOrBlank()) {
                                BSecondaryButton(
                                    text = stringResource(R.string.analyze_cloud),
                                    onClick = { vm.analyze(sessionId) },
                                )
                            }
                            BCollapsible(
                                title = stringResource(R.string.detail_transcript),
                                expanded = expanded,
                                onToggle = { transcriptOpen = !expanded },
                            ) {
                                if (timed && hasAudio) Text(stringResource(R.string.cue_hint),
                                    style = BType.caption, color = colors.muted)
                            }
                        }
                        sessionId in transcribing -> {
                            Text(stringResource(R.string.stt_working), style = BType.title, color = colors.ink)
                            Spacer(Modifier.height(BSpacing.md))
                            BProgressBar(null)
                        }
                        hasAudio -> {
                            if (!ready) {
                                Text(stringResource(if (phone.selected) R.string.stt_missing
                                    else R.string.home_provider_missing), style = BType.body, color = colors.muted)
                                Spacer(Modifier.height(BSpacing.md))
                            }
                            if (ready && phone.selected && configured && loaded.session.mode != "command" &&
                                vm.autoAnalyze() && vm.analysisConsent()) {
                                Text(stringResource(R.string.stt_text_analysis_on), style = BType.small,
                                    color = colors.muted)
                                Spacer(Modifier.height(BSpacing.md))
                            }
                            BSecondaryButton(
                                text = stringResource(when {
                                    !ready -> R.string.home_open_settings
                                    phone.selected -> R.string.transcribe_phone
                                    else -> R.string.transcribe_cloud
                                }),
                                onClick = { if (ready) vm.transcribe(sessionId) else onOpenSettings() },
                            )
                        }
                        card == null -> Text(stringResource(R.string.detail_no_data),
                            style = BType.body, color = colors.muted)
                    }
                }
            }

            if (expanded) itemsIndexed(parts, key = { index, _ -> "phrase-$index" }) { index, phrase ->
                val offset = offsets.getOrNull(index)
                val playLabel = stringResource(R.string.action_play)
                Row(Modifier.fillMaxWidth()
                    .background(if (active == index) colors.softRed else colors.paper)
                    .then(if (hasAudio && offset != null) Modifier.clickable(onClickLabel = playLabel) {
                        jump = ((jump?.first ?: 0) + 1) to offset
                    } else Modifier)
                    .padding(horizontal = BSpacing.screen, vertical = BSpacing.md)) {
                    if (offset != null && hasAudio) {
                        Text(Format.duration(offset), style = BType.mono,
                            color = if (index == active) colors.red else colors.blue)
                        Spacer(Modifier.width(BSpacing.md))
                    }
                    SelectionContainer {
                        Text(highlighted(phrase, search), style = BType.body, color = colors.ink)
                    }
                }
            }

            val tasks = loaded.tasks
            if (tasks.isNotEmpty()) {
                item {
                    SectionLabel(stringResource(R.string.detail_tasks))
                }
                item {
                    Column(Modifier.padding(horizontal = BSpacing.screen)) {
                        tasks.forEach { task ->
                            val status = localTasks[task.id] ?: task.status
                            TaskListItem(
                                task = task.copy(status = status),
                                onToggle = { done ->
                                    localTasks = localTasks + (task.id to if (done) "DONE" else "OPEN")
                                    vm.toggleTask(task.id, done)
                                },
                            )
                        }
                    }
                }
            }

            val memories = loaded.memories
            if (memories.isNotEmpty()) {
                item {
                    SectionLabel(stringResource(R.string.detail_memories))
                }
                item {
                    Column(Modifier.padding(horizontal = BSpacing.screen)) {
                        memories.forEach { memory ->
                            MemoryListItem(memory) { onOpenMemory(memory.id) }
                        }
                    }
                }
            }

        }
    }

    if (confirmAudio && hasAudio) {
        BConfirmDialog(
            title = stringResource(R.string.audio_remove),
            message = stringResource(R.string.audio_remove_body,
                Formatter.formatFileSize(context, File(audioPath!!).length())),
            confirm = stringResource(R.string.action_delete),
            dismiss = stringResource(R.string.action_cancel),
            destructive = true,
            onConfirm = {
                confirmAudio = false
                vm.removeAudio(sessionId) { revision++ }
            },
            onDismiss = { confirmAudio = false },
        )
    }

    if (confirmDelete) {
        BConfirmDialog(
            title = stringResource(R.string.detail_delete_title),
            message = stringResource(R.string.detail_delete_body),
            confirm = stringResource(R.string.action_delete),
            dismiss = stringResource(R.string.action_cancel),
            destructive = true,
            onConfirm = {
                confirmDelete = false
                vm.deleteSession(sessionId) { onBack() }
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun RecordingBand(title: String, startedAtMs: Long, durationMs: Long) {
    val colors = LocalBColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.ink)
            .padding(horizontal = BSpacing.screen, vertical = BSpacing.lg),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).background(colors.onInk, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(R.string.detail_recorded),
                style = BType.micro.copy(fontWeight = FontWeight.SemiBold),
                color = colors.onInk,
            )
            Spacer(Modifier.weight(1f))
            Text(
                "${Format.clock(startedAtMs)} · ${Format.duration(durationMs)}",
                style = BType.mono,
                color = colors.onInk.copy(alpha = 0.78f),
            )
        }
        Spacer(Modifier.height(BSpacing.sm))
        Text(
            title,
            style = BType.h1.copy(fontSize = 28.sp, lineHeight = 30.sp),
            color = colors.onInk,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            Format.fullDate(startedAtMs),
            style = BType.caption,
            color = colors.onInk.copy(alpha = 0.78f),
        )
    }
}

@Composable
private fun CardBody(card: MeetingCardEntity) {
    val colors = LocalBColors.current
    val keyPoints = jsonList(card.keyPointsJson)
    val decisions = jsonList(card.decisionsJson)
    val questions = jsonList(card.questionsJson)
    Column(Modifier.padding(horizontal = BSpacing.screen)) {
        if (card.tldr.isNotBlank()) {
            itemSpacer()
            Text(
                card.tldr,
                style = BType.body.copy(fontSize = 15.sp, lineHeight = 22.sp),
                color = colors.ink,
            )
        }
        if (keyPoints.isNotEmpty()) {
            SectionLabel(stringResource(R.string.detail_key_points))
            Bullets(keyPoints)
        }
        if (decisions.isNotEmpty()) {
            SectionLabel(stringResource(R.string.detail_decisions))
            Bullets(decisions, accent = colors.red)
        }
        if (questions.isNotEmpty()) {
            SectionLabel(stringResource(R.string.detail_open_questions))
            Bullets(questions, accent = colors.muted)
        }
        itemSpacer()
        BDivider()
    }
}

@Composable
private fun Bullets(items: List<String>, accent: androidx.compose.ui.graphics.Color? = null) {
    val colors = LocalBColors.current
    Column(Modifier.padding(vertical = 2.dp)) {
        items.forEach { text ->
            Row(Modifier.padding(vertical = 3.dp)) {
                Box(
                    Modifier
                        .padding(top = 7.dp)
                        .size(4.dp)
                        .background(accent ?: colors.ink)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text,
                    style = BType.body.copy(fontSize = 13.sp, lineHeight = 19.sp),
                    color = colors.ink,
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    val colors = LocalBColors.current
    Text(
        text.uppercase(),
        style = BType.micro.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp),
        color = colors.muted,
        modifier = Modifier.padding(top = BSpacing.lg, bottom = 2.dp),
    )
}

@Composable
private fun itemSpacer() {
    Spacer(Modifier.height(BSpacing.md))
}

@Composable
private fun AudioPlayer(
    path: String, context: Context, jump: Pair<Int, Long>?, initialDuration: Long, onPosition: (Long) -> Unit,
) {
    val colors = LocalBColors.current
    val audioManager = remember {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    val attributes = remember {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }
    var player by remember(path) { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember(path) { mutableStateOf(false) }
    var durationMs by remember(path) { mutableIntStateOf(initialDuration.toInt()) }
    var positionMs by remember(path) { mutableIntStateOf(0) }
    var seeking by remember(path) { mutableStateOf(false) }
    var failed by remember(path) { mutableStateOf(false) }
    var preparing by remember(path) { mutableStateOf(false) }
    val focusRequest = remember(path) {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener { change ->
                if (change <= 0 && playing) {
                    runCatching { player?.pause() }
                    playing = false
                }
            }
            .build()
    }

    fun releasePlayer() {
        val old = player
        player = null
        playing = false
        preparing = false
        seeking = false
        old?.release()
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    fun play(prepared: MediaPlayer) {
        if (audioManager.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            failed = true
            return
        }
        try {
            prepared.start()
            playing = true
        } catch (_: IllegalStateException) {
            releasePlayer()
            failed = true
        }
    }

    var pending by remember(path) { mutableStateOf<Long?>(null) }
    fun seekAndPlay(prepared: MediaPlayer) {
        pending?.let {
            val position = it.coerceIn(0L, (prepared.duration - 1).coerceAtLeast(0).toLong())
            prepared.seekTo(position, MediaPlayer.SEEK_CLOSEST)
            positionMs = position.toInt()
            onPosition(position)
        }
        pending = null
        play(prepared)
    }

    fun toggle(target: Long?) {
        pending = target
        if (preparing) return
        failed = false
        try {
            val existing = player
            if (existing == null) {
                preparing = true
                val next = MediaPlayer()
                player = next
                next.setAudioAttributes(attributes)
                next.setDataSource(path)
                next.setOnPreparedListener {
                    if (it === player) {
                        preparing = false
                        durationMs = it.duration.coerceAtLeast(0)
                        seekAndPlay(it)
                    }
                }
                next.setOnErrorListener { source, _, _ ->
                    if (source === player) {
                        releasePlayer()
                        failed = true
                    }
                    true
                }
                next.setOnCompletionListener {
                    if (it === player) {
                        playing = false
                        positionMs = 0
                        audioManager.abandonAudioFocusRequest(focusRequest)
                    }
                }
                next.prepareAsync()
            } else if (target != null) {
                seekAndPlay(existing)
            } else if (playing) {
                existing.pause()
                playing = false
                audioManager.abandonAudioFocusRequest(focusRequest)
            } else {
                if (existing.currentPosition >= existing.duration) existing.seekTo(0)
                play(existing)
            }
        } catch (_: Exception) {
            releasePlayer()
            failed = true
        }
    }

    LaunchedEffect(jump) { jump?.let { toggle(it.second) } }
    LaunchedEffect(positionMs, player) {
        if (player != null) onPosition(positionMs.toLong())
    }

    DisposableEffect(path) {
        onDispose {
            releasePlayer()
        }
    }
    LaunchedEffect(playing, seeking) {
        while (playing && !seeking) {
            positionMs = runCatching { player?.currentPosition }.getOrNull() ?: 0
            delay(400)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = BSpacing.screen, vertical = BSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(48.dp)
                .background(colors.ink, CircleShape)
                .clickable(enabled = !preparing, role = androidx.compose.ui.semantics.Role.Button) {
                    toggle(null)
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (failed) Icons.Outlined.ErrorOutline else if (playing) {
                    Icons.Outlined.Pause
                } else {
                    Icons.Outlined.PlayArrow
                },
                contentDescription = stringResource(when {
                    failed -> R.string.action_retry
                    playing -> R.string.action_pause
                    else -> R.string.action_play
                }),
                tint = colors.onInk,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(BSpacing.md))
        Column(Modifier.weight(1f)) {
            if (failed) {
                Text(
                    stringResource(R.string.detail_audio_failed),
                    style = BType.caption,
                    color = colors.red,
                )
            } else {
                Slider(
                    enabled = !preparing && player != null && durationMs > 0,
                    value = if (durationMs > 0) {
                        (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
                    } else {
                        0f
                    },
                    onValueChange = {
                        seeking = true
                        positionMs = (it * durationMs).toInt()
                    },
                    onValueChangeFinished = {
                        player?.seekTo(positionMs)
                        seeking = false
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = colors.red,
                        activeTrackColor = colors.red,
                        inactiveTrackColor = colors.line,
                    ),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(Format.duration(positionMs.toLong()), style = BType.time, color = colors.muted)
                    Text(Format.duration(durationMs.toLong()), style = BType.time, color = colors.muted)
                }
            }
        }
    }
}

private fun jsonList(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    return try {
        (Json.parse(raw).asArrayOrNull()?.items ?: emptyList())
            .mapNotNull { (it as? JsonValue.Str)?.value }
    } catch (e: Exception) {
        emptyList()
    }
}

private fun SessionDetail.transcriptText(): String? =
    session.transcript?.takeIf { it.isNotBlank() }
        ?: segments.joinToString("\n") { it.text }.takeIf { it.isNotBlank() }

private fun share(context: Context, detail: SessionDetail?) {
    val loaded = detail ?: return
    val card = loaded.card
    val text = buildString {
        appendLine(card?.title ?: context.getString(R.string.share_recording))
        appendLine(Format.dateTime(loaded.session.startedAtMs))
        card?.tldr?.let { appendLine().appendLine(it) }
        if (loaded.tasks.isNotEmpty()) {
            appendLine()
            appendLine(context.getString(R.string.share_tasks))
            loaded.tasks.forEach { appendLine("- ${it.text}") }
        }
        if (loaded.memories.isNotEmpty()) {
            appendLine()
            appendLine(context.getString(R.string.share_memory))
            loaded.memories.forEach { appendLine("- ${it.text}") }
        }
        loaded.transcriptText()?.let {
            appendLine()
            appendLine(context.getString(R.string.share_transcript))
            appendLine(it)
        }
    }.trim()
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, null))
}
