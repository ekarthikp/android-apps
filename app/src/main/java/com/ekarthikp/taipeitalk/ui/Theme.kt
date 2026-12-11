package com.ekarthikp.taipeitalk.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.ekarthikp.taipeitalk.R

val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_regular, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
    Font(R.font.inter_bold, FontWeight.ExtraBold),
)

val Baloo = FontFamily(
    Font(R.font.baloo_bold, FontWeight.Normal),
    Font(R.font.baloo_bold, FontWeight.Medium),
    Font(R.font.baloo_bold, FontWeight.SemiBold),
    Font(R.font.baloo_bold, FontWeight.Bold),
    Font(R.font.baloo_extrabold, FontWeight.ExtraBold),
    Font(R.font.baloo_extrabold, FontWeight.Black),
)

/** Brand palette: saturated colours with a darker "lip" for the 3D press effect. */
object Brand {
    val Red = Color(0xFFFF4B4B)
    val RedLip = Color(0xFFEA2B2B)
    val Lantern = Color(0xFFE8453C)
    val LanternLip = Color(0xFFB8302A)
    val Green = Color(0xFF58CC02)
    val GreenLip = Color(0xFF58A700)
    val Blue = Color(0xFF1CB0F6)
    val BlueLip = Color(0xFF1899D6)
    val Gold = Color(0xFFFFC800)
    val GoldLip = Color(0xFFE5A800)
    val Orange = Color(0xFFFF9600)
    val Purple = Color(0xFFCE82FF)
    val PurpleLip = Color(0xFFA568CC)
    val Teal = Color(0xFF00CD9C)
    val Ink = Color(0xFF3C3C3C)
    val Wolf = Color(0xFF777777)
    val Swan = Color(0xFFE5E5E5)
    val Polar = Color(0xFFF7F7F7)

    val Good = Color(0xFF58A700)
    val GoodBg = Color(0xFFD7FFB8)
    val Bad = Color(0xFFEA2B2B)
    val BadBg = Color(0xFFFFDFE0)
    val SelBg = Color(0xFFDDF4FF)
    val SelBorder = Color(0xFF84D8FF)

    val Jade = Color(0xFF00A884)
    val Mango = Color(0xFFFFB020)
    val Cream = Color(0xFFFFFFFF)
    val Family = Color(0xFFE85D9E)
    val Taipei = Color(0xFF1C8FE0)
    val Basics = Color(0xFF00A884)
}

/** Extra colours that differ between light and dark mode. */
@Immutable
data class Palette(
    val card: Color,
    val cardBorder: Color,
    val muted: Color,
    val text: Color,
    val subtle: Color,
    val dark: Boolean,
)

private val LightPalette = Palette(card = Color.White, cardBorder = Brand.Swan, muted = Brand.Polar, text = Brand.Ink, subtle = Brand.Wolf, dark = false)
private val DarkPalette = Palette(
    card = Color(0xFF1F2D33), cardBorder = Color(0xFF37464F), muted = Color(0xFF1A262C), text = Color(0xFFF1F7FB),
    subtle = Color(0xFFA6B4BC), dark = true,
)

val LocalPalette = staticCompositionLocalOf { LightPalette }

private val LightColors = lightColorScheme(
    primary = Brand.BlueLip,
    onPrimary = Color.White,
    primaryContainer = Brand.SelBg,
    onPrimaryContainer = Color(0xFF00344F),
    inversePrimary = Brand.SelBorder,
    secondary = Brand.Green,
    onSecondary = Color.White,
    secondaryContainer = Brand.GoodBg,
    onSecondaryContainer = Color(0xFF1E3B00),
    tertiary = Brand.Lantern,
    onTertiary = Color.White,
    tertiaryContainer = Brand.SelBg,
    onTertiaryContainer = Color(0xFF00344F),
    background = Color.White,
    onBackground = Brand.Ink,
    surface = Color.White,
    onSurface = Brand.Ink,
    surfaceVariant = Brand.Polar,
    onSurfaceVariant = Brand.Wolf,
    surfaceTint = Color.White,
    inverseSurface = Color(0xFF2B2B2B),
    inverseOnSurface = Color(0xFFF2F2F2),
    outline = Color(0xFFAFAFAF),
    outlineVariant = Brand.Swan,
    surfaceBright = Color.White,
    surfaceDim = Color(0xFFE8E8E8),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFBFBFB),
    surfaceContainer = Brand.Polar,
    surfaceContainerHigh = Color(0xFFF3F4F5),
    surfaceContainerHighest = Color(0xFFEFF1F3),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF49C0F8),
    onPrimary = Color(0xFF00283D),
    primaryContainer = Color(0xFF0E3A52),
    onPrimaryContainer = Color(0xFFDDF4FF),
    inversePrimary = Brand.BlueLip,
    secondary = Brand.Green,
    onSecondary = Color(0xFF0F2400),
    secondaryContainer = Color(0xFF203A10),
    onSecondaryContainer = Color(0xFFD7FFB8),
    tertiary = Color(0xFFFF7A6E),
    onTertiary = Color(0xFF3A0703),
    tertiaryContainer = Color(0xFF0E3A52),
    onTertiaryContainer = Color(0xFFDDF4FF),
    background = Color(0xFF131F24),
    onBackground = Color(0xFFF1F7FB),
    surface = Color(0xFF131F24),
    onSurface = Color(0xFFF1F7FB),
    surfaceVariant = Color(0xFF1F2D33),
    onSurfaceVariant = Color(0xFFA6B4BC),
    surfaceTint = Color(0xFF131F24),
    inverseSurface = Color(0xFFF1F7FB),
    inverseOnSurface = Color(0xFF131F24),
    outline = Color(0xFF5B6B73),
    outlineVariant = Color(0xFF37464F),
    surfaceBright = Color(0xFF2A3A41),
    surfaceDim = Color(0xFF0E181D),
    surfaceContainerLowest = Color(0xFF0E181D),
    surfaceContainerLow = Color(0xFF16232A),
    surfaceContainer = Color(0xFF1A272E),
    surfaceContainerHigh = Color(0xFF1F2D33),
    surfaceContainerHighest = Color(0xFF263840),
)

private val AppTypography = Typography().let { t ->
    t.copy(
        displaySmall = t.displaySmall.copy(fontFamily = Baloo, fontWeight = FontWeight.ExtraBold),
        headlineLarge = t.headlineLarge.copy(fontFamily = Baloo, fontWeight = FontWeight.ExtraBold),
        headlineMedium = t.headlineMedium.copy(fontFamily = Baloo, fontWeight = FontWeight.ExtraBold, fontSize = 30.sp, lineHeight = 36.sp),
        headlineSmall = t.headlineSmall.copy(fontFamily = Baloo, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp, lineHeight = 30.sp),
        titleLarge = t.titleLarge.copy(fontFamily = Baloo, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp),
        titleMedium = t.titleMedium.copy(fontFamily = Baloo, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 24.sp),
        titleSmall = t.titleSmall.copy(fontFamily = Baloo, fontWeight = FontWeight.Bold, fontSize = 16.sp),
        bodyLarge = t.bodyLarge.copy(fontFamily = Inter),
        bodyMedium = t.bodyMedium.copy(fontFamily = Inter, lineHeight = 21.sp),
        bodySmall = t.bodySmall.copy(fontFamily = Inter, lineHeight = 18.sp),
        labelLarge = t.labelLarge.copy(fontFamily = Inter, fontWeight = FontWeight.Bold),
        labelMedium = t.labelMedium.copy(fontFamily = Inter, fontWeight = FontWeight.SemiBold),
        labelSmall = t.labelSmall.copy(fontFamily = Inter, fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    androidx.compose.runtime.CompositionLocalProvider(LocalPalette provides if (dark) DarkPalette else LightPalette) {
        MaterialTheme(
            colorScheme = if (dark) DarkColors else LightColors,
            typography = AppTypography,
            content = content,
        )
    }
}

object ToneColors {
    private val light = listOf(Color(0xFF888888), Color(0xFFE5433A), Color(0xFFF08A00), Color(0xFF2FA845), Color(0xFF1C7FE0), Color(0xFF8E8E8E))
    private val dark = listOf(Color(0xFFAAAAAA), Color(0xFFFF7B72), Color(0xFFFFB347), Color(0xFF6BD68A), Color(0xFF79B8FF), Color(0xFFB0B0B0))

    @Composable
    fun of(tone: Int): Color = (if (isSystemInDarkTheme()) dark else light).getOrElse(tone) { light[0] }
}

val BigChinese = TextStyle(fontSize = 38.sp, fontWeight = FontWeight.Medium)
