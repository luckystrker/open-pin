package com.openpin.ui.compose.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.openpin.archive.MemoryEntity
import com.openpin.ui.R
import com.openpin.ui.compose.AppViewModel
import com.openpin.ui.compose.Format
import com.openpin.ui.compose.MemoryListItem
import com.openpin.ui.compose.memoryKindLabel
import com.openpin.ui.compose.design.BBadge
import com.openpin.ui.compose.design.BBadgeTone
import com.openpin.ui.compose.design.BBottomBar
import com.openpin.ui.compose.design.BChip
import com.openpin.ui.compose.design.BConfirmDialog
import com.openpin.ui.compose.design.BDivider
import com.openpin.ui.compose.design.BEmptyState
import com.openpin.ui.compose.design.BPrimaryButton
import com.openpin.ui.compose.design.BSecondaryButton
import com.openpin.ui.compose.design.BSheet
import com.openpin.ui.compose.design.BSpacing
import com.openpin.ui.compose.design.BTextField
import com.openpin.ui.compose.design.BTopBar
import com.openpin.ui.compose.design.BType
import com.openpin.ui.compose.design.LocalBColors
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

private val memoryFilters = listOf(
    "all" to R.string.memory_filter_all,
    "promise" to R.string.kind_promise,
    "decision" to R.string.kind_decision,
    "fact" to R.string.kind_fact,
)

@Composable
fun MemoryScreen(
    vm: AppViewModel,
    onTab: (String) -> Unit,
    onOpenMemory: (String) -> Unit,
) {
    val colors = LocalBColors.current
    val memories by vm.memories.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    var filter by remember { mutableStateOf("all") }
    var showAdd by remember { mutableStateOf(false) }
    var newText by remember { mutableStateOf("") }
    var newKind by remember { mutableStateOf("fact") }

    val suggestions = memories.filter { it.status == "SUGGESTED" }
    val saved = memories.filter { it.status == "SAVED" }
    val archived = memories.filter { it.status == "ARCHIVED" }
    val visible = saved.filter { filter == "all" || it.kind == filter }
    val visibleSuggestions = suggestions.filter { filter == "all" || it.kind == filter }
    val openTasks = tasks.count { it.status == "OPEN" }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .statusBarsPadding().navigationBarsPadding(),
    ) {
        BTopBar(
            title = stringResource(R.string.tab_memory),
            subtitle = buildString {
                append(pluralStringResource(R.plurals.open_tasks_count, openTasks, openTasks))
                append(" · ")
                append(pluralStringResource(R.plurals.memories_count, saved.size, saved.size))
            },
        )
        LazyColumn(
            modifier = Modifier.weight(1f).testTag("memory_list"),
            contentPadding = PaddingValues(bottom = BSpacing.xxl),
        ) {
            if (memories.isNotEmpty()) item {
                Column(Modifier.padding(horizontal = BSpacing.screen, vertical = BSpacing.md)) {
                    BPrimaryButton(
                        text = stringResource(R.string.memory_add),
                        onClick = { showAdd = true },
                    )
                    Spacer(Modifier.height(BSpacing.md))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(BSpacing.sm),
                    ) {
                        memoryFilters.forEach { (key, label) ->
                            BChip(
                                text = stringResource(label),
                                selected = filter == key,
                                onClick = { filter = key },
                            )
                        }
                    }
                }
            }
            if (memories.isEmpty()) {
                item {
                    BEmptyState(
                        title = stringResource(R.string.memory_empty_title),
                        body = stringResource(R.string.memory_empty_body),
                        icon = Icons.Outlined.Star,
                        action = stringResource(R.string.memory_add),
                        onAction = { showAdd = true },
                    )
                }
            }
            if (visibleSuggestions.isNotEmpty()) {
                item { MemoryHeader(stringResource(R.string.memory_suggestions), visibleSuggestions.size) }
                items(visibleSuggestions, key = { it.id }) {
                    MemoryListItem(it) { onOpenMemory(it.id) }
                }
            }
            if (visible.isNotEmpty()) {
                item { MemoryHeader(stringResource(R.string.memory_saved), visible.size) }
                items(visible, key = { it.id }) {
                    MemoryListItem(it) { onOpenMemory(it.id) }
                }
            }
            if (visible.isEmpty() && visibleSuggestions.isEmpty() && memories.isNotEmpty()) {
                item {
                    BEmptyState(
                        title = stringResource(R.string.memory_filter_empty_title),
                        body = stringResource(R.string.memory_filter_empty_body),
                    )
                }
            }
            if (archived.isNotEmpty() && filter == "all") {
                item { MemoryHeader(stringResource(R.string.memory_archived), archived.size) }
                items(archived, key = { it.id }) {
                    MemoryListItem(it) { onOpenMemory(it.id) }
                }
            }
        }
        BBottomBar(selected = "memory", onSelect = onTab)
    }

    if (showAdd) {
        BSheet(onDismiss = { showAdd = false }) {
            Text(
                stringResource(R.string.memory_add),
                style = BType.h2.copy(fontSize = 20.sp),
                color = colors.ink,
            )
            Spacer(Modifier.height(BSpacing.md))
            BTextField(
                value = newText,
                onValueChange = { newText = it },
                label = stringResource(R.string.memory_text_label),
                placeholder = stringResource(R.string.memory_text_placeholder),
                singleLine = false,
                minLines = 3,
            )
            Spacer(Modifier.height(BSpacing.md))
            Text(
                stringResource(R.string.memory_kind_label),
                style = BType.caption,
                color = colors.muted,
            )
            Spacer(Modifier.height(BSpacing.sm))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(BSpacing.sm),
            ) {
                listOf("fact", "promise", "decision", "idea", "contact", "date").forEach { kind ->
                    BChip(
                        text = stringResource(kindRes(kind)),
                        selected = newKind == kind,
                        onClick = { newKind = kind },
                    )
                }
            }
            Spacer(Modifier.height(BSpacing.lg))
            BPrimaryButton(
                text = stringResource(R.string.action_save),
                enabled = newText.isNotBlank(),
                onClick = {
                    vm.addMemory(newText, newKind) {
                        newText = ""
                        newKind = "fact"
                        showAdd = false
                    }
                },
            )
        }
    }
}

@Composable
private fun MemoryHeader(title: String, count: Int) {
    val colors = LocalBColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = BSpacing.screen, end = BSpacing.screen, top = BSpacing.xl, bottom = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(title, style = BType.title.copy(fontSize = 14.sp), color = colors.ink)
        Text(
            pluralStringResource(R.plurals.memories_count, count, count),
            style = BType.caption,
            color = colors.muted,
        )
    }
}

private fun kindRes(kind: String): Int = when (kind) {
    "promise" -> R.string.kind_promise
    "decision" -> R.string.kind_decision
    "idea" -> R.string.kind_idea
    "contact" -> R.string.kind_contact
    "date" -> R.string.kind_date
    else -> R.string.kind_fact
}

@Composable
fun MemoryDetailScreen(
    vm: AppViewModel,
    memoryId: String,
    onBack: () -> Unit,
    onOpenRecording: (String) -> Unit,
) {
    val colors = LocalBColors.current
    val memories by vm.memories.collectAsStateWithLifecycle()
    var memory by remember { mutableStateOf<MemoryEntity?>(null) }
    var loading by remember { mutableStateOf(true) }
    var showReminder by remember { mutableStateOf(false) }
    var showArchiveConfirm by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(memoryId) {
        memory = vm.memory(memoryId)
        loading = false
    }
    LaunchedEffect(memories) {
        memories.firstOrNull { it.id == memoryId }?.let { memory = it }
    }

    val reminderPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) vm.requestNotificationsPermissionHint()
    }

    fun askNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            reminderPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .statusBarsPadding().navigationBarsPadding(),
    ) {
        BTopBar(
            title = stringResource(R.string.memory_detail_title),
            onBack = onBack,
        )
        val current = memory
        if (loading) {
            Column(Modifier.padding(BSpacing.screen)) {
                com.openpin.ui.compose.design.BSkeleton(lines = 4)
            }
            return@Column
        }
        if (current == null) {
            BEmptyState(
                title = stringResource(R.string.memory_missing_title),
                body = stringResource(R.string.memory_missing_body),
                action = stringResource(R.string.action_back),
                onAction = onBack,
            )
            return@Column
        }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = BSpacing.screen),
        ) {
            Spacer(Modifier.height(BSpacing.lg))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    memoryKindLabel(current.kind).uppercase(),
                    style = BType.micro.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.red,
                )
                Spacer(Modifier.width(BSpacing.sm))
                com.openpin.ui.compose.StatusBadge(current.status)
            }
            Spacer(Modifier.height(BSpacing.md))
            Text(
                current.text,
                style = BType.h2.copy(fontSize = 22.sp, lineHeight = 29.sp),
                color = colors.ink,
            )
            if (!current.sourceQuote.isNullOrBlank()) {
                Spacer(Modifier.height(BSpacing.md))
                Text(
                    "\u201C${current.sourceQuote}\u201D",
                    style = BType.body.copy(fontSize = 14.sp),
                    color = colors.muted,
                )
            }
            Spacer(Modifier.height(BSpacing.lg))
            BDivider()
            val sourceId = current.sourceSessionId
            if (sourceId != null) {
                com.openpin.ui.compose.design.BRow(
                    title = stringResource(R.string.memory_source),
                    subtitle = stringResource(R.string.memory_source_hint),
                    onClick = { onOpenRecording(sourceId) },
                )
            }
            val remindAt = current.remindAtMs
            if (remindAt != null) {
                Spacer(Modifier.height(BSpacing.md))
                Text(
                    stringResource(R.string.memory_reminder_at, Format.dateTime(remindAt)),
                    style = BType.small,
                    color = colors.blue,
                )
                Spacer(Modifier.height(BSpacing.sm))
                BSecondaryButton(
                    text = stringResource(R.string.memory_clear_reminder),
                    onClick = { vm.setMemoryReminder(current.id, null) },
                )
            }
            Spacer(Modifier.height(BSpacing.xl))
            when (current.status) {
                "SUGGESTED" -> {
                    BPrimaryButton(
                        text = stringResource(R.string.memory_save),
                        onClick = { vm.setMemoryStatus(current.id, "SAVED") },
                    )
                    Spacer(Modifier.height(BSpacing.sm))
                    BSecondaryButton(
                        text = stringResource(R.string.memory_dismiss),
                        onClick = { vm.setMemoryStatus(current.id, "ARCHIVED") },
                    )
                }
                "ARCHIVED" -> {
                    BPrimaryButton(
                        text = stringResource(R.string.memory_restore),
                        onClick = { vm.setMemoryStatus(current.id, "SAVED") },
                    )
                    Spacer(Modifier.height(BSpacing.sm))
                    BSecondaryButton(
                        text = stringResource(R.string.action_delete),
                        onClick = { showDeleteConfirm = true },
                    )
                }
                else -> {
                    BPrimaryButton(
                        text = stringResource(
                            if (current.remindAtMs == null) R.string.memory_remind else R.string.memory_change_reminder
                        ),
                        onClick = {
                            askNotificationPermissionIfNeeded()
                            showReminder = true
                        },
                    )
                    Spacer(Modifier.height(BSpacing.sm))
                    BSecondaryButton(
                        text = stringResource(R.string.memory_archive),
                        onClick = { showArchiveConfirm = true },
                    )
                    Spacer(Modifier.height(BSpacing.sm))
                    BSecondaryButton(
                        text = stringResource(R.string.action_delete),
                        onClick = { showDeleteConfirm = true },
                    )
                }
            }
            Spacer(Modifier.height(BSpacing.xxl))
        }
    }

    if (showReminder) {
        ReminderSheet(
            initialAtMs = memory?.remindAtMs,
            onDismiss = { showReminder = false },
            onSave = { atMs ->
                vm.setMemoryReminder(memoryId, atMs)
                showReminder = false
            },
        )
    }
    if (showArchiveConfirm) {
        BConfirmDialog(
            title = stringResource(R.string.memory_archive_title),
            message = stringResource(R.string.memory_archive_body),
            confirm = stringResource(R.string.memory_archive),
            dismiss = stringResource(R.string.action_cancel),
            onConfirm = {
                showArchiveConfirm = false
                vm.setMemoryStatus(memoryId, "ARCHIVED")
            },
            onDismiss = { showArchiveConfirm = false },
        )
    }
    if (showDeleteConfirm) {
        BConfirmDialog(
            title = stringResource(R.string.memory_delete_title),
            message = stringResource(R.string.memory_delete_body),
            confirm = stringResource(R.string.action_delete),
            dismiss = stringResource(R.string.action_cancel),
            destructive = true,
            onConfirm = {
                showDeleteConfirm = false
                vm.deleteMemory(memoryId) { onBack() }
            },
            onDismiss = { showDeleteConfirm = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReminderSheet(
    initialAtMs: Long?,
    onDismiss: () -> Unit,
    onSave: (Long) -> Unit,
) {
    val colors = LocalBColors.current
    val initial = initialAtMs?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()) }
    val dateState = rememberDatePickerState(
        initialSelectedDateMillis = initial?.toLocalDate()
            ?.atStartOfDay(ZoneId.of("UTC"))?.toInstant()?.toEpochMilli()
            ?: LocalDate.now().plusDays(1).atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli()
    )
    val timeState = rememberTimePickerState(
        initialHour = initial?.hour ?: 9,
        initialMinute = initial?.minute ?: 0,
        is24Hour = true,
    )
    var error by remember { mutableStateOf(false) }

    BSheet(onDismiss = onDismiss) {
        Text(
            stringResource(R.string.memory_reminder_title),
            style = BType.h2.copy(fontSize = 20.sp),
            color = colors.ink,
        )
        Spacer(Modifier.height(BSpacing.sm))
        Row(horizontalArrangement = Arrangement.spacedBy(BSpacing.sm)) {
            BChip(stringResource(R.string.reminder_in_hour)) {
                onSave(System.currentTimeMillis() + 3_600_000)
            }
            BChip(stringResource(R.string.reminder_tomorrow)) {
                val at = LocalDate.now().plusDays(1).atTime(9, 0)
                    .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                onSave(at)
            }
        }
        Spacer(Modifier.height(BSpacing.md))
        Column(
            Modifier
                .fillMaxWidth()
                .height(460.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            DatePicker(
                state = dateState,
                colors = DatePickerDefaults.colors(
                    containerColor = colors.surface,
                    titleContentColor = colors.ink,
                    headlineContentColor = colors.ink,
                    weekdayContentColor = colors.muted,
                    subheadContentColor = colors.muted,
                    selectedDayContainerColor = colors.red,
                    selectedDayContentColor = colors.onRed,
                    todayDateBorderColor = colors.blue,
                    dayContentColor = colors.ink,
                ),
                title = null,
                headline = null,
                showModeToggle = false,
            )
            Spacer(Modifier.height(BSpacing.md))
            TimePicker(
                state = timeState,
                colors = TimePickerDefaults.colors(
                    clockDialColor = colors.surface,
                    clockDialSelectedContentColor = colors.onRed,
                    clockDialUnselectedContentColor = colors.ink,
                    selectorColor = colors.red,
                    timeSelectorSelectedContainerColor = colors.softRed,
                    timeSelectorUnselectedContainerColor = colors.surface,
                    timeSelectorSelectedContentColor = colors.red,
                    timeSelectorUnselectedContentColor = colors.ink,
                ),
            )
        }
        if (error) {
            Text(
                stringResource(R.string.reminder_past_error),
                style = BType.caption,
                color = colors.red,
            )
            Spacer(Modifier.height(BSpacing.sm))
        }
        BPrimaryButton(
            text = stringResource(R.string.memory_set_reminder),
            onClick = {
                val selectedUtc = dateState.selectedDateMillis ?: return@BPrimaryButton
                val localDate = Instant.ofEpochMilli(selectedUtc)
                    .atZone(ZoneId.of("UTC"))
                    .toLocalDate()
                val at = LocalDateTime.of(
                    localDate,
                    LocalTime.of(timeState.hour, timeState.minute),
                ).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                if (at <= System.currentTimeMillis() + 5_000) {
                    error = true
                } else {
                    error = false
                    onSave(at)
                }
            },
        )
        Spacer(Modifier.height(BSpacing.lg))
    }
}
