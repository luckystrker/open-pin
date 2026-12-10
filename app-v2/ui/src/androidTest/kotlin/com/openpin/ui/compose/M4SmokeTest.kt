package com.openpin.ui.compose

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openpin.ui.compose.design.OpenPinTheme
import com.openpin.ui.compose.screens.AgentsScreen
import com.openpin.ui.compose.screens.EndpointEditorScreen
import com.openpin.ui.compose.screens.WelcomeScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Resource-resolution smoke tests for the M4 surfaces. They render the real
 * screens with the real ViewModel so a missing string or a bad format argument
 * fails on the emulator before a human sees it.
 */
@RunWith(AndroidJUnit4::class)
class M4SmokeTest {

    @get:Rule
    val compose = createComposeRule()

    private fun vm(): AppViewModel {
        val app = InstrumentationRegistry.getInstrumentation()
            .targetContext.applicationContext as Application
        return AppViewModel(app)
    }

    @Test
    fun welcomeRenders() {
        val model = vm()
        compose.setContent {
            OpenPinTheme(darkTheme = false) {
                WelcomeScreen(
                    vm = model,
                    onConnect = {},
                    onSkip = {},
                    onLanguageSelected = {},
                )
            }
        }
        compose.onNodeWithText("Your conversations, remembered.").assertExists()
        compose.onNodeWithText("Press the pin").assertExists()
    }

    @Test
    fun agentsRendersEmptyStates() {
        val model = vm()
        compose.setContent {
            OpenPinTheme(darkTheme = false) {
                AgentsScreen(
                    vm = model,
                    onBack = {},
                    onAddEndpoint = {},
                    onEditEndpoint = {},
                    onOpenCommand = {},
                )
            }
        }
        compose.onNodeWithText("Agents & commands").assertExists()
        compose.onNodeWithText("No endpoints yet").assertExists()
    }

    @Test
    fun endpointEditorRendersForANewEndpoint() {
        val model = vm()
        compose.setContent {
            OpenPinTheme(darkTheme = false) {
                EndpointEditorScreen(
                    vm = model,
                    endpointId = "new",
                    onBack = {},
                )
            }
        }
        compose.onNodeWithText("New endpoint").assertExists()
        compose.onNodeWithText("Basics").assertExists()
        compose.onNodeWithText("Save").assertExists()
    }
}
