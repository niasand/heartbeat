package com.heartratemonitor.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val LightColors = lightColorScheme(
    primary = AppColors.Primary,
    secondary = AppColors.Secondary,
    error = AppColors.Error,
    background = Color(0xFFFFFBFE),
    surface = Color(0xFFFFFBFE),
)

private val DarkColors = darkColorScheme(
    primary = AppColors.Primary,
    secondary = AppColors.Secondary,
    error = AppColors.Error,
    background = Color(0xFF1C1B1F),
    surface = Color(0xFF1C1B1F),
)

@Composable
fun HeartRateMonitorTheme(
    themeColor: String = AppColors.Primary.toColorString(),
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    darkTheme: Boolean = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    },
    content: @Composable () -> Unit
) {
    val accent = parseColorFromHex(themeColor)
    val colorScheme = remember(accent, darkTheme) {
        deriveColorScheme(accent, darkTheme)
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}

internal fun deriveColorScheme(accent: Color, darkTheme: Boolean) = if (darkTheme) {
    val primary = accent.shiftLightness(0.18f)
    val secondary = accent.rotateHue(28f).shiftLightness(0.12f)
    val tertiary = accent.rotateHue(-32f).shiftLightness(0.10f)
    DarkColors.copy(
        primary = primary,
        onPrimary = contrastingOn(primary),
        primaryContainer = accent.darken(0.35f),
        onPrimaryContainer = Color(0xFFF6EDFF),
        secondary = secondary,
        onSecondary = contrastingOn(secondary),
        secondaryContainer = secondary.darken(0.45f),
        onSecondaryContainer = Color(0xFFE8FBF8),
        tertiary = tertiary,
        onTertiary = contrastingOn(tertiary),
        tertiaryContainer = tertiary.darken(0.45f),
        onTertiaryContainer = Color(0xFFFFF1F4)
    )
} else {
    val primary = accent
    val secondary = accent.rotateHue(28f).shiftLightness(-0.04f)
    val tertiary = accent.rotateHue(-32f)
    LightColors.copy(
        primary = primary,
        onPrimary = contrastingOn(primary),
        primaryContainer = accent.lighten(0.72f),
        onPrimaryContainer = accent.darken(0.45f),
        secondary = secondary,
        onSecondary = contrastingOn(secondary),
        secondaryContainer = secondary.lighten(0.74f),
        onSecondaryContainer = secondary.darken(0.42f),
        tertiary = tertiary,
        onTertiary = contrastingOn(tertiary),
        tertiaryContainer = tertiary.lighten(0.76f),
        onTertiaryContainer = tertiary.darken(0.42f)
    )
}

private fun contrastingOn(color: Color): Color =
    if (color.luminance() > 0.45f) Color(0xFF1C1B1F) else Color.White

private fun Color.shiftLightness(delta: Float): Color {
    val hsl = toHsl()
    hsl[2] = (hsl[2] + delta).coerceIn(0.08f, 0.92f)
    return fromHsl(hsl[0], hsl[1], hsl[2], alpha)
}

private fun Color.lighten(amount: Float): Color = shiftLightness(amount * (1f - toHsl()[2]))

private fun Color.darken(amount: Float): Color = shiftLightness(-amount * toHsl()[2])

private fun Color.rotateHue(degrees: Float): Color {
    val hsl = toHsl()
    val hue = (hsl[0] + degrees + 360f) % 360f
    return fromHsl(hue, hsl[1].coerceAtLeast(0.35f), hsl[2], alpha)
}

private fun Color.toHsl(): FloatArray {
    val r = red
    val g = green
    val b = blue
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val lightness = (max + min) / 2f
    val delta = max - min
    val saturation = if (delta == 0f) 0f else delta / (1f - kotlin.math.abs(2f * lightness - 1f))
    val hue = when {
        delta == 0f -> 0f
        max == r -> 60f * (((g - b) / delta) % 6f)
        max == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    return floatArrayOf(hue, saturation.coerceIn(0f, 1f), lightness.coerceIn(0f, 1f))
}

private fun fromHsl(hue: Float, saturation: Float, lightness: Float, alpha: Float): Color {
    val c = (1f - kotlin.math.abs(2f * lightness - 1f)) * saturation
    val x = c * (1f - kotlin.math.abs((hue / 60f) % 2f - 1f))
    val m = lightness - c / 2f
    val (r, g, b) = when {
        hue < 60f -> Triple(c, x, 0f)
        hue < 120f -> Triple(x, c, 0f)
        hue < 180f -> Triple(0f, c, x)
        hue < 240f -> Triple(0f, x, c)
        hue < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(r + m, g + m, b + m, alpha)
}

fun Color.toColorString(): String {
    return String.format("#%08X", this.toArgb())
}

fun parseColorFromHex(hexColor: String): Color {
    return try {
        Color(android.graphics.Color.parseColor(hexColor))
    } catch (e: Exception) {
        AppColors.Primary
    }
}
