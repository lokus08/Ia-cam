package com.acopioscan.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object AcopioColors {
    val Obsidian = Color(0xFF0A0F18)
    val SlateSurface = Color(0xFF131C2B)
    val SlateCard = Color(0xFF1B2638)
    val SolarAmber = Color(0xFFFFB300)
    val SolarAmberDark = Color(0xFFC67C00)
    val TechCyan = Color(0xFF00E5FF)
    val SignalEmerald = Color(0xFF00E676)
    val AlertRed = Color(0xFFFF5252)
    val TextLight = Color(0xFFF1F5F9)
    val TextMuted = Color(0xFF94A3B8)
    val DaylightBg = Color(0xFFF6F8FB)
    val DaylightCard = Color(0xFFFFFFFF)
    val DaylightInk = Color(0xFF0B1422)
}

private val IndustrialDarkScheme = darkColorScheme(
    primary = AcopioColors.SolarAmber,
    onPrimary = AcopioColors.Obsidian,
    secondary = AcopioColors.TechCyan,
    onSecondary = AcopioColors.Obsidian,
    tertiary = AcopioColors.SignalEmerald,
    onTertiary = AcopioColors.Obsidian,
    background = AcopioColors.Obsidian,
    onBackground = AcopioColors.TextLight,
    surface = AcopioColors.SlateSurface,
    onSurface = AcopioColors.TextLight,
    surfaceVariant = AcopioColors.SlateCard,
    onSurfaceVariant = AcopioColors.TextMuted,
    error = AcopioColors.AlertRed,
    onError = Color.White,
)

// High-contrast daylight scheme for direct sun readability on job sites
private val SolarDaylightScheme = lightColorScheme(
    primary = Color(0xFFB45309),
    onPrimary = Color.White,
    secondary = Color(0xFF0369A1),
    onSecondary = Color.White,
    tertiary = Color(0xFF047857),
    onTertiary = Color.White,
    background = AcopioColors.DaylightBg,
    onBackground = AcopioColors.DaylightInk,
    surface = AcopioColors.DaylightCard,
    onSurface = AcopioColors.DaylightInk,
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF334155),
    error = Color(0xFFB91C1C),
    onError = Color.White,
)

private val AcopioTypography = Typography(
    headlineMedium = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleLarge = TextStyle(fontSize = 19.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    bodyMedium = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold),
)

@Composable
fun AcopioScanTheme(
    solarDaylightMode: Boolean = false,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (solarDaylightMode) SolarDaylightScheme else IndustrialDarkScheme,
        typography = AcopioTypography,
        content = content,
    )
}
