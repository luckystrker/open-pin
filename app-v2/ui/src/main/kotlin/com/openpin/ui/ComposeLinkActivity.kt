package com.openpin.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.openpin.ui.compose.AppViewModel
import com.openpin.ui.compose.design.LocalBColors
import com.openpin.ui.compose.design.OpenPinTheme
import com.openpin.ui.compose.screens.MemoryDetailScreen
import com.openpin.ui.compose.screens.RecordingDetailScreen

/**
 * A small deep-link host for notifications and citations. It opens one memory
 * or one recording in the Compose design and stays available until the main
 * activity is switched to Compose in the cutover stage.
 */
class ComposeLinkActivity : AppCompatActivity() {

    private val model: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        val start = when (uri?.host) {
            "recording" -> "recording/${uri.lastPathSegment}"
            "memory" -> "memory/${uri.lastPathSegment}"
            else -> null
        }
        if (start == null) {
            finish()
            return
        }
        setContent {
            OpenPinTheme {
                val colors = LocalBColors.current
                val nav = rememberNavController()
                NavHost(
                    navController = nav,
                    startDestination = start,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(colors.paper),
                ) {
                    composable(
                        "memory/{id}",
                        arguments = listOf(navArgument("id") { type = NavType.StringType }),
                    ) { entry ->
                        MemoryDetailScreen(
                            vm = model,
                            memoryId = entry.arguments?.getString("id").orEmpty(),
                            onBack = { finish() },
                            onOpenRecording = { nav.navigate("recording/$it") },
                        )
                    }
                    composable(
                        "recording/{id}",
                        arguments = listOf(navArgument("id") { type = NavType.StringType }),
                    ) { entry ->
                        RecordingDetailScreen(
                            vm = model,
                            sessionId = entry.arguments?.getString("id").orEmpty(),
                            onBack = {
                                if (!nav.popBackStack()) finish()
                            },
                            onOpenMemory = { nav.navigate("memory/$it") },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Recreate with the new URI; deep-link traffic is one screen at a time.
        startActivity(intent)
        finish()
    }

    companion object {
        fun intent(context: android.content.Context, route: String): Intent {
            val uri = Uri.parse("openpin://$route")
            return Intent(Intent.ACTION_VIEW, uri).setPackage(context.packageName)
        }
    }
}
