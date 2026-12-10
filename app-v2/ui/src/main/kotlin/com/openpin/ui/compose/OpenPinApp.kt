package com.openpin.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.navigation.navDeepLink
import com.openpin.protocol.gateway.ConfirmationPolicy
import com.openpin.ui.R
import com.openpin.ui.compose.design.BConfirmDialog
import com.openpin.ui.compose.design.LocalBColors
import com.openpin.ui.compose.design.OpenPinTheme
import com.openpin.ui.compose.screens.AssistantScreen
import com.openpin.ui.compose.screens.HomeScreen
import com.openpin.ui.compose.screens.MemoryDetailScreen
import com.openpin.ui.compose.screens.MemoryScreen
import com.openpin.ui.compose.screens.PairingScreen
import com.openpin.ui.compose.screens.PinScreen
import com.openpin.ui.compose.screens.RecordingDetailScreen
import com.openpin.ui.compose.screens.RecordingsScreen
import com.openpin.ui.compose.screens.SettingsScreen
import com.openpin.ui.compose.screens.SyncScreen
import kotlinx.coroutines.delay

object Routes {
    const val HOME = "home"
    const val RECORDINGS = "recordings"
    const val MEMORY = "memory"
    const val PIN = "pin"
    const val RECORDING = "recording/{id}"
    const val MEMORY_DETAIL = "memory/{id}"
    const val ASSISTANT = "assistant"
    const val SETTINGS = "settings"
    const val PAIRING = "pairing"
    const val SYNC = "sync"

    val TABS = setOf(HOME, RECORDINGS, MEMORY, PIN)

    fun recording(id: String) = "recording/$id"
    fun memory(id: String) = "memory/$id"
}

/**
 * The Compose application shell. In the M2 milestone the legacy activity is
 * still the release launcher; the debug preview host and the M4 cutover use
 * this same graph, so no screen is ever a dead end.
 */
@Composable
fun OpenPinApp(
    vm: AppViewModel,
    deepLinkRoute: String? = null,
    onDeepLinkConsumed: () -> Unit = {},
    onLanguageSelected: (String) -> Unit = {},
) {
    val theme by vm.theme.collectAsStateWithLifecycle()
    val configured by vm.cloudConfigured.collectAsStateWithLifecycle()
    val pendingConfirm by vm.pendingConfirm.collectAsStateWithLifecycle()

    val dark = when (theme) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    OpenPinTheme(darkTheme = dark) {
        val colors = LocalBColors.current
        val nav = rememberNavController()
        val snackbar = remember { SnackbarHostState() }
        var showConsent by remember { mutableStateOf(false) }

        LaunchedEffect(Unit) {
            vm.messages.collect { notice ->
                snackbar.showSnackbar(notice.text)
            }
        }
        LaunchedEffect(configured) {
            if (configured && !vm.analysisConsentAsked()) {
                showConsent = true
            }
        }
        LaunchedEffect(deepLinkRoute) {
            val route = deepLinkRoute ?: return@LaunchedEffect
            runCatching { nav.navigate(route) }
            onDeepLinkConsumed()
        }

        Box(
            Modifier
                .fillMaxSize()
                .background(colors.paper)
        ) {
            AppNavHost(vm = vm, nav = nav, onLanguageSelected = onLanguageSelected)
            SnackbarHost(
                hostState = snackbar,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(12.dp),
            )
        }

        if (showConsent) {
            BConfirmDialog(
                title = stringResource(R.string.consent_title),
                message = stringResource(R.string.consent_body),
                confirm = stringResource(R.string.consent_enable),
                dismiss = stringResource(R.string.consent_not_now),
                onConfirm = {
                    showConsent = false
                    vm.setAnalysisConsent(true)
                },
                onDismiss = {
                    showConsent = false
                    vm.dismissAnalysisConsent()
                },
            )
        }

        val confirm = pendingConfirm
        if (confirm != null && confirm.policy == ConfirmationPolicy.APP) {
            var remaining by remember(confirm.id) { mutableLongStateOf(60) }
            LaunchedEffect(confirm.id) {
                while (remaining > 0) {
                    val left = ((confirm.createdAtMs + 60_000L - System.currentTimeMillis()) / 1000)
                        .coerceAtLeast(0)
                    remaining = left
                    if (left <= 0) {
                        vm.cancelPending()
                        break
                    }
                    delay(1_000)
                }
            }
            BConfirmDialog(
                title = stringResource(R.string.confirm_title),
                message = stringResource(
                    R.string.confirm_body,
                    confirm.utterance,
                    confirm.endpointId.orEmpty(),
                    remaining,
                ),
                confirm = stringResource(R.string.action_confirm),
                dismiss = stringResource(R.string.action_cancel),
                onConfirm = { vm.confirmPending() },
                onDismiss = { vm.cancelPending() },
            )
        }
    }
}

@Composable
private fun AppNavHost(
    vm: AppViewModel,
    nav: NavHostController,
    onLanguageSelected: (String) -> Unit,
) {
    NavHost(navController = nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            HomeScreen(
                vm = vm,
                onTab = nav::navigateTab,
                onOpenRecording = { nav.navigate(Routes.recording(it)) },
                onOpenAssistant = { nav.navigate(Routes.ASSISTANT) },
                onOpenMemory = { nav.navigateTab(Routes.MEMORY) },
                onOpenSettings = { nav.navigate(Routes.SETTINGS) },
            )
        }
        composable(Routes.RECORDINGS) {
            RecordingsScreen(
                vm = vm,
                onTab = nav::navigateTab,
                onOpenRecording = { nav.navigate(Routes.recording(it)) },
            )
        }
        composable(Routes.MEMORY) {
            MemoryScreen(
                vm = vm,
                onTab = nav::navigateTab,
                onOpenMemory = { nav.navigate(Routes.memory(it)) },
            )
        }
        composable(Routes.PIN) {
            PinScreen(
                vm = vm,
                onTab = nav::navigateTab,
                onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                onOpenSync = { nav.navigate(Routes.SYNC) },
                onOpenPairing = { nav.navigate(Routes.PAIRING) },
            )
        }
        composable(
            route = Routes.RECORDING,
            arguments = listOf(navArgument("id") { type = NavType.StringType }),
        ) { entry ->
            RecordingDetailScreen(
                vm = vm,
                sessionId = entry.arguments?.getString("id").orEmpty(),
                onBack = { nav.popBackStack() },
                onOpenMemory = { nav.navigate(Routes.memory(it)) },
            )
        }
        composable(
            route = Routes.MEMORY_DETAIL,
            arguments = listOf(navArgument("id") { type = NavType.StringType }),
            deepLinks = listOf(navDeepLink { uriPattern = "openpin://memory/{id}" }),
        ) { entry ->
            MemoryDetailScreen(
                vm = vm,
                memoryId = entry.arguments?.getString("id").orEmpty(),
                onBack = { nav.popBackStack() },
                onOpenRecording = { nav.navigate(Routes.recording(it)) },
            )
        }
        composable(Routes.ASSISTANT) {
            AssistantScreen(
                vm = vm,
                onBack = { nav.popBackStack() },
                onOpenRecording = { nav.navigate(Routes.recording(it)) },
                onOpenSettings = { nav.navigate(Routes.SETTINGS) },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                vm = vm,
                onBack = { nav.popBackStack() },
                onLanguageSelected = onLanguageSelected,
            )
        }
        composable(Routes.PAIRING) {
            PairingScreen(
                vm = vm,
                onBack = { nav.popBackStack() },
                onConnected = {
                    nav.popBackStack(Routes.HOME, inclusive = false)
                },
            )
        }
        composable(Routes.SYNC) {
            SyncScreen(vm = vm, onBack = { nav.popBackStack() })
        }
    }
}

private fun NavHostController.navigateTab(route: String) {
    if (route == Routes.HOME) {
        popBackStack(Routes.HOME, inclusive = false)
        return
    }
    navigate(route) {
        popUpTo(graph.findStartDestination().id) {
            saveState = true
        }
        launchSingleTop = true
        restoreState = true
    }
}
