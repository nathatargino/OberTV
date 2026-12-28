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
 * Sistema visual 10-foot (distância de sofá) para Android TV.
 * Hierarquia por camadas tonais em grafite profundo + acento slate-blue controlado (#46638A).
 * Sem bordas pesadas, sem gradientes neon/roxo, sem emojis.
 */
object OberTvColors {
    // Camadas tonais (Canvas -> Superfície -> Elevado -> Interativo)
    val Canvas = Color(0xFF090C10)
    val CanvasAmbient = Color(0xFF101722)
    val Surface = Color(0xFF12171F)
    val SurfaceElevated = Color(0xFF1A222E)
    val SurfaceInteractive = Color(0xFF212B3A)
    val SurfaceMuted = Color(0xFF0E131A)

    // Hairlines sutis (luminância em vez de bordas cinza pesadas)
    val Hairline = Color(0x14FFFFFF) // 8% branco
    val HairlineSubtle = Color(0x0AFFFFFF) // 4% branco
    val FocusRing = Color(0xFFEAF1FA)

    // Acento slate-blue controlado
    val Accent = Color(0xFF46638A)
    val AccentBright = Color(0xFF5C7EAA)
    val AccentTint = Color(0x2946638A) // 16% slate-blue
    val AccentSoft = Color(0xFF8FB0D8)

    // Tipografia de alto contraste
    val TextPrimary = Color(0xFFF2F5F9)
    val TextSecondary = Color(0xFF9AA7B8)
    val TextMuted = Color(0xFF647387)

    // Estados semânticos sóbrios
    val StatusConnected = Color(0xFF3FA37A)
    val StatusConnectedTint = Color(0x243FA37A)
    val StatusWarning = Color(0xFFD19A45)
    val StatusWarningTint = Color(0x24D19A45)
    val StatusDanger = Color(0xFFC95555)
    val StatusDangerSurface = Color(0xFF3A1E22)
    val StatusDangerFocused = Color(0xFFB8454A)
    val StatusIdle = Color(0xFF536071)
}

private val OberTvColorScheme = darkColorScheme(
    primary = OberTvColors.Accent,
    onPrimary = OberTvColors.TextPrimary,
    secondary = OberTvColors.AccentBright,
    background = OberTvColors.Canvas,
    onBackground = OberTvColors.TextPrimary,
    surface = OberTvColors.Surface,
    onSurface = OberTvColors.TextPrimary,
    surfaceVariant = OberTvColors.SurfaceElevated,
    onSurfaceVariant = OberTvColors.TextSecondary,
    outline = OberTvColors.Hairline,
    error = OberTvColors.StatusDanger,
)

object OberTvType {
    val DisplayIp = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 34.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.5).sp,
        fontFeatureSettings = "tnum",
        color = OberTvColors.TextPrimary,
    )

    val HeroTitle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.3).sp,
        color = OberTvColors.TextPrimary,
    )

    val BrandTitle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.2).sp,
        color = OberTvColors.TextPrimary,
    )

    val SectionTitle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
        color = OberTvColors.TextPrimary,
    )

    val Body = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = OberTvColors.TextSecondary,
    )

    val Caption = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp,
        color = OberTvColors.TextMuted,
    )

    val MetricValue = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 22.sp,
        fontFeatureSettings = "tnum",
        color = OberTvColors.TextPrimary,
    )
}

private val OberTvMaterialTypography = Typography(
    headlineMedium = OberTvType.HeroTitle,
    titleMedium = OberTvType.SectionTitle,
    bodyMedium = OberTvType.Body,
    labelMedium = OberTvType.Caption,
)

@Composable
fun OberTvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = OberTvColorScheme,
        typography = OberTvMaterialTypography,
        content = content,
    )
}
