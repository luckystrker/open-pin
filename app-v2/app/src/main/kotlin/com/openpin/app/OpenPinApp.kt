package com.openpin.app

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.openpin.ble.AppPrefs
import com.openpin.ble.PinLinkManager

/**
 * Application entry point. The link manager is process-wide, and the saved app
 * language is applied before any activity so the first frame is already in the
 * right locale (English on a fresh install).
 */
class OpenPinApp : Application() {

    override fun onCreate() {
        super.onCreate()
        PinLinkManager.init(this)
        val language = AppPrefs(this).language
        AppCompatDelegate.setApplicationLocales(
            LocaleListCompat.forLanguageTags(language)
        )
    }
}
