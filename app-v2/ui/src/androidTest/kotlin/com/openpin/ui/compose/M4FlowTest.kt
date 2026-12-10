package com.openpin.ui.compose

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openpin.archive.ArchiveRepository
import com.openpin.archive.MemoryEntity
import com.openpin.archive.OpenPinDatabase
import com.openpin.ble.AppPrefs
import com.openpin.protocol.gateway.Command
import com.openpin.protocol.gateway.CommandStatus
import com.openpin.protocol.gateway.ConfirmationPolicy
import com.openpin.ui.compose.design.OpenPinTheme
import com.openpin.ui.compose.screens.CommandConfirmationDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Behavioural checks for the M4 review fixes: tab back stack after first-run,
 * persisted Welcome language, and a fresh retry confirmation countdown.
 */
@RunWith(AndroidJUnit4::class)
class M4FlowTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun app(): Application =
        InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
            as Application

    @Test
    fun tabSwitchPreservesMemoryScroll() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = ArchiveRepository(OpenPinDatabase.get(context))
        val ids = (0 until 40).map { "scroll-memory-$it" }
        val prefs = AppPrefs(app())
        val previousWelcome = prefs.welcomeSeen
        prefs.welcomeSeen = true
        ids.forEachIndexed { index, id ->
            repository.saveMemory(
                MemoryEntity(
                    id = id,
                    text = "Memory item $index",
                    kind = "fact",
                    sourceSessionId = null,
                    sourceQuote = null,
                    status = "SAVED",
                    remindAtMs = null,
                    createdAtMs = System.currentTimeMillis() + index,
                )
            )
        }
        val model = AppViewModel(app())
        try {
            compose.setContent {
                OpenPinTheme(darkTheme = false) {
                    OpenPinApp(vm = model)
                }
            }
            compose.onNodeWithTag("tab_memory").performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("Memory item 39")
                    .fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("memory_list")
                .performScrollToNode(hasText("Memory item 20"))
            compose.onNodeWithText("Memory item 20").assertExists()

            compose.onNodeWithTag("tab_recordings").performClick()
            compose.onNodeWithTag("tab_memory").performClick()
            compose.waitForIdle()

            compose.onNodeWithText("Memory item 20").assertExists()
        } finally {
            ids.forEach { repository.deleteMemory(it) }
            prefs.welcomeSeen = previousWelcome
        }
    }

    @Test
    fun tabBackReturnsHomeAfterWelcomeSkip() {
        val prefs = AppPrefs(app())
        val previousWelcome = prefs.welcomeSeen
        prefs.welcomeSeen = false
        val model = AppViewModel(app())
        model.forgetToken()
        try {
            compose.setContent {
                OpenPinTheme(darkTheme = false) {
                    OpenPinApp(vm = model)
                }
            }

            compose.onNodeWithTag("welcome_skip").performClick()
            compose.onNodeWithTag("tab_recordings").performClick()
            compose.onNodeWithTag("tab_memory").performClick()
            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()

            compose.onNodeWithTag("screen_home").assertExists()
        } finally {
            prefs.welcomeSeen = previousWelcome
        }
    }

    @Test
    fun welcomeLanguageSwitchIsPersisted() {
        val prefs = AppPrefs(app())
        val previous = prefs.language
        prefs.setLanguage("en")
        val model = AppViewModel(app())
        try {
            compose.setContent {
                OpenPinTheme(darkTheme = false) {
                    com.openpin.ui.compose.screens.WelcomeScreen(
                        vm = model,
                        onConnect = {},
                        onSkip = {},
                        onLanguageSelected = {},
                    )
                }
            }
            compose.onNodeWithText("Русский").performClick()
            compose.waitForIdle()

            assertEquals("ru", prefs.language)
        } finally {
            prefs.setLanguage(previous)
        }
    }

    @Test
    fun anOldRetriedCommandGetsAFreshCountdown() {
        var cancelled = false
        val old = Command(
            id = "old-retry",
            sessionId = null,
            endpointId = "endpoint-1",
            utterance = "turn on the lamp",
            intent = "command",
            argsJson = "{}",
            transcript = "turn on the lamp",
            policy = ConfirmationPolicy.APP,
            status = CommandStatus.PENDING_CONFIRM,
            prompt = "confirm",
            createdAtMs = System.currentTimeMillis() - 120_000,
        )
        compose.setContent {
            OpenPinTheme(darkTheme = false) {
                CommandConfirmationDialog(
                    command = old,
                    onConfirm = {},
                    onCancel = { cancelled = true },
                )
            }
        }

        compose.onNodeWithTag("dialog").assertExists()
        compose.onNodeWithTag("dialog_confirm").assertExists()
        compose.onNodeWithText("Time left: 0", substring = true).assertDoesNotExist()
        compose.waitForIdle()
        assertFalse(cancelled)
    }
}
