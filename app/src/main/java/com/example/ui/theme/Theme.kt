package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val QuickSnipColorScheme = darkColorScheme(
    primary = SnipCyan,
    onPrimary = SnipOnCyan,
    primaryContainer = SnipCyanContainer,
    onPrimaryContainer = SnipWhite,
    secondary = SnipEmerald,
    onSecondary = SnipSlate950,
    error = SnipCoral,
    onError = SnipSlate950,
    background = SnipSlate950,
    onBackground = SnipWhite,
    surface = SnipSlate900,
    onSurface = SnipWhite,
    surfaceVariant = SnipSlate800,
    onSurfaceVariant = SnipMuted,
    outline = SnipSlate700,
)

@Composable
fun QuickSnipTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = QuickSnipColorScheme,
        typography = QuickSnipTypography,
        content = content,
    )
}
