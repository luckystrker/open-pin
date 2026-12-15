package com.openpin.ui.compose.design

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openpin.ui.R

/** The B · On air palette. Red is the live/attention signal; blue is action/link. */
data class BColors(
    val paper: Color,
    val surface: Color,
    val ink: Color,
    val muted: Color,
    val line: Color,
    val red: Color,
    val blue: Color,
    val softRed: Color,
    val onRed: Color = Color.White,
    val onInk: Color = Color.White,
    val isDark: Boolean = false,
)

val LightBColors = BColors(
    paper = Color(0xFFF5F5F1),
    surface = Color(0xFFFFFFFF),
    ink = Color(0xFF101417),
    muted = Color(0xFF636B70),
    line = Color(0xFFD4D6D2),
    red = Color(0xFFD32A22),
    blue = Color(0xFF2451D6),
    softRed = Color(0xFFFFF1EF),
)

val DarkBColors = BColors(
    paper = Color(0xFF0F1112),
    surface = Color(0xFF171B1D),
    ink = Color(0xFFF5F5F1),
    muted = Color(0xFFA7AEB0),
    line = Color(0xFF2A2F31),
    red = Color(0xFFFF5A4E),
    blue = Color(0xFF7C9AFF),
    softRed = Color(0xFF2A1715),
    onRed = Color(0xFF101417),
    onInk = Color(0xFF101417),
    isDark = true,
)

val LocalBColors = staticCompositionLocalOf { LightBColors }

object BSpacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
    val screen = 18.dp
}

private val Commissioner = FontFamily(
    Font(R.font.commissioner_regular, weight = FontWeight.Normal),
    Font(R.font.commissioner_medium, weight = FontWeight.Medium),
    Font(R.font.commissioner_semibold, weight = FontWeight.SemiBold),
    Font(R.font.commissioner_bold, weight = FontWeight.Bold),
)

val MonoFamily = FontFamily(Font(R.font.ibm_plex_mono, weight = FontWeight.Normal))

object BType {
    val display = TextStyle(
        fontFamily = Commissioner,
        fontWeight = FontWeight.SemiBold,
        fontSize = 42.sp,
        lineHeight = 42.sp,
        letterSpacing = (-1.5).sp,
    )
    val h1 = TextStyle(
        fontFamily = Commissioner,
        fontWeight = FontWeight.SemiBold,
        fontSize = 34.sp,
        lineHeight = 34.sp,
        letterSpacing = (-1.2).sp,
    )
    val h2 = TextStyle(
        fontFamily = Commissioner,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.5).sp,
    )
    val title = TextStyle(
        fontFamily = Commissioner,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 18.sp,
        letterSpacing = (-0.2).sp,
    )
    val body = TextStyle(
        fontFamily = Commissioner,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.sp,
    )
    val bodyStrong = body.copy(fontWeight = FontWeight.Medium)
    val small = TextStyle(
        fontFamily = Commissioner,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    )
    val caption = TextStyle(
        fontFamily = Commissioner,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
    )
    val micro = TextStyle(
        fontFamily = Commissioner,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
    )
    val mono = TextStyle(
        fontFamily = MonoFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
    )
    val time = TextStyle(
        fontFamily = Commissioner,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum",
    )
}

private val BTypography = Typography(
    displayLarge = BType.display,
    displayMedium = BType.h1,
    displaySmall = BType.h2,
    headlineLarge = BType.h1,
    headlineMedium = BType.h2,
    headlineSmall = BType.title,
    titleLarge = BType.title,
    titleMedium = BType.title,
    titleSmall = BType.bodyStrong,
    bodyLarge = BType.body,
    bodyMedium = BType.small,
    bodySmall = BType.caption,
    labelLarge = BType.small,
    labelMedium = BType.caption,
    labelSmall = BType.micro,
)

private val BShapes = Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(2.dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape(2.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(4.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(4.dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(4.dp),
)

@Composable
fun OpenPinTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkBColors else LightBColors
    val material = if (darkTheme) {
        darkColorScheme(
            primary = colors.red,
            onPrimary = colors.onRed,
            secondary = colors.blue,
            background = colors.paper,
            onBackground = colors.ink,
            surface = colors.surface,
            onSurface = colors.ink,
            surfaceVariant = colors.paper,
            onSurfaceVariant = colors.muted,
            outline = colors.line,
            error = colors.red,
        )
    } else {
        lightColorScheme(
            primary = colors.red,
            onPrimary = colors.onRed,
            secondary = colors.blue,
            background = colors.paper,
            onBackground = colors.ink,
            surface = colors.surface,
            onSurface = colors.ink,
            surfaceVariant = colors.paper,
            onSurfaceVariant = colors.muted,
            outline = colors.line,
            error = colors.red,
        )
    }
    CompositionLocalProvider(LocalBColors provides colors) {
        MaterialTheme(
            colorScheme = material,
            typography = BTypography,
            shapes = BShapes,
            content = content,
        )
    }
}
