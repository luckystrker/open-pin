package com.openpin.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.snackbar.Snackbar
import com.openpin.ble.DiscoveredPin
import com.openpin.ble.PinLinkManager
import com.openpin.protocol.Op2Status
import com.openpin.protocol.PinGattClient
import com.openpin.ui.databinding.FragmentDeviceBinding
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class DeviceFragment : Fragment() {

    private var _binding: FragmentDeviceBinding? = null
    private val binding get() = _binding!!

    private val model: MainViewModel by activityViewModels()
    private lateinit var pinAdapter: PinAdapter
    private lateinit var syncAdapter: SyncSessionAdapter

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted.values.all { it }) {
            model.startScan()
        } else {
            Snackbar.make(binding.root, R.string.permission_scan_denied, Snackbar.LENGTH_LONG)
                .show()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Snackbar.make(
                binding.root,
                R.string.permission_notifications_denied,
                Snackbar.LENGTH_LONG,
            ).show()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentDeviceBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        pinAdapter = PinAdapter { pin ->
            model.select(pin)
            renderSelected()
        }
        binding.recyclerPins.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerPins.adapter = pinAdapter

        syncAdapter = SyncSessionAdapter { session ->
            model.startSync(session.sessionId)
        }
        binding.recyclerSync.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerSync.adapter = syncAdapter
        renderScanCard()

        binding.buttonScan.setOnClickListener {
            if (model.scanning.value) model.stopScan() else requestPermissionsThenScan()
        }
        binding.buttonConnect.setOnClickListener {
            if (model.selected.value == null) {
                Snackbar.make(binding.root, "Сначала выберите пин", Snackbar.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    requireContext(),
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            model.connectSelected()
        }
        binding.buttonDisconnect.setOnClickListener { model.disconnect() }
        binding.buttonSyncList.setOnClickListener { model.requestOfflineList() }

        observe()
    }

    private fun observe() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    model.pins.collect { list ->
                        pinAdapter.submitList(list)
                        binding.textScanEmpty.visibility =
                            if (list.isEmpty()) View.VISIBLE else View.GONE
                        binding.recyclerPins.visibility =
                            if (list.isEmpty()) View.GONE else View.VISIBLE
                        renderSelected()
                        renderScanCard()
                    }
                }
                launch {
                    model.scanning.collect { scanning ->
                        binding.buttonScan.setText(
                            if (scanning) R.string.action_stop_scan else R.string.action_scan
                        )
                        if (scanning) {
                            binding.textConnectionTitle.setText(R.string.status_scanning)
                        }
                        renderScanCard()
                    }
                }
                launch {
                    model.selected.collect { renderSelected() }
                }
                launch {
                    model.snapshot.collect { renderLink(it) }
                }
                launch {
                    model.status.collect { renderStatus(it) }
                }
                launch {
                    model.battery.collect { renderBattery(it) }
                }
                launch {
                    model.deviceInfo.collect { info ->
                        val name = listOfNotNull(info?.first, info?.second)
                            .filter { it.isNotBlank() }
                            .takeIf { it.isNotEmpty() }
                            ?.joinToString(" ")
                        binding.textDevice.text = getString(R.string.status_device) + ": " +
                            (name ?: getString(R.string.unknown))
                    }
                }
                launch {
                    combine(model.syncSessions, model.syncProgress) { sessions, progress ->
                        sessions to progress
                    }.collect { (sessions, progress) -> renderSync(sessions, progress) }
                }
            }
        }
    }

    private fun requestPermissionsThenScan() {
        val needed = requiredPermissions().filter {
            ContextCompat.checkSelfPermission(requireContext(), it) !=
                PackageManager.PERMISSION_GRANTED
        }
        if (needed.isEmpty()) model.startScan()
        else permissionLauncher.launch(needed.toTypedArray())
    }

    private fun requiredPermissions(): List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    private fun renderSelected() {
        val selected = model.selected.value
        binding.buttonConnect.text = selected?.let {
            getString(R.string.action_connect) + " · " +
                (it.name ?: getString(R.string.scan_no_name))
        } ?: getString(R.string.action_connect)
    }

    private fun renderScanCard() {
        val connected = model.snapshot.value.phase in setOf(
            PinGattClient.Phase.READY,
            PinGattClient.Phase.DEGRADED,
        )
        binding.cardScan.visibility =
            if (model.scanning.value || (model.pins.value.isNotEmpty() && !connected))
                View.VISIBLE else View.GONE
    }

    private fun renderLink(snapshot: PinGattClient.Snapshot) {
        val connected = snapshot.phase in setOf(
            PinGattClient.Phase.READY,
            PinGattClient.Phase.DEGRADED,
        )
        val connecting = snapshot.phase in setOf(
            PinGattClient.Phase.CONNECTING,
            PinGattClient.Phase.DISCOVERING,
            PinGattClient.Phase.NEGOTIATING,
            PinGattClient.Phase.BONDING,
            PinGattClient.Phase.NOTIFY_SETUP,
            PinGattClient.Phase.AUTHENTICATING,
        )
        val failed = snapshot.phase == PinGattClient.Phase.FAILED
        val listening = model.scanning.value

        val title = when {
            connected && snapshot.phase == PinGattClient.Phase.DEGRADED -> R.string.status_degraded
            connected -> R.string.status_connected
            failed -> R.string.status_failed
            connecting -> R.string.status_connecting
            listening -> R.string.status_scanning
            else -> R.string.status_disconnected
        }
        binding.textConnectionTitle.setText(title)
        binding.textConnectionSubtitle.setText(
            when {
                connected -> R.string.connection_hint_ready
                connecting -> R.string.connection_hint_pairing
                else -> R.string.connection_hint_disconnected
            }
        )
        val dot = when {
            connected -> R.color.status_ok
            connecting || listening -> R.color.status_warn
            failed -> R.color.status_error
            else -> R.color.status_idle
        }
        binding.viewStatusDot.backgroundTintList =
            ContextCompat.getColorStateList(requireContext(), dot)
        binding.buttonConnect.visibility = if (connected || connecting) View.GONE else View.VISIBLE
        binding.buttonDisconnect.visibility = if (connected || connecting) View.VISIBLE else View.GONE
        renderScanCard()

        binding.textMtu.text = getString(R.string.link_mtu) + ": " +
            (snapshot.mtu.takeIf { it > 0 }?.toString() ?: getString(R.string.unknown))
        binding.textPhy.text = getString(R.string.link_phy) + ": " +
            getString(if (snapshot.phyTx == 2) R.string.value_phy_2m else R.string.value_phy_1m)
        binding.textRate.text = getString(R.string.link_rate) + ": " +
            getString(R.string.link_rate_value, snapshot.notifyRateHz)
        binding.textDropped.text = getString(R.string.link_dropped) + ": " +
            getString(R.string.link_dropped_value, snapshot.droppedFrames, snapshot.gapEvents)
        binding.textDetail.text = snapshot.detail
    }

    private fun renderStatus(status: Op2Status.Status?) {
        binding.textState.text = getString(R.string.status_state) + ": " +
            (status?.let { stateLabel(it.state) } ?: getString(R.string.unknown))
        binding.textFirmware.text = getString(R.string.status_firmware) + ": " +
            (status?.firmware ?: getString(R.string.unknown))
        binding.textBuffer.text = getString(R.string.status_buffer) + ": " +
            (status?.let { getString(R.string.value_buffer, it.bufferUsedPct) }
                ?: getString(R.string.unknown))
        binding.textUptime.text = getString(R.string.status_uptime) + ": " +
            (status?.let {
                if (it.uptimeS >= 60) getString(R.string.value_uptime, it.uptimeS / 60)
                else getString(R.string.value_uptime_s, it.uptimeS)
            } ?: getString(R.string.unknown))
        binding.textFlags.text = status?.let {
            getString(
                R.string.value_flags,
                yesNo(it.bonded), yesNo(it.charging), yesNo(it.ledOk), yesNo(it.link2m),
            )
        }.orEmpty()
        renderBattery(model.battery.value)
    }

    private fun renderBattery(basPercent: Int) {
        val status = model.status.value
        val percent = status?.batteryPct?.takeIf { it in 1..100 }
            ?: basPercent.takeIf { it in 0..100 }
        if (percent == null) {
            binding.textBattery.setText(R.string.battery_unknown)
            binding.textBatteryDetail.text = ""
            binding.progressBattery.visibility = View.INVISIBLE
            return
        }
        binding.progressBattery.visibility = View.VISIBLE
        binding.progressBattery.setProgressCompat(percent, true)
        binding.textBattery.text = getString(R.string.battery_percent, percent)
        binding.textBatteryDetail.text = status?.let {
            getString(R.string.battery_mv, it.batteryMv)
        }.orEmpty()
    }

    private fun renderSync(
        sessions: List<com.openpin.protocol.sync.SyncSession>,
        progress: Triple<String, Long, Long>?,
    ) {
        syncAdapter.submitList(sessions)
        binding.textSyncEmpty.visibility = if (sessions.isEmpty()) View.VISIBLE else View.GONE
        binding.recyclerSync.visibility = if (sessions.isEmpty()) View.GONE else View.VISIBLE
        if (progress == null) {
            binding.progressSync.visibility = View.GONE
            binding.textSyncProgress.visibility = View.GONE
        } else {
            val (_, received, total) = progress
            binding.progressSync.visibility = View.VISIBLE
            binding.textSyncProgress.visibility = View.VISIBLE
            if (total > 0) {
                binding.progressSync.isIndeterminate = false
                binding.progressSync.setProgressCompat(
                    ((received * 100) / total).toInt().coerceIn(0, 100),
                    true,
                )
            } else {
                binding.progressSync.isIndeterminate = true
            }
            binding.textSyncProgress.text = getString(
                R.string.sync_progress,
                Formatters.bytes(received),
                Formatters.bytes(total),
            )
        }
    }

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

    private fun yesNo(value: Boolean) = getString(if (value) R.string.yes else R.string.no)

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
