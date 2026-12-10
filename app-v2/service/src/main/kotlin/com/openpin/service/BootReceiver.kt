package com.openpin.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.openpin.ble.ReminderBootstrap

/**
 * Re-arms future reminders after a reboot, a timezone change or a manual clock
 * change. AlarmManager does not persist alarms across boots; Room does.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_TIMEZONE_CHANGED &&
            action != Intent.ACTION_TIME_CHANGED
        ) {
            return
        }
        val pending = goAsync()
        Thread({
            try {
                ReminderBootstrap.reschedule(context.applicationContext)
            } finally {
                pending.finish()
            }
        }, "reminder-boot").start()
    }
}
