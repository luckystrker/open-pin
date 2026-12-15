package com.openpin.ui.compose.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openpin.ui.R
import com.openpin.ui.compose.AppViewModel
import com.openpin.ui.compose.design.*

@Composable
internal fun PhoneSpeechSettings(vm: AppViewModel, recording: Boolean) {
    val state by vm.phoneSpeech.collectAsStateWithLifecycle()
    val colors = LocalBColors.current
    val progress = state.progress
    var confirmCloud by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = BSpacing.screen)) {
        BSectionHeader(title = stringResource(R.string.settings_stt_mode))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(BSpacing.sm)) {
            BChip(stringResource(R.string.stt_phone), selected = state.selected,
                onClick = if (recording || progress != null || state.selected) null
                    else ({ vm.selectPhoneSpeech(true) }))
            BChip(stringResource(R.string.stt_cloud), selected = !state.selected,
                onClick = if (recording || progress != null || !state.selected) null
                    else ({ confirmCloud = true }))
        }
        Spacer(Modifier.height(BSpacing.md))
        if (state.selected) {
            Text("GigaAM v4  ·  RU + EN", style = BType.title, color = colors.ink)
            Spacer(Modifier.height(BSpacing.sm))
        }
        Text(
            stringResource(if (state.selected) R.string.stt_local_hint else R.string.stt_cloud_hint),
            style = BType.caption, color = colors.muted,
        )
        if (recording) {
            Text(stringResource(R.string.stt_busy), style = BType.caption, color = colors.red)
        }
        if (progress != null) {
            Spacer(Modifier.height(BSpacing.md))
            LinearProgressIndicator(
                progress = progress / 100f, modifier = Modifier.fillMaxWidth(),
                color = colors.red, trackColor = colors.line,
            )
            Spacer(Modifier.height(BSpacing.sm))
            BSecondaryButton(stringResource(R.string.stt_download_cancel, progress), vm::cancelPhoneDownload)
        } else if (state.installed) {
            if (state.selected) TestPhoneRecognition(vm, recording)
            Spacer(Modifier.height(BSpacing.md))
            BSecondaryButton(stringResource(R.string.stt_remove), { confirmRemove = true }, enabled = !recording)
        } else if (state.selected) {
            Spacer(Modifier.height(BSpacing.md))
            Text(
                stringResource(if (state.failed) R.string.stt_failed else R.string.stt_missing),
                style = BType.caption, color = if (state.failed) colors.red else colors.muted,
            )
            Spacer(Modifier.height(BSpacing.sm))
            BPrimaryButton(stringResource(R.string.stt_download), vm::installPhoneSpeech, enabled = !recording)
        }
    }
    if (confirmCloud || confirmRemove) {
        BConfirmDialog(
            title = stringResource(if (confirmCloud) R.string.stt_cloud_confirm else R.string.stt_remove),
            message = stringResource(if (confirmCloud) R.string.stt_cloud_hint else R.string.stt_remove_hint),
            confirm = stringResource(if (confirmCloud) R.string.stt_cloud else R.string.action_delete),
            dismiss = stringResource(R.string.action_cancel),
            destructive = confirmRemove,
            onConfirm = {
                if (confirmCloud) vm.selectPhoneSpeech(false) else vm.removePhoneSpeech()
                confirmCloud = false
                confirmRemove = false
            },
            onDismiss = { confirmCloud = false; confirmRemove = false },
        )
    }
}

@Composable
private fun TestPhoneRecognition(vm: AppViewModel, recording: Boolean) {
    val colors = LocalBColors.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    val failure = stringResource(R.string.stt_test_failed)
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            running = true
            result = ""
            try {
                result = vm.testPhoneSpeech(uri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                result = failure
            } finally {
                running = false
            }
        }
    }
    Spacer(Modifier.height(BSpacing.md))
    BSecondaryButton(
        stringResource(if (running) R.string.stt_test_running else R.string.stt_test),
        { choose.launch(arrayOf("audio/*")) },
        enabled = !running && !recording,
    )
    Spacer(Modifier.height(BSpacing.sm))
    Text(
        result.ifEmpty { stringResource(R.string.stt_test_hint) },
        style = BType.caption, color = if (result.isEmpty()) colors.muted else colors.ink,
    )
}
