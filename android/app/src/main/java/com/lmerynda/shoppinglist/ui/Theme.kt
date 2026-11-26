package com.lmerynda.shoppinglist.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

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
    // Roles Material would otherwise fill with its purple baseline (snackbars use the inverse ones).
    secondary = Color(0xFF4F6354),
    onSecondary = Color(0xFFFFFFFF),
    tertiary = Color(0xFF3B6470),
    onTertiary = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFDCE5DC),
    inverseSurface = Color(0xFF2E312E),
    inverseOnSurface = Color(0xFFEFF1ED),
    inversePrimary = Color(0xFF9BD5AD),
    surfaceTint = Color(0xFF356A4D),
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
    // Dark text on the pale dark-theme error: white on it was about 1.9:1.
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    secondary = Color(0xFFB6CCB9),
    onSecondary = Color(0xFF213527),
    tertiary = Color(0xFFA3CDDA),
    onTertiary = Color(0xFF033640),
    surfaceVariant = Color(0xFF414942),
    inverseSurface = Color(0xFFE1E3DF),
    inverseOnSurface = Color(0xFF2E312E),
    inversePrimary = Color(0xFF356A4D),
    surfaceTint = Color(0xFF9BD5AD),
)

/**
 * One type scale for the app. Material's default tracking (0.5sp on body text) read loose; dialog titles are bold like
 * every other title.
 */
private val AppTypography = Typography().let { base ->
    base.copy(
        headlineMedium = base.headlineMedium.copy(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.sp),
        headlineSmall = base.headlineSmall.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.sp),
        titleLarge = base.titleLarge.copy(fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.sp),
        titleMedium = base.titleMedium.copy(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.1.sp),
        bodyLarge = base.bodyLarge.copy(fontSize = 16.sp, lineHeight = 22.sp, letterSpacing = 0.15.sp),
        bodyMedium = base.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.15.sp),
        bodySmall = base.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.2.sp),
        labelLarge = base.labelLarge.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.1.sp),
    )
}

@Composable
fun GroceriesTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = AppTypography, content = content)
}

