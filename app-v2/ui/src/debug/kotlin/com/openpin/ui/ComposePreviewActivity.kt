package com.openpin.ui

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.os.LocaleListCompat
import androidx.core.view.WindowCompat
import com.openpin.ui.compose.AppViewModel
import com.openpin.ui.compose.OpenPinApp

/**
 * Debug-only host for the Compose application. The release launcher stays on
 * the legacy activity until the M4 cutover; this host exercises the same
 * navigation graph, screens and flows on an emulator.
 */
class ComposePreviewActivity : AppCompatActivity() {

    private val model: AppViewModel by viewModels()
    private var deepLink by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        deepLink = intent.toComposeRoute()
        setContent {
            OpenPinApp(
                vm = model,
                deepLinkRoute = deepLink,
                onDeepLinkConsumed = { deepLink = null },
                onLanguageSelected = { tag ->
                    AppCompatDelegate.setApplicationLocales(
                        LocaleListCompat.forLanguageTags(tag)
                    )
                },
            )
        }
        if (intent?.getBooleanExtra("start_mcp", false) == true) {
            com.openpin.service.McpService.start(this)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        deepLink = intent.toComposeRoute()
    }
}

private fun Intent?.toComposeRoute(): String? {
    val uri = this?.data ?: return null
    if (uri.scheme != "openpin") return null
    return when (uri.host) {
        "memory" -> uri.lastPathSegment?.let { "memory/$it" }
        "recording" -> uri.lastPathSegment?.let { "recording/$it" }
        else -> null
    }
}
