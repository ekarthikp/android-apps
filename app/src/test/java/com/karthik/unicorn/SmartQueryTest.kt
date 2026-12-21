package com.karthik.unicorn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/** Search in plain words. */
class SmartQueryTest {
    private val now: Long = Calendar.getInstance().let { it.clear(); it.set(2026, Calendar.DECEMBER, 21, 15, 0); it.timeInMillis }
    private val day = 86_400_000L
    private fun q(s: String) = SmartQuery.parse(s, now)
    private fun f(name: String, size: Long = 10, age: Long = 0) = FileItem("/x/$name", name, false, size, now - age * day)

    @Test fun kindsAndSizes() {
        val v = q("videos over 500mb")
        assertEquals(setOf(FileKind.VIDEO), v.kinds)
        assertTrue(v.words.isEmpty())
        assertTrue(v.matches(f("a.mp4", 600L * 1024 * 1024)))
        assertFalse(v.matches(f("a.mp4", 400L * 1024 * 1024)))
        assertFalse(v.matches(f("a.jpg", 600L * 1024 * 1024)))
        assertTrue(q("<1mb images").matches(f("a.png", 5000)))
    }

    @Test fun dates() {
        assertTrue(q("pdf last week").kinds.contains(FileKind.PDF))
        assertTrue(q("last 3 days zip").matches(f("a.zip", age = 2)))
        assertFalse(q("last 3 days zip").matches(f("a.zip", age = 9)))
        assertTrue(q("photos this month").matches(f("a.jpg", age = 5)))
        assertFalse(q("photos this month").matches(f("a.jpg", age = 40)))
        assertTrue("the month, because it says from", q("photos from may").since > 0)
        assertEquals("just a word here", listOf("may", "report"), q("may report").words)
    }

    @Test fun plainWordsStayWords() {
        assertEquals(listOf("invoice", "2024"), q("invoice 2024").words)
        assertTrue(q("resume").matches(f("Résumé 2024.pdf")))
        assertTrue(q("2024 res").matches(f("Résumé 2024.pdf")))
        assertTrue("a name with the word in it still counts", q("videos").matches(f("my videos list.txt")))
        assertTrue(q("").isEmpty)
    }

    @Test fun bestMatchFirst() {
        val r = q("inv").rank(listOf(f("old-inv.pdf"), f("canvinv.png"), f("invoice.pdf"), f("inv.txt"))).map { it.name }
        assertEquals(listOf("inv.txt", "invoice.pdf", "old-inv.pdf", "canvinv.png"), r)
    }

    @Test fun neverThrows() {
        for (s in listOf("\"", "\"open", "> ", "over", "over mb", "last", "from", "in 99999", ".", "...", "9999999999999999999 gb", "🙂 photos", "last 99999999999 days")) q(s).matches(f("a.txt"))
    }
}
