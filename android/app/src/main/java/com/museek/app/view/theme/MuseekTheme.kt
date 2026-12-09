package com.museek.app.view.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.museek.app.model.ThemeMode

private val DarkPalette = darkColorScheme(
    primary = Color(0xFFFB375F),
    onPrimary = Color.White,
    secondary = Color(0xFF34D399),
    background = Color(0xFF0B0E14),
    surface = Color(0xFF141923),
    surfaceVariant = Color(0xFF1C2331),
    onBackground = Color(0xFFF1F5F9),
    onSurface = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF94A3B8)
)

private val LightPalette = lightColorScheme(
    primary = Color(0xFFD91B42),
    onPrimary = Color.White,
    secondary = Color(0xFF0F9D58),
    background = Color(0xFFF6F7FB),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFEEF1F7),
    onBackground = Color(0xFF0F172A),
    onSurface = Color(0xFF0F172A),
    onSurfaceVariant = Color(0xFF526075)
)

@Composable
fun MuseekTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (isDark) DarkPalette else LightPalette,
        content = content
    )
}
