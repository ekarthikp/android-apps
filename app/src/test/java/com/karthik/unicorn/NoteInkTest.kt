package com.karthik.unicorn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class NoteInkTest {
    private fun see(s: String, titled: Boolean = false): String =
        NoteInk.runs(s, 0, s.length, if (titled) NoteInk.titleAt(s) else -1).joinToString(" ") { it.ink.name + "[" + s.substring(it.start, it.end) + "]" }

    @Test fun headings() {
        assertEquals("HEAD1[# Plan] MARK[# ]", see("# Plan"))
        assertEquals("HEAD3[#### Deep] MARK[#### ]", see("#### Deep"))
        assertEquals("", see("#hashtag"))
        assertEquals("", see("# "))
    }

    @Test fun theFirstLineOfANoteIsItsTitle() {
        assertEquals("HEAD1[Dinner]", see("\n Dinner\nfood".replace(" D", "D"), true))
        assertEquals("ITEM[- a] DOT[-]", see("- a", true))
        assertEquals("", see("A first line that goes on for so long that it is clearly a sentence and not a title", true))
    }

    @Test fun lists() {
        assertEquals("ITEM[- [ ] eggs] BOX[- [ ] ]", see("- [ ] eggs"))
        assertEquals("ITEM[- [x] eggs] BOX_DONE[- [x] ] DONE[eggs]", see("- [x] eggs"))
        assertEquals("ITEM[- [ ]] BOX[- [ ]]", see("- [ ]"))
        assertEquals("ITEM[12. twelve] NUMBER[12.]", see("12. twelve"))
        assertEquals("", see("-5 degrees"))
        assertEquals("", see("3.14 is pi"))
    }

    @Test fun marks() {
        assertEquals("MARK[**] BOLD[ten] MARK[**]", see("**ten**"))
        assertEquals("MARK[~~] STRIKE[no] MARK[~~]", see("~~no~~"))
        assertEquals("MARK[`] CODE[a *b*] MARK[`]", see("`a *b*`"))
        assertEquals("", see("2*3*4 and snake_case_name, a * b * c, **open"))
        assertEquals("", see("\\*plain\\*"))
        assertEquals("LINK[https://a.b/c?d=1]", see("see https://a.b/c?d=1."))
    }

    @Test fun codeBlocksKeepTheirHashes() {
        assertEquals("CODE[```] CODE[# x] CODE[```] HEAD1[# y] MARK[# ]", see("```\n# x\n```\n# y"))
        assertTrue(NoteInk.fencedAt("```\na\n```\nb", 4))
        assertTrue(!NoteInk.fencedAt("```\na\n```\nb", 10))
    }

    @Test fun oneDeleteTakesTheWholeBox() {
        assertEquals(0..4, NoteInk.leftover("- [ ]", 5))
        assertEquals(4..4, NoteInk.leftover("a\n  -", 5))
        assertNull(NoteInk.leftover("a -", 3))
        assertNull(NoteInk.leftover("word", 4))
        assertNull(NoteInk.leftover("", 0))
    }

    @Test fun neverLeavesTheText() {
        val rnd = Random(7)
        val al = "#*_~`[]() \n->x1.h\\tp:/w"
        repeat(60_000) {
            val n = rnd.nextInt(28)
            val s = String(CharArray(n) { al[rnd.nextInt(al.length)] })
            for (r in NoteInk.runs(s, 0, n, 0)) assertTrue(s, r.start >= 0 && r.end <= n && r.end > r.start)
            NoteInk.leftover(s, rnd.nextInt(n + 1))
            for (k in 0..n) NoteInk.boxAt(s, k)
        }
    }

    @Test fun tickedItems() {
        val t = "# Shop\n- [x] milk\n- [ ] eggs\n  - [ ] six\n- [x] tea\n- [ ] jam\n\nend\n"
        assertEquals("# Shop\n- [ ] eggs\n  - [ ] six\n- [ ] jam\n- [x] milk\n- [x] tea\n\nend\n", NoteText.apply(TextTool.TICKED_DOWN, t))
        assertEquals("# Shop\n- [ ] eggs\n  - [ ] six\n- [ ] jam\n\nend\n", NoteText.apply(TextTool.NO_TICKED, t))
        assertEquals("plain", NoteText.apply(TextTool.TICKED_DOWN, "plain"))
    }
}
