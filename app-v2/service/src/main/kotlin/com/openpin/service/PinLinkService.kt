package com.openpin.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.openpin.ble.PinLinkManager
import com.openpin.protocol.PinGattClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Keeps the pin link alive while the app is in the background.
 *
 * A BLE central loses its link when the process is frozen, and a capture in
 * progress must not be interrupted, so the link runs in a foreground service
 * with the connected-device type.
 */
class PinLinkService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var attempt: kotlinx.coroutines.Job? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        PinLinkManager.init(this)
        startForegroundNotification(PinLinkManager.snapshot.value)
        scope.launch {
            PinLinkManager.snapshot.map { it.phase to it.mtu }.distinctUntilChanged().collect {
                updateNotification(PinLinkManager.snapshot.value)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CONNECT -> intent.getStringExtra(EXTRA_ADDRESS)?.let { address ->
                attempt?.cancel()
                attempt = scope.launch {
                    PinLinkManager.connect(address)
                    // Some stacks never report a failed connection or PHY negotiation.
                    val linked = kotlinx.coroutines.withTimeoutOrNull(45_000) {
                        PinLinkManager.snapshot.first {
                            it.authed || it.phase == PinGattClient.Phase.FAILED ||
                                it.phase == PinGattClient.Phase.DISCONNECTED
                        }
                    }
                    if (linked?.authed == true) {
                        PinLinkManager.snapshot.first { !it.authed }
                    }
                    stopSelf(startId)
                }
            }
            ACTION_DISCONNECT -> {
                attempt?.cancel()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        PinLinkManager.disconnect()
        super.onDestroy()
    }

    private fun createChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.pin_link_channel),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }

    private fun startForegroundNotification(snapshot: PinGattClient.Snapshot) {
        val notification = build(snapshot)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(snapshot: PinGattClient.Snapshot) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                this, android.Manifest.permission.POST_NOTIFICATIONS
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, build(snapshot))
    }

    private fun build(snapshot: PinGattClient.Snapshot): Notification {
        val text = when (snapshot.phase) {
            PinGattClient.Phase.READY -> getString(R.string.pin_link_ready, snapshot.mtu)
            PinGattClient.Phase.DEGRADED -> getString(R.string.pin_link_degraded)
            PinGattClient.Phase.DISCONNECTED -> getString(R.string.pin_link_disconnected)
            PinGattClient.Phase.FAILED -> getString(R.string.pin_link_failed)
            else -> getString(R.string.pin_link_connecting)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(getString(R.string.pin_link_title))
            .setContentText(text)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "pin_link"
        const val NOTIFICATION_ID = 4711
        const val ACTION_CONNECT = "com.openpin.action.CONNECT"
        const val ACTION_DISCONNECT = "com.openpin.action.DISCONNECT"
        const val EXTRA_ADDRESS = "address"

        fun connect(context: Context, address: String) {
            val intent = Intent(context, PinLinkService::class.java).apply {
                action = ACTION_CONNECT
                putExtra(EXTRA_ADDRESS, address)
            }
            context.startForegroundService(intent)
        }

        fun disconnect(context: Context) {
            val intent = Intent(context, PinLinkService::class.java).apply {
                action = ACTION_DISCONNECT
            }
            context.startService(intent)
        }
    }
}
