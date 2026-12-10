package com.openpin.ui.compose.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openpin.protocol.gateway.AuthConfig
import com.openpin.protocol.gateway.AuthType
import com.openpin.protocol.gateway.ConfirmationPolicy
import com.openpin.protocol.gateway.Endpoint
import com.openpin.protocol.gateway.EndpointType
import com.openpin.ui.R
import com.openpin.ui.compose.AppViewModel
import com.openpin.ui.compose.design.BChip
import com.openpin.ui.compose.design.BConfirmDialog
import com.openpin.ui.compose.design.BDivider
import com.openpin.ui.compose.design.BEmptyState
import com.openpin.ui.compose.design.BPrimaryButton
import com.openpin.ui.compose.design.BSectionHeader
import com.openpin.ui.compose.design.BSecondaryButton
import com.openpin.ui.compose.design.BSpacing
import com.openpin.ui.compose.design.BTextField
import com.openpin.ui.compose.design.BToggle
import com.openpin.ui.compose.design.BTopBar
import com.openpin.ui.compose.design.BType
import com.openpin.ui.compose.design.LocalBColors
import java.util.UUID

@Composable
fun EndpointEditorScreen(
    vm: AppViewModel,
    endpointId: String,
    onBack: () -> Unit,
) {
    val colors = LocalBColors.current
    val existing = remember(endpointId) {
        endpointId.takeIf { it != NEW_ENDPOINT }?.let { vm.endpoint(it) }
    }
    if (endpointId != NEW_ENDPOINT && existing == null) {
        Column(
            Modifier
                .fillMaxSize()
                .background(colors.paper)
                .statusBarsPadding().navigationBarsPadding(),
        ) {
            BTopBar(title = stringResource(R.string.endpoint_editor_edit), onBack = onBack)
            BEmptyState(
                title = stringResource(R.string.endpoint_missing_title),
                body = stringResource(R.string.endpoint_missing_body),
                action = stringResource(R.string.action_back),
                onAction = onBack,
            )
        }
        return
    }

    val provider = remember { vm.providerSettings() }
    var name by remember(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var type by remember(existing?.id) { mutableStateOf(existing?.type ?: EndpointType.WEBHOOK) }
    var enabled by remember(existing?.id) { mutableStateOf(existing?.enabled ?: true) }
    var policy by remember(existing?.id) {
        mutableStateOf(existing?.effectivePolicy ?: ConfirmationPolicy.VOICE)
    }
    var authType by remember(existing?.id) {
        mutableStateOf(existing?.auth?.type ?: AuthType.NONE)
    }
    var url by remember(existing?.id) {
        mutableStateOf(
            when (existing?.type) {
                EndpointType.OPENAI_COMPATIBLE -> existing.baseUrl
                else -> existing?.url.orEmpty()
            }
        )
    }
    var method by remember(existing?.id) { mutableStateOf(existing?.method ?: "POST") }
    var model by remember(existing?.id) { mutableStateOf(existing?.model ?: "gpt-4o-mini") }
    var systemPrompt by remember(existing?.id) { mutableStateOf(existing?.systemPrompt.orEmpty()) }
    var payloadTemplate by remember(existing?.id) {
        mutableStateOf(existing?.payloadTemplate.orEmpty())
    }
    var resultExtract by remember(existing?.id) {
        mutableStateOf(existing?.resultExtract.orEmpty())
    }
    var headerName by remember(existing?.id) {
        mutableStateOf(existing?.auth?.headerName.orEmpty())
    }
    var user by remember(existing?.id) { mutableStateOf(existing?.auth?.user.orEmpty()) }
    var secret by remember(existing?.id) { mutableStateOf("") }
    var password by remember(existing?.id) { mutableStateOf("") }
    var ttsResult by remember(existing?.id) { mutableStateOf(existing?.ttsResult ?: true) }
    var error by remember { mutableStateOf<String?>(null) }
    var showDelete by remember { mutableStateOf(false) }
    val secretRef = when (authType) {
        AuthType.NONE -> null
        AuthType.BASIC -> existing?.auth?.passwordRef
        else -> existing?.auth?.tokenRef
    }
    var maskedSecret by remember(existing?.id, authType, secretRef) { mutableStateOf("") }
    LaunchedEffect(existing?.id, authType, secretRef) {
        maskedSecret = vm.maskedSecret(secretRef)
    }

    val fieldScroll = rememberScrollState()
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .statusBarsPadding().navigationBarsPadding(),
    ) {
        BTopBar(
            title = stringResource(
                if (existing == null) R.string.endpoint_editor_add else R.string.endpoint_editor_edit
            ),
            onBack = onBack,
        )
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(fieldScroll)
                .padding(horizontal = BSpacing.screen),
        ) {
            if (error != null) {
                Spacer(Modifier.height(BSpacing.md))
                com.openpin.ui.compose.design.BErrorBanner(
                    message = error!!,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            BSectionHeader(title = stringResource(R.string.endpoint_section_basics))
            BTextField(
                value = name,
                onValueChange = { name = it },
                label = stringResource(R.string.field_name),
                placeholder = stringResource(R.string.endpoint_name_placeholder),
            )
            Spacer(Modifier.height(BSpacing.md))
            Text(
                stringResource(R.string.field_type),
                style = BType.caption,
                color = colors.muted,
            )
            Spacer(Modifier.height(BSpacing.sm))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(BSpacing.sm),
            ) {
                BChip(
                    stringResource(R.string.endpoint_type_webhook),
                    selected = type == EndpointType.WEBHOOK,
                    onClick = { type = EndpointType.WEBHOOK },
                )
                BChip(
                    stringResource(R.string.endpoint_type_agent),
                    selected = type == EndpointType.OPENAI_COMPATIBLE,
                    onClick = { type = EndpointType.OPENAI_COMPATIBLE },
                )
            }
            Spacer(Modifier.height(BSpacing.md))
            BToggle(
                checked = enabled,
                onCheckedChange = { enabled = it },
                label = stringResource(R.string.field_enabled),
            )
            BDivider()

            BSectionHeader(title = stringResource(R.string.endpoint_section_target))
            BTextField(
                value = url,
                onValueChange = { url = it },
                label = stringResource(
                    if (type == EndpointType.WEBHOOK) R.string.field_url else R.string.field_base_url
                ),
                placeholder = if (type == EndpointType.WEBHOOK) {
                    "https://example.com/hook"
                } else {
                    "https://api.openai.com/v1"
                },
            )
            if (type == EndpointType.WEBHOOK) {
                Spacer(Modifier.height(BSpacing.md))
                BTextField(
                    value = method,
                    onValueChange = { method = it.uppercase() },
                    label = stringResource(R.string.field_method),
                )
                Spacer(Modifier.height(BSpacing.md))
                BTextField(
                    value = payloadTemplate,
                    onValueChange = { payloadTemplate = it },
                    label = stringResource(R.string.field_payload_template),
                    singleLine = false,
                    minLines = 2,
                )
                Spacer(Modifier.height(BSpacing.md))
                BTextField(
                    value = resultExtract,
                    onValueChange = { resultExtract = it },
                    label = stringResource(R.string.field_result_extract),
                )
            } else {
                Spacer(Modifier.height(BSpacing.md))
                BTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = stringResource(R.string.field_model),
                )
                Spacer(Modifier.height(BSpacing.md))
                BTextField(
                    value = systemPrompt,
                    onValueChange = { systemPrompt = it },
                    label = stringResource(R.string.field_system_prompt),
                    singleLine = false,
                    minLines = 2,
                )
                Spacer(Modifier.height(BSpacing.sm))
                Text(
                    stringResource(R.string.endpoint_agent_uses_provider_key),
                    style = BType.caption,
                    color = colors.muted,
                )
            }
            BDivider()

            BSectionHeader(title = stringResource(R.string.field_policy))
            Row(
                horizontalArrangement = Arrangement.spacedBy(BSpacing.sm),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            ) {
                BChip(
                    stringResource(R.string.policy_voice),
                    selected = policy == ConfirmationPolicy.VOICE,
                    onClick = { policy = ConfirmationPolicy.VOICE },
                )
                BChip(
                    stringResource(R.string.policy_app),
                    selected = policy == ConfirmationPolicy.APP,
                    onClick = { policy = ConfirmationPolicy.APP },
                )
                BChip(
                    stringResource(R.string.policy_none),
                    selected = policy == ConfirmationPolicy.NONE,
                    onClick = { policy = ConfirmationPolicy.NONE },
                )
            }
            BDivider()

            BSectionHeader(title = stringResource(R.string.field_auth))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(BSpacing.sm),
            ) {
                BChip(
                    stringResource(R.string.auth_none),
                    selected = authType == AuthType.NONE,
                    onClick = { authType = AuthType.NONE },
                )
                BChip(
                    stringResource(R.string.auth_bearer),
                    selected = authType == AuthType.BEARER,
                    onClick = { authType = AuthType.BEARER },
                )
                BChip(
                    stringResource(R.string.auth_header),
                    selected = authType == AuthType.HEADER,
                    onClick = { authType = AuthType.HEADER },
                )
                BChip(
                    stringResource(R.string.auth_basic),
                    selected = authType == AuthType.BASIC,
                    onClick = { authType = AuthType.BASIC },
                )
            }
            if (authType != AuthType.NONE) {
                Spacer(Modifier.height(BSpacing.md))
                if (authType == AuthType.HEADER) {
                    BTextField(
                        value = headerName,
                        onValueChange = { headerName = it },
                        label = stringResource(R.string.field_header),
                    )
                    Spacer(Modifier.height(BSpacing.md))
                }
                if (authType == AuthType.BASIC) {
                    BTextField(
                        value = user,
                        onValueChange = { user = it },
                        label = stringResource(R.string.field_user),
                    )
                    Spacer(Modifier.height(BSpacing.md))
                    BTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = stringResource(R.string.field_password),
                        placeholder = if (maskedSecret.isNotBlank()) {
                            stringResource(R.string.endpoint_secret_keep)
                        } else {
                            null
                        },
                        visualTransformation = PasswordVisualTransformation(),
                    )
                } else {
                    BTextField(
                        value = secret,
                        onValueChange = { secret = it },
                        label = stringResource(R.string.field_token),
                        placeholder = if (maskedSecret.isNotBlank()) {
                            stringResource(R.string.endpoint_secret_keep)
                        } else {
                            null
                        },
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
                if (maskedSecret.isNotBlank()) {
                    Spacer(Modifier.height(BSpacing.sm))
                    Text(
                        stringResource(R.string.endpoint_secret_set, maskedSecret),
                        style = BType.caption,
                        color = colors.muted,
                    )
                }
            }
            if (authType != AuthType.NONE &&
                maskedSecret.isBlank() && secret.isBlank() && password.isBlank()
            ) {
                Spacer(Modifier.height(BSpacing.sm))
                Text(
                    stringResource(R.string.endpoint_secret_missing),
                    style = BType.caption,
                    color = colors.red,
                )
            }
            if (type == EndpointType.OPENAI_COMPATIBLE && !provider.configured) {
                Spacer(Modifier.height(BSpacing.sm))
                Text(
                    stringResource(R.string.endpoint_agent_provider_missing),
                    style = BType.caption,
                    color = colors.red,
                )
            }
            Spacer(Modifier.height(BSpacing.md))
            BToggle(
                checked = ttsResult,
                onCheckedChange = { ttsResult = it },
                label = stringResource(R.string.field_tts_result),
            )
            Spacer(Modifier.height(BSpacing.lg))
            BPrimaryButton(
                text = stringResource(R.string.action_save),
                onClick = {
                    val trimmedName = name.trim()
                    val trimmedUrl = url.trim()
                    val validation = when {
                        trimmedName.isEmpty() -> R.string.validation_name
                        !trimmedUrl.matches(Regex("^https?://.+")) -> R.string.validation_url
                        authType == AuthType.HEADER && headerName.isBlank() ->
                            R.string.validation_header
                        type == EndpointType.OPENAI_COMPATIBLE && model.isBlank() ->
                            R.string.validation_model
                        else -> null
                    }
                    if (validation != null) {
                        error = vm.message(validation)
                        return@BPrimaryButton
                    }
                    error = null
                    val auth = if (authType == AuthType.NONE) {
                        null
                    } else {
                        AuthConfig(
                            type = authType,
                            tokenRef = existing?.auth?.tokenRef,
                            headerName = headerName.trim().takeIf { it.isNotEmpty() },
                            user = user.trim().takeIf { it.isNotEmpty() },
                            passwordRef = existing?.auth?.passwordRef,
                        )
                    }
                    val endpoint = Endpoint(
                        id = existing?.id ?: UUID.randomUUID().toString(),
                        name = trimmedName,
                        type = type,
                        enabled = enabled,
                        confirmation = policy,
                        method = method.trim().uppercase().ifBlank { "POST" },
                        url = if (type == EndpointType.WEBHOOK) trimmedUrl else "",
                        headers = existing?.headers ?: emptyMap(),
                        auth = auth,
                        payloadTemplate = payloadTemplate
                            .takeIf { type == EndpointType.WEBHOOK && it.isNotBlank() },
                        resultExtract = resultExtract
                            .takeIf { type == EndpointType.WEBHOOK && it.isNotBlank() },
                        baseUrl = if (type == EndpointType.OPENAI_COMPATIBLE) trimmedUrl else "",
                        model = model.trim().ifBlank { "gpt-4o-mini" },
                        systemPrompt = systemPrompt
                            .takeIf { type == EndpointType.OPENAI_COMPATIBLE && it.isNotBlank() },
                        apiKeyRef = if (type == EndpointType.OPENAI_COMPATIBLE) {
                            existing?.apiKeyRef ?: provider.apiKeyRef.takeIf { it.isNotBlank() }
                        } else {
                            null
                        },
                        timeoutMs = existing?.timeoutMs ?: 8000,
                        ttsResult = ttsResult,
                    )
                    vm.saveEndpoint(
                        endpoint = endpoint,
                        secret = secret.takeIf { it.isNotBlank() },
                        password = password.takeIf { it.isNotBlank() },
                    )
                    onBack()
                },
            )
            if (existing != null) {
                Spacer(Modifier.height(BSpacing.sm))
                BSecondaryButton(
                    text = stringResource(R.string.action_delete),
                    onClick = { showDelete = true },
                )
            }
            Spacer(Modifier.height(BSpacing.xxl))
        }
    }

    if (showDelete && existing != null) {
        BConfirmDialog(
            title = stringResource(R.string.endpoint_delete_title),
            message = stringResource(R.string.endpoint_delete_message),
            confirm = stringResource(R.string.action_delete),
            dismiss = stringResource(R.string.action_cancel),
            destructive = true,
            onConfirm = {
                showDelete = false
                vm.deleteEndpoint(existing.id)
                onBack()
            },
            onDismiss = { showDelete = false },
        )
    }
}

const val NEW_ENDPOINT = "new"
