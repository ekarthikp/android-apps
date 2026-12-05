package com.karthik.unicorn

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.Random

/** The text engine (TextEngine.kt): plain JUnit4, runs on any JVM. */
class TextEngineTest {

    // ---------------------------------------------------------------- helpers

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private fun sniff(b: ByteArray, locale: String = "en"): Sniff = EncodingDetector.detect(b, b.size, locale)

    private fun cs(name: String): Charset = TextCharsets.resolve(name)!!

    private fun tempDir(): File = java.nio.file.Files.createTempDirectory("textengine").toFile().also { it.deleteOnExit() }

    private fun index(b: ByteArray, enc: DocEncoding, buf: Int = 64 * 1024): Pair<RowIndex, ByteSource> {
        val src = ArrayByteSource(b)
        val idx = RowIndex(enc)
        idx.bufferSize = buf
        idx.build(src, { true }, { })
        return idx to src
    }

    /** Every row and line number, page by page. */
    private fun allRows(idx: RowIndex, src: ByteSource): Pair<List<String>, List<Int>> {
        val rows = ArrayList<String>()
        val nums = ArrayList<Int>()
        val pages = (idx.rowCount + TextLimits.PAGE_ROWS - 1) / TextLimits.PAGE_ROWS
        for (p in 0 until pages) {
            val pt = idx.readPage(src, p)
            assertEquals(p * TextLimits.PAGE_ROWS, pt.firstRow)
            rows.addAll(pt.rows)
            nums.addAll(pt.lineNumbers.toList())
        }
        return rows to nums
    }

    private fun naiveSplit(s: String): List<String> {
        val out = ArrayList<String>()
        var start = 0
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\n' || c == '\r') {
                out.add(s.substring(start, i))
                if (c == '\r' && i + 1 < s.length && s[i + 1] == '\n') i++
                start = i + 1
            }
            i++
        }
        if (start < s.length) out.add(s.substring(start))
        return out
    }

    // ---------------------------------------------------------------- detection

    @Test
    fun detect_bomUtf8_utf16le_utf16be() {
        assertEquals(Sniff(DocEncoding("UTF-8", true), false), sniff(bytes(0xEF, 0xBB, 0xBF, 0x61)))
        assertEquals(Sniff(DocEncoding("UTF-16LE", true), false), sniff(bytes(0xFF, 0xFE, 0x61, 0)))
        assertEquals(Sniff(DocEncoding("UTF-16BE", true), false), sniff(bytes(0xFE, 0xFF, 0, 0x61)))
        assertTrue("UTF-32 LE is not supported", sniff(bytes(0xFF, 0xFE, 0, 0, 0x61, 0, 0, 0)).binary)
    }

    @Test
    fun detect_utf16WithoutBom() {
        val text = "Hello world, this is plain text.\nSecond line here.\n"
        assertEquals(Sniff(DocEncoding("UTF-16LE", false), false), sniff(text.toByteArray(Charsets.UTF_16LE)))
        assertEquals(Sniff(DocEncoding("UTF-16BE", false), false), sniff(text.toByteArray(Charsets.UTF_16BE)))
    }

    @Test
    fun detect_binaryNul() {
        val withNul = "hello world, this is some text".toByteArray() + bytes(0) + "and more text after it".toByteArray()
        assertTrue(sniff(withNul).binary)
        assertEquals("ISO-8859-1", sniff(withNul).encoding.charset)
        val controls = ByteArray(200) { i -> if (i % 10 == 0) 0x02 else 0x61 }
        assertTrue(sniff(controls).binary)
        val allowed = "a\tb\u001b[0m\r\n\u000c".toByteArray()
        assertFalse(sniff(allowed).binary)
    }

    @Test
    fun detect_windows1252_vs_utf8() {
        val text = "café crème brûlée naïve"
        assertEquals(Sniff(DocEncoding("UTF-8", false), false), sniff(text.toByteArray(Charsets.UTF_8)))
        assertEquals(Sniff(DocEncoding("windows-1252", false), false), sniff(text.toByteArray(cs("windows-1252"))))
        assertEquals(Sniff(DocEncoding("UTF-8", false), false), sniff("plain ascii".toByteArray()))
        // 0x81 is undefined in windows-1252: ISO-8859-1 keeps every byte
        assertEquals(Sniff(DocEncoding("ISO-8859-1", false), false), sniff(bytes(0x61, 0x20, 0x81, 0x20, 0x62)))
    }

    @Test
    fun detect_gbk_shiftJis_eucKr_big5() {
        val zh = "中文测试，这是一个简单的文本文件。我们正在检查编码。"
        assertEquals("GBK", sniff(zh.toByteArray(cs("GBK")), "en").encoding.charset)
        assertEquals("GBK", sniff(zh.toByteArray(cs("GBK")), "zh-CN").encoding.charset)
        val tw = "繁體中文測試，這是一個簡單的文字檔案。"
        assertEquals("Big5", sniff(tw.toByteArray(cs("Big5")), "zh-TW").encoding.charset)
        val ja = "日本語のテキストファイルです。これは、テストです。"
        assertEquals("Shift_JIS", sniff(ja.toByteArray(cs("Shift_JIS")), "ja").encoding.charset)
        val ko = "한국어 텍스트 파일입니다. 이것은 시험입니다."
        assertEquals("EUC-KR", sniff(ko.toByteArray(cs("EUC-KR")), "ko-KR").encoding.charset)
    }

    /** No locale hint: the bytes alone decide. */
    @Test
    fun detect_noLocale_latinAndCjk() {
        val cases = listOf(
            "Gr\u00fc\u00dfe aus M\u00fcnchen, sch\u00f6ne Stra\u00dfe" to "windows-1252",
            "Le caf\u00e9 de la gare est ferm\u00e9 \u00e0 cause des gr\u00e8ves; d\u00e9j\u00e0 vu, o\u00f9 \u00eates-vous ?" to "windows-1252",
            "f\u00fcr" to "windows-1252",
            "\u00a1Ma\u00f1ana! \u00bfQu\u00e9 pas\u00f3? \u201cComillas\u201d \u2013 50 \u20ac" to "windows-1252",
            "日本語のテキストファイルです。これは、テストです。よろしくお願いします。" to "Shift_JIS",
            "カタカナ、ひらがな。漢字" to "Shift_JIS",
            "한국어 텍스트 파일입니다. 이것은 시험입니다. 감사합니다." to "EUC-KR",
            "中文测试，这是一个简单的文本文件。我们正在检查编码是否正确。" to "GBK",
            "繁體中文測試，這是一個簡單的文字檔案。我們正在檢查編碼是否正確。" to "Big5",
        )
        for ((text, expected) in cases) {
            val charset = TextCharsets.resolve(expected) ?: continue   // Big5 etc. only where the runtime has it
            val b = text.toByteArray(charset)
            assertEquals(text, Sniff(DocEncoding(expected, false), false), sniff(b, ""))
            assertEquals(text, expected, sniff(b, "en-US").encoding.charset)
        }
        // CJK comments in ASCII code are not mistaken for Latin text
        val code = "int x = 1; // 中文注释\nint y = 2; // 再见\n"
        assertEquals("GBK", sniff(code.toByteArray(cs("GBK")), "").encoding.charset)
        // too few non-ASCII chars to trust a CJK score
        assertEquals("windows-1252", sniff("abc 中 def".toByteArray(cs("GBK")), "").encoding.charset)
    }

    @Test
    fun detect_truncatedUtf8AtSampleEnd() {
        val b = "héllo wörld ✓".toByteArray(Charsets.UTF_8)
        // cut inside the 3-byte check mark
        assertEquals(Sniff(DocEncoding("UTF-8", false), false), EncodingDetector.detect(b, b.size - 2, "en"))
        assertEquals(Sniff(DocEncoding("UTF-8", false), false), EncodingDetector.detect(b, b.size - 1, "en"))
    }

    // ---------------------------------------------------------------- codec

    @Test
    fun codec_roundTrip_byteExact() {
        val cases = listOf(
            DocEncoding("UTF-8", false) to listOf("héllo ✓", "emoji 😀", "", "end"),
            DocEncoding("UTF-8", true) to listOf("bom file", "line é"),
            DocEncoding("UTF-16LE", true) to listOf("utf16 é", "😀 two"),
            DocEncoding("UTF-16BE", true) to listOf("utf16 be", "x"),
            DocEncoding("windows-1252", false) to listOf("café €", "naïve"),
            DocEncoding("GBK", false) to listOf("中文测试", "第二行"),
            DocEncoding("Shift_JIS", false) to listOf("日本語", "テスト"),
        )
        for ((enc, lines) in cases) for (ending in LineEnding.values()) for (finalNl in listOf(true, false)) {
            val joined = lines.joinToString(ending.chars) + if (finalNl) ending.chars else ""
            val b = TextCharsets.bomBytes(enc) + joined.toByteArray(TextCharsets.resolve(enc.charset)!!)
            val d = TextCodec.decode(b, b.size, enc)
            val what = "$enc $ending final=$finalNl"
            assertFalse(what, d.lossy)
            assertEquals(what, lines.joinToString("\n") + if (finalNl) "\n" else "", d.text)
            assertEquals(what, ending, d.ending)
            assertFalse(what, d.mixedEndings)
            assertEquals(what, lines.size, d.lineCount)
            val back = TextCodec.encode(d.text, enc, d.ending)
            assertTrue(what, back is EncodeResult.Ok)
            assertArrayEquals(what, b, (back as EncodeResult.Ok).bytes)
        }
        // the BOM is dropped or kept as enc.bom says
        val plain = TextCodec.decode(bytes(0xEF, 0xBB, 0xBF, 0x61), 4, DocEncoding("UTF-8", true))
        assertEquals("a", plain.text)
        assertArrayEquals(bytes(0x61), (TextCodec.encode("a", DocEncoding("UTF-8", false), LineEnding.LF) as EncodeResult.Ok).bytes)
        val empty = TextCodec.decode(ByteArray(0), 0, DocEncoding("UTF-8", false))
        assertEquals(0, empty.lineCount)
        assertEquals(LineEnding.LF, empty.ending)
    }

    @Test
    fun codec_mixedEndings_flagged() {
        val b = "a\r\nb\nc\r\nlong line here\r".toByteArray()
        val d = TextCodec.decode(b, b.size, DocEncoding("UTF-8", false))
        assertEquals("a\nb\nc\nlong line here\n", d.text)
        assertTrue(d.mixedEndings)
        assertEquals(LineEnding.CRLF, d.ending)
        assertEquals(4, d.lineCount)
        assertEquals(14, d.longestLine)
        assertEquals(4, d.longestLineNumber)
        val uniform = TextCodec.decode("a\nb".toByteArray(), 3, DocEncoding("UTF-8", false))
        assertFalse(uniform.mixedEndings)
        assertEquals(2, uniform.lineCount)
    }

    @Test
    fun codec_lossy_invalidUtf8() {
        val b = bytes(0x61, 0xFF, 0x62)
        val d = TextCodec.decode(b, b.size, DocEncoding("UTF-8", false))
        assertTrue(d.lossy)
        assertEquals("a�b", d.text)
        assertFalse(TextCodec.decode(b, b.size, DocEncoding("ISO-8859-1", false)).lossy)
        // a cut multi-byte sequence at the end is lossy too
        val cut = "✓".toByteArray()
        assertTrue(TextCodec.decode(cut, 2, DocEncoding("UTF-8", false)).lossy)
        assertEquals("a", TextCodec.decodeRaw(bytes(0x20, 0x61, 0x20), 1, 1, DocEncoding("UTF-8", false)))
    }

    @Test
    fun codec_unmappable_reportsOffset() {
        val r = TextCodec.encode("ab\n€x€", DocEncoding("ISO-8859-1", false), LineEnding.CRLF)
        assertTrue(r is EncodeResult.Unmappable)
        r as EncodeResult.Unmappable
        assertEquals(2, r.count)
        assertEquals(3, r.firstOffset)
        val ok = TextCodec.encode("a\nb", DocEncoding("ISO-8859-1", false), LineEnding.CRLF)
        assertArrayEquals("a\r\nb".toByteArray(), (ok as EncodeResult.Ok).bytes)
    }

    // ---------------------------------------------------------------- row index

    @Test
    fun rowIndex_matchesNaiveSplit() {
        val rnd = Random(7)
        val sb = StringBuilder()
        val words = listOf("alpha", "béta", "✓", "😀", "", "x")
        for (i in 0 until 700) {
            repeat(rnd.nextInt(6)) { sb.append(words[rnd.nextInt(words.size)]).append(' ') }
            sb.append(listOf("\n", "\r\n", "\r")[rnd.nextInt(3)])
        }
        sb.append("last line without terminator")
        val text = sb.toString()
        val expected = naiveSplit(text)
        val enc = DocEncoding("UTF-8", false)
        val b = text.toByteArray()
        for (buf in listOf(1, 5, 7, 64, 4096, 65536)) {
            val (idx, src) = index(b, enc, buf)
            assertTrue(idx.done)
            assertEquals("buf=$buf", expected.size, idx.rowCount)
            assertEquals(expected.size, idx.lineCount)
            assertEquals(TextCodec.decode(b, b.size, enc).lineCount, idx.lineCount)
            val (rows, nums) = allRows(idx, src)
            assertEquals("buf=$buf", expected, rows)
            assertEquals((1..expected.size).toList(), nums)
            assertEquals(b.size.toLong(), idx.bytesScanned)
        }
        val (idx, _) = index(b, enc)
        assertEquals(text.split("\r\n").size - 1, idx.crlfCount)
        assertTrue(idx.mixed())
        assertEquals(TextCodec.decode(b, b.size, enc).ending, idx.dominantEnding())
    }

    @Test
    fun rowIndex_longLineChoppedOnCharBoundary_utf8_utf16_gbk() {
        data class Case(val enc: DocEncoding, val unit: String, val maxBytes: Int)
        val cases = listOf(
            Case(DocEncoding("UTF-8", false), "é", 4096),
            Case(DocEncoding("UTF-8", false), "✓", 4096),
            Case(DocEncoding("UTF-16LE", false), "😀", 8192),
            Case(DocEncoding("UTF-16BE", false), "😀", 8192),
            Case(DocEncoding("GBK", false), "中", 4096),
            Case(DocEncoding("Shift_JIS", false), "日", 4096),
        )
        for (c in cases) {
            val charset = TextCharsets.resolve(c.enc.charset)!!
            val line = "a" + c.unit.repeat(5000)
            val text = line + "\nnext"
            val b = text.toByteArray(charset)
            for (buf in listOf(100, 65536)) {
                val (idx, src) = index(b, c.enc, buf)
                val (rows, nums) = allRows(idx, src)
                val what = "${c.enc.charset} ${c.unit} buf=$buf"
                assertTrue(what, rows.size > 2)
                assertEquals(what, line, rows.dropLast(1).joinToString(""))
                assertEquals(what, "next", rows.last())
                assertEquals(what, 1, nums[0])
                assertTrue(what, nums.subList(1, nums.size - 1).all { it == 0 })
                assertEquals(what, 2, nums.last())
                assertEquals(what, 2, idx.lineCount)
                for (r in rows) {
                    assertFalse(what, r.contains('�'))
                    assertTrue(what, r.toByteArray(charset).size <= c.maxBytes)
                }
            }
        }
        // single-byte charsets cut anywhere, exactly at ROW_BYTES
        val (idx, src) = index("y".repeat(10_000).toByteArray(), DocEncoding("ISO-8859-1", false))
        val (rows, _) = allRows(idx, src)
        assertEquals(listOf(4096, 4096, 1808), rows.map { it.length })
        assertEquals(TextLimits.ROW_BYTES, idx.longestRowChars)
    }

    @Test
    fun rowIndex_crAtBufferBoundary() {
        for (buf in 1..12) {
            val (idx, src) = index("ab\r\ncd\r\nef\r".toByteArray(), DocEncoding("UTF-8", false), buf)
            assertEquals("buf=$buf", listOf("ab", "cd", "ef"), allRows(idx, src).first)
            assertEquals(3, idx.crlfCount + idx.crCount)
            assertEquals(2, idx.crlfCount)
            assertEquals(1, idx.crCount)
            assertEquals(0, idx.lfCount)
            val (i16, s16) = index("ab\r\ncd\rx".toByteArray(Charsets.UTF_16LE), DocEncoding("UTF-16LE", false), buf)
            assertEquals("utf16 buf=$buf", listOf("ab", "cd", "x"), allRows(i16, s16).first)
            assertEquals(1, i16.crlfCount)
            assertEquals(1, i16.crCount)
        }
        // a BOM is not part of the first row
        val bom = TextCharsets.bomBytes(DocEncoding("UTF-8", true)) + "a\nb".toByteArray()
        val (idx, src) = index(bom, DocEncoding("UTF-8", true))
        assertEquals(listOf("a", "b"), allRows(idx, src).first)
    }

    @Test
    fun rowIndex_rowOfLine() {
        val sb = StringBuilder()
        for (i in 1..400) {
            if (i % 10 == 0) sb.append("x".repeat(9000)) else sb.append("line ").append(i)
            sb.append('\n')
        }
        val b = sb.toString().toByteArray()
        val (idx, src) = index(b, DocEncoding("UTF-8", false), 1000)
        val (_, nums) = allRows(idx, src)
        assertEquals(400, idx.lineCount)
        assertEquals(400 + 40 * 2, idx.rowCount)
        val firstRow = HashMap<Int, Int>()
        for (r in nums.indices) if (nums[r] != 0) firstRow[nums[r]] = r
        for (line in 1..400) assertEquals("line $line", firstRow[line], idx.rowOfLine(src, line))
        assertEquals(0, idx.rowOfLine(src, 0))
        assertEquals(idx.rowCount - 1, idx.rowOfLine(src, 10_000))
    }

    @Test
    fun rowIndex_noTrailingEmptyRow() {
        val enc = DocEncoding("UTF-8", false)
        val cases = mapOf("a\nb\n" to 2, "a\nb" to 2, "" to 0, "\n" to 1, "\n\n" to 2, "a\r\n" to 1, "a\r" to 1)
        for ((s, n) in cases) {
            val b = s.toByteArray()
            val (idx, src) = index(b, enc)
            assertEquals("'$s'", n, idx.rowCount)
            assertEquals("'$s'", n, idx.lineCount)
            assertEquals("'$s'", TextCodec.decode(b, b.size, enc).lineCount, idx.lineCount)
            assertEquals(naiveSplit(s), allRows(idx, src).first)
        }
    }

    // ---------------------------------------------------------------- search

    @Test
    fun search_caseWordRegex() {
        val text = "Cat cat CAT concat cat_ caté Été été"
        assertEquals(6, TextSearch.findAll(text, "cat", FindOptions()).count)
        assertEquals(4, TextSearch.findAll(text, "cat", FindOptions(matchCase = true)).count)
        val word = TextSearch.findAll(text, "cat", FindOptions(wholeWord = true))
        assertEquals(3, word.count)
        assertArrayEquals(intArrayOf(0, 4, 8), word.starts)
        assertArrayEquals(intArrayOf(3, 7, 11), word.ends)
        assertEquals(2, TextSearch.findAll(text, "été", FindOptions(wholeWord = true)).count)
        assertEquals(1, TextSearch.findAll(text, "été", FindOptions(wholeWord = true, matchCase = true)).count)
        assertEquals(2, TextSearch.findAll(text, "c[a-z]t(?= )", FindOptions(regex = true, matchCase = true)).count)
        assertEquals(0, TextSearch.findAll(text, "c.t", FindOptions()).count)   // literal: the dot is a dot
        val capped = TextSearch.findAll("aaaa", "a", FindOptions(), limit = 3)
        assertEquals(3, capped.count)
        assertTrue(capped.capped)
        assertFalse(TextSearch.findAll("aaa", "a", FindOptions(), limit = 3).capped)
        assertEquals(0, TextSearch.findAll(text, "", FindOptions()).count)
        assertEquals(3, TextSearch.matchAt(text, 0, "cat", FindOptions()))
        assertEquals(-1, TextSearch.matchAt(text, 1, "cat", FindOptions()))
        assertEquals(-1, TextSearch.matchAt(text, 15, "cat", FindOptions(wholeWord = true)))   // inside "concat"
    }

    @Test
    fun search_emptyMatchesAdvance() {
        val lines = TextSearch.findAll("a\nb\nc", "^", FindOptions(regex = true))
        assertArrayEquals(intArrayOf(0, 2, 4), lines.starts)
        assertArrayEquals(intArrayOf(0, 2, 4), lines.ends)
        assertEquals(3, TextSearch.findAll("ab", "x*", FindOptions(regex = true)).count)
        val r = TextSearch.replaceAll("a\nb", "^", FindOptions(regex = true), "> ")
        assertEquals(2, r.count)
        assertEquals("> a\n> b", "a\nb".replaceRange(r.from, r.to, r.replacement))
    }

    @Test
    fun search_invalidPattern() {
        val r = TextSearch.findAll("abc", "(", FindOptions(regex = true))
        assertEquals(0, r.count)
        assertNotNull(r.error)
        assertTrue(r.error!!.startsWith("Invalid pattern: "))
        assertNull(TextSearch.findAll("abc", "(", FindOptions()).error)
        assertNotNull(TextSearch.replaceAll("abc", "[", FindOptions(regex = true), "x").error)
        assertEquals(-1, TextSearch.matchAt("abc", 0, "(", FindOptions(regex = true)))
    }

    @Test
    fun search_timeout() {
        val text = "a".repeat(30)
        // (a+)+b: exponential on a plain backtracking engine; newer JDKs memoize it. Either way it never hangs.
        val started = System.currentTimeMillis()
        val spec = TextSearch.findAll(text, "(a+)+b", FindOptions(regex = true), timeoutMs = 200)
        assertTrue(spec.error == "Pattern too slow" || (spec.error == null && spec.count == 0))
        assertTrue(System.currentTimeMillis() - started < 5_000)
        // a pattern that backtracks exponentially on every JDK
        val slow = "(.*a){20}b"
        val t0 = System.currentTimeMillis()
        val r = TextSearch.findAll(text, slow, FindOptions(regex = true), timeoutMs = 200)
        assertEquals("Pattern too slow", r.error)
        assertEquals(0, r.count)
        assertTrue(System.currentTimeMillis() - t0 < 5_000)
        val stopped = TextSearch.findAll(text, slow, FindOptions(regex = true), isActive = { false })
        assertEquals("Pattern too slow", stopped.error)
        assertEquals("Pattern too slow", TextSearch.replaceAll(text, slow, FindOptions(regex = true), "", timeoutMs = 200).error)
    }

    @Test
    fun search_expandReplacementGroups() {
        val text = "John Smith"
        val q = "(\\w+) (?<last>\\w+)"
        val opt = FindOptions(regex = true)
        assertEquals("Smith, John\tJohn Smith \$5 \\ \n", TextSearch.expandReplacement(text, 0, q, opt, "\${last}, \$1\\t\$0 \\\$5 \\\\ \\n"))
        assertNull(TextSearch.expandReplacement(text, 1, "John", FindOptions(), "x"))
        assertEquals("\$1\\n", TextSearch.expandReplacement(text, 0, "John", FindOptions(), "\$1\\n"))
        // $12 is group 1 then "2" when there are fewer than 12 groups
        assertEquals("John2", TextSearch.expandReplacement(text, 0, q, opt, "\$12"))
    }

    @Test
    fun search_replaceAll_singleSpan() {
        val text = "xx one two one three one yy"
        val r = TextSearch.replaceAll(text, "one", FindOptions(), "1")
        assertEquals(3, r.count)
        assertEquals(3, r.from)
        assertEquals(24, r.to)
        assertEquals("1 two 1 three 1", r.replacement)
        assertEquals(text.replace("one", "1"), text.replaceRange(r.from, r.to, r.replacement))
        val g = TextSearch.replaceAll(text, "(o)ne", FindOptions(regex = true), "[\$1]")
        assertEquals(text.replace("one", "[o]"), text.replaceRange(g.from, g.to, g.replacement))
        val none = TextSearch.replaceAll(text, "zzz", FindOptions(), "1")
        assertEquals(0, none.count)
        assertNull(none.error)
    }

    @Test
    fun search_pages() {
        val sb = StringBuilder()
        for (i in 0 until 500) {
            sb.append("row ").append(i)
            if (i % 7 == 0) sb.append(" Needle and needle")
            sb.append('\n')
        }
        val (idx, src) = index(sb.toString().toByteArray(), DocEncoding("UTF-8", false), 300)
        var lastFraction = 0f
        val m = TextSearch.searchPages(idx, src, "needle", FindOptions(), 10_000, { true }) { _, f -> lastFraction = f }
        assertNull(m.error)
        assertFalse(m.capped)
        val expectedRows = (0 until 500).filter { it % 7 == 0 }
        assertEquals(expectedRows.size * 2, m.rows.size)
        assertEquals(expectedRows.flatMap { listOf(it, it) }, m.rows.toList())
        val (rows, _) = allRows(idx, src)
        for (k in m.rows.indices) assertEquals("needle", rows[m.rows[k]].substring(m.starts[k], m.ends[k]).lowercase())
        assertEquals(1f, lastFraction)
        val capped = TextSearch.searchPages(idx, src, "needle", FindOptions(matchCase = true), 5, { true }) { _, _ -> }
        assertEquals(5, capped.rows.size)
        assertTrue(capped.capped)
        assertNotNull(TextSearch.searchPages(idx, src, "(", FindOptions(regex = true), 5, { true }) { _, _ -> }.error)
    }

    // ---------------------------------------------------------------- undo

    private fun ins(at: Int, s: String, t: Long) = TextEdit(at, "", s, at, at + s.length, t)

    @Test
    fun undo_typingMerges_newlineBreaks() {
        val u = UndoStack()
        u.record(ins(0, "a", 0))
        u.record(ins(1, "b", 100))
        u.record(ins(2, "c", 200))
        u.record(ins(3, "\n", 300))
        u.record(ins(4, "d", 400))
        val d = u.undo()!!
        assertEquals("d", d.inserted)
        assertEquals(4, d.start)
        val abc = u.undo()!!
        assertEquals("abc\n", abc.inserted)
        assertEquals(0, abc.start)
        assertEquals(0, abc.selBefore)
        assertEquals(4, abc.selAfter)
        assertFalse(u.canUndo())
        // a pause of 1.5 s starts a new step
        val v = UndoStack()
        v.record(ins(0, "a", 0))
        v.record(ins(1, "b", 1_600))
        assertEquals("b", v.undo()!!.inserted)
        // breakGroup and NEVER start new steps
        val w = UndoStack()
        w.record(ins(0, "a", 0))
        w.breakGroup()
        w.record(ins(1, "b", 10))
        w.record(ins(2, "pasted", 20), MergeHint.NEVER)
        w.record(ins(8, "c", 30))
        assertEquals("c", w.undo()!!.inserted)
        assertEquals("pasted", w.undo()!!.inserted)
        assertEquals("b", w.undo()!!.inserted)
        // FORCE merges the auto-indent into the Enter step even after a newline
        val f = UndoStack()
        f.record(ins(5, "\n", 0))
        f.record(ins(6, "    ", 10), MergeHint.FORCE)
        assertEquals("\n    ", f.undo()!!.inserted)
        // no-op edits are ignored
        val n = UndoStack()
        n.record(TextEdit(0, "x", "x", 0, 1, 0))
        assertFalse(n.canUndo())
    }

    @Test
    fun undo_backspaceRunMerges() {
        val u = UndoStack()
        u.record(TextEdit(4, "o", "", 5, 4, 0))
        u.record(TextEdit(3, "l", "", 4, 3, 100))
        u.record(TextEdit(2, "l", "", 3, 2, 200))
        val e = u.undo()!!
        assertEquals(2, e.start)
        assertEquals("llo", e.removed)
        assertEquals("", e.inserted)
        assertEquals(5, e.selBefore)
        assertEquals(2, e.selAfter)
        assertFalse(u.canUndo())
    }

    @Test
    fun undo_imeComposingMerges() {
        val u = UndoStack()
        u.record(TextEdit(0, "", "h", 0, 1, 0))
        u.record(TextEdit(0, "h", "he", 1, 2, 50))
        u.record(TextEdit(0, "he", "hel", 2, 3, 100))
        u.record(TextEdit(0, "hel", "help", 3, 4, 150))
        // the IME deletes a composed char, then commits
        u.record(TextEdit(3, "p", "", 4, 3, 200))
        u.record(TextEdit(3, "", "lo", 3, 5, 250))
        val e = u.undo()!!
        assertEquals(0, e.start)
        assertEquals("", e.removed)
        assertEquals("hello", e.inserted)
        assertFalse(u.canUndo())
        assertEquals("hello", u.redo()!!.inserted)
    }

    @Test
    fun undo_savedPointAndRevision() {
        val u = UndoStack()
        assertTrue(u.isAtSaved())
        val r0 = u.revision()
        u.record(ins(0, "a", 0))
        val r1 = u.revision()
        assertTrue(r1 != r0)
        assertFalse(u.isAtSaved())
        u.record(ins(1, "b", 10))
        assertEquals("merging keeps the id", r1, u.revision())
        u.markSaved()
        assertTrue(u.isAtSaved())
        u.record(ins(2, "c", 20))
        assertFalse("after markSaved the next edit is a new step", u.isAtSaved())
        val r2 = u.revision()
        assertTrue(r2 != r1)
        u.undo()
        assertTrue(u.isAtSaved())
        assertEquals(r1, u.revision())
        u.undo()
        assertFalse(u.isAtSaved())
        assertEquals(r0, u.revision())
        u.redo()
        assertTrue(u.isAtSaved())
        u.redo()
        assertEquals(r2, u.revision())
        u.clear()
        assertFalse(u.canUndo())
        assertFalse(u.canRedo())
        assertTrue(u.isAtSaved())
    }

    @Test
    fun undo_trimDropsSavedPoint() {
        val u = UndoStack(maxSteps = 3)
        for (i in 0 until 4) u.record(ins(i, "x", i * 10L), MergeHint.NEVER)
        var undone = 0
        while (u.undo() != null) undone++
        assertEquals(3, undone)
        assertFalse("the saved (initial) state was trimmed", u.isAtSaved())
        val c = UndoStack(maxSteps = 100, maxChars = 10)
        c.record(ins(0, "12345678", 0), MergeHint.NEVER)
        c.record(ins(8, "abcdef", 10), MergeHint.NEVER)
        assertEquals("abcdef", c.undo()!!.inserted)
        assertNull(c.undo())
        c.markSaved()
        assertTrue(c.isAtSaved())
    }

    @Test
    fun undo_redoTailDropped() {
        val u = UndoStack()
        u.record(ins(0, "a", 0), MergeHint.NEVER)
        u.record(ins(1, "b", 10), MergeHint.NEVER)
        assertEquals("b", u.undo()!!.inserted)
        assertTrue(u.canRedo())
        u.record(ins(1, "c", 20))
        assertFalse(u.canRedo())
        assertNull(u.redo())
        assertEquals("c", u.undo()!!.inserted)
        assertEquals("a", u.undo()!!.inserted)
    }

    // ---------------------------------------------------------------- line starts

    @Test
    fun lineStarts_randomEditsEqualRebuild() {
        val rnd = Random(11)
        val alphabet = "ab\n\ncd e\n"
        fun randomText(n: Int) = String(CharArray(n) { alphabet[rnd.nextInt(alphabet.length)] })
        val sb = StringBuilder(randomText(500))
        val ls = LineStarts.of(sb)
        for (step in 0 until 2000) {
            val start = rnd.nextInt(sb.length + 1)
            val end = (start + rnd.nextInt(20)).coerceAtMost(sb.length)
            val removed = sb.substring(start, end)
            val inserted = randomText(rnd.nextInt(15))
            sb.replace(start, end, inserted)
            ls.applyEdit(start, removed, inserted)
            if (step % 50 == 0 || step == 1999) {
                val fresh = LineStarts.of(sb)
                assertEquals(fresh.lineCount, ls.lineCount)
                for (i in 0 until fresh.lineCount) assertEquals(fresh.startOf(i), ls.startOf(i))
                for (k in 0 until 20) {
                    val o = rnd.nextInt(sb.length + 1)
                    assertEquals(fresh.lineOf(o), ls.lineOf(o))
                }
            }
        }
        val simple = LineStarts.of("ab\ncd\n")
        assertEquals(3, simple.lineCount)
        assertEquals(1, simple.lineOf(3))
        assertEquals(0, simple.lineOf(2))
        assertEquals(6, simple.startOf(2))
    }

    // ---------------------------------------------------------------- indentation

    @Test
    fun indent_detect_autoIndent_indentOutdent() {
        assertEquals(IndentStyle(true, 4), TextIndent.detect("\tfoo\n\tbar\nbaz\n  qux\n"))
        assertEquals(IndentStyle(false, 2), TextIndent.detect("a {\n  b {\n    c\n  }\n  d\n}\n"))
        assertEquals(IndentStyle(false, 4), TextIndent.detect("a\n    b\n        c\n"))
        assertEquals(IndentStyle(false, 4), TextIndent.detect(""))
        assertEquals("    ", IndentStyle(false, 4).unit)
        assertEquals("\t", IndentStyle(true, 4).unit)

        val code = "  if (x) {  \n"
        assertEquals("      ", TextIndent.autoIndent(code, 12, IndentStyle(false, 4), true))
        assertEquals("  ", TextIndent.autoIndent(code, 12, IndentStyle(false, 4), false))
        assertEquals("\t", TextIndent.autoIndent("\tfoo\n", 4, IndentStyle(true, 4), true))
        assertEquals("", TextIndent.autoIndent("foo\n", 3, IndentStyle(false, 4), true))

        val text = "a\nb\nc"
        val ind = TextIndent.indentLines(text, 0, 3, IndentStyle(false, 2))
        assertEquals(0, ind.start)
        assertEquals(3, ind.end)
        assertEquals("  a\n  b", ind.replacement)
        assertEquals(0, ind.selStart)
        assertEquals(7, ind.selEnd)
        val after = text.replaceRange(ind.start, ind.end, ind.replacement)
        assertEquals("  a\n  b\nc", after)
        val out = TextIndent.outdentLines(after, ind.selStart, ind.selEnd, IndentStyle(false, 2))
        assertEquals("a\nb", out.replacement)
        assertEquals(text, after.replaceRange(out.start, out.end, out.replacement))
        assertEquals(0, out.selStart)
        assertEquals(3, out.selEnd)
        // a selection ending at a line start leaves that line alone
        assertEquals("\ta\n", TextIndent.indentLines("a\nb", 0, 2, IndentStyle(true, 4)).replacement + "\n")
        // a cursor on an empty line still indents
        val empty = TextIndent.indentLines("", 0, 0, IndentStyle(true, 4))
        assertEquals("\t", empty.replacement)
        assertEquals(1, empty.selStart)
        assertEquals(1, empty.selEnd)
        // outdent removes one tab or up to width spaces
        assertEquals("\tx\n y", TextIndent.outdentLines("\t\tx\n   y", 0, 8, IndentStyle(false, 2)).replacement)
    }

    @Test
    fun expandTabs_map() {
        val r = TextIndent.expandTabs("a\tb", 4)
        assertEquals("a   b", r.text)
        assertArrayEquals(intArrayOf(0, 1, 4, 5), r.map)
        val two = TextIndent.expandTabs("\t\t")
        assertEquals(" ".repeat(8), two.text)
        assertArrayEquals(intArrayOf(0, 4, 8), two.map)
        val none = TextIndent.expandTabs("no tabs")
        assertEquals("no tabs", none.text)
        assertNull(none.map)
    }

    // ---------------------------------------------------------------- drafts, versions, memory, URIs

    @Test
    fun drafts_roundTrip_badHeader() {
        val dir = tempDir()
        val drafts = TextDrafts(File(dir, "text-drafts"))
        val target = "/storage/emulated/0/odd\nname\\x.txt"
        val meta = DraftMeta(target, DocEncoding("windows-1252", true), LineEnding.CRLF, 1234L, 5678L, "abcdef", 99L)
        val text = "line1\n\nline3 é\n"
        assertTrue(drafts.write(target, meta, text))
        val back = drafts.read(target)
        assertNotNull(back)
        val (m, t) = back!!
        assertEquals(text, t)
        assertEquals(target, m.target)
        assertEquals(DocEncoding("windows-1252", true), m.encoding)
        assertEquals(LineEnding.CRLF, m.ending)
        assertEquals(1234L, m.baseSize)
        assertEquals(5678L, m.baseModified)
        assertEquals("abcdef", m.baseHash)
        assertEquals(99L, m.savedAt)
        assertEquals(target, drafts.meta(target)!!.target)
        assertTrue(drafts.dir.listFiles()!!.all { it.name.endsWith(".draft") })
        // unknown keys are ignored
        val f = File(drafts.dir, TextKeys.sha1Hex(target) + ".draft")
        val raw = f.readText()
        f.writeText(raw.replaceFirst("\n", "\nfuture=1\n"))
        assertEquals(text, drafts.read(target)!!.second)
        // a bad header gives null
        f.writeText("GARBAGE\n\ntext")
        assertNull(drafts.read(target))
        assertNull(drafts.meta(target))
        f.writeText("UNICORN-DRAFT 1\ntarget=x\n\ntext")
        assertNull(drafts.read(target))
        drafts.delete(target)
        assertNull(drafts.read(target))
        // prune: too old, then too many
        for (i in 0 until 5) drafts.write("/t$i", DraftMeta("/t$i", DocEncoding("UTF-8", false), LineEnding.LF, 0, 0, "", 1000L + i), "x")
        drafts.write("/old", DraftMeta("/old", DocEncoding("UTF-8", false), LineEnding.LF, 0, 0, "", 1L), "x")
        drafts.prune(now = 2000L, maxAgeMs = 1500L, maxCount = 3)
        assertNull(drafts.read("/old"))
        assertEquals(listOf("/t2", "/t3", "/t4"), (0 until 5).map { "/t$it" }.filter { drafts.meta(it) != null })
    }

    @Test
    fun versions_keepTen_readsLegacyTxt() {
        val root = tempDir()
        val v = TextVersions(root)
        val target = "/storage/emulated/0/a.txt"
        val legacyDir = File(root, TextKeys.sha1Hex(target))
        legacyDir.mkdirs()
        File(legacyDir, "1000.txt").writeText("old", Charsets.UTF_8)
        assertTrue(v.save(target, bytes(1, 2, 3), now = 2000L))
        val two = v.list(target)
        assertEquals(listOf(2000L, 1000L), two.map { it.time })
        assertArrayEquals("old".toByteArray(), v.read(two[1]))
        assertArrayEquals(bytes(1, 2, 3), v.read(two[0]))
        assertEquals(3L, two[0].size)
        for (i in 1..12) assertTrue(v.save(target, byteArrayOf(i.toByte()), now = 3000L + i))
        val all = v.list(target)
        assertEquals(10, all.size)
        assertEquals((12 downTo 3).map { 3000L + it }, all.map { it.time })
        assertFalse(File(legacyDir, "1000.txt").exists())
        // same millisecond twice: both kept
        v.save("/b", bytes(1), now = 5L)
        v.save("/b", bytes(2), now = 5L)
        assertEquals(2, v.list("/b").size)
        assertTrue(v.list("/never").isEmpty())
    }

    @Test
    fun memory_codec() {
        val m = FileMemory(120, 4567, 145, true)
        val s = FileMemoryCodec.encode(m)
        assertEquals("v1,120,4567,145,1", s)
        val back = FileMemoryCodec.decode(s)!!
        assertEquals(120, back.line)
        assertEquals(4567, back.cursor)
        assertEquals(145, back.fontTenths)
        assertTrue(back.wrap)
        assertFalse(FileMemoryCodec.decode("v1,0,0,100,0")!!.wrap)
        assertNull(FileMemoryCodec.decode(null))
        assertNull(FileMemoryCodec.decode(""))
        assertNull(FileMemoryCodec.decode("v2,1,2,3,1"))
        assertNull(FileMemoryCodec.decode("v1,a,2,3,1"))
        assertNull(FileMemoryCodec.decode("v1,1,2,3"))
    }

    @Test
    fun uriPaths_docIds() {
        val ext = "com.android.externalstorage.documents"
        val dl = "com.android.providers.downloads.documents"
        val root = "/storage/emulated/0"
        assertEquals("$root/Download/a.txt", TextUriPaths.fromDocumentId(ext, "primary:Download/a.txt", root))
        assertEquals("$root/Documents/x", TextUriPaths.fromDocumentId(ext, "home:x", root))
        assertEquals("/storage/ABCD-1234/x/y", TextUriPaths.fromDocumentId(ext, "ABCD-1234:x/y", root))
        assertEquals("/storage/emulated/0/Download/a.txt", TextUriPaths.fromDocumentId(dl, "raw:/storage/emulated/0/Download/a.txt", root))
        assertNull(TextUriPaths.fromDocumentId(dl, "msf:123", root))
        assertNull(TextUriPaths.fromDocumentId(dl, "1234", root))
        assertNull(TextUriPaths.fromDocumentId("com.example.provider", "primary:a.txt", root))
        assertNull(TextUriPaths.fromDocumentId(ext, "primary:Download/../../etc/x", root))
        assertNull(TextUriPaths.fromDocumentId(dl, "raw:relative/a.txt", root))
        assertNull(TextUriPaths.fromDocumentId(ext, "nocolon", root))

        assertEquals("abc.txt", TextUriPaths.cleanName("a/b\u0001c.txt"))
        assertEquals("untitled", TextUriPaths.cleanName(""))
        assertEquals("untitled", TextUriPaths.cleanName(".."))
        assertEquals("untitled", TextUriPaths.cleanName("."))
        assertEquals("untitled", TextUriPaths.cleanName("/\n/"))
        val long = TextUriPaths.cleanName("x".repeat(200) + ".txt")
        assertTrue(long.endsWith(".txt"))
        assertEquals(120, long.toByteArray().size)
        val wide = TextUriPaths.cleanName("中".repeat(100) + ".md")
        assertTrue(wide.endsWith(".md"))
        assertTrue(wide.toByteArray().size <= 120)
        assertFalse(wide.contains('�'))
        val emoji = TextUriPaths.cleanName("😀".repeat(60))
        assertTrue(emoji.toByteArray().size <= 120)
        assertEquals(emoji, String(emoji.toByteArray(), Charsets.UTF_8))
    }

    @Test
    fun sha1Hex_matchesLegacy() {
        fun legacy(s: String): String = try {
            MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        } catch (t: Throwable) { s.hashCode().toString(16) }
        for (s in listOf("", "abc", "/storage/emulated/0/Download/notes.txt", "ünïcødé 😀", "content://x/y"))
            assertEquals(legacy(s), TextKeys.sha1Hex(s))
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", TextKeys.sha1Hex("abc"))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", TextKeys.hex(TextKeys.sha256("abc".toByteArray())))
        assertEquals(TextKeys.hex(TextKeys.sha256("ab".toByteArray())), TextKeys.hex(TextKeys.sha256("abc".toByteArray(), 2)))
        assertEquals("00ff10", TextKeys.hex(bytes(0, 255, 16)))
    }
}
