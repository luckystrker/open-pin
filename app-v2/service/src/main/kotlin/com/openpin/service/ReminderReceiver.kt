package com.openpin.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.openpin.ble.ReminderScheduler
import com.openpin.protocol.reminder.ReminderRules

/**
 * Draws the reminder that [ReminderScheduler] armed. The notification opens
 * the memory detail through the app's `openpin://memory/{id}` deep link.
 */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val memoryId = intent.getStringExtra(ReminderScheduler.EXTRA_MEMORY_ID) ?: return
        val text = intent.getStringExtra(ReminderScheduler.EXTRA_TEXT).orEmpty()
        createChannel(context)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            // The alarm fired, but the user has not allowed notifications.
            return
        }

        val requestCode = ReminderRules.requestCode(memoryId)
        val launch = Intent(Intent.ACTION_VIEW, Uri.parse("openpin://memory/$memoryId"))
            .setPackage(context.packageName)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        val content = PendingIntent.getActivity(
            context,
            requestCode,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(context.getString(R.string.reminder_title))
            .setContentText(text.ifBlank { context.getString(R.string.reminder_generic) })
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(text.ifBlank { context.getString(R.string.reminder_generic) })
            )
            .setAutoCancel(true)
            .setContentIntent(content)
            .build()

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(requestCode, notification)
    }

    private fun createChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.reminder_channel),
                    NotificationManager.IMPORTANCE_DEFAULT,
                )
            )
        }
    }

    companion object {
        const val CHANNEL_ID = "reminders"
    }
}
