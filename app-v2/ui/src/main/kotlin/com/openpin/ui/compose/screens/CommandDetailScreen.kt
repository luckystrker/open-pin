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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openpin.archive.AuditEntryEntity
import com.openpin.archive.CommandDetail
import com.openpin.protocol.gateway.CommandStatus
import com.openpin.protocol.gateway.ConfirmationPolicy
import com.openpin.ui.R
import com.openpin.ui.compose.AppViewModel
import com.openpin.ui.compose.Format
import com.openpin.ui.compose.design.BCollapsible
import com.openpin.ui.compose.design.BDivider
import com.openpin.ui.compose.design.BEmptyState
import com.openpin.ui.compose.design.BPrimaryButton
import com.openpin.ui.compose.design.BSectionHeader
import com.openpin.ui.compose.design.BSpacing
import com.openpin.ui.compose.design.BTopBar
import com.openpin.ui.compose.design.BType
import com.openpin.ui.compose.design.LocalBColors

@Composable
fun CommandDetailScreen(
    vm: AppViewModel,
    commandId: String,
    onBack: () -> Unit,
) {
    val colors = LocalBColors.current
    val commands by vm.commands.collectAsStateWithLifecycle()
    val endpoints by vm.endpoints.collectAsStateWithLifecycle()
    var detail by remember { mutableStateOf<CommandDetail?>(null) }
    var loading by remember { mutableStateOf(true) }
    var transcriptOpen by remember { mutableStateOf(false) }
    var argsOpen by remember { mutableStateOf(false) }

    LaunchedEffect(commandId, commands) {
        detail = vm.commandDetail(commandId)
        loading = false
    }

    val loaded = detail
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .statusBarsPadding().navigationBarsPadding(),
    ) {
        BTopBar(
            title = stringResource(R.string.command_detail_title),
            onBack = onBack,
        )
        if (loaded == null) {
            if (loading) {
                Column(Modifier.padding(BSpacing.screen)) {
                    com.openpin.ui.compose.design.BSkeleton(lines = 6)
                }
            } else {
                BEmptyState(
                    title = stringResource(R.string.command_missing_title),
                    body = stringResource(R.string.command_missing_body),
                    action = stringResource(R.string.action_back),
                    onAction = onBack,
                )
            }
            return@Column
        }
        val command = loaded.command
        val status = runCatching { CommandStatus.valueOf(command.status) }
            .getOrDefault(CommandStatus.FAILED)
        val policy = runCatching { ConfirmationPolicy.valueOf(command.policy) }
            .getOrDefault(ConfirmationPolicy.VOICE)
        val endpointName = endpoints
            .firstOrNull { it.id == command.endpointId }
            ?.name
            ?.takeIf { it.isNotBlank() }
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = BSpacing.xxl),
        ) {
            item {
                Column(Modifier.padding(horizontal = BSpacing.screen, vertical = BSpacing.md)) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        CommandStatusBadge(status)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            Format.dateTime(command.createdAtMs),
                            style = BType.caption,
                            color = colors.muted,
                        )
                        command.endpointId?.let {
                            if (endpointName != null) {
                                Text(
                                    " · $endpointName",
                                    style = BType.caption,
                                    color = colors.muted,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(BSpacing.md))
                    Text(
                        command.utterance,
                        style = BType.h2.copy(fontSize = 21.sp, lineHeight = 28.sp),
                        color = colors.ink,
                    )
                    Spacer(Modifier.height(BSpacing.sm))
                    Text(
                        buildString {
                            append(policyLabel(policy))
                            append(" · ")
                            append(commandStatusLabel(status))
                            if (command.dispatchCount > 0) {
                                append(" · ")
                                append(command.dispatchCount)
                                append("×")
                            }
                        },
                        style = BType.caption,
                        color = colors.muted,
                    )
                }
                BDivider()
            }
            if (!command.result.isNullOrBlank()) {
                item {
                    ValueBlock(
                        label = stringResource(R.string.command_result),
                        value = command.result!!,
                        error = false,
                    )
                }
            }
            if (!command.error.isNullOrBlank()) {
                item {
                    ValueBlock(
                        label = stringResource(R.string.command_error),
                        value = command.error!!,
                        error = true,
                    )
                }
            }
            item {
                Column(Modifier.padding(horizontal = BSpacing.screen)) {
                    BCollapsible(
                        title = stringResource(R.string.command_transcript),
                        expanded = transcriptOpen,
                        onToggle = { transcriptOpen = !transcriptOpen },
                    ) {
                        Text(
                            command.transcript.ifBlank {
                                stringResource(R.string.command_transcript_empty)
                            },
                            style = BType.body.copy(fontSize = 13.sp, lineHeight = 19.sp),
                            color = colors.muted,
                        )
                    }
                    BCollapsible(
                        title = stringResource(R.string.command_args),
                        expanded = argsOpen,
                        onToggle = { argsOpen = !argsOpen },
                    ) {
                        Text(
                            command.argsJson,
                            style = BType.mono.copy(fontSize = 10.sp, lineHeight = 15.sp),
                            color = colors.ink,
                        )
                    }
                }
            }
            item {
                BSectionHeader(
                    title = stringResource(R.string.command_audit),
                    modifier = Modifier.padding(horizontal = BSpacing.screen),
                )
            }
            if (loaded.audit.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.command_audit_empty),
                        style = BType.caption,
                        color = colors.muted,
                        modifier = Modifier.padding(horizontal = BSpacing.screen),
                    )
                }
            } else {
                items(loaded.audit, key = { it.id }) { entry ->
                    AuditRow(entry)
                }
            }
            if (status in RETRYABLE) {
                item {
                    Column(Modifier.padding(horizontal = BSpacing.screen, vertical = BSpacing.lg)) {
                        BPrimaryButton(
                            text = stringResource(R.string.action_retry),
                            onClick = { vm.retryCommand(commandId) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ValueBlock(label: String, value: String, error: Boolean) {
    val colors = LocalBColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = BSpacing.screen, vertical = BSpacing.md),
    ) {
        Text(
            label.uppercase(),
            style = BType.micro.copy(fontWeight = FontWeight.SemiBold),
            color = if (error) colors.red else colors.muted,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            value,
            style = BType.body.copy(fontSize = 13.sp, lineHeight = 19.sp),
            color = if (error) colors.red else colors.ink,
        )
        Spacer(Modifier.height(BSpacing.sm))
        BDivider()
    }
}

@Composable
private fun AuditRow(entry: AuditEntryEntity) {
    val colors = LocalBColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = BSpacing.screen, vertical = BSpacing.sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                buildString {
                    append(auditActionLabel(entry.action))
                    append(" · ")
                    append(auditOutcomeLabel(entry.outcome))
                },
                style = BType.small.copy(fontWeight = FontWeight.Medium),
                color = colors.ink,
            )
            Text(
                buildString {
                    append(Format.clock(entry.createdAtMs))
                    entry.statusCode?.let { append(" · HTTP $it") }
                    entry.latencyMs?.let { append(" · $it ms") }
                },
                style = BType.caption,
                color = colors.muted,
            )
        }
        Spacer(Modifier.height(BSpacing.sm))
        BDivider()
    }
}

private val RETRYABLE = setOf(
    CommandStatus.FAILED,
    CommandStatus.CANCELLED,
    CommandStatus.REJECTED,
)
