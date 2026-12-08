package com.openpin.ui

import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.openpin.ble.DemoMode
import com.openpin.ble.PinLinkManager
import com.openpin.protocol.PinGattClient
import com.openpin.protocol.gateway.Command
import com.openpin.protocol.gateway.ConfirmationPolicy
import com.openpin.ui.databinding.ActivityMainBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * One activity, five tabs. The activity owns navigation, the connection
 * subtitle and the blocking confirmation dialog; the tabs are fragments that
 * observe the same [MainViewModel].
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val model: MainViewModel by viewModels()

    private var selectedTab = R.id.nav_device
    private var confirmDialog: androidx.appcompat.app.AlertDialog? = null
    private var confirmJob: Job? = null
    private var confirmId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (DemoMode.configure(this, intent?.getStringExtra("demo"))) {
            PinLinkManager.release()
        }
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        if (DemoMode.scenario != null) {
            binding.toolbar.title = getString(R.string.app_name) + " · Demo"
        }

        selectedTab = savedInstanceState?.getInt(KEY_TAB) ?: R.id.nav_device
        binding.bottomNav.setOnItemSelectedListener { item ->
            show(item.itemId)
            true
        }
        binding.bottomNav.selectedItemId = selectedTab
        show(selectedTab)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (selectedTab != R.id.nav_device) {
                    binding.bottomNav.selectedItemId = R.id.nav_device
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        observe()
    }

    private fun show(tab: Int) {
        selectedTab = tab
        val fragment: Fragment = when (tab) {
            R.id.nav_capture -> CaptureFragment()
            R.id.nav_archive -> ArchiveFragment()
            R.id.nav_commands -> CommandsFragment()
            R.id.nav_settings -> SettingsFragment()
            else -> DeviceFragment()
        }
        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .replace(binding.fragmentContainer.id, fragment, tab.toString())
            .commit()
    }

    private fun observe() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    model.snapshot.collect { renderConnection(it) }
                }
                launch {
                    model.messages.collect { message ->
                        Snackbar.make(
                            binding.root,
                            message.text,
                            Snackbar.LENGTH_LONG,
                        ).setAnchorView(binding.bottomNav).show()
                    }
                }
                launch {
                    model.pendingConfirm.collect { renderConfirmation(it) }
                }
            }
        }
    }

    private fun renderConnection(snapshot: PinGattClient.Snapshot) {
        val subtitle = when (snapshot.phase) {
            PinGattClient.Phase.READY -> R.string.toolbar_subtitle_ready
            PinGattClient.Phase.DEGRADED -> R.string.toolbar_subtitle_degraded
            PinGattClient.Phase.DISCONNECTED -> R.string.toolbar_subtitle_disconnected
            PinGattClient.Phase.FAILED -> R.string.toolbar_subtitle_failed
            PinGattClient.Phase.IDLE -> R.string.toolbar_subtitle_disconnected
            else -> R.string.toolbar_subtitle_connecting
        }
        binding.toolbar.subtitle = getString(subtitle)
    }

    /** The only blocking decision the phone makes: an app-policy command. */
    private fun renderConfirmation(command: Command?) {
        if (command == null) {
            if (confirmId != null && confirmDialog?.isShowing == true) {
                confirmDialog?.dismiss()
            }
            confirmId = null
            return
        }
        if (command.policy != ConfirmationPolicy.APP) return
        if (confirmId == command.id && confirmDialog?.isShowing == true) return

        confirmJob?.cancel()
        confirmDialog?.dismiss()
        confirmId = command.id

        val deadline = command.createdAtMs + 60_000L
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.command_confirm_title)
            .setCancelable(false)
            .setPositiveButton(R.string.action_confirm) { _, _ ->
                model.confirmPending()
            }
            .setNegativeButton(R.string.action_cancel) { _, _ ->
                model.cancelPending()
            }
            .create()

        fun remaining(): Long =
            ((deadline - System.currentTimeMillis()) / 1000).coerceAtLeast(0)

        fun message(seconds: Long): String = getString(
            R.string.command_confirm_message,
            command.utterance,
            command.endpointId ?: "",
            seconds,
        )

        dialog.setMessage(message(remaining()))
        dialog.setOnDismissListener {
            if (confirmId == command.id) confirmId = null
            confirmJob?.cancel()
        }
        dialog.show()
        confirmDialog = dialog

        confirmJob = lifecycleScope.launch {
            while (isActive) {
                delay(1_000)
                val left = remaining()
                if (left <= 0) {
                    dialog.setMessage(message(0))
                    dialog.dismiss()
                    break
                }
                dialog.setMessage(message(left))
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(KEY_TAB, selectedTab)
        super.onSaveInstanceState(outState)
    }

    private companion object {
        const val KEY_TAB = "selected_tab"
    }
}
