package com.openpin.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.openpin.ble.DiscoveredPin
import com.openpin.ble.PinLinkManager
import com.openpin.protocol.Op2Status
import com.openpin.protocol.PinGattClient
import com.openpin.service.PinLinkService
import kotlinx.coroutines.launch

/**
 * The whole screen set in one activity: scan and pair, device status, capture
 * state with the recording indicator, and the link-quality readout.
 *
 * Views + XML rather than Compose: the screen is a handful of text fields, and
 * a plain layout keeps the build free of a compiler-plugin version coupling
 * with the Kotlin version, which matters on a machine that has never built
 * this project before.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var model: MainViewModel
    private lateinit var scanAdapter: ArrayAdapter<String>
    private val pins = ArrayList<DiscoveredPin>()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted.values.all { it }) {
            model.startScan()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        model = ViewModelProvider(this)[MainViewModel::class.java]

        val list = findViewById<ListView>(R.id.list_scan)
        scanAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, ArrayList())
        list.adapter = scanAdapter
        list.setOnItemClickListener { _, _, position, _ ->
            pins.getOrNull(position)?.let { model.select(it) }
        }

        findViewById<Button>(R.id.button_scan).setOnClickListener {
            if (model.scanning.value) model.stopScan() else requestPermissionsThenScan()
        }
        findViewById<Button>(R.id.button_connect).setOnClickListener {
            val pin = model.selected.value
            if (pin == null) {
                model.connectSelected()
            } else {
                PinLinkService.connect(this, pin.address)
                model.connectSelected()
            }
        }
        findViewById<Button>(R.id.button_token).setOnClickListener {
            model.provisionToken()
        }

        findViewById<Button>(R.id.button_search).setOnClickListener {
            model.searchArchive(findViewById<EditText>(R.id.input_search).text.toString())
        }
        findViewById<CheckBox>(R.id.check_dry_run).setOnCheckedChangeListener { _, checked ->
            model.setDryRun(checked)
        }
        findViewById<Button>(R.id.button_sync).setOnClickListener {
            model.listOfflineSessions()
        }

        observe()
    }

    private fun requestPermissionsThenScan() {
        val needed = requiredPermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (needed.isEmpty()) {
            model.startScan()
        } else {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun requiredPermissions(): List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    private fun observe() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { model.pins.collect { renderPins(it) } }
                launch { model.scanning.collect { renderScanButton(it) } }
                launch { model.snapshot.collect { renderSnapshot(it) } }
                launch { model.status.collect { renderStatus(it) } }
                launch { model.deviceInfo.collect { renderDeviceInfo(it) } }
                launch { model.captureRecording.collect { renderCapture() } }
                launch { model.captureSession.collect { renderCapture() } }
                launch { model.chunks.collect { renderCapture() } }
                launch { model.bytes.collect { renderCapture() } }
                launch { model.lastError.collect { renderError(it) } }
                launch { model.partial.collect { setText(R.id.text_transcript_partial, it) } }
                launch { model.finalTranscript.collect { setText(R.id.text_transcript_final, it) } }
                launch { model.archiveHits.collect { setText(R.id.text_archive, it) } }
                launch { model.endpoints.collect { setText(R.id.text_endpoints, it) } }
                launch { model.commandLine.collect { setText(R.id.text_command, it) } }
                launch { model.syncLine.collect { setText(R.id.text_sync, it) } }
                launch { model.pendingConfirm.collect { renderConfirmation(it) } }
                launch {
                    PinLinkManager.envelopes.collect { model.onEnvelope(it) }
                }
                launch {
                    PinLinkManager.errors.collect { model.onError(it.first, it.second) }
                }
            }
        }
    }

    private fun renderPins(list: List<DiscoveredPin>) {
        pins.clear()
        pins.addAll(list)
        scanAdapter.clear()
        scanAdapter.addAll(list.map { pin ->
            getString(
                R.string.scan_item,
                pin.name ?: getString(R.string.scan_no_name),
                getString(if (pin.bonded) R.string.scan_bonded else R.string.scan_unbonded),
                pin.rssi
            )
        })
        scanAdapter.notifyDataSetChanged()
        findViewById<TextView>(R.id.text_scan_empty).visibility =
            if (list.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun renderScanButton(scanning: Boolean) {
        findViewById<Button>(R.id.button_scan).setText(
            if (scanning) R.string.action_stop else R.string.action_scan
        )
    }

    private fun renderSnapshot(s: PinGattClient.Snapshot) {
        findViewById<TextView>(R.id.text_phase).text = getString(R.string.link_phase) +
            ": " + phaseLabel(s.phase)
        findViewById<TextView>(R.id.text_mtu).text = getString(R.string.link_mtu) +
            ": " + if (s.mtu > 0) s.mtu.toString() else getString(R.string.status_unknown)
        findViewById<TextView>(R.id.text_phy).text = getString(R.string.link_phy) + ": " +
            getString(
                if (s.phyTx == 2) R.string.value_phy_2m else R.string.value_phy_1m
            )
        findViewById<TextView>(R.id.text_rate).text = getString(R.string.link_rate) + ": " +
            getString(R.string.value_rate, s.notifyRateHz)
        findViewById<TextView>(R.id.text_dropped).text = getString(R.string.link_dropped) +
            ": " + getString(R.string.value_dropped, s.droppedFrames, s.gapEvents)
        findViewById<TextView>(R.id.text_detail).text = getString(R.string.link_detail) +
            ": " + s.detail
    }

    private fun renderStatus(s: Op2Status.Status?) {
        val unknown = getString(R.string.status_unknown)
        findViewById<TextView>(R.id.text_state).text = getString(R.string.status_state) +
            ": " + (s?.let { stateLabel(it.state) } ?: unknown)
        findViewById<TextView>(R.id.text_battery).text = getString(R.string.status_battery) +
            ": " + (s?.let { getString(R.string.value_battery, it.batteryMv, it.batteryPct) }
            ?: unknown)
        findViewById<TextView>(R.id.text_buffer).text = getString(R.string.status_buffer) +
            ": " + (s?.let { getString(R.string.value_buffer, it.bufferUsedPct) } ?: unknown)
        findViewById<TextView>(R.id.text_flags).text = getString(R.string.status_flags) +
            ": " + (s?.let {
                getString(
                    R.string.value_flags,
                    yesNo(it.bonded), yesNo(it.charging), yesNo(it.ledOk), yesNo(it.link2m)
                )
            } ?: unknown)
        findViewById<TextView>(R.id.text_firmware).text = getString(R.string.status_firmware) +
            ": " + (s?.firmware ?: unknown)
        findViewById<TextView>(R.id.text_uptime).text = getString(R.string.status_uptime) +
            ": " + (s?.let { getString(R.string.value_uptime, it.uptimeS) } ?: unknown)
    }

    private fun renderDeviceInfo(info: Triple<String?, String?, String?>?) {
        findViewById<TextView>(R.id.text_device).text = getString(R.string.status_device) +
            ": " + (info?.let { listOfNotNull(it.first, it.second).joinToString(" ") }
            ?: getString(R.string.status_unknown))
    }

    private fun renderCapture() {
        val recording = model.captureRecording.value
        findViewById<View>(R.id.view_recording_dot).setBackgroundColor(
            if (recording) 0xFFD32F2F.toInt() else 0xFF888888.toInt()
        )
        findViewById<TextView>(R.id.text_capture).text = getString(
            if (recording) R.string.capture_recording else R.string.capture_idle
        )
        val session = model.captureSession.value
        findViewById<TextView>(R.id.text_capture_detail).text = buildString {
            if (session != null) append(getString(R.string.capture_session, session)).append("  ")
            append(
                getString(
                    R.string.capture_chunks,
                    model.chunks.value,
                    model.bytes.value
                )
            )
        }
    }

    private fun setText(id: Int, value: String) {
        findViewById<TextView>(id).text = value
    }

    private fun renderConfirmation(command: com.openpin.protocol.gateway.Command?) {
        if (command == null || lastConfirmId == command.id) return
        lastConfirmId = command.id
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.agent_confirm_title)
            .setMessage(
                getString(
                    R.string.agent_confirm_message,
                    command.utterance,
                    command.endpointId ?: "",
                    command.policy.name
                )
            )
            .setPositiveButton(R.string.action_confirm) { _, _ -> model.confirmPending() }
            .setNegativeButton(R.string.action_cancel) { _, _ -> model.cancelPending() }
            .setCancelable(false)
            .show()
    }

    private var lastConfirmId: String? = null

    private fun renderError(error: Pair<String, String>?) {
        findViewById<TextView>(R.id.text_error).text =
            error?.let { getString(R.string.error_prefix, it.first, it.second) } ?: ""
    }

    private fun yesNo(value: Boolean) = getString(if (value) R.string.yes else R.string.no)

    private fun stateLabel(state: Op2Status.State): String = getString(
        when (state) {
            Op2Status.State.IDLE -> R.string.state_idle
            Op2Status.State.CAPTURING -> R.string.state_capturing
            Op2Status.State.WAITING -> R.string.state_waiting
            Op2Status.State.PLAYING -> R.string.state_playing
            Op2Status.State.CONFIRM_WAIT -> R.string.state_confirm_wait
            Op2Status.State.SYNCING -> R.string.state_syncing
            Op2Status.State.ERROR -> R.string.state_error
            Op2Status.State.UNKNOWN -> R.string.state_unknown
        }
    )

    private fun phaseLabel(phase: PinGattClient.Phase): String = getString(
        when (phase) {
            PinGattClient.Phase.IDLE -> R.string.phase_idle
            PinGattClient.Phase.CONNECTING -> R.string.phase_connecting
            PinGattClient.Phase.DISCOVERING -> R.string.phase_discovering
            PinGattClient.Phase.NEGOTIATING -> R.string.phase_negotiating
            PinGattClient.Phase.BONDING -> R.string.phase_bonding
            PinGattClient.Phase.NOTIFY_SETUP -> R.string.phase_notify_setup
            PinGattClient.Phase.AUTHENTICATING -> R.string.phase_authenticating
            PinGattClient.Phase.READY -> R.string.phase_ready
            PinGattClient.Phase.DEGRADED -> R.string.phase_degraded
            PinGattClient.Phase.DISCONNECTED -> R.string.phase_disconnected
            PinGattClient.Phase.FAILED -> R.string.phase_failed
        }
    )
}
