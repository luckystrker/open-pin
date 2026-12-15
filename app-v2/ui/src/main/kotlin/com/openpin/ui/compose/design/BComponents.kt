package com.openpin.ui.compose.design

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.List
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.platform.LocalContext
import com.openpin.ui.R
import android.animation.ValueAnimator
import android.provider.Settings

// --------------------------------------------------------------------- chrome

@Composable
fun BTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = LocalBColors.current
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(
                    start = if (onBack != null) 4.dp else BSpacing.screen,
                    end = BSpacing.sm,
                    top = 6.dp,
                    bottom = 6.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack, modifier = Modifier.size(44.dp)) {
                    Icon(
                        Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = androidx.compose.ui.res.stringResource(R.string.action_back),
                        tint = colors.ink,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(BSpacing.xs))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = BType.title.copy(fontWeight = FontWeight.Bold, fontSize = 16.sp),
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = BType.caption,
                        color = colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        }
        BDivider()
    }
}

@Composable
fun BDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(LocalBColors.current.line))
}

@Composable
fun BBottomBar(selected: String, onSelect: (String) -> Unit) {
    val colors = LocalBColors.current
    Column {
        BDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.paper)
                .heightIn(min = 72.dp)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            BottomTab("home", R.string.tab_home, Icons.Outlined.Home, selected == "home", onSelect)
            BottomTab("recordings", R.string.tab_recordings, Icons.Outlined.List, selected == "recordings", onSelect)
            BottomTab("memory", R.string.tab_memory, Icons.Outlined.Star, selected == "memory", onSelect)
            BottomTab("pin", R.string.tab_pin, Icons.Outlined.Bluetooth, selected == "pin", onSelect)
        }
    }
}

@Composable
private fun RowScope.BottomTab(
    route: String,
    labelRes: Int,
    icon: ImageVector,
    active: Boolean,
    onSelect: (String) -> Unit,
) {
    val colors = LocalBColors.current
    Column(
        modifier = Modifier
            .weight(1f)
            .testTag("tab_$route")
            .heightIn(min = 56.dp)
            .selectable(selected = active, role = androidx.compose.ui.semantics.Role.Tab) {
                onSelect(route)
            }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (active) colors.red else colors.muted,
            modifier = Modifier.size(21.dp),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            stringResourceCompat(labelRes),
            style = BType.micro.copy(fontSize = 11.sp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            color = if (active) colors.red else colors.muted,
        )
    }
}

/** Local alias so this file does not import Android resources in every component. */
@Composable
private fun stringResourceCompat(id: Int): String =
    androidx.compose.ui.res.stringResource(id)

// ------------------------------------------------------------------ controls

@Composable
fun BPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = LocalBColors.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(if (enabled) colors.red else colors.line, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(horizontal = BSpacing.lg, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = BType.title.copy(fontSize = 13.sp),
            color = if (enabled) colors.onRed else colors.muted,
        )
    }
}

@Composable
fun BSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = LocalBColors.current
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .border(1.dp, if (enabled) colors.ink else colors.line, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(horizontal = BSpacing.lg, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = BType.small.copy(fontWeight = FontWeight.Medium),
            color = if (enabled) colors.ink else colors.muted,
        )
    }
}

@Composable
fun BTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = LocalBColors.current
    Text(
        text,
        style = BType.small.copy(fontWeight = FontWeight.Medium),
        color = if (enabled) colors.blue else colors.muted,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .then(modifier)
            .clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
    )
}

@Composable
fun BTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    singleLine: Boolean = true,
    enabled: Boolean = true,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    minLines: Int = 1,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val colors = LocalBColors.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, style = BType.caption) },
        placeholder = placeholder?.let {
            { Text(it, style = BType.small, color = colors.muted) }
        },
        modifier = modifier.fillMaxWidth(),
        singleLine = singleLine,
        enabled = enabled,
        minLines = minLines,
        trailingIcon = trailingIcon,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        textStyle = BType.body.copy(color = colors.ink),
        shape = RoundedCornerShape(8.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = colors.ink,
            unfocusedBorderColor = colors.line,
            focusedLabelColor = colors.ink,
            unfocusedLabelColor = colors.muted,
            cursorColor = colors.blue,
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            disabledContainerColor = Color.Transparent,
            disabledBorderColor = colors.line,
        ),
    )
}

@Composable
fun BToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    label: String? = null,
    contentDescription: String? = label,
) {
    val colors = LocalBColors.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (label != null) {
            Text(label, style = BType.small, color = colors.ink, modifier = Modifier.weight(1f))
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = if (contentDescription != null) {
                Modifier.semantics { this.contentDescription = contentDescription }
            } else {
                Modifier
            },
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.onRed,
                checkedTrackColor = colors.red,
                uncheckedThumbColor = colors.muted,
                uncheckedTrackColor = colors.line,
                uncheckedBorderColor = colors.line,
            ),
        )
    }
}

@Composable
fun BChip(
    text: String,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val colors = LocalBColors.current
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .border(
                1.dp,
                if (selected) colors.red else colors.line,
                RoundedCornerShape(8.dp),
            )
            .background(
                if (selected) colors.softRed else Color.Transparent,
                RoundedCornerShape(8.dp),
            )
            .semantics { this.selected = selected }
            .then(if (onClick != null) Modifier
                .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
                else Modifier)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = BType.caption.copy(fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal),
            color = if (selected) colors.red else colors.muted,
        )
    }
}

@Composable
fun BBadge(text: String, tone: BBadgeTone = BBadgeTone.NEUTRAL) {
    val colors = LocalBColors.current
    val color = when (tone) {
        BBadgeTone.NEUTRAL -> colors.muted
        BBadgeTone.LIVE -> colors.red
        BBadgeTone.ACTION -> colors.blue
        BBadgeTone.SUCCESS -> colors.blue
    }
    Text(
        text.uppercase(),
        style = BType.micro.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.4.sp),
        color = color,
        modifier = Modifier
            .border(1.dp, color.copy(alpha = .45f), RoundedCornerShape(8.dp))
            .padding(horizontal = 5.dp, vertical = 2.dp),
    )
}

enum class BBadgeTone { NEUTRAL, LIVE, ACTION, SUCCESS }

// ------------------------------------------------------------------ layout

@Composable
fun BSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = LocalBColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = BSpacing.xl, bottom = BSpacing.sm),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            title,
            style = BType.title.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
            color = colors.ink,
        )
        if (action != null && onAction != null) {
            BTextButton(action, onAction)
        }
    }
}

@Composable
fun BRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    meta: String? = null,
    onClick: (() -> Unit)? = null,
    leading: @Composable (() -> Unit)? = null,
    trailing: @Composable (RowScope.() -> Unit)? = null,
) {
    val colors = LocalBColors.current
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .heightIn(min = 48.dp)
                .padding(vertical = BSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(BSpacing.md))
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        style = BType.title,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (meta != null) {
                        Spacer(Modifier.width(BSpacing.sm))
                        Text(
                            meta,
                            style = BType.caption.copy(fontFeatureSettings = "tnum"),
                            color = colors.muted,
                        )
                    }
                }
                if (subtitle != null) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        subtitle,
                        style = BType.caption.copy(fontSize = 10.sp, lineHeight = 14.sp),
                        color = colors.muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(BSpacing.sm))
                Row(verticalAlignment = Alignment.CenterVertically, content = trailing)
            } else if (onClick != null) {
                Spacer(Modifier.width(BSpacing.sm))
                Icon(
                    Icons.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.muted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        BDivider()
    }
}

@Composable
fun BSettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    value: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    BRow(
        title = title,
        modifier = modifier,
        meta = value,
        onClick = onClick,
        trailing = trailing?.let { action -> { action() } },
    )
}

@Composable
fun BCollapsible(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalBColors.current
    Column(modifier.fillMaxWidth().animateContentSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(onClick = onToggle)
                .padding(vertical = BSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                style = BType.title.copy(fontSize = 13.sp),
                color = colors.ink,
                modifier = Modifier.weight(1f),
            )
            Icon(
                if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = colors.muted,
                modifier = Modifier.size(18.dp),
            )
        }
        if (expanded) {
            content()
            Spacer(Modifier.height(BSpacing.sm))
        }
        BDivider()
    }
}

@Composable
fun BCodeRow(label: String, value: String, onCopy: (() -> Unit)? = null) {
    val colors = LocalBColors.current
    Column(Modifier.fillMaxWidth().padding(vertical = BSpacing.sm)) {
        Text(label.uppercase(), style = BType.micro, color = colors.muted)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                value,
                style = BType.mono,
                color = colors.ink,
                modifier = Modifier.weight(1f),
            )
            if (onCopy != null) {
                IconButton(onClick = onCopy, modifier = Modifier.size(44.dp)) {
                    Icon(
                        Icons.Outlined.ContentCopy,
                        contentDescription = androidx.compose.ui.res.stringResource(R.string.action_copy),
                        tint = colors.blue,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun BEmptyState(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: (() -> Unit)? = null,
    icon: ImageVector? = null,
) {
    val colors = LocalBColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 36.dp, horizontal = BSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = colors.red, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(BSpacing.md))
        }
        Text(title, style = BType.h2.copy(fontSize = 18.sp), color = colors.ink)
        Spacer(Modifier.height(BSpacing.sm))
        Text(
            body,
            style = BType.small,
            color = colors.muted,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        if (action != null && onAction != null) {
            Spacer(Modifier.height(BSpacing.lg))
            BSecondaryButton(action, onAction)
        }
    }
}

@Composable
fun BErrorBanner(
    message: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = LocalBColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.softRed)
            .border(1.dp, colors.red.copy(alpha = .35f))
            .padding(horizontal = BSpacing.md, vertical = BSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Outlined.ErrorOutline,
            contentDescription = null,
            tint = colors.red,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(BSpacing.sm))
        Text(
            message,
            style = BType.caption,
            color = colors.ink,
            modifier = Modifier.weight(1f),
        )
        if (action != null && onAction != null) {
            BTextButton(action, onAction)
        }
    }
}

@Composable
fun BSkeleton(modifier: Modifier = Modifier, lines: Int = 3) {
    val colors = LocalBColors.current
    val animate = animationsEnabled()
    val transition = rememberInfiniteTransition(label = "skeleton")
    val animatedAlpha by transition.animateFloat(
        initialValue = .25f,
        targetValue = .6f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "skeleton-alpha",
    )
    val alpha = if (animate) animatedAlpha else .4f
    Column(modifier.fillMaxWidth()) {
        repeat(lines) { index ->
            Box(
                Modifier
                    .fillMaxWidth(if (index == lines - 1) .6f else 1f)
                    .height(12.dp)
                    .background(colors.line.copy(alpha = alpha), RoundedCornerShape(8.dp))
            )
            Spacer(Modifier.height(BSpacing.sm))
        }
    }
}

// ------------------------------------------------------------------ overlays

@Composable
fun BConfirmDialog(
    title: String,
    message: String,
    confirm: String,
    dismiss: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
) {
    val colors = LocalBColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("dialog"),
        containerColor = colors.surface,
        titleContentColor = colors.ink,
        textContentColor = colors.muted,
        shape = RoundedCornerShape(8.dp),
        title = { Text(title, style = BType.h2.copy(fontSize = 18.sp)) },
        text = { Text(message, style = BType.small) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.testTag("dialog_confirm"),
            ) {
                Text(confirm, style = BType.small, color = if (destructive) colors.red else colors.blue)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("dialog_cancel"),
            ) {
                Text(dismiss, style = BType.small, color = colors.muted)
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BSheet(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalBColors.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
        contentColor = colors.ink,
        shape = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp),
        dragHandle = {
            Box(
                Modifier
                    .padding(top = BSpacing.sm)
                    .width(36.dp)
                    .height(3.dp)
                    .background(colors.line, RoundedCornerShape(8.dp))
            )
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = BSpacing.screen)
                .padding(bottom = BSpacing.xxl),
            content = content,
        )
    }
}

@Composable
fun BCheckRow(checked: Boolean, text: String, onCheckedChange: (Boolean) -> Unit) {
    val colors = LocalBColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = BSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 1.dp)
                .size(18.dp)
                .border(1.dp, if (checked) colors.red else colors.line, RoundedCornerShape(8.dp))
                .background(if (checked) colors.softRed else Color.Transparent, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                Icon(
                    Icons.Outlined.Check,
                    contentDescription = null,
                    tint = colors.red,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
        Spacer(Modifier.width(BSpacing.sm))
        Text(text, style = BType.small, color = colors.ink, modifier = Modifier.weight(1f))
    }
}

@Composable
fun BCloseButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(44.dp)) {
        Icon(
            Icons.Outlined.Close,
            contentDescription = androidx.compose.ui.res.stringResource(R.string.common_close),
            tint = LocalBColors.current.muted,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
fun BProgressBar(progress: Float?, modifier: Modifier = Modifier) {
    val colors = LocalBColors.current
    Box(
        modifier
            .fillMaxWidth()
            .height(3.dp)
            .background(colors.line),
    ) {
        if (progress != null) {
            Box(
                Modifier
                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                    .height(3.dp)
                    .background(colors.red),
            )
        }
    }
}

// ------------------------------------------------------------------ on-air

@Composable
fun animationsEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        val scale = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }.getOrDefault(1f)
        scale > 0f && runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true)
    }
}

@Composable
fun BWaveform(active: Boolean, modifier: Modifier = Modifier, tint: Color = LocalBColors.current.onRed) {
    val animate = animationsEnabled()
    val transition = rememberInfiniteTransition(label = "wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_200), RepeatMode.Restart),
        label = "wave-phase",
    )
    val heights = listOf(7, 16, 24, 11, 20, 8, 18, 13, 26, 10, 15, 6)
    Row(
        modifier = modifier.height(26.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.Bottom,
    ) {
        heights.forEachIndexed { index, base ->
            val factor = if (!active || !animate) {
                1f
            } else {
                val wave = kotlin.math.sin((phase * 2 * Math.PI + index * .7).toFloat())
                .85f + .35f * wave
            }
            Box(
                Modifier
                    .padding(start = if (index == 0) 0.dp else 2.dp)
                    .width(3.dp)
                    .height((base * factor).dp)
                    .background(tint)
            )
        }
    }
}

@Composable
fun BStatusDot(active: Boolean, color: Color = LocalBColors.current.blue) {
    Box(
        Modifier
            .size(6.dp)
            .background(if (active) color else LocalBColors.current.muted, CircleShape)
    )
}
