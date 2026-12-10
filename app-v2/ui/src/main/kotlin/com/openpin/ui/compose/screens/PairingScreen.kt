package com.openpin.ui.compose.screens

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.BluetoothSearching
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openpin.ble.DiscoveredPin
import com.openpin.protocol.PinGattClient
import com.openpin.ui.R
import com.openpin.ui.compose.AppViewModel
import com.openpin.ui.compose.design.BBadge
import com.openpin.ui.compose.design.BBadgeTone
import com.openpin.ui.compose.design.BDivider
import com.openpin.ui.compose.design.BEmptyState
import com.openpin.ui.compose.design.BPrimaryButton
import com.openpin.ui.compose.design.BSecondaryButton
import com.openpin.ui.compose.design.BSpacing
import com.openpin.ui.compose.design.BTopBar
import com.openpin.ui.compose.design.BType
import com.openpin.ui.compose.design.LocalBColors

@SuppressLint("MissingPermission")
@Composable
fun PairingScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onConnected: () -> Unit,
) {
    val colors = LocalBColors.current
    val context = LocalContext.current
    val pins by vm.pins.collectAsStateWithLifecycle()
    val scanning by vm.scanning.collectAsStateWithLifecycle()
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val tokenPresent by vm.tokenPresent.collectAsStateWithLifecycle()
    val bluetoothOn = remember { vm.bluetoothEnabled() }
    var permissionDenied by remember { mutableStateOf(!hasPairingPermissions(context)) }
    var connectingAddress by remember { mutableStateOf<String?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        permissionDenied = result.values.any { !it }
        if (!permissionDenied) vm.startScan()
    }

    LaunchedEffect(Unit) {
        if (!permissionDenied && bluetoothOn) vm.startScan()
    }
    DisposableEffect(Unit) {
        onDispose { vm.stopScan() }
    }
    LaunchedEffect(snapshot.phase) {
        if (snapshot.phase == PinGattClient.Phase.READY) {
            connectingAddress = null
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .statusBarsPadding().navigationBarsPadding(),
    ) {
        BTopBar(
            title = stringResource(R.string.pair_title),
            onBack = onBack,
        )
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = BSpacing.xxl),
        ) {
            item {
                Column(Modifier.padding(horizontal = BSpacing.screen, vertical = BSpacing.md)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Outlined.Bluetooth,
                            contentDescription = null,
                            tint = colors.ink,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (scanning) {
                                stringResource(R.string.pair_scanning)
                            } else {
                                stringResource(R.string.pair_nearby)
                            },
                            style = BType.title,
                            color = colors.ink,
                        )
                        Spacer(Modifier.weight(1f))
                        if (scanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 1.5.dp,
                                color = colors.red,
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.pair_hint),
                        style = BType.caption,
                        color = colors.muted,
                    )
                }
            }
            if (permissionDenied) {
                item {
                    BEmptyState(
                        title = stringResource(R.string.pair_permission_title),
                        body = stringResource(R.string.pair_permission_body),
                        action = stringResource(R.string.pair_allow),
                        onAction = {
                            permissionLauncher.launch(pairingPermissions())
                        },
                        icon = Icons.Outlined.BluetoothSearching,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        BSecondaryButton(
                            text = stringResource(R.string.pair_open_settings),
                            onClick = {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        android.net.Uri.parse("package:${context.packageName}"),
                                    )
                                )
                            },
                        )
                    }
                }
            } else if (!bluetoothOn) {
                item {
                    BEmptyState(
                        title = stringResource(R.string.pair_bluetooth_off_title),
                        body = stringResource(R.string.pair_bluetooth_off_body),
                        action = stringResource(R.string.pair_turn_on),
                        onAction = {
                            runCatching {
                                context.startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                            }
                        },
                        icon = Icons.Outlined.Bluetooth,
                    )
                }
            } else if (pins.isEmpty()) {
                item {
                    BEmptyState(
                        title = if (scanning) {
                            stringResource(R.string.pair_scanning)
                        } else {
                            stringResource(R.string.pair_no_devices_title)
                        },
                        body = stringResource(R.string.pair_no_devices_body),
                        action = if (scanning) null else stringResource(R.string.pair_scan_again),
                        onAction = if (scanning) null else ({ vm.startScan() }),
                        icon = Icons.Outlined.BluetoothSearching,
                    )
                }
            } else {
                items(pins, key = { it.address }) { pin ->
                    PinRow(
                        pin = pin,
                        connecting = connectingAddress == pin.address &&
                            snapshot.phase != PinGattClient.Phase.READY,
                        onClick = {
                            connectingAddress = pin.address
                            vm.connect(pin.address)
                        },
                    )
                }
            }
            if (snapshot.phase == PinGattClient.Phase.READY) {
                item {
                    Column(Modifier.padding(horizontal = BSpacing.screen, vertical = BSpacing.lg)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BBadge(stringResource(R.string.pin_connected), BBadgeTone.SUCCESS)
                            Spacer(Modifier.width(BSpacing.sm))
                            Text(
                                stringResource(R.string.pair_connected_body),
                                style = BType.caption,
                                color = colors.muted,
                            )
                        }
                        Spacer(Modifier.height(BSpacing.md))
                        if (!tokenPresent) {
                            BPrimaryButton(
                                text = stringResource(R.string.pin_provision_token),
                                onClick = vm::provisionToken,
                            )
                            Spacer(Modifier.height(BSpacing.sm))
                        }
                        BPrimaryButton(
                            text = stringResource(R.string.pair_done),
                            onClick = onConnected,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PinRow(pin: DiscoveredPin, connecting: Boolean, onClick: () -> Unit) {
    val colors = LocalBColors.current
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !connecting, onClick = onClick)
                .padding(horizontal = BSpacing.screen, vertical = BSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    pin.name ?: stringResource(R.string.pair_unnamed),
                    style = BType.title,
                    color = colors.ink,
                    maxLines = 1,
                )
                Spacer(Modifier.height(2.dp))
                val bondedLabel = stringResource(
                    if (pin.bonded) R.string.pair_bonded else R.string.pair_unbonded
                )
                Text(
                    buildString {
                        append(pin.address)
                        append(" · ")
                        append(pin.rssi)
                        append(" dBm")
                        append(" · ")
                        append(bondedLabel)
                    },
                    style = BType.caption,
                    color = colors.muted,
                )
            }
            if (connecting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 1.5.dp,
                    color = colors.red,
                )
            } else {
                Text(
                    stringResource(R.string.pin_connect),
                    style = BType.caption.copy(fontWeight = FontWeight.Medium),
                    color = colors.blue,
                )
            }
        }
        BDivider()
    }
}

private fun pairingPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

private fun hasPairingPermissions(context: Context): Boolean =
    pairingPermissions().all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
