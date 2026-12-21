package com.karthik.unicorn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/** Whatever colours someone picks in Theme Studio, everything on screen must stay readable. */
class ColorEngineTest {
    private fun readable(what: String, a: Int, b: Int, need: Double, s: PaletteSeed, dark: Boolean) {
        val c = ColorMath.contrast(a, b)
        assertTrue("$what is $c, needs $need, for ${s.code()} dark=$dark", c >= need)
    }

    @Test fun anyColours_giveReadableText() {
        val r = Random(7)
        fun any() = r.nextInt() or (0xff shl 24)
        val seeds = List(150) { ColorEngine.shuffle(r) } + List(150) { PaletteSeed(any(), any(), any(), any(), r.nextInt(0, 101)) } +
            PaletteSeed(-1, -1, -1, -1, 100) + PaletteSeed(0xff shl 24, 0xff shl 24, 0xff shl 24, 0xff shl 24, 100) + PalettePresets.map { it.seed }
        for (s in seeds) for (dark in listOf(true, false)) for (black in listOf(false, true)) for (contrast in 0..2) {
            if (black && !dark) continue
            val t = ColorEngine.build(s, dark, black, contrast)
            readable("text", t.ink, t.raised, 7.0, s, dark)
            readable("quiet text", t.mute, t.bg, 4.5, s, dark)
            readable("accent", t.accent, t.panel, 4.5, s, dark)
            readable("button label", t.onAccent, t.accent, 4.5, s, dark)
            readable("soft button label", t.onAccentSoft, t.accentSoft, 4.5, s, dark)
            readable("danger label", t.onDanger, t.danger, 4.5, s, dark)
            readable("folder", t.folder, t.bg, 1.5, s, dark)
        }
    }

    @Test fun codesComeBackTheSame() {
        val r = Random(3)
        repeat(200) { val s = ColorEngine.shuffle(r); assertEquals(s, PaletteSeed.parse(s.code())) }
        for (p in PalettePresets) assertEquals(p.seed, PaletteSeed.parse(p.seed.code()))
        for (bad in listOf("", "UX-", "UX-zz", "hello", "UX-0000000000000000000000000000000")) PaletteSeed.parse(bad)
    }

    @Test fun oklchRoundTrip() {
        val r = Random(5)
        repeat(3000) {
            val c = r.nextInt() or (0xff shl 24)
            val o = ColorMath.toOklch(c)
            val d = ColorMath.fromOklch(o.l, o.c, o.h)
            for (sh in listOf(0, 8, 16)) assertTrue(abs(((c shr sh) and 255) - ((d shr sh) and 255)) <= 1)
        }
    }

    @Test fun photosWithoutColour_giveACalmPalette() {
        val s = ColorEngine.fromPixels(IntArray(2000) { 0xff808080.toInt() })
        assertTrue(ColorMath.toOklch(s.accent).c < 0.03)
        ColorEngine.fromPixels(IntArray(0))
    }
}
