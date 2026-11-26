package com.lmerynda.shoppinglist.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// The PWA's palette (src/styles.css, :root and [data-theme="dark"]).
private val Light = lightColorScheme(
    primary = Color(0xFF356A4D),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFB8F1C9),
    onPrimaryContainer = Color(0xFF082015),
    secondaryContainer = Color(0xFFD5E8D8),
    onSecondaryContainer = Color(0xFF172B1D),
    background = Color(0xFFF8FAF6),
    onBackground = Color(0xFF191C1A),
    surface = Color(0xFFF8FAF6),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F5EF),
    surfaceContainer = Color(0xFFEAF0E9),
    surfaceContainerHigh = Color(0xFFE3EBE3),
    surfaceContainerHighest = Color(0xFFDCE5DC),
    onSurface = Color(0xFF191C1A),
    onSurfaceVariant = Color(0xFF414942),
    outline = Color(0xFF717971),
    outlineVariant = Color(0xFFC1C9C1),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF9BD5AD),
    onPrimary = Color(0xFF003921),
    primaryContainer = Color(0xFF1B5136),
    onPrimaryContainer = Color(0xFFB8F1C9),
    secondaryContainer = Color(0xFF354B3A),
    onSecondaryContainer = Color(0xFFD5E8D8),
    background = Color(0xFF111412),
    onBackground = Color(0xFFE1E3DF),
    surface = Color(0xFF111412),
    surfaceContainerLowest = Color(0xFF0C0F0D),
    surfaceContainerLow = Color(0xFF191C1A),
    surfaceContainer = Color(0xFF1D211E),
    surfaceContainerHigh = Color(0xFF272B28),
    surfaceContainerHighest = Color(0xFF323632),
    onSurface = Color(0xFFE1E3DF),
    onSurfaceVariant = Color(0xFFC1C9C1),
    outline = Color(0xFF8B938B),
    outlineVariant = Color(0xFF414942),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
)

@Composable
fun GroceriesTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}
