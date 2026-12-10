package com.openpin.ble

import android.content.Context

/** Localized copy for the background services, built from the app context. */
class BleStrings(private val context: Context) {
    fun get(id: Int, vararg args: Any): String = context.getString(id, *args)
}
