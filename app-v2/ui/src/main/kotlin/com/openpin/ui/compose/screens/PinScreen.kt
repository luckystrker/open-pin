package com.openpin.ui.compose.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openpin.archive.McpCallEntity
import kotlinx.coroutines.launch
import com.openpin.protocol.PinGattClient
import com.openpin.ui.R
import com.openpin.ui.compose.AppViewModel
import com.openpin.ui.compose.Format
import com.openpin.ui.compose.design.BBadge
import com.openpin.ui.compose.design.BBadgeTone
import com.openpin.ui.compose.design.BBottomBar
import com.openpin.ui.compose.design.BCodeRow
import com.openpin.ui.compose.design.BConfirmDialog
import com.openpin.ui.compose.design.BDivider
import com.openpin.ui.compose.design.BEmptyState
import com.openpin.ui.compose.design.BRow
import com.openpin.ui.compose.design.BSectionHeader
import com.openpin.ui.compose.design.BSettingsRow
import com.openpin.ui.compose.design.BSpacing
import com.openpin.ui.compose.design.BToggle
import com.openpin.ui.compose.design.BTopBar
import com.openpin.ui.compose.design.BType
import com.openpin.ui.compose.design.LocalBColors

@Composable
fun PinScreen(
    vm: AppViewModel,
    onTab: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAgents: () -> Unit,
    onOpenSync: () -> Unit,
    onOpenPairing: () -> Unit,
) {
    val colors = LocalBColors.current
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val battery by vm.battery.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val deviceInfo by vm.deviceInfo.collectAsStateWithLifecycle()
    val mcp by vm.mcpState.collectAsStateWithLifecycle()
    val calls by vm.mcpCalls.collectAsStateWithLifecycle()
    val tokenPresent by vm.tokenPresent.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var advanced by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var confirmRotate by remember { mutableStateOf(false) }
    var confirmForgetToken by remember { mutableStateOf(false) }
    val copiedMessage = stringResource(R.string.notice_mcp_setup_copied)
    val notRunningMessage = stringResource(R.string.notice_mcp_not_running)

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .statusBarsPadding().navigationBarsPadding(),
    ) {
        BTopBar(title = stringResource(R.string.tab_pin))
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = BSpacing.xxl),
        ) {
            item {
                DeviceCard(
                    phase = snapshot.phase,
                    battery = battery,
                    manufacturer = deviceInfo?.first,
                    model = deviceInfo?.second,
                    firmware = deviceInfo?.third,
                    batteryVoltageMv = status?.batteryMv,
                    bufferUsed = status?.bufferUsedPct,
                    onPair = onOpenPairing,
                    onSync = onOpenSync,
                    onDisconnect = vm::disconnect,
                )
            }
            item {
                BSectionHeader(
                    title = stringResource(R.string.pin_more),
                    modifier = Modifier.padding(horizontal = BSpacing.screen),
                )
                Column(Modifier.padding(horizontal = BSpacing.screen)) {
                    BSettingsRow(
                        title = stringResource(R.string.pin_settings),
                        onClick = onOpenSettings,
                    )
                    BSettingsRow(
                        title = stringResource(R.string.pin_agents),
                        onClick = onOpenAgents,
                    )
                    BSettingsRow(
                        title = stringResource(R.string.pin_advanced),
                        value = stringResource(if (advanced) R.string.pin_collapse else R.string.pin_advanced_hint),
                        onClick = { advanced = !advanced },
                    )
                    if (!advanced && (mcp.running || mcp.error != null)) {
                        BSectionHeader(
                            title = mcp.error ?: stringResource(R.string.pin_running_port, mcp.port),
                            action = if (mcp.running) stringResource(R.string.pin_stop) else null,
                            onAction = if (mcp.running) vm::stopMcp else null,
                        )
                    }
                }
            }
            if (advanced) {
                item {
                    Column(Modifier.padding(horizontal = BSpacing.screen)) {
                        if (snapshot.authed) {
                            Text(stringResource(R.string.pin_mtu_value, snapshot.mtu),
                                style = BType.mono, color = colors.muted)
                        }
                        if (tokenPresent) {
                            BSettingsRow(
                                title = stringResource(R.string.action_forget_token),
                                onClick = { confirmForgetToken = true },
                            )
                        }
                    }
                }
                item {
                    Column(Modifier.padding(horizontal = BSpacing.screen)) {
                        BSectionHeader(
                            title = stringResource(R.string.pin_ai_access),
                            action = if (mcp.running) stringResource(R.string.pin_stop) else null,
                            onAction = if (mcp.running) vm::stopMcp else null,
                        )
                        Text(
                            stringResource(R.string.pin_ai_access_body),
                            style = BType.caption,
                            color = colors.muted,
                        )
                        Spacer(Modifier.height(BSpacing.md))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BBadge(
                                if (mcp.running) stringResource(R.string.pin_on) else stringResource(R.string.pin_off),
                                if (mcp.running) BBadgeTone.ACTION else BBadgeTone.NEUTRAL,
                            )
                            Spacer(Modifier.width(BSpacing.sm))
                            Text(
                                when {
                                    mcp.error != null -> mcp.error!!
                                    mcp.running -> stringResource(R.string.pin_running_port, mcp.port)
                                    else -> stringResource(R.string.pin_server_off)
                                },
                                style = BType.caption,
                                color = if (mcp.error != null) colors.red else colors.muted,
                            )
                            Spacer(Modifier.weight(1f))
                            BToggle(
                                checked = mcp.running,
                                onCheckedChange = { enabled ->
                                    if (enabled) vm.startMcp() else vm.stopMcp()
                                },
                                contentDescription = stringResource(R.string.pin_ai_access),
                            )
                        }
                        if (mcp.running) {
                            Spacer(Modifier.height(BSpacing.md))
                            BCodeRow(
                                label = stringResource(R.string.pin_endpoint),
                                value = vm.mcpEndpointUrl() ?: "http://…/mcp",
                            )
                            BCodeRow(
                                label = stringResource(R.string.pin_token),
                                value = mcp.tokenMasked.ifBlank { "…" },
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(BSpacing.sm)) {
                                com.openpin.ui.compose.design.BSecondaryButton(
                                    text = stringResource(R.string.pin_copy_setup),
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        scope.launch {
                                            val json = vm.mcpSetupJson()
                                            if (json != null) {
                                                clipboard.setText(AnnotatedString(json))
                                                vm.showMessage(copiedMessage)
                                            } else {
                                                vm.showMessage(notRunningMessage)
                                            }
                                        }
                                    },
                                )
                                com.openpin.ui.compose.design.BSecondaryButton(
                                    text = stringResource(R.string.pin_reset_token),
                                    modifier = Modifier.weight(1f),
                                    onClick = { confirmRotate = true },
                                )
                            }
                        }
                        Spacer(Modifier.height(BSpacing.sm))
                        Text(
                            stringResource(R.string.pin_read_only),
                            style = BType.micro,
                            color = colors.muted,
                        )
                        Text(
                            stringResource(R.string.pin_wifi_only),
                            style = BType.micro,
                            color = colors.muted,
                        )
                    }
                }
                if (mcp.running || calls.isNotEmpty()) item {
                    BSectionHeader(
                        title = stringResource(R.string.pin_recent_clients),
                        modifier = Modifier.padding(horizontal = BSpacing.screen),
                    )
                }
                if (calls.isEmpty() && mcp.running) {
                    item {
                        Column(Modifier.padding(horizontal = BSpacing.screen)) {
                            Text(
                                stringResource(R.string.pin_no_clients),
                                style = BType.caption,
                                color = colors.muted,
                            )
                            Spacer(Modifier.height(BSpacing.md))
                        }
                    }
                } else {
                    items(calls.take(8), key = { it.id }) { call ->
                        Column(Modifier.padding(horizontal = BSpacing.screen)) {
                            McpCallRow(call)
                        }
                    }
                }
            }
        }
        BBottomBar(selected = "pin", onSelect = onTab)
    }

    if (confirmRotate) {
        BConfirmDialog(
            title = stringResource(R.string.pin_reset_token_title),
            message = stringResource(R.string.pin_reset_token_body),
            confirm = stringResource(R.string.pin_reset_token),
            dismiss = stringResource(R.string.action_cancel),
            destructive = true,
            onConfirm = {
                confirmRotate = false
                vm.rotateMcpToken()
            },
            onDismiss = { confirmRotate = false },
        )
    }
    if (confirmForgetToken) {
        BConfirmDialog(
            title = stringResource(R.string.token_forget_confirm_title),
            message = stringResource(R.string.token_forget_confirm_message),
            confirm = stringResource(R.string.action_forget_token),
            dismiss = stringResource(R.string.action_cancel),
            destructive = true,
            onConfirm = {
                confirmForgetToken = false
                vm.forgetToken()
            },
            onDismiss = { confirmForgetToken = false },
        )
    }
}

@Composable
private fun DeviceCard(
    phase: PinGattClient.Phase,
    battery: Int,
    manufacturer: String?,
    model: String?,
    firmware: String?,
    batteryVoltageMv: Int?,
    bufferUsed: Int?,
    onPair: () -> Unit,
    onSync: () -> Unit,
    onDisconnect: () -> Unit,

) {
    val colors = LocalBColors.current
    val connected = phase == PinGattClient.Phase.READY || phase == PinGattClient.Phase.DEGRADED
    Column(Modifier.padding(horizontal = BSpacing.screen, vertical = BSpacing.md)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Outlined.Bluetooth,
                contentDescription = null,
                tint = if (connected) colors.blue else colors.muted,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(
                    when (phase) {
                        PinGattClient.Phase.READY -> R.string.pin_connected
                        PinGattClient.Phase.DEGRADED -> R.string.pin_degraded
                        PinGattClient.Phase.CONNECTING,
                        PinGattClient.Phase.DISCOVERING,
                        PinGattClient.Phase.NEGOTIATING,
                        PinGattClient.Phase.BONDING,
                        PinGattClient.Phase.NOTIFY_SETUP,
                        PinGattClient.Phase.AUTHENTICATING -> R.string.pin_connecting
                        PinGattClient.Phase.FAILED -> R.string.pin_failed
                        else -> R.string.pin_not_connected
                    }
                ),
                style = BType.title,
                color = colors.ink,
            )
            Spacer(Modifier.weight(1f))
            if (battery >= 0) {
                Text(
                    "$battery%",
                    style = BType.mono,
                    color = if (battery < 20) colors.red else colors.muted,
                )
            } else if (batteryVoltageMv != null) {
                Text("${batteryVoltageMv}mV", style = BType.mono, color = colors.muted)
            }
        }
        Spacer(Modifier.height(6.dp))
        val details = listOfNotNull(
            model ?: manufacturer,
            firmware?.let { stringResource(R.string.pin_firmware_value, it) },
        ).joinToString(" · ")
        Text(
            details.ifBlank { stringResource(R.string.pin_no_device_hint) },
            style = BType.caption,
            color = colors.muted,
        )
        Spacer(Modifier.height(BSpacing.md))
        if (connected && bufferUsed != null) {
            Text(stringResource(R.string.pin_storage, bufferUsed), style = BType.caption, color = colors.muted)
            Spacer(Modifier.height(BSpacing.sm))
            com.openpin.ui.compose.design.BProgressBar(bufferUsed.coerceIn(0, 100) / 100f)
            Spacer(Modifier.height(BSpacing.md))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(BSpacing.sm)) {
            if (connected) {
                com.openpin.ui.compose.design.BSecondaryButton(
                    text = stringResource(R.string.pin_sync),
                    onClick = onSync, modifier = Modifier.weight(1f),
                )
                com.openpin.ui.compose.design.BSecondaryButton(
                    text = stringResource(R.string.pin_disconnect),
                    onClick = onDisconnect, modifier = Modifier.weight(1f),
                )
            } else {
                com.openpin.ui.compose.design.BPrimaryButton(
                    text = stringResource(R.string.pin_pair),
                    onClick = onPair,
                )
            }
        }
        Spacer(Modifier.height(BSpacing.sm))
        if (!connected) {
            Text(
                stringResource(R.string.pin_pair_hint),
                style = BType.caption,
                color = colors.muted,
            )
        }
    }
    BDivider()
}

@Composable
private fun McpCallRow(call: McpCallEntity) {
    val colors = LocalBColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BBadge(
            call.status,
            if (call.status == "ok") BBadgeTone.SUCCESS else BBadgeTone.LIVE,
        )
        Spacer(Modifier.width(BSpacing.sm))
        Column(Modifier.weight(1f)) {
            Text(
                call.clientName ?: stringResource(R.string.pin_unknown_client),
                style = BType.small.copy(fontWeight = FontWeight.Medium),
                color = colors.ink,
            )
            Text(
                buildString {
                    append(call.tool ?: "initialize")
                    append(" · ")
                    append(call.latencyMs)
                    append(" ms · ")
                    append(Format.clock(call.createdAtMs))
                },
                style = BType.caption,
                color = colors.muted,
            )
        }
    }
    BDivider()
}
