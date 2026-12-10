package com.openpin.ui

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import com.openpin.ui.compose.HomePreviewScreen
import com.openpin.ui.compose.design.OpenPinTheme

/**
 * Debug-only preview host for the Compose design world. The shipping app keeps
 * the legacy activity until the Compose screens reach feature parity; this
 * activity lets the emulator screenshot harness verify B · On air early.
 */
class ComposePreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        setContent {
            OpenPinTheme(darkTheme = false) {
                HomePreviewScreen()
            }
        }
        if (intent?.getBooleanExtra("start_mcp", false) == true) {
            com.openpin.service.McpService.start(this)
        }
    }
}
