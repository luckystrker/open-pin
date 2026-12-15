package com.openpin.ui.compose.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openpin.protocol.gateway.Command
import com.openpin.protocol.gateway.CommandStatus
import com.openpin.protocol.gateway.ConfirmationPolicy
import com.openpin.protocol.gateway.Endpoint
import com.openpin.protocol.gateway.EndpointType
import com.openpin.ui.R
import com.openpin.ui.compose.AppViewModel
import com.openpin.ui.compose.Format
import com.openpin.ui.compose.design.BBadge
import com.openpin.ui.compose.design.BBadgeTone
import com.openpin.ui.compose.design.BDivider
import com.openpin.ui.compose.design.BEmptyState
import com.openpin.ui.compose.design.BSectionHeader
import com.openpin.ui.compose.design.BSpacing
import com.openpin.ui.compose.design.BTextButton
import com.openpin.ui.compose.design.BToggle
import com.openpin.ui.compose.design.BTopBar
import com.openpin.ui.compose.design.BType
import com.openpin.ui.compose.design.LocalBColors

@Composable
fun AgentsScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onAddEndpoint: () -> Unit,
    onEditEndpoint: (String) -> Unit,
    onOpenCommand: (String) -> Unit,
) {
    val colors = LocalBColors.current
    val endpoints by vm.endpoints.collectAsStateWithLifecycle()
    val commands by vm.commands.collectAsStateWithLifecycle()
    val commandsLoaded by vm.commandsLoaded.collectAsStateWithLifecycle()
    val dryRun by vm.dryRun.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        vm.refreshCommands()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .statusBarsPadding().navigationBarsPadding(),
    ) {
        BTopBar(
            title = stringResource(R.string.agents_title),
            subtitle = stringResource(R.string.agents_subtitle),
            onBack = onBack,
        )
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = BSpacing.xxl),
        ) {
            item {
                Column(Modifier.padding(horizontal = BSpacing.screen, vertical = BSpacing.md)) {
                    Text(
                        stringResource(R.string.agents_intro),
                        style = BType.caption.copy(lineHeight = 17.sp),
                        color = colors.muted,
                    )
                    Spacer(Modifier.height(BSpacing.md))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.commands_dry_run),
                                style = BType.title.copy(fontSize = 13.sp),
                                color = colors.ink,
                            )
                            Text(
                                stringResource(R.string.commands_dry_run_hint),
                                style = BType.caption,
                                color = colors.muted,
                            )
                        }
                        BToggle(
                            checked = dryRun,
                            onCheckedChange = vm::setDryRun,
                            contentDescription = stringResource(R.string.commands_dry_run),
                        )
                    }
                }
            }
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = BSpacing.screen, end = BSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BSectionHeader(
                        title = stringResource(R.string.section_endpoints),
                        modifier = Modifier.weight(1f),
                    )
                    if (endpoints.isNotEmpty()) BTextButton(
                        text = stringResource(R.string.action_add_endpoint),
                        onClick = onAddEndpoint,
                    )
                }
            }
            if (endpoints.isEmpty()) {
                item {
                    BEmptyState(
                        title = stringResource(R.string.endpoint_empty_title),
                        body = stringResource(R.string.endpoint_empty),
                        icon = Icons.Outlined.Hub,
                        action = stringResource(R.string.action_add_endpoint),
                        onAction = onAddEndpoint,
                    )
                }
            } else {
                items(endpoints, key = { it.id }) { endpoint ->
                    EndpointRow(
                        endpoint = endpoint,
                        onToggle = { enabled -> vm.setEndpointEnabled(endpoint.id, enabled) },
                        onClick = { onEditEndpoint(endpoint.id) },
                    )
                }
            }
            item {
                BSectionHeader(
                    title = stringResource(R.string.section_commands),
                    modifier = Modifier.padding(horizontal = BSpacing.screen),
                )
            }
            if (!commandsLoaded && commands.isEmpty()) {
                item {
                    Column(Modifier.padding(horizontal = BSpacing.screen, vertical = BSpacing.md)) {
                        com.openpin.ui.compose.design.BSkeleton(lines = 3)
                    }
                }
            } else if (commands.isEmpty()) {
                item {
                    BEmptyState(
                        title = stringResource(R.string.command_empty_title),
                        body = stringResource(R.string.command_empty),
                    )
                }
            } else {
                items(commands, key = { it.id }) { command ->
                    CommandRow(
                        command = command,
                        endpointName = endpoints
                            .firstOrNull { it.id == command.endpointId }
                            ?.name
                            ?.takeIf { it.isNotBlank() },
                    ) { onOpenCommand(command.id) }
                }
            }
        }
    }
}

@Composable
private fun EndpointRow(
    endpoint: Endpoint,
    onToggle: (Boolean) -> Unit,
    onClick: () -> Unit,
) {
    val colors = LocalBColors.current
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = BSpacing.screen, vertical = BSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    endpoint.name.ifBlank {
                        endpoint.url.ifBlank { endpoint.baseUrl }.ifBlank { endpoint.id }
                    },
                    style = BType.title,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BBadge(
                        stringResource(
                            if (endpoint.type == EndpointType.WEBHOOK) {
                                R.string.endpoint_type_webhook
                            } else {
                                R.string.endpoint_type_agent
                            }
                        ),
                        BBadgeTone.NEUTRAL,
                    )
                    Spacer(Modifier.width(4.dp))
                    BBadge(
                        stringResource(
                            when (endpoint.effectivePolicy) {
                                ConfirmationPolicy.NONE -> R.string.policy_none
                                ConfirmationPolicy.APP -> R.string.policy_app
                                ConfirmationPolicy.VOICE -> R.string.policy_voice
                            }
                        ),
                        BBadgeTone.ACTION,
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    when (endpoint.type) {
                        EndpointType.WEBHOOK -> "${endpoint.method} ${endpoint.url}"
                        EndpointType.OPENAI_COMPATIBLE -> "${endpoint.baseUrl} · ${endpoint.model}"
                    },
                    style = BType.caption,
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(BSpacing.md))
            BToggle(
                checked = endpoint.enabled,
                onCheckedChange = onToggle,
                contentDescription = endpoint.name,
            )
        }
        BDivider()
    }
}

@Composable
private fun CommandRow(command: Command, endpointName: String?, onClick: () -> Unit) {
    val colors = LocalBColors.current
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = BSpacing.screen, vertical = BSpacing.md),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CommandStatusBadge(command.status)
                    Spacer(Modifier.width(BSpacing.sm))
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
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    command.utterance,
                    style = BType.body.copy(fontSize = 13.sp),
                    color = colors.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val result = command.result ?: command.error
                if (!result.isNullOrBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        result,
                        style = BType.caption,
                        color = if (command.error != null) colors.red else colors.muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        BDivider()
    }
}

@Composable
fun CommandStatusBadge(status: CommandStatus) {
    val label = commandStatusLabel(status)
    when (status) {
        CommandStatus.SUCCESS -> BBadge(label, BBadgeTone.SUCCESS)
        CommandStatus.FAILED, CommandStatus.REJECTED -> BBadge(label, BBadgeTone.LIVE)
        CommandStatus.PENDING_CONFIRM, CommandStatus.QUEUED, CommandStatus.DISPATCHING ->
            BBadge(label, BBadgeTone.ACTION)
        else -> BBadge(label, BBadgeTone.NEUTRAL)
    }
}
