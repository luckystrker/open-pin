package com.openpin.ui.compose.screens

import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openpin.ble.AppPrefs
import com.openpin.ui.R
import com.openpin.ui.compose.AppViewModel
import com.openpin.ui.compose.design.BChip
import com.openpin.ui.compose.design.BConfirmDialog
import com.openpin.ui.compose.design.BPrimaryButton
import com.openpin.ui.compose.design.BSectionHeader
import com.openpin.ui.compose.design.BSettingsRow
import com.openpin.ui.compose.design.BSpacing
import com.openpin.ui.compose.design.BTextField
import com.openpin.ui.compose.design.BToggle
import com.openpin.ui.compose.design.BTopBar
import com.openpin.ui.compose.design.BType
import com.openpin.ui.compose.design.LocalBColors

@Composable
fun SettingsScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onOpenAgents: () -> Unit,
    onLanguageSelected: (String) -> Unit,
) {
    val colors = LocalBColors.current
    val context = LocalContext.current
    val language by vm.language.collectAsStateWithLifecycle()
    val theme by vm.theme.collectAsStateWithLifecycle()
    val configured by vm.cloudConfigured.collectAsStateWithLifecycle()
    val capture by vm.capture.collectAsStateWithLifecycle()
    val phone by vm.phoneSpeech.collectAsStateWithLifecycle()
    var storage by remember { mutableStateOf<com.openpin.ble.HubServices.Storage?>(null) }
    LaunchedEffect(phone.installed, phone.progress == null) { storage = vm.storage() }
    val settings = remember { vm.providerSettings() }
    var providerOpen by remember(phone.selected) { mutableStateOf(!phone.selected || configured) }
    var maskedKey by remember { mutableStateOf("") }
    LaunchedEffect(configured) {
        maskedKey = vm.maskedProviderKey()
    }

    var baseUrl by remember { mutableStateOf(settings.baseUrl) }
    var apiKey by remember { mutableStateOf("") }
    var chatModel by remember { mutableStateOf(settings.chatModel) }
    var ttsModel by remember { mutableStateOf(settings.ttsModel) }
    var ttsVoice by remember { mutableStateOf(settings.ttsVoice) }
    var sttModel by remember { mutableStateOf(settings.sttModel) }
    var sttCapability by remember { mutableStateOf(settings.sttCapability) }
    var autoAnalyze by remember { mutableStateOf(vm.autoAnalyze()) }
    var urlError by remember { mutableStateOf(false) }
    var showForgetKey by remember { mutableStateOf(false) }
    var showConsent by remember { mutableStateOf(false) }

    val versionName = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .statusBarsPadding().navigationBarsPadding(),
    ) {
        BTopBar(
            title = stringResource(R.string.settings_title),
            onBack = onBack,
        )
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = BSpacing.xxl),
        ) {
            item { PhoneSpeechSettings(vm, recording = capture != null) }
            storage?.let { usage ->
                item {
                    Column(Modifier.padding(horizontal = BSpacing.screen)) {
                        BSectionHeader(title = stringResource(R.string.storage_title))
                        listOf(
                            R.string.storage_audio to usage.audio, R.string.storage_text to usage.text,
                            R.string.storage_model to usage.model, R.string.storage_sync to usage.transfers
                        ).forEach { (label, bytes) ->
                            Row(Modifier.fillMaxWidth().padding(vertical = BSpacing.xs)) {
                                Text(stringResource(label), style = BType.small, color = colors.ink,
                                    modifier = Modifier.weight(1f))
                                Text(android.text.format.Formatter.formatFileSize(context, bytes),
                                    style = BType.mono, color = colors.muted)
                            }
                        }
                        Spacer(Modifier.height(BSpacing.sm))
                        Text(stringResource(R.string.storage_hint), style = BType.caption, color = colors.muted)
                        Spacer(Modifier.height(BSpacing.md))
                    }
                }
            }
            item {
                Column(Modifier.padding(horizontal = BSpacing.screen)) {
                    com.openpin.ui.compose.design.BCollapsible(
                        title = stringResource(R.string.settings_provider),
                        expanded = providerOpen,
                        onToggle = { providerOpen = !providerOpen },
                    ) {
                        Text(
                            stringResource(R.string.settings_provider_hint),
                            style = BType.caption,
                            color = colors.muted,
                        )
                        Spacer(Modifier.height(BSpacing.md))
                        BTextField(
                            value = baseUrl,
                            onValueChange = {
                                baseUrl = it
                                urlError = false
                            },
                            label = stringResource(R.string.settings_base_url),
                            placeholder = "https://api.openai.com/v1",
                        )
                        if (urlError) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                stringResource(R.string.settings_url_error),
                                style = BType.caption,
                                color = colors.red,
                            )
                        }
                        if (baseUrl.trim().startsWith("http://")) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                stringResource(R.string.settings_http_warning),
                                style = BType.caption,
                                color = colors.red,
                            )
                        }
                        Spacer(Modifier.height(BSpacing.md))
                        BTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            label = stringResource(R.string.settings_api_key),
                            placeholder = if (maskedKey.isNotBlank()) {
                                stringResource(R.string.settings_api_key_keep, maskedKey)
                            } else {
                                "sk-…"
                            },
                            visualTransformation = PasswordVisualTransformation(),
                        )
                        Spacer(Modifier.height(BSpacing.md))
                        Row(horizontalArrangement = Arrangement.spacedBy(BSpacing.sm)) {
                            Column(Modifier.weight(1f)) {
                                BTextField(
                                    value = chatModel,
                                    onValueChange = { chatModel = it },
                                    label = stringResource(R.string.settings_chat_model),
                                )
                            }
                            if (!phone.selected) Column(Modifier.weight(1f)) {
                                BTextField(
                                    value = sttModel,
                                    onValueChange = { sttModel = it },
                                    label = stringResource(R.string.settings_stt_model),
                                )
                            }
                        }
                        if (!phone.selected) {
                            Spacer(Modifier.height(BSpacing.md))
                            Text(
                                stringResource(R.string.settings_stt_mode),
                                style = BType.caption,
                                color = colors.muted,
                            )
                            Spacer(Modifier.height(BSpacing.sm))
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(BSpacing.sm)) {
                                BChip(
                                    stringResource(R.string.settings_stt_batch),
                                    selected = sttCapability == "batch",
                                    onClick = { sttCapability = "batch" },
                                )
                                BChip(
                                    stringResource(R.string.settings_stt_streaming),
                                    selected = sttCapability == "streaming",
                                    onClick = { sttCapability = "streaming" },
                                )
                            }
                        }
                        Spacer(Modifier.height(BSpacing.md))
                        Row(horizontalArrangement = Arrangement.spacedBy(BSpacing.sm)) {
                            Column(Modifier.weight(1f)) {
                                BTextField(
                                    value = ttsModel,
                                    onValueChange = { ttsModel = it },
                                    label = stringResource(R.string.settings_tts_model),
                                )
                            }
                            Column(Modifier.weight(1f)) {
                                BTextField(
                                    value = ttsVoice,
                                    onValueChange = { ttsVoice = it },
                                    label = stringResource(R.string.settings_tts_voice),
                                )
                            }
                        }
                        Spacer(Modifier.height(BSpacing.lg))
                        BPrimaryButton(
                            text = stringResource(R.string.action_save),
                            enabled = capture == null,
                            onClick = {
                                val valid = runCatching {
                                    val uri = java.net.URI(baseUrl.trim())
                                    uri.scheme in listOf("https", "http") && !uri.host.isNullOrBlank() &&
                                        uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
                                        uri.port != 0 && uri.port <= 65535
                                }.getOrDefault(false)
                                urlError = !valid
                                if (valid) {
                                    vm.saveProvider(
                                        baseUrl = baseUrl,
                                        apiKey = apiKey,
                                        chatModel = chatModel,
                                        ttsModel = ttsModel,
                                        ttsVoice = ttsVoice,
                                        sttModel = sttModel,
                                        sttCapability = sttCapability,
                                        onSaved = { mask ->
                                            maskedKey = mask
                                            apiKey = ""
                                        },
                                    )
                                }
                            },
                        )
                        if (configured) {
                            Spacer(Modifier.height(BSpacing.sm))
                            com.openpin.ui.compose.design.BSecondaryButton(
                                text = stringResource(R.string.settings_forget_key),
                                onClick = { showForgetKey = true },
                            )
                        }
                        Spacer(Modifier.height(BSpacing.md))
                        BToggle(
                            checked = autoAnalyze,
                            onCheckedChange = { enabled ->
                                if (enabled && !vm.analysisConsent()) {
                                    showConsent = true
                                } else {
                                    autoAnalyze = enabled
                                    vm.setAutoAnalyze(enabled)
                                }
                            },
                            label = stringResource(R.string.settings_auto_analyze),
                        )
                        Text(
                            if (vm.analysisConsent()) {
                                stringResource(R.string.settings_auto_analyze_hint)
                            } else {
                                stringResource(R.string.settings_auto_analyze_needs_consent)
                            },
                            style = BType.caption,
                            color = colors.muted,
                        )
                    }
                }
            }
            item {
                Column(Modifier.padding(horizontal = BSpacing.screen)) {
                    BSectionHeader(title = stringResource(R.string.settings_language))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(BSpacing.sm)) {
                        BChip(
                            stringResource(R.string.language_english),
                            selected = language == "en",
                            onClick = {
                                vm.setLanguage("en")
                                onLanguageSelected("en")
                            },
                        )
                        BChip(
                            stringResource(R.string.language_russian),
                            selected = language == "ru",
                            onClick = {
                                vm.setLanguage("ru")
                                onLanguageSelected("ru")
                            },
                        )
                    }
                    BSectionHeader(title = stringResource(R.string.settings_theme))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(BSpacing.sm)) {
                        BChip(
                            stringResource(R.string.settings_theme_system),
                            selected = theme == "system",
                            onClick = { vm.setTheme("system") },
                        )
                        BChip(
                            stringResource(R.string.settings_theme_light),
                            selected = theme == "light",
                            onClick = { vm.setTheme("light") },
                        )
                        BChip(
                            stringResource(R.string.settings_theme_dark),
                            selected = theme == "dark",
                            onClick = { vm.setTheme("dark") },
                        )
                    }
                }
            }
            item {
                Column(Modifier.padding(horizontal = BSpacing.screen)) {
                    BSectionHeader(title = stringResource(R.string.settings_agents))
                    Text(
                        stringResource(R.string.settings_agents_hint),
                        style = BType.caption,
                        color = colors.muted,
                    )
                    Spacer(Modifier.height(BSpacing.sm))
                    BSettingsRow(
                        title = stringResource(R.string.settings_open_agents),
                        onClick = onOpenAgents,
                    )
                }
            }
            item {
                Column(Modifier.padding(horizontal = BSpacing.screen)) {
                    BSectionHeader(title = stringResource(R.string.settings_privacy))
                    Text(
                        stringResource(R.string.settings_privacy_body),
                        style = BType.caption.copy(lineHeight = 17.sp),
                        color = colors.muted,
                    )
                }
            }
            item {
                Column(Modifier.padding(horizontal = BSpacing.screen)) {
                    BSectionHeader(title = stringResource(R.string.settings_about))
                    Text(
                        stringResource(R.string.settings_about_version, versionName.ifBlank { "unknown" }),
                        style = BType.caption,
                        color = colors.muted,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.settings_about_protocol),
                        style = BType.caption,
                        color = colors.muted,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.settings_about_licenses),
                        style = BType.caption,
                        color = colors.muted,
                    )
                }
            }
        }
    }

    if (showForgetKey) {
        BConfirmDialog(
            title = stringResource(R.string.settings_forget_key_title),
            message = stringResource(R.string.settings_forget_key_body),
            confirm = stringResource(R.string.action_delete),
            dismiss = stringResource(R.string.action_cancel),
            destructive = true,
            onConfirm = {
                showForgetKey = false
                vm.forgetProviderKey()
            },
            onDismiss = { showForgetKey = false },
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
                autoAnalyze = true
            },
            onDismiss = {
                showConsent = false
                autoAnalyze = false
                vm.setAutoAnalyze(false)
                vm.dismissAnalysisConsent()
            },
        )
    }
}
