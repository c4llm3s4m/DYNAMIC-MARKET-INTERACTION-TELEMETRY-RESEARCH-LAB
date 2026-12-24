package com.siam.dmiatrl.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DmiatrlDarkScheme = darkColorScheme(
    primary = AccentCyan,
    onPrimary = Color(0xFF04131D),
    primaryContainer = Color(0xFF0C344D),
    onPrimaryContainer = AccentCyan,
    secondary = BullGreen,
    onSecondary = Color(0xFF032116),
    error = BearRed,
    onError = Color.White,
    background = DarkBg,
    onBackground = DarkTextPrimary,
    surface = DarkSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkSurfaceRaised,
    onSurfaceVariant = DarkTextSecondary,
    outline = DarkBorder
)

private val DmiatrlLightScheme = lightColorScheme(
    primary = AccentCyanLight,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Color(0xFF075985),
    secondary = Color(0xFF089981),
    onSecondary = Color.White,
    error = Color(0xFFE11D48),
    onError = Color.White,
    background = LightBg,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceRaised,
    onSurfaceVariant = LightTextSecondary,
    outline = LightBorder
)

@Composable
fun DMIATRLTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DmiatrlDarkScheme else DmiatrlLightScheme,
        typography = Typography,
        content = content
    )
}
