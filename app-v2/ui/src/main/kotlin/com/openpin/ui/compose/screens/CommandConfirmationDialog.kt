package com.openpin.ui.compose.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.openpin.protocol.gateway.Command
import com.openpin.ui.R
import com.openpin.ui.compose.design.BConfirmDialog
import kotlinx.coroutines.delay

/**
 * The blocking app-policy confirmation. The countdown starts when this dialog
 * first appears, not at the command's original createdAt: a retried command
 * keeps its history timestamp, and using it would expire the dialog instantly.
 */
@Composable
fun CommandConfirmationDialog(
    command: Command,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    endpointName: String? = null,
) {
    val startedAt = remember(command.id) { System.currentTimeMillis() }
    var remaining by remember(command.id) { mutableLongStateOf(60) }
    LaunchedEffect(command.id) {
        while (remaining > 0) {
            val left = ((startedAt + 60_000L - System.currentTimeMillis()) / 1000)
                .coerceAtLeast(0)
            remaining = left
            if (left <= 0) {
                onCancel()
                break
            }
            delay(1_000)
        }
    }
    BConfirmDialog(
        title = stringResource(R.string.confirm_title),
        message = stringResource(
            R.string.confirm_body,
            command.utterance,
            endpointName ?: command.endpointId.orEmpty(),
            remaining,
        ),
        confirm = stringResource(R.string.action_confirm),
        dismiss = stringResource(R.string.action_cancel),
        onConfirm = onConfirm,
        onDismiss = onCancel,
    )
}
