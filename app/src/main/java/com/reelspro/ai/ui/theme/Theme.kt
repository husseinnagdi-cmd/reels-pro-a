package com.reelspro.ai.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

object RpColors {
    val Black = Color(0xFF000000)
    val Surface = Color(0xFF0E0B16)
    val SurfaceHigh = Color(0xFF181325)
    val SurfaceHighest = Color(0xFF221B33)
    val Purple = Color(0xFF8B5CF6)
    val PurpleDeep = Color(0xFF6D28D9)
    val Electric = Color(0xFF22D3EE)
    val Magenta = Color(0xFFE879F9)
    val TextPrimary = Color(0xFFF5F3FF)
    val TextSecondary = Color(0xFFB8B0D0)
    val Outline = Color(0xFF3A3150)
    val Error = Color(0xFFFF6B81)

    val brandGradient: Brush
        get() = Brush.linearGradient(listOf(PurpleDeep, Purple, Electric))
}

private val ReelsColorScheme = darkColorScheme(
    primary = RpColors.Purple,
    onPrimary = Color.White,
    primaryContainer = RpColors.PurpleDeep,
    onPrimaryContainer = Color.White,
    secondary = RpColors.Electric,
    onSecondary = Color.Black,
    secondaryContainer = Color(0xFF0E3A44),
    onSecondaryContainer = RpColors.Electric,
    tertiary = RpColors.Magenta,
    onTertiary = Color.Black,
    background = RpColors.Black,
    onBackground = RpColors.TextPrimary,
    surface = RpColors.Surface,
    onSurface = RpColors.TextPrimary,
    surfaceVariant = RpColors.SurfaceHigh,
    onSurfaceVariant = RpColors.TextSecondary,
    surfaceContainerLowest = RpColors.Black,
    surfaceContainerLow = RpColors.Surface,
    surfaceContainer = RpColors.SurfaceHigh,
    surfaceContainerHigh = RpColors.SurfaceHigh,
    surfaceContainerHighest = RpColors.SurfaceHighest,
    outline = RpColors.Outline,
    outlineVariant = RpColors.Outline,
    error = RpColors.Error,
    onError = Color.Black,
)

@Composable
fun ReelsTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ReelsColorScheme, content = content)
}
