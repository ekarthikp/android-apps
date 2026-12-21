package com.karthik.unicorn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NoteTextTest {
    /** Applies an edit; the selection is shown with [ and ] (or | for a cursor). */
    private fun show(t: String, r: LineEditResult): String {
        val n = t.substring(0, r.start) + r.replacement + t.substring(r.end)
        return if (r.selStart == r.selEnd) n.substring(0, r.selStart) + "|" + n.substring(r.selStart)
        else n.substring(0, r.selStart) + "[" + n.substring(r.selStart, r.selEnd) + "]" + n.substring(r.selEnd)
    }

    private fun at(s: String): Triple<String, Int, Int> {
        val c = s.indexOf('|')
        if (c >= 0) return Triple(s.replace("|", ""), c, c)
        val a = s.indexOf('[')
        val b = s.indexOf(']') - 1
        return Triple(s.replace("[", "").replace("]", ""), a, b)
    }

    private fun mark(s: String, k: NoteMark): String { val (t, a, b) = at(s); return show(t, NoteText.mark(t, a, b, k)) }
    private fun wrap(s: String, m: String): String { val (t, a, b) = at(s); return show(t, NoteText.wrap(t, a, b, m)) }

    @Test fun bullets() {
        assertEquals("- mi|lk", mark("mi|lk", NoteMark.BULLET))
        assertEquals("mi|lk", mark("- mi|lk", NoteMark.BULLET))
        assertEquals("a\n[- b\n- c]\nd", mark("a\n[b\nc]\nd", NoteMark.BULLET))
        assertEquals("- |", mark("|", NoteMark.BULLET))
    }

    @Test fun numbersReplaceBullets() {
        assertEquals("[1. a\n2. b]", mark("[- a\n- b]", NoteMark.NUMBER))
        assertEquals("[a\nb]", mark("[1. a\n2. b]", NoteMark.NUMBER))
    }

    @Test fun checkCycles() {
        assertEquals("- [ ] egg|s", NoteText.mark("eggs", 3, 3, NoteMark.CHECK).let { show("eggs", it) })
        assertEquals("- [x] eggs", NoteText.mark("- [ ] eggs", 8, 8, NoteMark.CHECK).replacement)
        assertEquals("- [ ] eggs", NoteText.mark("- [x] eggs", 8, 8, NoteMark.CHECK).replacement)
        assertEquals("  - [ ] eggs", NoteText.mark("  - eggs", 6, 6, NoteMark.CHECK).replacement)
    }

    @Test fun headingCycles() {
        assertEquals("# Plan|", mark("Plan|", NoteMark.HEADING))
        assertEquals("## Plan|", mark("# Plan|", NoteMark.HEADING))
        assertEquals("Plan|", mark("### Plan|", NoteMark.HEADING))
    }

    @Test fun bold() {
        assertEquals("a **[word]** b", wrap("a [word] b", "**").replace("**[word]**", "**[word]**"))
        assertEquals("a [word] b", NoteText.wrap("a **word** b", 4, 8, "**").let { show("a **word** b", it) })
        assertEquals("a **[wo]** b".replace("wo", "word"), wrap("a wo|rd b", "**"))
        assertEquals("**|**", wrap("|", "**"))
        assertEquals("a **[b]** c", wrap("a[ b ]c", "**"))
    }

    @Test fun italicDoesNotEatBold() {
        assertEquals("***[word]***", NoteText.wrap("**word**", 2, 6, "*").let { show("**word**", it) })
    }

    @Test fun enterCarriesTheListOn() {
        fun enter(before: String): String? { val t = before + "\nafter"; val r = NoteText.continueList(t, before.length) ?: return null; return show(t, r) }
        assertEquals("- milk\n- |after", enter("- milk"))
        assertEquals("9. a\n10. |after", enter("9. a"))
        assertEquals("  - [x] a\n  - [ ] |after", enter("  - [x] a"))
        assertEquals("x\n|after", enter("x\n- "))
        assertEquals("x\n|after", enter("x\n- [ ] "))
        assertNull(enter("plain"))
        assertNull(enter("-dash"))
    }

    @Test fun tools() {
        assertEquals("a2\na10\nb\n", NoteText.apply(TextTool.SORT, "b\na10\na2\n"))
        assertEquals("a\nb", NoteText.apply(TextTool.DEDUPE, "a\nb\na"))
        assertEquals("a\nb", NoteText.apply(TextTool.NO_BLANKS, "a\n\n \nb"))
        assertEquals("1. a\n\n2. b", NoteText.apply(TextTool.NUMBER, "a\n\nb"))
        assertEquals("a b c", NoteText.apply(TextTool.JOIN, " a\nb \n\nc"))
        assertEquals("Don't Stop Now", NoteText.apply(TextTool.TITLE, "don't STOP now"))
        assertEquals("Hello there. I am fine! Ok", NoteText.apply(TextTool.SENTENCE, "HELLO THERE. i am fine! ok"))
        assertEquals("  a b", NoteText.apply(TextTool.TRIM, "  a   b  "))
    }

    @Test fun jsonLayout() {
        assertEquals("{\n  \"a\": [\n    1,\n    2\n  ],\n  \"b\": {},\n  \"c\": \"x, {y}\\\"\"\n}", NoteText.apply(TextTool.JSON, "{\"a\":[1,2],\"b\":{ },\"c\":\"x, {y}\\\"\"}"))
        assertEquals("{\"a\":[1,2]}", NoteText.apply(TextTool.JSON_SMALL, "{ \"a\" : [ 1, 2 ] }"))
        assertEquals("not json", NoteText.apply(TextTool.JSON, "not json"))
        assertEquals("{\"a\": 1", NoteText.apply(TextTool.JSON, "{\"a\": 1"))
    }

    @Test fun counting() {
        val s = NoteText.stats("Hello, big world.\nIt's well-made 日本\n")
        assertEquals(7, s.words)
        assertEquals(2, s.lines)
        assertEquals(1, s.minutes)
        assertEquals(0, NoteText.stats("").words)
    }

    @Test fun names() {
        assertEquals("Shopping list", NoteText.nameFrom("\n# **Shopping** list\n- milk"))
        assertEquals("milk", NoteText.nameFrom("- [ ] milk"))
        assertEquals("AC DC live at 830", NoteText.nameFrom("AC/ DC: live at 8:30?"))
        assertEquals("", NoteText.nameFrom("---\n***\n"))
        assertEquals("This is a very long first line that goes on and", NoteText.nameFrom("This is a very long first line that goes on and on without an end in sight"))
    }

    @Test fun templatesPutTheCursorInside() {
        for (t in NoteTemplate.entries) { val (text, c) = t.start(0L); assertEquals(true, c in 0..text.length) }
        assertEquals("Who: ", NoteTemplate.MEETING.start(0L).let { (t, c) -> t.substring(c - 5, c) })
    }
}
