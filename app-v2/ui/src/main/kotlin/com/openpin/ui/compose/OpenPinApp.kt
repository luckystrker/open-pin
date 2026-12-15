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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.openpin.ui.compose.screens.AgentsScreen
import com.openpin.ui.compose.screens.CommandConfirmationDialog
import com.openpin.ui.compose.screens.CommandDetailScreen
import com.openpin.ui.compose.screens.EndpointEditorScreen
import com.openpin.ui.compose.screens.HomeScreen
import com.openpin.ui.compose.screens.MemoryDetailScreen
import com.openpin.ui.compose.screens.MemoryScreen
import com.openpin.ui.compose.screens.PairingScreen
import com.openpin.ui.compose.screens.PinScreen
import com.openpin.ui.compose.screens.RecordingDetailScreen
import com.openpin.ui.compose.screens.RecordingsScreen
import com.openpin.ui.compose.screens.SettingsScreen
import com.openpin.ui.compose.screens.SyncScreen
import com.openpin.ui.compose.screens.WelcomeScreen
import com.openpin.ui.compose.screens.NEW_ENDPOINT
import kotlinx.coroutines.delay

object Routes {
    const val WELCOME = "welcome"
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
    const val AGENTS = "agents"
    const val AGENT_EDITOR = "agents/{id}"
    const val COMMAND = "commands/{id}"

    val TABS = setOf(HOME, RECORDINGS, MEMORY, PIN)

    fun recording(id: String) = "recording/$id"
    fun memory(id: String) = "memory/$id"
    fun agentEditor(id: String) = "agents/$id"
    fun command(id: String) = "commands/$id"
}

/**
 * The Compose application shell used by the shipping activity and the UI
 * tests, so no screen is ever a dead end.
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
    val endpoints by vm.endpoints.collectAsStateWithLifecycle()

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
            CommandConfirmationDialog(
                command = confirm,
                endpointName = endpoints
                    .firstOrNull { it.id == confirm.endpointId }
                    ?.name
                    ?.takeIf { it.isNotBlank() },
                onConfirm = vm::confirmPending,
                onCancel = vm::cancelPending,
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
    val start = if (vm.isWelcomeSeen() || vm.hasToken()) Routes.HOME else Routes.WELCOME
    NavHost(navController = nav, startDestination = start) {
        composable(Routes.WELCOME) {
            WelcomeScreen(
                vm = vm,
                onConnect = {
                    nav.navigate(Routes.PAIRING)
                },
                onSkip = {
                    vm.completeWelcome()
                    nav.navigate(Routes.HOME) {
                        popUpTo(0) { inclusive = true }
                        launchSingleTop = true
                    }
                },
                onLanguageSelected = onLanguageSelected,
            )
        }
        composable(Routes.HOME) {
            HomeScreen(
                onPair = { nav.navigate(Routes.PAIRING) },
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
                onOpenRecording = { id, query ->
                    nav.navigate(Routes.recording(id))
                    nav.currentBackStackEntry?.savedStateHandle?.set("search", query)
                },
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
                onOpenAgents = { nav.navigate(Routes.AGENTS) },
                onOpenSync = { nav.navigate(Routes.SYNC) },
                onOpenPairing = { nav.navigate(Routes.PAIRING) },
            )
        }
        composable(
            route = Routes.RECORDING,
            arguments = listOf(navArgument("id") { type = NavType.StringType }),
        ) { entry ->
            RecordingDetailScreen(
                search = entry.savedStateHandle.get<String>("search").orEmpty(),
                onOpenSettings = { nav.navigate(Routes.SETTINGS) },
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
                onOpenAgents = { nav.navigate(Routes.AGENTS) },
                onLanguageSelected = onLanguageSelected,
            )
        }
        composable(Routes.PAIRING) {
            PairingScreen(
                vm = vm,
                onBack = { nav.popBackStack() },
                onConnected = {
                    vm.completeWelcome()
                    nav.navigate(Routes.HOME) {
                        popUpTo(0) { inclusive = true }
                        launchSingleTop = true
                    }
                },
            )
        }
        composable(Routes.SYNC) {
            SyncScreen(vm = vm, onBack = { nav.popBackStack() },
                onRecording = { nav.navigate(Routes.recording(it)) })
        }
        composable(Routes.AGENTS) {
            AgentsScreen(
                vm = vm,
                onBack = { nav.popBackStack() },
                onAddEndpoint = { nav.navigate(Routes.agentEditor(NEW_ENDPOINT)) },
                onEditEndpoint = { nav.navigate(Routes.agentEditor(it)) },
                onOpenCommand = { nav.navigate(Routes.command(it)) },
            )
        }
        composable(
            route = Routes.AGENT_EDITOR,
            arguments = listOf(navArgument("id") { type = NavType.StringType }),
        ) { entry ->
            EndpointEditorScreen(
                vm = vm,
                endpointId = entry.arguments?.getString("id").orEmpty(),
                onBack = { nav.popBackStack() },
            )
        }
        composable(
            route = Routes.COMMAND,
            arguments = listOf(navArgument("id") { type = NavType.StringType }),
        ) { entry ->
            CommandDetailScreen(
                vm = vm,
                commandId = entry.arguments?.getString("id").orEmpty(),
                onBack = { nav.popBackStack() },
            )
        }
    }
}

private fun NavHostController.navigateTab(route: String) {
    val current = currentDestination?.route
    if (route == Routes.HOME) {
        if (current != Routes.HOME) {
            // Save the tab we are leaving so returning restores its scroll and state.
            val hadHome = runCatching {
                popBackStack(Routes.HOME, inclusive = false, saveState = true)
            }.getOrDefault(false)
            if (!hadHome) {
                navigate(Routes.HOME) {
                    popUpTo(0) { inclusive = true }
                }
            }
        }
        return
    }
    if (current == route) return
    if (current == null || current !in Routes.TABS) {
        // A detail/overlay is open: clear it before switching tabs.
        val hadHome = runCatching {
            popBackStack(Routes.HOME, inclusive = false)
        }.getOrDefault(false)
        if (!hadHome && current != Routes.HOME) {
            navigate(Routes.HOME) {
                popUpTo(0) { inclusive = true }
            }
        }
    }
    navigate(route) {
        popUpTo(Routes.HOME) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
