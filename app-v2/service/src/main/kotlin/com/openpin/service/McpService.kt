package com.openpin.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.openpin.ble.McpRuntimeState
import com.openpin.ble.PinLinkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Keeps the local MCP server alive while the user has AI access enabled.
 * The server itself is owned by HubServices; this service owns the Android
 * foreground lifecycle and the notification.
 */
class McpService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        createChannel()
        PinLinkManager.init(this)
        startForegroundNotification(null)
        scope.launch {
            val hub = PinLinkManager.hub
            withContext(Dispatchers.IO) { hub?.startMcp() }
            hub?.mcpState?.collect { updateNotification(it) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return when (intent?.action) {
            ACTION_STOP -> {
                PinLinkManager.hub?.stopMcp()
                stopSelf()
                START_NOT_STICKY
            }
            else -> START_NOT_STICKY
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        PinLinkManager.hub?.stopMcp()
        scope.cancel()
        super.onDestroy()
    }

    private fun createChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.mcp_channel),
                    NotificationManager.IMPORTANCE_LOW,
                )
            )
        }
    }

    private fun startForegroundNotification(state: McpRuntimeState?) {
        val notification = build(state)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(state: McpRuntimeState) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, build(state))
    }

    private fun build(state: McpRuntimeState?): Notification {
        val text = when {
            state == null -> getString(R.string.mcp_starting)
            state.error != null -> getString(R.string.mcp_error, state.error)
            state.running -> getString(R.string.mcp_running, state.port)
            else -> getString(R.string.mcp_stopped)
        }
        val stop = PendingIntent.getService(
            this,
            2,
            Intent(this, McpService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val open = packageManager.getLaunchIntentForPackage(packageName)
        val content = open?.let {
            PendingIntent.getActivity(
                this,
                3,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(getString(R.string.mcp_title))
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(content)
            .addAction(0, getString(R.string.mcp_stop), stop)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "mcp_access"
        const val NOTIFICATION_ID = 4712
        const val ACTION_START = "com.openpin.action.MCP_START"
        const val ACTION_STOP = "com.openpin.action.MCP_STOP"

        fun start(context: Context) {
            val intent = Intent(context, McpService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, McpService::class.java))
        }
    }
}
