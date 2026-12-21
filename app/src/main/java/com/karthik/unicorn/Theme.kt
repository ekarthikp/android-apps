package com.karthik.unicorn

// check:allow copy

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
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
        lineBreak = LineBreak.Heading, // two even lines instead of one long one and a single word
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

/** Font resources; 0 stands for the phone's own font. */
data class EditorFaces(val regular: Int, val bold: Int, val title: Int)

private val LocalThemed = staticCompositionLocalOf { false }

/** One font file per weight: see tools/design/static_fonts.py for why these are not variable fonts. */
object Fonts {
    private fun f(res: Int, weight: Int) = Font(res, FontWeight(weight))

    private val gabarito = FontFamily(f(R.font.gabarito_700, 700), f(R.font.gabarito_800, 800))
    private val atkinson = FontFamily(f(R.font.atkinson_400, 400), f(R.font.atkinson_500, 500), f(R.font.atkinson_600, 600), f(R.font.atkinson_700, 700))
    private val nunito = FontFamily(f(R.font.nunito_400, 400), f(R.font.nunito_600, 600), f(R.font.nunito_700, 700), f(R.font.nunito_800, 800))
    private val literata = FontFamily(f(R.font.literata_400, 400), f(R.font.literata_600, 600), f(R.font.literata_700, 700))
    val mono: FontFamily = FontFamily(f(R.font.jetbrains_mono_400, 400), f(R.font.jetbrains_mono_600, 600), f(R.font.jetbrains_mono_700, 700))

    fun title(f: FontChoice): FontFamily = when (f) {
        FontChoice.UNICORN -> gabarito
        FontChoice.ROUND -> nunito
        FontChoice.BOOK -> literata
        FontChoice.MONO -> mono
        FontChoice.PHONE -> FontFamily.Default
    }

    fun text(f: FontChoice): FontFamily = if (f == FontChoice.UNICORN) atkinson else title(f)

    /** Font resources for the text editor's own view: regular, bold and headings. 0 is the phone's font. */
    fun files(f: FontChoice): EditorFaces = when (f) {
        FontChoice.UNICORN -> EditorFaces(R.font.atkinson_400, R.font.atkinson_700, R.font.gabarito_700)
        FontChoice.ROUND -> EditorFaces(R.font.nunito_400, R.font.nunito_700, R.font.nunito_800)
        FontChoice.BOOK -> EditorFaces(R.font.literata_400, R.font.literata_700, R.font.literata_700)
        FontChoice.MONO -> monoFiles
        FontChoice.PHONE -> EditorFaces(0, 0, 0)
    }

    val monoFiles = EditorFaces(R.font.jetbrains_mono_400, R.font.jetbrains_mono_700, R.font.jetbrains_mono_700)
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
    LookTheme(look, content)
}

/** Everything below this wears `look`: the app's own, or one made from a song's cover. */
@Composable
fun LookTheme(look: Look, content: @Composable () -> Unit) {
    val dark = look.dark
    val prefs = look.prefs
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
        // Line height follows the letter size, so text that sets its own size keeps good spacing. All of them use em:
        // a text field's label animates from one of these to another, and Compose can't mix em with sp.
        fun own(s: TextStyle, size: Float = s.fontSize.value): TextStyle = s.copy(fontSize = size.sp, lineHeight = (s.lineHeight.value / s.fontSize.value).em, color = Color.Unspecified)
        Typography(
            displayLarge = t.displayLarge.merge(own(look.hero)), displayMedium = t.displayMedium.merge(own(look.hero)), displaySmall = t.displaySmall.merge(own(look.hero)),
            headlineLarge = t.headlineLarge.merge(own(look.screenTitle)), headlineMedium = t.headlineMedium.merge(own(look.screenTitle)),
            headlineSmall = own(look.heading, 22f), titleLarge = own(look.heading, 21f), titleMedium = own(look.subheading), titleSmall = own(look.label),
            bodyLarge = own(look.body), bodyMedium = own(look.body, 15f), bodySmall = own(look.small),
            labelLarge = own(look.label), labelMedium = own(look.tiny), labelSmall = own(look.tiny),
        )
    }
    val extra = remember(look) { Extra(dark, look.bg, look.ink, look.accent) }
    val d = LocalDensity.current
    // Inside a theme that already scaled the text, leave the scale alone.
    val nested = LocalThemed.current
    val density = remember(d.density, d.fontScale, prefs.textScale, nested) { if (nested) d else Density(d.density, d.fontScale * prefs.textScale) }
    CompositionLocalProvider(LocalLook provides look, LocalExtra provides extra, LocalDensity provides density, LocalThemed provides true) {
        MaterialTheme(colorScheme = scheme, shapes = shapes, typography = type) {
            // Icons and text that name no colour use the page's ink, inside or outside a Surface.
            CompositionLocalProvider(LocalContentColor provides look.ink, content = content)
        }
    }
}
