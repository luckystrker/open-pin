package com.openpin.app

import android.app.Application
import com.openpin.ble.PinLinkManager

/** Application entry point; the link manager is process-wide. */
class OpenPinApp : Application() {

    override fun onCreate() {
        super.onCreate()
        PinLinkManager.init(this)
    }
}
