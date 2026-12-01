package dev.yoinks.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

enum class ThemeMode(val label: String) {
    AUTO("auto"),
    LIGHT("light"),
    DARK("dark");

    fun next(): ThemeMode = when (this) {
        AUTO -> LIGHT
        LIGHT -> DARK
        DARK -> AUTO
    }

    companion object {
        fun fromStorage(value: String?): ThemeMode =
            entries.firstOrNull { it.label == value } ?: AUTO
    }
}

@Immutable
data class YoinksPalette(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val primary: Color,
    val gray: Color,
    val border: Color,
    val onButton: Color,
    val selectionAccent: Color,
)

// Exact color tokens from pablostanley/yoinks src/theme.ts + assets screenshots
val YoinksDarkPalette = YoinksPalette(
    isDark = true,
    background = Color(0xFF18181B),
    surface = Color(0xFF1F1F24),
    primary = Color(0xFFFFFFFF),
    gray = Color(0xFFA1A1AA),
    border = Color(0xFF52525B),
    onButton = Color(0xFF18181B),
    selectionAccent = Color(0xFF7AA2F7),
)

val YoinksLightPalette = YoinksPalette(
    isDark = false,
    background = Color(0xFFFFFFFF),
    surface = Color(0xFFF4F4F5),
    primary = Color(0xFF18181B),
    gray = Color(0xFF52525B),
    border = Color(0xFFA1A1AA),
    onButton = Color(0xFFFFFFFF),
    selectionAccent = Color(0xFF2563EB),
)

val LocalYoinksPalette = staticCompositionLocalOf { YoinksDarkPalette }

val YoinksMonoFamily: FontFamily = FontFamily.Monospace

private val YoinksTypography = Typography(
    bodyLarge = TextStyle(
        fontFamily = YoinksMonoFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = YoinksMonoFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = YoinksMonoFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 16.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = YoinksMonoFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = YoinksMonoFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
)

@Composable
fun YoinksTheme(
    mode: ThemeMode = ThemeMode.AUTO,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (mode) {
        ThemeMode.AUTO -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val palette = if (useDark) YoinksDarkPalette else YoinksLightPalette

    val colorScheme = if (useDark) {
        darkColorScheme(
            background = palette.background,
            surface = palette.surface,
            primary = palette.primary,
            onPrimary = palette.onButton,
            onBackground = palette.primary,
            onSurface = palette.primary,
            outline = palette.border,
        )
    } else {
        lightColorScheme(
            background = palette.background,
            surface = palette.surface,
            primary = palette.primary,
            onPrimary = palette.onButton,
            onBackground = palette.primary,
            onSurface = palette.primary,
            outline = palette.border,
        )
    }

    CompositionLocalProvider(LocalYoinksPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = YoinksTypography,
            content = content,
        )
    }
}
