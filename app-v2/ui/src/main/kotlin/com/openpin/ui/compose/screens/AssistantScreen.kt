package com.openpin.ui.compose.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openpin.ble.ChatEntry
import com.openpin.ui.R
import com.openpin.ui.compose.AppViewModel
import com.openpin.ui.compose.Format
import com.openpin.ui.compose.design.BChip
import com.openpin.ui.compose.design.BConfirmDialog
import com.openpin.ui.compose.design.BEmptyState
import com.openpin.ui.compose.design.BTopBar
import com.openpin.ui.compose.design.BType
import com.openpin.ui.compose.design.LocalBColors
import com.openpin.ui.compose.design.BTextField

@Composable
fun AssistantScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onOpenRecording: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val colors = LocalBColors.current
    val messages by vm.chatMessages.collectAsStateWithLifecycle()
    val typing by vm.chatTyping.collectAsStateWithLifecycle()
    val configured by vm.cloudConfigured.collectAsStateWithLifecycle()
    var input by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, typing) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size + if (typing) 1 else 0)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .statusBarsPadding().navigationBarsPadding()
            .imePadding(),
    ) {
        BTopBar(
            title = stringResource(R.string.assistant_title),
            subtitle = stringResource(R.string.assistant_subtitle),
            onBack = onBack,
            actions = {
                if (messages.isNotEmpty()) {
                    IconButton(onClick = { confirmClear = true }) {
                        Icon(
                            Icons.Outlined.Delete,
                            contentDescription = stringResource(R.string.assistant_clear),
                            tint = colors.muted,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            },
        )
        if (!configured) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.softRed)
                    .clickable(onClick = onOpenSettings)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.assistant_no_provider),
                    style = BType.caption,
                    color = colors.ink,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    stringResource(R.string.home_open_settings),
                    style = BType.caption.copy(fontWeight = FontWeight.Medium),
                    color = colors.blue,
                )
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (messages.isEmpty() && configured) {
                item {
                    AssistantEmpty(
                        enabled = configured && !typing,
                        onAsk = { question ->
                            input = ""
                            vm.sendChat(question)
                        },
                    )
                }
            }
            items(messages, key = { it.id }) { message ->
                MessageBubble(
                    message = message,
                    onCitation = onOpenRecording,
                )
            }
            if (typing) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 1.5.dp,
                            color = colors.red,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.assistant_thinking),
                            style = BType.caption,
                            color = colors.muted,
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(4.dp)) }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(Modifier.weight(1f)) {
                BTextField(
                    enabled = configured,
                    value = input,
                    onValueChange = { input = it },
                    label = stringResource(R.string.assistant_composer_label),
                    placeholder = stringResource(R.string.assistant_composer_hint),
                    singleLine = false,
                    minLines = 1,
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .size(48.dp)
                    .background(
                        if (input.isNotBlank() && configured && !typing) colors.red else colors.line,
                        CircleShape,
                    )
                    .clickable(enabled = input.isNotBlank() && configured && !typing) {
                        val question = input
                        input = ""
                        vm.sendChat(question)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Outlined.Send,
                    contentDescription = stringResource(R.string.assistant_send),
                    tint = if (input.isNotBlank() && configured && !typing) colors.onRed else colors.muted,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
    }

    if (confirmClear) {
        BConfirmDialog(
            title = stringResource(R.string.assistant_clear_title),
            message = stringResource(R.string.assistant_clear_body),
            confirm = stringResource(R.string.assistant_clear),
            dismiss = stringResource(R.string.action_cancel),
            destructive = true,
            onConfirm = {
                confirmClear = false
                vm.clearChat()
            },
            onDismiss = { confirmClear = false },
        )
    }
}

@Composable
private fun MessageBubble(message: ChatEntry, onCitation: (String) -> Unit) {
    val colors = LocalBColors.current
    if (message.isUser) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            Text(
                message.text,
                style = BType.body.copy(fontSize = 13.sp, lineHeight = 19.sp),
                color = colors.onInk,
                modifier = Modifier
                    .background(colors.ink, RoundedCornerShape(3.dp))
                    .padding(horizontal = 11.dp, vertical = 8.dp)
                    .fillMaxWidth(.86f),
            )
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, colors.line, RoundedCornerShape(3.dp))
                .background(colors.surface, RoundedCornerShape(3.dp))
                .padding(11.dp),
        ) {
            Text(
                message.text,
                style = BType.body.copy(fontSize = 13.sp, lineHeight = 20.sp),
                color = colors.ink,
            )
            if (message.citations.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.assistant_sources),
                    style = BType.micro,
                    color = colors.muted,
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    message.citations.forEach { citation ->
                        BChip(
                            text = citation.title.ifBlank { Format.dateTime(citation.startedAtMs) },
                            onClick = { onCitation(citation.sessionId) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistantEmpty(enabled: Boolean, onAsk: (String) -> Unit) {
    val colors = LocalBColors.current
    BEmptyState(
        title = stringResource(R.string.assistant_empty_title),
        body = stringResource(R.string.assistant_empty_body),
        icon = Icons.Outlined.Search,
    )
    Text(
        stringResource(R.string.assistant_try),
        style = BType.caption,
        color = colors.muted,
        modifier = Modifier.padding(start = 2.dp, top = 4.dp),
    )
    Spacer(Modifier.height(6.dp))
    listOf(
        R.string.assistant_suggestion_launch,
        R.string.assistant_suggestion_promise,
        R.string.assistant_suggestion_yesterday,
    ).forEach { question ->
        val text = stringResource(question)
        Row(Modifier.padding(vertical = 2.dp)) {
            BChip(
                text = text,
                onClick = { if (enabled) onAsk(text) },
            )
        }
    }
}
