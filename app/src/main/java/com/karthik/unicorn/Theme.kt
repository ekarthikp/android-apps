package com.karthik.unicorn

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp

/** Index 0 (Slate) is the quiet default; the rest are there for people who want colour. */
val Accents: List<Color> = listOf(
    Color(0xFF7C8CA3), Color(0xFF3B82F6), Color(0xFF8B5CF6), Color(0xFF0FA48F),
    Color(0xFFF97316), Color(0xFF22C55E), Color(0xFFEC4899), Color(0xFFEF4444),
)
val AccentNames: List<String> = listOf("Slate", "Blue", "Violet", "Teal", "Orange", "Green", "Pink", "Red")

/** Colours for file tags; index is what Store.tags stores. */
val TagColors: List<Color> = listOf(
    Color(0xFFEF4444), Color(0xFFF59E0B), Color(0xFFEAB308), Color(0xFF22C55E),
    Color(0xFF3B82F6), Color(0xFF8B5CF6), Color(0xFF9CA3AF),
)
val TagNames: List<String> = listOf("Red", "Orange", "Yellow", "Green", "Blue", "Purple", "Grey")

/** Extra theme values. bar/onBar are the top app bar colours (status bar icons are always light). */
data class Extra(val dark: Boolean, val bar: Color, val onBar: Color, val accent: Color)

val LocalExtra = staticCompositionLocalOf { Extra(true, Color(0xFF141922), Color.White, Accents[0]) }

private fun vividKindColor(kind: FileKind): Color = when (kind) {
    FileKind.FOLDER -> Color(0xFFFFB300)
    FileKind.IMAGE -> Color(0xFF26A69A)
    FileKind.VIDEO -> Color(0xFFEF5350)
    FileKind.AUDIO -> Color(0xFFAB47BC)
    FileKind.PDF -> Color(0xFFE53935)
    FileKind.DOC -> Color(0xFF42A5F5)
    FileKind.SHEET -> Color(0xFF43A047)
    FileKind.SLIDE -> Color(0xFFFB8C00)
    FileKind.TEXT -> Color(0xFF78909C)
    FileKind.CODE -> Color(0xFF5C6BC0)
    FileKind.WEB -> Color(0xFF29B6F6)
    FileKind.APK -> Color(0xFF7CB342)
    FileKind.ARCHIVE -> Color(0xFF8D6E63)
    FileKind.MODEL -> Color(0xFFEC4899)
    FileKind.OTHER -> Color(0xFF90A4AE)
}

private val QuietGrey = Color(0xFF8793A6)

/**
 * Colour for a file kind. By default the app is deliberately plain: folders take the accent and every
 * other kind is grey with only a hint of its hue (enough to tell areas apart in the storage map).
 * With Store.settings.colorful each kind gets its own strong colour.
 */
fun kindColor(kind: FileKind): Color {
    val s = Store.settings
    if (s.colorful) return vividKindColor(kind)
    if (kind == FileKind.FOLDER) return Accents[s.accent.coerceIn(0, Accents.lastIndex)]
    return lerp(vividKindColor(kind), QuietGrey, 0.74f)
}

/** A tile or badge colour: the given colour in colourful mode, a neutral grey otherwise. */
fun quiet(color: Color): Color = if (Store.settings.colorful) color else QuietGrey

@Composable
fun UnicornTheme(mode: ThemeMode, accentIndex: Int, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
    }
    val idx = accentIndex.coerceIn(0, Accents.lastIndex)
    // Slate is darker on light backgrounds so text in the accent stays readable.
    val a = if (idx == 0 && !dark) Color(0xFF56657A) else Accents[idx]
    val black = mode == ThemeMode.AMOLED
    val scheme = if (dark) {
        val bg = if (black) Color(0xFF000000) else Color(0xFF0D1016)
        val surface = if (black) Color(0xFF0A0A0C) else Color(0xFF141922)
        val high = if (black) Color(0xFF141418) else Color(0xFF1C2330)
        val highest = if (black) Color(0xFF1C1C22) else Color(0xFF26303F)
        darkColorScheme(
            primary = a, onPrimary = Color.White,
            primaryContainer = a.copy(alpha = 0.22f).compositeOver(surface), onPrimaryContainer = Color(0xFFE6E9F0),
            secondary = a, onSecondary = Color.White,
            secondaryContainer = a.copy(alpha = 0.18f).compositeOver(surface), onSecondaryContainer = Color(0xFFE6E9F0),
            tertiary = Color(0xFFB8C2D1), onTertiary = Color(0xFF141922),
            tertiaryContainer = Color(0xFF26303F), onTertiaryContainer = Color(0xFFE6E9F0),
            background = bg, onBackground = Color(0xFFE6E9F0),
            surface = surface, onSurface = Color(0xFFE6E9F0),
            surfaceVariant = high, onSurfaceVariant = Color(0xFF9AA4B5),
            surfaceContainerLowest = bg, surfaceContainerLow = surface, surfaceContainer = surface,
            surfaceContainerHigh = high, surfaceContainerHighest = highest,
            outline = Color(0xFF465064), outlineVariant = Color(0xFF2A3342),
            error = Color(0xFFFF6B6B), onError = Color(0xFF2B0000),
            errorContainer = Color(0xFF4A1414), onErrorContainer = Color(0xFFFFDAD6),
            inverseSurface = Color(0xFFE6E9F0), inverseOnSurface = Color(0xFF141922),
            scrim = Color.Black,
        )
    } else {
        lightColorScheme(
            primary = a, onPrimary = Color.White,
            primaryContainer = a.copy(alpha = 0.14f).compositeOver(Color.White), onPrimaryContainer = Color(0xFF14102B),
            secondary = a, onSecondary = Color.White,
            secondaryContainer = a.copy(alpha = 0.12f).compositeOver(Color.White), onSecondaryContainer = Color(0xFF14102B),
            tertiary = Color(0xFF56657A), onTertiary = Color.White,
            tertiaryContainer = Color(0xFFE6E9F0), onTertiaryContainer = Color(0xFF12151C),
            background = Color(0xFFF3F4F8), onBackground = Color(0xFF12151C),
            surface = Color.White, onSurface = Color(0xFF12151C),
            surfaceVariant = Color(0xFFE7EAF1), onSurfaceVariant = Color(0xFF5A6474),
            surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White, surfaceContainer = Color.White,
            surfaceContainerHigh = Color(0xFFF0F2F7), surfaceContainerHighest = Color(0xFFE6E9F0),
            outline = Color(0xFFB4BCC9), outlineVariant = Color(0xFFDCE1E9),
            error = Color(0xFFD32F2F), onError = Color.White,
            errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
            inverseSurface = Color(0xFF1C2330), inverseOnSurface = Color(0xFFE6E9F0),
            scrim = Color.Black,
        )
    }
    val extra = Extra(
        dark = dark,
        bar = if (dark) scheme.surface else a,
        onBar = Color.White,
        accent = a,
    )
    CompositionLocalProvider(LocalExtra provides extra) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
