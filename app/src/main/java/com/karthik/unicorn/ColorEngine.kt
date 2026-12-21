package com.karthik.unicorn

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/*
 * The colour maths behind Theme Studio. Pure Kotlin (no Android), tested by ColorEngineTest.
 * Colours are 0xAARRGGBB ints. Work happens in OKLCH (lightness, chroma, hue), where equal steps look equal
 * to the eye, so any seed colour can be moved lighter or darker until text on it is readable.
 */

class Oklch(val l: Double, val c: Double, val h: Double)

object ColorMath {
    private fun lin(v: Int): Double {
        val x = v / 255.0
        return if (x <= 0.04045) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4)
    }

    private fun gam(x: Double): Double = if (x <= 0.0031308) 12.92 * x else 1.055 * x.pow(1.0 / 2.4) - 0.055

    fun toOklch(argb: Int): Oklch {
        val r = lin((argb shr 16) and 0xff)
        val g = lin((argb shr 8) and 0xff)
        val b = lin(argb and 0xff)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        val okL = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s
        val okA = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
        val okB = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
        val c = sqrt(okA * okA + okB * okB)
        var h = Math.toDegrees(atan2(okB, okA))
        if (h < 0) h += 360.0
        return Oklch(okL, c, if (c < 1e-4) 0.0 else h)
    }

    /** Linear RGB of an OKLCH colour; may be outside 0..1. */
    private fun linear(l: Double, c: Double, h: Double): DoubleArray {
        val a = c * cos(Math.toRadians(h))
        val b = c * sin(Math.toRadians(h))
        val x = l + 0.3963377774 * a + 0.2158037573 * b
        val y = l - 0.1055613458 * a - 0.0638541728 * b
        val z = l - 0.0894841775 * a - 1.2914855480 * b
        val lx = x * x * x
        val ly = y * y * y
        val lz = z * z * z
        return doubleArrayOf(
            4.0767416621 * lx - 3.3077115913 * ly + 0.2309699292 * lz,
            -1.2684380046 * lx + 2.6097574011 * ly - 0.3413193965 * lz,
            -0.0041960863 * lx - 0.7034186147 * ly + 1.7076147010 * lz,
        )
    }

    private fun inside(v: DoubleArray): Boolean = v.all { it > -0.0005 && it < 1.0005 }

    /** The nearest colour the screen can show: keeps lightness and hue, gives up chroma. */
    fun fromOklch(l: Double, c: Double, h: Double): Int {
        val ll = l.coerceIn(0.0, 1.0)
        var v = linear(ll, c, h)
        if (!inside(v)) {
            var lo = 0.0
            var hi = c
            repeat(18) {
                val mid = (lo + hi) / 2
                if (inside(linear(ll, mid, h))) lo = mid else hi = mid
            }
            v = linear(ll, lo, h)
        }
        fun b(x: Double): Int = (gam(x.coerceIn(0.0, 1.0)) * 255.0 + 0.5).toInt().coerceIn(0, 255)
        return (0xff shl 24) or (b(v[0]) shl 16) or (b(v[1]) shl 8) or b(v[2])
    }

    fun luminance(argb: Int): Double =
        0.2126 * lin((argb shr 16) and 0xff) + 0.7152 * lin((argb shr 8) and 0xff) + 0.0722 * lin(argb and 0xff)

    /** WCAG contrast ratio, 1 to 21. */
    fun contrast(a: Int, b: Int): Double {
        val x = luminance(a)
        val y = luminance(b)
        return (max(x, y) + 0.05) / (min(x, y) + 0.05)
    }

    /** `t` of b laid over a, mixed the way the eye expects. */
    fun mix(a: Int, b: Int, t: Double): Int {
        val p = toOklch(a)
        val q = toOklch(b)
        val ax = p.c * cos(Math.toRadians(p.h))
        val ay = p.c * sin(Math.toRadians(p.h))
        val bx = q.c * cos(Math.toRadians(q.h))
        val by = q.c * sin(Math.toRadians(q.h))
        val x = ax + (bx - ax) * t
        val y = ay + (by - ay) * t
        var h = Math.toDegrees(atan2(y, x))
        if (h < 0) h += 360.0
        return fromOklch(p.l + (q.l - p.l) * t, sqrt(x * x + y * y), h)
    }

    /** Moves `fg` lighter or darker (whichever way helps) until it reaches `ratio` on every background given. */
    fun readable(fg: Int, ratio: Double, vararg on: Int): Int {
        fun ok(c: Int) = on.all { contrast(c, it) >= ratio }
        if (ok(fg)) return fg
        val o = toOklch(fg)
        val up = on.map { luminance(it) }.average() < 0.2
        for (dir in intArrayOf(if (up) 1 else -1, if (up) -1 else 1)) {
            var l = o.l
            while (l in 0.0..1.0) {
                l += dir * 0.01
                // Very light or very dark colours cannot hold much chroma; fromOklch drops what does not fit.
                val c = fromOklch(l, o.c, o.h)
                if (ok(c)) return c
            }
        }
        return if (up) -0x1 else -0x1000000
    }

    /** Text colour for a filled button: a dark or light ink of the same family, whichever reads better. */
    fun inkOn(fill: Int): Int {
        val o = toOklch(fill)
        val dark = fromOklch(0.21, min(o.c, 0.05), o.h)
        val light = fromOklch(0.99, min(o.c, 0.01), o.h)
        return if (contrast(dark, fill) >= contrast(light, fill)) dark else light
    }

    fun shift(argb: Int, dl: Double, chroma: Double = 1.0): Int {
        val o = toOklch(argb)
        return fromOklch((o.l + dl).coerceIn(0.0, 1.0), o.c * chroma, o.h)
    }

    fun hueDistance(a: Double, b: Double): Double {
        val d = abs(a - b) % 360.0
        return if (d > 180) 360 - d else d
    }

    /** Turns hue `h` up to `max` degrees towards `to`, so fixed colours sit comfortably next to the accent. */
    fun towards(h: Double, to: Double, max: Double): Double {
        var d = (to - h) % 360.0
        if (d > 180) d -= 360.0
        if (d < -180) d += 360.0
        val step = d.coerceIn(-max, max) * 0.5
        return (h + step + 360.0) % 360.0
    }

    fun hex(argb: Int): String = String.format("#%06X", argb and 0xffffff)

    /** "#0C766C", "0c766c", "#fa3" to an opaque colour; null when it is not one. */
    fun parseHex(text: String): Int? {
        val t = text.trim().removePrefix("#")
        val full = when (t.length) {
            3 -> t.map { "$it$it" }.joinToString("")
            6 -> t
            else -> return null
        }
        val v = full.toIntOrNull(16) ?: return null
        return v or (0xff shl 24)
    }
}

/** What a palette is made of. Everything else on screen is worked out from these. */
data class PaletteSeed(
    /** Buttons, links and whatever is selected. */
    val accent: Int,
    /** The second voice: the horn, highlights. */
    val second: Int,
    val folder: Int,
    /** The colour of the background and panels, used very lightly. */
    val tint: Int,
    /** How much of `tint` shows: 0 plain grey, 100 strongly coloured. */
    val tintAmount: Int = 50,
) {
    /** A short code people can send each other. */
    fun code(): String = "UX-" + listOf(accent, second, folder, tint)
        .joinToString("-") { ColorMath.hex(it).removePrefix("#") } + "-" + tintAmount

    companion object {
        fun parse(code: String): PaletteSeed? {
            val at = code.uppercase().indexOf("UX-")
            if (at < 0) return null
            val p = code.substring(at + 3).trim().split('-')
            if (p.size < 5) return null
            val c = p.take(4).map { ColorMath.parseHex(it.trim()) ?: return null }
            val amount = p[4].takeWhile { it.isDigit() }.toIntOrNull() ?: return null
            return PaletteSeed(c[0], c[1], c[2], c[3], amount.coerceIn(0, 100))
        }
    }
}

/** Every colour of one finished theme. */
class ThemeColors(
    val dark: Boolean,
    val bg: Int, val panel: Int, val raised: Int, val top: Int, val line: Int,
    val ink: Int, val mute: Int,
    val accent: Int, val onAccent: Int, val accentSoft: Int, val onAccentSoft: Int,
    val second: Int, val onSecond: Int, val secondSoft: Int, val onSecondSoft: Int,
    val folder: Int, val folderBack: Int,
    val danger: Int, val onDanger: Int, val dangerSoft: Int, val onDangerSoft: Int,
    val good: Int, val warn: Int,
    /** By FileKind.ordinal. */
    val kinds: IntArray,
)

object ColorEngine {
    /** contrast: 0 soft, 1 normal, 2 high. vivid: file types keep their own colours (else they fade to grey). */
    fun build(seed: PaletteSeed, dark: Boolean, black: Boolean = false, contrast: Int = 1, vivid: Boolean = true): ThemeColors {
        val t = ColorMath.toOklch(seed.tint)
        val hue = t.h
        val c = min(t.c, 0.16) * (seed.tintAmount / 100.0)
        fun n(l: Double, chroma: Double) = ColorMath.fromOklch(l, chroma, hue)

        val bg: Int
        val panel: Int
        val raised: Int
        val top: Int
        val line: Int
        val textRatio = when (contrast) { 0 -> 4.6; 2 -> 7.2; else -> 5.0 }
        if (dark) {
            bg = if (black) (0xff shl 24) else n(0.215, c * 0.42)
            panel = if (black) n(0.185, c * 0.32) else n(0.262, c * 0.46)
            raised = if (black) n(0.245, c * 0.38) else n(0.318, c * 0.50)
            top = if (black) n(0.300, c * 0.42) else n(0.372, c * 0.52)
            line = if (black) n(0.300, c * 0.36) else n(0.360, c * 0.44)
        } else {
            bg = n(0.968, c * 0.13)
            panel = n(0.998, c * 0.02)
            raised = n(0.928, c * 0.22)
            top = n(0.898, c * 0.28)
            line = n(0.885, c * 0.24)
        }
        val ink = if (dark) n(if (contrast == 2) 0.985 else 0.955, c * 0.14) else n(if (contrast == 2) 0.16 else 0.235, c * 0.45)
        val mute = ColorMath.readable(if (dark) n(0.735, c * 0.32) else n(0.51, c * 0.42), textRatio, bg, panel, raised)

        // The accent doubles as link text, so it must read on the background and on panels.
        val accentRatio = if (contrast == 2) 7.0 else 4.6
        val accent = ColorMath.readable(lift(seed.accent, dark), accentRatio, bg, panel)
        val onAccent = ColorMath.readable(ColorMath.inkOn(accent), 4.6, accent)
        val accentSoft = ColorMath.mix(panel, accent, if (dark) 0.24 else 0.16)
        val onAccentSoft = ColorMath.readable(accent, 4.6, accentSoft)
        val second = ColorMath.readable(lift(seed.second, dark), 3.2, bg, panel)
        val onSecond = ColorMath.readable(ColorMath.inkOn(second), 4.6, second)
        val secondSoft = ColorMath.mix(panel, second, if (dark) 0.24 else 0.18)
        val onSecondSoft = ColorMath.readable(second, 4.6, secondSoft)

        // Folders are big shapes: they need to stand out from the page, not carry text.
        val folder = ColorMath.readable(seed.folder, if (dark) 3.0 else 1.55, bg, panel)
        val folderBack = ColorMath.shift(folder, if (ColorMath.toOklch(folder).l > 0.35) -0.13 else 0.10, 1.0)

        val dangerSeed = ColorMath.fromOklch(if (dark) 0.72 else 0.54, if (dark) 0.165 else 0.20, 22.0)
        val danger = ColorMath.readable(dangerSeed, 4.6, bg, panel)
        val onDanger = ColorMath.readable(ColorMath.inkOn(danger), 4.6, danger)
        val dangerSoft = ColorMath.mix(panel, danger, if (dark) 0.24 else 0.13)
        val onDangerSoft = ColorMath.readable(danger, 4.6, dangerSoft)
        val good = ColorMath.readable(ColorMath.fromOklch(if (dark) 0.79 else 0.56, 0.15, 155.0), 4.6, bg, panel)
        val warn = ColorMath.readable(ColorMath.fromOklch(if (dark) 0.82 else 0.60, 0.14, 75.0), 3.2, bg, panel)

        val ah = ColorMath.toOklch(seed.accent)
        val kinds = IntArray(KIND_HUES.size) { i ->
            val h = KIND_HUES[i]
            when {
                i == 0 -> folder
                h < 0 -> mute
                !vivid -> {
                    val o = ColorMath.toOklch(mute)
                    ColorMath.readable(ColorMath.fromOklch(o.l, 0.035, h), 3.2, bg, panel)
                }
                else -> {
                    val hh = if (ah.c < 0.02) h else ColorMath.towards(h, ah.h, 14.0)
                    // A nearly grey palette asks for calmer type colours.
                    val calm = if (ah.c < 0.045) 0.55 else 1.0
                    ColorMath.readable(ColorMath.fromOklch(if (dark) 0.80 else 0.585, (if (dark) 0.115 else 0.155) * calm, hh), 3.2, bg, panel)
                }
            }
        }
        return ThemeColors(
            dark, bg, panel, raised, top, line, ink, mute, accent, onAccent, accentSoft, onAccentSoft,
            second, onSecond, secondSoft, onSecondSoft, folder, folderBack, danger, onDanger, dangerSoft, onDangerSoft,
            good, warn, kinds,
        )
    }

    /** On dark screens strong seeds glare, on light ones pale seeds vanish: start from a sensible lightness. */
    private fun lift(seed: Int, dark: Boolean): Int {
        val o = ColorMath.toOklch(seed)
        val l = if (dark) max(o.l, 0.76) else min(o.l, 0.56)
        return ColorMath.fromOklch(l, if (dark) min(o.c, 0.17) else o.c, o.h)
    }

    /** Hue per FileKind.ordinal; -1 = neutral. FOLDER uses the folder colour. */
    private val KIND_HUES = doubleArrayOf(
        -2.0,   // FOLDER
        5.0,    // IMAGE pink
        265.0,  // VIDEO blue
        312.0,  // AUDIO violet
        25.0,   // PDF red
        245.0,  // DOC blue
        150.0,  // SHEET green
        55.0,   // SLIDE orange
        290.0,  // TEXT lavender
        195.0,  // CODE teal
        222.0,  // WEB cyan
        165.0,  // APK mint
        78.0,   // ARCHIVE sand
        340.0,  // MODEL magenta
        -1.0,   // OTHER
    )

    // ---------------------------------------------------------------- making palettes

    /** A palette that always holds together: four hues with a fixed relationship, random starting point. */
    fun shuffle(rnd: Random): PaletteSeed {
        val h = rnd.nextDouble(0.0, 360.0)
        val gap = doubleArrayOf(180.0, 150.0, 120.0, 60.0, 210.0)[rnd.nextInt(5)]
        val folderGap = doubleArrayOf(180.0, 90.0, -60.0, 30.0)[rnd.nextInt(4)]
        fun c(l: Double, ch: Double, hh: Double) = ColorMath.fromOklch(l, ch, (hh + 720.0) % 360.0)
        val soft = rnd.nextInt(4) == 0
        return PaletteSeed(
            accent = c(rnd.nextDouble(0.55, 0.72), if (soft) 0.07 else rnd.nextDouble(0.11, 0.19), h),
            second = c(rnd.nextDouble(0.62, 0.78), if (soft) 0.06 else rnd.nextDouble(0.10, 0.17), h + gap),
            folder = c(rnd.nextDouble(0.70, 0.82), if (soft) 0.07 else rnd.nextDouble(0.10, 0.15), h + folderGap),
            tint = c(0.5, rnd.nextDouble(0.05, 0.14), h + doubleArrayOf(0.0, gap, 25.0)[rnd.nextInt(3)]),
            tintAmount = rnd.nextInt(25, 80),
        )
    }

    /** Colours that go well with `argb`, for the picker's suggestions. */
    fun friends(argb: Int): List<Int> {
        val o = ColorMath.toOklch(argb)
        val c = max(o.c, 0.09)
        return listOf(30.0, -30.0, 90.0, 120.0, 150.0, 180.0, 210.0, 240.0)
            .map { ColorMath.fromOklch(o.l.coerceIn(0.5, 0.8), c, (o.h + it + 360.0) % 360.0) }
    }

    /**
     * A palette from a photo's pixels: the most colourful common colour becomes the accent, the one furthest from
     * it in hue becomes the second, the brightest warm-ish leftover becomes the folders, and the photo's overall
     * colour tints the background. Greyscale photos give a grey palette.
     */
    fun fromPixels(px: IntArray): PaletteSeed {
        class Bin { var n = 0.0; var l = 0.0; var c = 0.0; var x = 0.0; var y = 0.0 }
        val bins = Array(24) { Bin() }
        var tl = 0.0
        var tx = 0.0
        var ty = 0.0
        val step = max(1, px.size / 6000)
        var count = 0
        var i = 0
        while (i < px.size) {
            val o = ColorMath.toOklch(px[i])
            i += step
            count++
            val x = o.c * cos(Math.toRadians(o.h))
            val y = o.c * sin(Math.toRadians(o.h))
            tl += o.l
            tx += x
            ty += y
            if (o.c < 0.03 || o.l < 0.18 || o.l > 0.97) continue
            val b = bins[(o.h / 15.0).toInt().coerceIn(0, 23)]
            b.n += 1.0
            b.l += o.l
            b.c += o.c
            b.x += x
            b.y += y
        }
        if (count == 0) return PaletteSeed(-0x838f9d, -0x685c4f, -0x685c4f, -0x838f9d, 10)
        var th = Math.toDegrees(atan2(ty / count, tx / count))
        if (th < 0) th += 360.0
        val tc = sqrt((tx / count).pow(2) + (ty / count).pow(2))
        val tint = if (tc < 0.008) ColorMath.fromOklch(0.5, 0.0, 0.0) else ColorMath.fromOklch(0.5, tc.coerceIn(0.03, 0.13), th)
        val good = bins.filter { it.n > count * 0.008 }
        if (good.isEmpty()) {
            val c = min(tc, 0.012)
            return PaletteSeed(ColorMath.fromOklch(0.6, c, th), ColorMath.fromOklch(0.72, c, th), ColorMath.fromOklch(0.75, c, th), tint, 15)
        }
        fun hue(b: Bin): Double { val h = Math.toDegrees(atan2(b.y, b.x)); return if (h < 0) h + 360.0 else h }
        fun col(b: Bin, minC: Double) = ColorMath.fromOklch((b.l / b.n).coerceIn(0.5, 0.82), max(b.c / b.n, minC), hue(b))
        val score = { b: Bin -> (b.c / b.n) * sqrt(b.n / count) }
        val a = good.maxByOrNull(score) ?: good[0]
        val s = good.filter { it !== a }.maxByOrNull { score(it) * (0.4 + ColorMath.hueDistance(hue(it), hue(a)) / 180.0) }
        val f = good.filter { it !== a && it !== s }.maxByOrNull { score(it) * (if (hue(it) in 20.0..110.0) 1.6 else 1.0) }
        val accent = col(a, 0.10)
        val ao = ColorMath.toOklch(accent)
        return PaletteSeed(
            accent = accent,
            second = if (s != null) col(s, 0.08) else ColorMath.fromOklch(0.72, 0.10, (ao.h + 150.0) % 360.0),
            folder = if (f != null) col(f, 0.09) else ColorMath.fromOklch(0.76, 0.11, (ao.h + 60.0) % 360.0),
            tint = tint,
            tintAmount = 60,
        )
    }
}
