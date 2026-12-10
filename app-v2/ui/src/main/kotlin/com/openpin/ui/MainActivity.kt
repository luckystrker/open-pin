package com.openpin.ui

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.os.LocaleListCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openpin.ui.compose.AppViewModel
import com.openpin.ui.compose.OpenPinApp

/**
 * The shipping entry point. The Compose graph owns every screen; the legacy XML
 * fragments remain in the repository only as history and are not reachable.
 */
class MainActivity : AppCompatActivity() {

    private val model: AppViewModel by viewModels()
    private var deepLink by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        deepLink = intent.toComposeRoute()

        setContent {
            val theme by model.theme.collectAsStateWithLifecycle()
            val dark = when (theme) {
                "dark" -> true
                "light" -> false
                else -> isSystemInDarkTheme()
            }
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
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
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        deepLink = intent.toComposeRoute()
    }
}

internal fun Intent?.toComposeRoute(): String? {
    val uri = this?.data ?: return null
    if (uri.scheme != "openpin") return null
    return when (uri.host) {
        "memory" -> uri.lastPathSegment?.let { "memory/$it" }
        "recording" -> uri.lastPathSegment?.let { "recording/$it" }
        else -> null
    }
}
