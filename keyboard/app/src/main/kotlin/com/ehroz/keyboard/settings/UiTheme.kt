package com.ehroz.keyboard.settings

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.ehroz.keyboard.data.ThemeMode

private val Accent = Color(0xFF2F62E0)

private val LightColors = lightColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    background = Color(0xFFF5F7FA),
    onBackground = Color(0xFF111111),
    surface = Color.White,
    onSurface = Color(0xFF111111),
    surfaceVariant = Color(0xFFECEFF3),
    onSurfaceVariant = Color(0xFF4B5563),
    outline = Color(0xFFD2D8E0),
)

private val DarkColors = darkColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    background = Color(0xFF121417),
    onBackground = Color(0xFFF2F2F2),
    surface = Color(0xFF1E2126),
    onSurface = Color(0xFFF2F2F2),
    surfaceVariant = Color(0xFF2B2F36),
    onSurfaceVariant = Color(0xFFB5BDC8),
    outline = Color(0xFF33373D),
)

@Composable
fun TezTheme(themeMode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        content = content,
    )
}
