package com.nova.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

enum class ThemeMode { SYSTEM, LIGHT, DARK }

private val LightColors = lightColorScheme(
    primary = Color(0xFF5A50D6),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE9E5FF),
    onPrimaryContainer = Color(0xFF211A55),
    secondary = Color(0xFF286E82),
    background = Color(0xFFF7F7FC),
    onBackground = Color(0xFF191A22),
    surface = Color(0xFFFDFDFF),
    onSurface = Color(0xFF191A22),
    surfaceVariant = Color(0xFFECECF5),
    onSurfaceVariant = Color(0xFF555967),
    outlineVariant = Color(0xFFD5D6E1)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA99DFF),
    onPrimary = Color(0xFF211A55),
    primaryContainer = Color(0xFF362E70),
    onPrimaryContainer = Color(0xFFEAE6FF),
    secondary = Color(0xFF8BD5E8),
    background = Color(0xFF0E1118),
    onBackground = Color(0xFFE9EAF2),
    surface = Color(0xFF131722),
    onSurface = Color(0xFFE9EAF2),
    surfaceVariant = Color(0xFF202635),
    onSurfaceVariant = Color(0xFFBEC3D1),
    outlineVariant = Color(0xFF3B4353)
)

@Composable
fun NovaTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        content = content
    )
}
