package com.videosho.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val VideoShColors = darkColorScheme(
    primary = Color(0xFFB39DDB),
    onPrimary = Color(0xFF1B1035),
    primaryContainer = Color(0xFF4A3780),
    onPrimaryContainer = Color(0xFFEDE7FF),
    secondary = Color(0xFFFFAB91),
    onSecondary = Color(0xFF33120A),
    background = Color(0xFF0F0F16),
    onBackground = Color(0xFFE8E6F5),
    surface = Color(0xFF1A1A26),
    onSurface = Color(0xFFE8E6F5),
    surfaceVariant = Color(0xFF242433),
    onSurfaceVariant = Color(0xFFB9B7C9),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF49475E)
)

@Composable
fun VideoShTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = VideoShColors, content = content)
}
