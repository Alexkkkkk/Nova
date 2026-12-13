package com.nova.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

@Composable
fun NovaTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val scheme = if (dark) darkColorScheme(
        primary = androidx.compose.ui.graphics.Color(0xFF8AB4F8),
        background = androidx.compose.ui.graphics.Color(0xFF101418)
    ) else lightColorScheme(
        primary = androidx.compose.ui.graphics.Color(0xFF3B6FE0)
    )
    MaterialTheme(colorScheme = scheme, content = content)
}
