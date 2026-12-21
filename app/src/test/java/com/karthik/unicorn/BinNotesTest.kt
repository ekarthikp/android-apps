package com.karthik.unicorn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BinNotesTest {
    @Test
    fun aLineSaysWhatItSaid() {
        val a = BinNote("1766300000000_tax | 2026.pdf", 1766300000000, "Documents/Tax/tax | 2026.pdf")
        val b = BinNote("1766300000001_été.jpg", 1766300000001, "DCIM/été.jpg")
        val back = BinNotes.read(BinNotes.line(a)!! + "rubbish\n\n" + BinNotes.line(b)!!)
        assertEquals(listOf(a.name, b.name), back.keys.toList())
        assertEquals(a.from, back[a.name]!!.from)
        assertEquals(b.at, back[b.name]!!.at)
    }

    @Test
    fun namesThatDoNotFitALineAreLeftOut_andNothingPointsOutsideTheDrive() {
        assertNull(BinNotes.line(BinNote("1766300000000_a\nb", 1, "a\nb")))
        assertEquals(0, BinNotes.read("1766300000000_x\u00011\u0001../../etc/x\n").size)
    }

    @Test
    fun theNameAloneIsEnoughToFindOutWhen() {
        val g = BinNotes.guess("1766300000000_my_notes.txt")!!
        assertEquals(1766300000000, g.at)
        assertEquals("my_notes.txt", g.from)
        for (n in listOf("my_notes.txt", "12_a", "1766300000000_", "1766300000000", "17663x0000000_a")) assertNull(n, BinNotes.guess(n))
    }
}
