package com.ashell.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object TerminalColors {
    val Background = Color(0xFF0B0F14)
    val Surface = Color(0xFF121B23)
    val Text = Color(0xFFD7E2EA)
    val Muted = Color(0xFF8296A8)
    val Accent = Color(0xFF5EEAD4)
    val Success = Color(0xFF5EEAD4)
    val Warning = Color(0xFFFACC15)
    val Error = Color(0xFFF87171)
    val Key = Color(0xFF1C2A35)
}

private val DarkColors = darkColorScheme(
    primary = Color(0xFF5EEAD4),
    onPrimary = Color(0xFF042F2E),
    primaryContainer = Color(0xFF134E4A),
    onPrimaryContainer = Color(0xFFCCFBF1),
    secondary = Color(0xFF93C5FD),
    onSecondary = Color(0xFF0C2A44),
    secondaryContainer = Color(0xFF1E3A52),
    onSecondaryContainer = Color(0xFFDBEAFE),
    tertiary = Color(0xFFFDE68A),
    onTertiary = Color(0xFF3B2F05),
    background = Color(0xFF0B1116),
    onBackground = Color(0xFFE6EDF3),
    surface = Color(0xFF111A21),
    onSurface = Color(0xFFE6EDF3),
    surfaceVariant = Color(0xFF18252F),
    onSurfaceVariant = Color(0xFFA8B8C5),
    outline = Color(0xFF2B3A46),
    outlineVariant = Color(0xFF23313C),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF5B1A1A),
    onErrorContainer = Color(0xFFFECACA)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF0F766E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCCFBF1),
    onPrimaryContainer = Color(0xFF042F2E),
    secondary = Color(0xFF1D4ED8),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDBEAFE),
    onSecondaryContainer = Color(0xFF172554),
    tertiary = Color(0xFF92400E),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFF4F7F7),
    onBackground = Color(0xFF102027),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF102027),
    surfaceVariant = Color(0xFFE6EFEF),
    onSurfaceVariant = Color(0xFF475B68),
    outline = Color(0xFF9DB0BC),
    outlineVariant = Color(0xFFD5E0E6),
    error = Color(0xFFB91C1C),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

private val AppTypography = Typography(
    titleLarge = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun AshellTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = AppTypography,
        content = content
    )
}
