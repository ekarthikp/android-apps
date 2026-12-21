@file:OptIn(ExperimentalTextApi::class)

package com.karthik.unicorn

// check:allow copy

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** Colours for file tags; index is what Store.tags stores. */
val TagColors: List<Color> = listOf(
    Color(0xFFEF4444), Color(0xFFF59E0B), Color(0xFFEAB308), Color(0xFF22C55E),
    Color(0xFF3B82F6), Color(0xFF8B5CF6), Color(0xFF9CA3AF),
)
val TagNames: List<String> = listOf("Red", "Orange", "Yellow", "Green", "Blue", "Purple", "Grey")

/** Kept for screens written before 2.0: the top bar is now the page colour. */
data class Extra(val dark: Boolean, val bar: Color, val onBar: Color, val accent: Color)

val LocalExtra = staticCompositionLocalOf { Extra(true, Color(0xFF1A1829), Color.White, Color(0xFF7FE0D2)) }

/** The finished look: every colour, corner and text style on screen. Read it with `val look = LocalLook.current`. */
@Immutable
class Look(val c: ThemeColors, val prefs: LookPrefs) {
    val dark: Boolean = c.dark
    val bg = Color(c.bg)
    val panel = Color(c.panel)
    val raised = Color(c.raised)
    val top = Color(c.top)
    val line = Color(c.line)
    val ink = Color(c.ink)
    val mute = Color(c.mute)
    val accent = Color(c.accent)
    val onAccent = Color(c.onAccent)
    val accentSoft = Color(c.accentSoft)
    val onAccentSoft = Color(c.onAccentSoft)
    val second = Color(c.second)
    val folder = Color(c.folder)
    val folderBack = Color(c.folderBack)
    val danger = Color(c.danger)
    val onDanger = Color(c.onDanger)
    val dangerSoft = Color(c.dangerSoft)
    val onDangerSoft = Color(c.onDangerSoft)
    val good = Color(c.good)
    val warn = Color(c.warn)

    fun kind(k: FileKind): Color = Color(c.kinds[k.ordinal])

    // ---- one radius family, scaled by the Corners slider
    fun r(base: Int): Dp = (base * prefs.corners).dp
    val chip: Shape = RoundedCornerShape(r(12))
    val control: Shape = RoundedCornerShape(r(16))
    val panelShape: Shape = RoundedCornerShape(r(20))
    val dockShape: Shape = RoundedCornerShape(r(26))

    // ---- type
    private val titleFont: FontFamily = Fonts.title(prefs.font)
    val textFont: FontFamily = Fonts.text(prefs.font)
    private val tight = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

    private fun title(size: Int, weight: Int, line: Int) = TextStyle(
        fontFamily = titleFont, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp,
        letterSpacing = (-0.02).em, lineHeightStyle = tight, color = ink,
    )

    private fun text(size: Float, weight: Int, line: Int, color: Color = ink) = TextStyle(
        fontFamily = textFont, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp,
        lineHeightStyle = tight, color = color,
    )

    /** The one big number on a screen. */
    val hero = title(52, 800, 54)
    val screenTitle = title(28, 800, 32)
    val heading = title(20, 700, 25)
    val subheading = title(17, 700, 22)
    val body = text(16f, 400, 23)
    val name = text(16.5f, 400, 21)
    val label = text(15f, 600, 20)
    val small = text(13.5f, 400, 18, mute)
    val tiny = text(12f, 500, 16, mute)
    /** Sizes and counts: digits line up under each other. */
    val figures = text(14f, 400, 18, mute).copy(fontFeatureSettings = "tnum")

    val rowHeight: Dp = when (prefs.rows) { RowSize.COMPACT -> 54.dp; RowSize.COSY -> 66.dp; RowSize.ROOMY -> 78.dp }
    val rowIcon: Dp = when (prefs.rows) { RowSize.COMPACT -> 38.dp; RowSize.COSY -> 46.dp; RowSize.ROOMY -> 54.dp }
}

val LocalLook = staticCompositionLocalOf { Look(ColorEngine.build(PalettePresets[0].seed, true), LookPrefs()) }

object Fonts {
    private fun family(res: Int, vararg weights: Int): FontFamily = FontFamily(
        weights.map { w ->
            Font(resId = res, weight = FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
        },
    )

    private val gabarito by lazy { family(R.font.gabarito, 500, 700, 800) }
    private val atkinson by lazy { family(R.font.atkinson, 400, 500, 600, 700) }
    private val nunito by lazy { family(R.font.nunito, 400, 500, 600, 700, 800) }
    private val literata by lazy { family(R.font.literata, 400, 500, 600, 700, 800) }
    val mono: FontFamily by lazy { family(R.font.jetbrains_mono, 400, 500, 600, 700, 800) }

    fun title(f: FontChoice): FontFamily = when (f) {
        FontChoice.UNICORN -> gabarito
        FontChoice.ROUND -> nunito
        FontChoice.BOOK -> literata
        FontChoice.MONO -> mono
        FontChoice.PHONE -> FontFamily.Default
    }

    fun text(f: FontChoice): FontFamily = if (f == FontChoice.UNICORN) atkinson else title(f)
}

/** The colours in use, for code outside composition (thumbnails, notifications, canvas helpers). */
@Volatile
var currentTheme: ThemeColors = ColorEngine.build(PalettePresets[0].seed, true)
    private set

fun kindColor(kind: FileKind): Color = Color(currentTheme.kinds[kind.ordinal])

@Composable
fun UnicornTheme(mode: ThemeMode = Store.settings.theme, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
    }
    val prefs = LookStore.prefs
    val seed = LookStore.seed()
    val black = mode == ThemeMode.AMOLED
    val look = remember(seed, dark, black, prefs) {
        Look(ColorEngine.build(seed, dark, black, prefs.contrast, prefs.vivid), prefs)
    }
    currentTheme = look.c

    val scheme = remember(look) {
        val base = if (dark) darkColorScheme() else lightColorScheme()
        base.copy(
            primary = look.accent, onPrimary = look.onAccent,
            primaryContainer = look.accentSoft, onPrimaryContainer = look.onAccentSoft,
            inversePrimary = look.accent,
            secondary = look.accent, onSecondary = look.onAccent,
            secondaryContainer = look.accentSoft, onSecondaryContainer = look.onAccentSoft,
            tertiary = look.second, onTertiary = Color(look.c.onSecond),
            tertiaryContainer = Color(look.c.secondSoft), onTertiaryContainer = Color(look.c.onSecondSoft),
            background = look.bg, onBackground = look.ink,
            surface = look.bg, onSurface = look.ink,
            surfaceVariant = look.raised, onSurfaceVariant = look.mute,
            surfaceTint = Color.Transparent,
            surfaceBright = look.raised, surfaceDim = look.bg,
            surfaceContainerLowest = look.bg, surfaceContainerLow = look.panel,
            surfaceContainer = if (dark) look.raised else look.panel,
            surfaceContainerHigh = look.panel, surfaceContainerHighest = look.raised,
            outline = Color(ColorMath.mix(look.c.line, look.c.mute, 0.5)), outlineVariant = look.line,
            error = look.danger, onError = look.onDanger,
            errorContainer = look.dangerSoft, onErrorContainer = look.onDangerSoft,
            inverseSurface = look.ink, inverseOnSurface = look.bg,
            scrim = Color.Black,
        )
    }
    val shapes = remember(look) {
        Shapes(
            extraSmall = RoundedCornerShape(look.r(14)), small = RoundedCornerShape(look.r(12)),
            medium = RoundedCornerShape(look.r(18)), large = RoundedCornerShape(look.r(20)),
            extraLarge = RoundedCornerShape(look.r(26)),
        )
    }
    val type = remember(look) {
        val t = Typography()
        Typography(
            displayLarge = t.displayLarge.merge(look.hero), displayMedium = t.displayMedium.merge(look.hero), displaySmall = t.displaySmall.merge(look.hero),
            headlineLarge = t.headlineLarge.merge(look.screenTitle), headlineMedium = t.headlineMedium.merge(look.screenTitle),
            headlineSmall = look.heading.copy(fontSize = 22.sp, lineHeight = 27.sp, color = Color.Unspecified),
            titleLarge = look.heading.copy(fontSize = 21.sp, color = Color.Unspecified),
            titleMedium = look.subheading.copy(color = Color.Unspecified), titleSmall = look.label.copy(color = Color.Unspecified),
            bodyLarge = look.body.copy(color = Color.Unspecified),
            bodyMedium = look.body.copy(fontSize = 15.sp, lineHeight = 21.sp, color = Color.Unspecified),
            bodySmall = look.small.copy(color = Color.Unspecified),
            labelLarge = look.label.copy(color = Color.Unspecified), labelMedium = look.tiny.copy(color = Color.Unspecified), labelSmall = look.tiny.copy(color = Color.Unspecified),
        )
    }
    val extra = remember(look) { Extra(dark, look.bg, look.ink, look.accent) }
    val d = LocalDensity.current
    val density = remember(d.density, d.fontScale, prefs.textScale) { Density(d.density, d.fontScale * prefs.textScale) }
    CompositionLocalProvider(LocalLook provides look, LocalExtra provides extra, LocalDensity provides density) {
        MaterialTheme(colorScheme = scheme, shapes = shapes, typography = type, content = content)
    }
}
