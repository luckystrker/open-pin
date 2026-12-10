package com.openpin.ui.compose

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openpin.ui.compose.design.OpenPinTheme
import com.openpin.ui.compose.screens.HomeScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Smoke test for the screen that composes every home state. It catches
 * resource-resolution crashes (for example a plural passed to getString) that
 * a compile-only build misses.
 */
@RunWith(AndroidJUnit4::class)
class HomeSmokeTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun homeRenders() {
        val app = InstrumentationRegistry.getInstrumentation()
            .targetContext.applicationContext as Application
        val vm = AppViewModel(app)
        compose.setContent {
            OpenPinTheme(darkTheme = false) {
                HomeScreen(
                    vm = vm,
                    onTab = {},
                    onOpenRecording = {},
                    onOpenAssistant = {},
                    onOpenMemory = {},
                    onOpenSettings = {},
                )
            }
        }
        compose.onNodeWithText("open-pin").assertExists()
    }
}
