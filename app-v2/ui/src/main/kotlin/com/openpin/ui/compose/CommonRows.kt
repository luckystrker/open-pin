package com.openpin.ui.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openpin.archive.MeetingCardEntity
import com.openpin.archive.MemoryEntity
import com.openpin.archive.SessionEntity
import com.openpin.archive.TaskEntity
import com.openpin.ui.R
import com.openpin.ui.compose.design.BBadge
import com.openpin.ui.compose.design.BBadgeTone
import com.openpin.ui.compose.design.BDivider
import com.openpin.ui.compose.design.BType
import com.openpin.ui.compose.design.LocalBColors

/** The shared recording row used on Home and Recordings. */
@Composable
fun RecordingListItem(
    session: SessionEntity,
    card: MeetingCardEntity?,
    taskCount: Int,
    analyzing: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalBColors.current
    val title = card?.title ?: stringResource(R.string.common_untitled)
    val subtitle = card?.tldr
        ?: session.transcript?.take(140)
        ?: stringResource(R.string.common_audio_only_hint)
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                Format.clock(session.startedAtMs),
                style = BType.time,
                color = colors.muted,
                modifier = Modifier.width(42.dp),
            )
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        style = BType.title,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (taskCount > 0) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            pluralStringResource(R.plurals.tasks_count, taskCount, taskCount),
                            style = BType.micro,
                            color = colors.muted,
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    subtitle,
                    style = BType.caption.copy(fontSize = 10.sp, lineHeight = 14.sp),
                    color = colors.muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            when {
                analyzing -> BBadge(stringResource(R.string.common_analyzing), BBadgeTone.LIVE)
                card != null -> BBadge(stringResource(R.string.common_ready), BBadgeTone.ACTION)
                session.transcript.isNullOrBlank() -> BBadge(stringResource(R.string.common_audio), BBadgeTone.NEUTRAL)
                else -> BBadge(stringResource(R.string.common_unprocessed), BBadgeTone.NEUTRAL)
            }
        }
        BDivider()
    }
}

/** A memory row with kind, reminder bell and source marker. */
@Composable
fun MemoryListItem(
    memory: MemoryEntity,
    onClick: () -> Unit,
) {
    val colors = LocalBColors.current
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = 11.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        memoryKindLabel(memory.kind),
                        style = BType.micro.copy(fontSize = 8.sp),
                        color = colors.red,
                    )
                    if (memory.remindAtMs != null) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            Icons.Outlined.NotificationsActive,
                            contentDescription = null,
                            tint = colors.blue,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    memory.text,
                    style = BType.body.copy(fontSize = 13.sp),
                    color = colors.ink,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    buildString {
                        append(Format.dateTime(memory.createdAtMs))
                        if (memory.sourceSessionId != null) {
                            append(" · ")
                            append(stringResource(R.string.common_linked_recording))
                        }
                    },
                    style = BType.caption,
                    color = colors.muted,
                )
            }
        }
        BDivider()
    }
}

@Composable
fun memoryKindLabel(kind: String): String = stringResource(
    when (kind) {
        "promise" -> R.string.kind_promise
        "decision" -> R.string.kind_decision
        "idea" -> R.string.kind_idea
        "contact" -> R.string.kind_contact
        "date" -> R.string.kind_date
        else -> R.string.kind_fact
    }
)

/** One task with a completion box. */
@Composable
fun TaskListItem(
    task: TaskEntity,
    onToggle: (Boolean) -> Unit,
    onClickSource: (() -> Unit)? = null,
) {
    val colors = LocalBColors.current
    val done = task.status == "DONE"
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = done,
                    onValueChange = onToggle,
                    role = Role.Checkbox,
                )
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(44.dp),
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.foundation.Canvas(Modifier.size(18.dp)) {
                    drawRect(
                        color = if (done) colors.red else colors.line,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5f),
                    )
                    if (done) {
                        drawLine(
                            color = colors.red,
                            start = androidx.compose.ui.geometry.Offset(3f, 9f),
                            end = androidx.compose.ui.geometry.Offset(7f, 13f),
                            strokeWidth = 2f,
                        )
                        drawLine(
                            color = colors.red,
                            start = androidx.compose.ui.geometry.Offset(7f, 13f),
                            end = androidx.compose.ui.geometry.Offset(15f, 4f),
                            strokeWidth = 2f,
                        )
                    }
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    task.text,
                    style = BType.body.copy(fontSize = 13.sp),
                    color = if (done) colors.muted else colors.ink,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = listOfNotNull(
                    task.owner?.takeIf { it.isNotBlank() },
                    task.dueText?.takeIf { it.isNotBlank() },
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(meta, style = BType.caption, color = colors.muted)
                }
            }
        }
        BDivider()
    }
}

@Composable
fun StatusBadge(status: String) {
    when (status) {
        "OPEN" -> BBadge(stringResource(R.string.task_open), BBadgeTone.NEUTRAL)
        "DONE" -> BBadge(stringResource(R.string.task_done), BBadgeTone.SUCCESS)
        "DISMISSED" -> BBadge(stringResource(R.string.task_dismissed), BBadgeTone.NEUTRAL)
        "SUGGESTED" -> BBadge(stringResource(R.string.memory_suggested), BBadgeTone.LIVE)
        "SAVED" -> BBadge(stringResource(R.string.memory_saved), BBadgeTone.ACTION)
        "ARCHIVED" -> BBadge(stringResource(R.string.memory_archived), BBadgeTone.NEUTRAL)
        else -> BBadge(status, BBadgeTone.NEUTRAL)
    }
}
