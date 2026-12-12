package com.mangazone.reader.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Design tokens from the MangaZone blueprint. */
object MZ {
    val Surface = Color(0xFF090B10)
    val SurfaceLow = Color(0xFF0E121D)
    val Container = Color(0xFF141928)
    val ContainerHigh = Color(0xFF1B2235)
    val Outline = Color(0xFF27304A)
    val Rose = Color(0xFFF43F5E)
    val Cyan = Color(0xFF22D3EE)
    val Emerald = Color(0xFF10B981)
    val Amber = Color(0xFFFCD34D)
    val Text = Color(0xFFF1F5F9)
    val Muted = Color(0xFF94A3B8)
}

fun mangaZoneColors(amoled: Boolean): ColorScheme = darkColorScheme(
    primary = MZ.Rose,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF4C0519),
    onPrimaryContainer = Color(0xFFFFE4E6),
    inversePrimary = Color(0xFFBE123C),
    secondary = MZ.Cyan,
    onSecondary = Color(0xFF062A33),
    secondaryContainer = Color(0xFF0B3440),
    onSecondaryContainer = Color(0xFFCFFAFE),
    tertiary = MZ.Emerald,
    onTertiary = Color(0xFF02281C),
    tertiaryContainer = Color(0xFF053B2B),
    onTertiaryContainer = Color(0xFFD1FAE5),
    background = if (amoled) Color.Black else MZ.Surface,
    onBackground = MZ.Text,
    surface = if (amoled) Color.Black else MZ.Surface,
    onSurface = MZ.Text,
    surfaceVariant = MZ.Container,
    onSurfaceVariant = MZ.Muted,
    surfaceTint = MZ.Rose,
    inverseSurface = MZ.Text,
    inverseOnSurface = MZ.Surface,
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF3B0D0D),
    onErrorContainer = Color(0xFFFECACA),
    outline = MZ.Outline,
    outlineVariant = Color(0xFF1E2638),
    scrim = Color.Black,
    surfaceBright = MZ.ContainerHigh,
    surfaceContainer = if (amoled) Color(0xFF0B0D13) else Color(0xFF0F121A),
    surfaceContainerHigh = MZ.Container,
    surfaceContainerHighest = MZ.ContainerHigh,
    surfaceContainerLow = if (amoled) Color(0xFF07080C) else MZ.SurfaceLow,
    surfaceContainerLowest = if (amoled) Color.Black else Color(0xFF07090F),
    surfaceDim = if (amoled) Color.Black else MZ.Surface,
)

private val base = Typography()

/** 16sp body, 22sp titles, 12sp badges. */
val MangaZoneTypography = Typography(
    displaySmall = base.displaySmall.copy(fontWeight = FontWeight.ExtraBold),
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.ExtraBold),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.ExtraBold, fontSize = 22.sp),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Bold),
    titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    bodyLarge = base.bodyLarge.copy(fontSize = 16.sp),
    bodyMedium = base.bodyMedium,
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    labelMedium = base.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
    labelSmall = base.labelSmall.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
)

val MangaZoneShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun MangaZoneTheme(amoled: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = mangaZoneColors(amoled),
        typography = MangaZoneTypography,
        shapes = MangaZoneShapes,
        content = content,
    )
}
