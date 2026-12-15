package com.openpin.ui.compose.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openpin.ui.R
import com.openpin.ui.compose.AppViewModel
import com.openpin.ui.compose.design.BChip
import com.openpin.ui.compose.design.BPrimaryButton
import com.openpin.ui.compose.design.BSpacing
import com.openpin.ui.compose.design.BTextButton
import com.openpin.ui.compose.design.BType
import com.openpin.ui.compose.design.LocalBColors

/**
 * The first run explains the product in three steps and never pretends to be
 * an always-listening app. Returning users skip it and land on Home.
 */
@Composable
fun WelcomeScreen(
    vm: AppViewModel,
    onConnect: () -> Unit,
    onSkip: () -> Unit,
    onLanguageSelected: (String) -> Unit,
) {
    val colors = LocalBColors.current
    val language by vm.language.collectAsStateWithLifecycle()

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = BSpacing.screen),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp, bottom = BSpacing.xxl),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.app_name),
                style = BType.title.copy(fontWeight = FontWeight.Bold, fontSize = 17.sp),
                color = colors.ink,
                modifier = Modifier.weight(1f),
            )
            BChip(
                stringResource(R.string.language_english),
                selected = language == "en",
                onClick = {
                    vm.setLanguage("en")
                    onLanguageSelected("en")
                },
            )
            Spacer(Modifier.width(6.dp))
            BChip(
                stringResource(R.string.language_russian),
                selected = language == "ru",
                onClick = {
                    vm.setLanguage("ru")
                    onLanguageSelected("ru")
                },
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).background(colors.red, CircleShape))
            Spacer(Modifier.width(7.dp))
            Text(
                stringResource(R.string.welcome_kicker).uppercase(),
                style = BType.micro.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp),
                color = colors.red,
            )
        }
        Spacer(Modifier.height(BSpacing.md))
        Text(
            stringResource(R.string.welcome_title),
            style = BType.display.copy(fontSize = 46.sp, lineHeight = 44.sp),
            color = colors.ink,
        )
        Spacer(Modifier.height(BSpacing.md))
        Text(
            stringResource(R.string.welcome_body),
            style = BType.body.copy(fontSize = 15.sp, lineHeight = 23.sp),
            color = colors.muted,
        )
        Spacer(Modifier.height(BSpacing.xxl))

        PinIllustration()
        WelcomeStep(
            number = "01",
            title = stringResource(R.string.welcome_step1_title),
            body = stringResource(R.string.welcome_step1_body),
        )
        WelcomeStep(
            number = "02",
            title = stringResource(R.string.welcome_step2_title),
            body = stringResource(R.string.welcome_step2_body),
        )
        WelcomeStep(
            number = "03",
            title = stringResource(R.string.welcome_step3_title),
            body = stringResource(R.string.welcome_step3_body),
        )

        Spacer(Modifier.height(BSpacing.xl))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, colors.line)
                .padding(BSpacing.md),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                Icons.Outlined.Lock,
                contentDescription = null,
                tint = colors.ink,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(BSpacing.sm))
            Text(
                stringResource(R.string.welcome_privacy),
                style = BType.caption.copy(lineHeight = 16.sp),
                color = colors.muted,
            )
        }
        Spacer(Modifier.height(BSpacing.xxl))
        BPrimaryButton(
            text = stringResource(R.string.welcome_connect),
            onClick = onConnect,
        )
        Spacer(Modifier.height(BSpacing.sm))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BTextButton(
                text = stringResource(R.string.welcome_skip),
                onClick = onSkip,
                modifier = Modifier.testTag("welcome_skip"),
            )
        }
        Spacer(Modifier.height(BSpacing.xxl))
    }
}

@Composable
internal fun PinIllustration() {
    androidx.compose.foundation.Image(
        painter = androidx.compose.ui.res.painterResource(R.drawable.pin_v3),
        contentDescription = null,
        modifier = Modifier.fillMaxWidth().height(158.dp).padding(bottom = BSpacing.sm),
    )
}

@Composable
private fun WelcomeStep(number: String, title: String, body: String) {
    val colors = LocalBColors.current
    Row(Modifier.fillMaxWidth().padding(bottom = BSpacing.lg)) {
        Text(
            number,
            style = BType.mono.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
            color = colors.red,
            modifier = Modifier.width(34.dp).padding(top = 2.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(title, style = BType.h2.copy(fontSize = 18.sp, lineHeight = 22.sp), color = colors.ink)
            Spacer(Modifier.height(4.dp))
            Text(
                body,
                style = BType.small.copy(fontSize = 12.sp, lineHeight = 18.sp),
                color = colors.muted,
            )
        }
    }
}
