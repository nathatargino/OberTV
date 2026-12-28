package com.obertv.uitv.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Paleta de alto contraste para Android TV (distância de sofá) com acento slate-blue #46638A.
 * Sem gradientes roxos/neon, sem excessos visuais.
 */
object OberTvColors {
    val Background = Color(0xFF0D1117)
    val Surface = Color(0xFF151C24)
    val SurfaceElevated = Color(0xFF1C2633)
    val Border = Color(0xFF263344)
    val BorderFocused = Color(0xFF6B8DB8)

    val Accent = Color(0xFF46638A)
    val AccentFocused = Color(0xFF5A7CA8)
    val AccentSubtle = Color(0xFF1D2B3D)

    val TextPrimary = Color(0xFFEDF2F7)
    val TextSecondary = Color(0xFF9AA8B8)
    val TextMuted = Color(0xFF6E7D90)

    val StatusConnected = Color(0xFF3E8E6E)
    val StatusWarning = Color(0xFFC48A3A)
    val StatusError = Color(0xFFB84A4A)
    val StatusIdle = Color(0xFF4E5B6B)
}

private val OberTvDarkScheme = darkColorScheme(
    primary = OberTvColors.Accent,
    onPrimary = OberTvColors.TextPrimary,
    secondary = OberTvColors.AccentFocused,
    background = OberTvColors.Background,
    onBackground = OberTvColors.TextPrimary,
    surface = OberTvColors.Surface,
    onSurface = OberTvColors.TextPrimary,
    surfaceVariant = OberTvColors.SurfaceElevated,
    onSurfaceVariant = OberTvColors.TextSecondary,
    outline = OberTvColors.Border,
    error = OberTvColors.StatusError,
)

private val OberTvTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.2).sp,
        color = OberTvColors.TextPrimary,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        color = OberTvColors.TextPrimary,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        color = OberTvColors.TextSecondary,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.4.sp,
        color = OberTvColors.TextSecondary,
    ),
)

@Composable
fun OberTvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = OberTvDarkScheme,
        typography = OberTvTypography,
        content = content,
    )
}
