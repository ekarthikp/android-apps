package com.karthik.unicorn

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.regex.Matcher
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

// Text editor engine: pure Kotlin + java.* only (no android, no androidx, no other project file).
// See docs/text-editor-design.md section 4. Tested by TextEngineTest (plain JUnit4).

// ==================================================================== 4.1 limits and keys

object TextLimits {
    const val DOC_MAX: Long = 1L shl 20
    const val EDIT_MAX: Long = 2L shl 20
    const val LONG_LINE_MAX = 10_000
    const val ROW_BYTES = 4096
    const val PAGE_ROWS = 64
    const val PAGE_CACHE = 48
    const val MAX_MATCHES = 10_000
    const val REGEX_TIMEOUT_MS = 2_000L
    const val CLIP_MAX = 200_000
    const val SNIFF_BYTES = 65_536
    const val UNDO_MAX_STEPS = 2_000
    const val UNDO_MAX_CHARS = 8_000_000
    const val TAB_WIDTH = 4
}

object TextKeys {
    /** SHA-1 of the UTF-8 bytes, lowercase hex. Same algorithm (and fallback) as the 1.1 editor, so old version folders stay found. */
    fun sha1Hex(s: String): String = try {
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    } catch (t: Throwable) { s.hashCode().toString(16) }

    fun sha256(bytes: ByteArray, len: Int = bytes.size): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(bytes, 0, len.coerceIn(0, bytes.size))
        return md.digest()
    }

    fun hex(bytes: ByteArray): String {
        val digits = "0123456789abcdef"
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xff
            sb.append(digits[v ushr 4]).append(digits[v and 0x0f])
        }
        return sb.toString()
    }
}

// ==================================================================== 4.2 encodings and line endings

enum class LineEnding(val label: String, val chars: String) { LF("LF", "\n"), CRLF("CRLF", "\r\n"), CR("CR", "\r") }

/** charset = a canonical name from TextCharsets.NAMES; bom only for UTF-8 / UTF-16LE / UTF-16BE. */
data class DocEncoding(val charset: String, val bom: Boolean)

object TextCharsets {
    val NAMES: List<String> = listOf("UTF-8", "UTF-16LE", "UTF-16BE", "windows-1252", "ISO-8859-1", "GBK", "Big5", "Shift_JIS", "EUC-KR")

    fun label(e: DocEncoding): String {
        val base = when (e.charset) {
            "UTF-16LE" -> "UTF-16 LE"
            "UTF-16BE" -> "UTF-16 BE"
            "windows-1252" -> "Windows-1252"
            else -> e.charset
        }
        val bomOk = e.charset == "UTF-8" || e.charset == "UTF-16LE" || e.charset == "UTF-16BE"
        return if (e.bom && bomOk) "$base BOM" else base
    }

    fun longLabel(name: String): String = when (name) {
        "windows-1252" -> "Windows-1252 (Western)"
        "GBK" -> "GBK (Chinese, simplified)"
        "Big5" -> "Big5 (Chinese, traditional)"
        "Shift_JIS" -> "Shift_JIS (Japanese)"
        "EUC-KR" -> "EUC-KR (Korean)"
        "ISO-8859-1" -> "ISO-8859-1 (Latin-1)"
        "UTF-16LE" -> "UTF-16 LE"
        "UTF-16BE" -> "UTF-16 BE"
        else -> name
    }

    fun resolve(name: String): Charset? {
        val candidates = when (name) {
            "Shift_JIS" -> listOf("windows-31j", "Shift_JIS")
            "EUC-KR" -> listOf("x-windows-949", "EUC-KR")
            "GBK" -> listOf("GBK", "GB18030")
            else -> listOf(name)
        }
        for (c in candidates) {
            try {
                if (Charset.isSupported(c)) return Charset.forName(c)
            } catch (t: Throwable) { }
        }
        return null
    }

    fun bomBytes(e: DocEncoding): ByteArray {
        if (!e.bom) return ByteArray(0)
        return when (e.charset) {
            "UTF-8" -> byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
            "UTF-16LE" -> byteArrayOf(0xFF.toByte(), 0xFE.toByte())
            "UTF-16BE" -> byteArrayOf(0xFE.toByte(), 0xFF.toByte())
            else -> ByteArray(0)
        }
    }

    /** The charset to use for e, ISO-8859-1 when it is not supported on this runtime. */
    internal fun charsetOf(e: DocEncoding): Charset = resolve(e.charset) ?: Charsets.ISO_8859_1

    /** Strict decode of bytes[off, off + len). allowCutTail: an incomplete sequence in the last 3 bytes is accepted. Null on error. */
    internal fun strictDecode(cs: Charset, bytes: ByteArray, off: Int, len: Int, allowCutTail: Boolean): String? = try {
        val dec = cs.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        val inBuf = ByteBuffer.wrap(bytes, off, len)
        val out = CharBuffer.allocate(len + 16)
        val r = dec.decode(inBuf, out, !allowCutTail)
        if (r.isError) null
        else if (allowCutTail) {
            if (inBuf.remaining() > 3) null else { out.flip(); out.toString() }
        } else {
            val f = dec.flush(out)
            if (f.isError || inBuf.hasRemaining()) null else { out.flip(); out.toString() }
        }
    } catch (t: Throwable) { null }
}

data class Sniff(val encoding: DocEncoding, val binary: Boolean)

object EncodingDetector {
    private val LEGACY = listOf("GBK", "Big5", "Shift_JIS", "EUC-KR")
    /** Fewer decoded non-ASCII chars than this: a legacy CJK score is not trusted. */
    private const val MIN_LEGACY_CHARS = 4
    /** Legacy scores this close to the best count as a tie. */
    private const val TIE = 0.05
    /** Latin-1 / windows-1252 punctuation and letters outside U+00C0..U+00FF that real Western text uses. */
    private const val LATIN_EXTRA = "\u00a0\u00aa\u00ba\u00b5\u00a1\u00bf\u00ab\u00bb\u00b7\u00a7\u00b0\u00a3\u00a2\u00a5\u00a9\u00ae" +
        "\u20ac\u2122\u201a\u201e\u2026\u2018\u2019\u201c\u201d\u2022\u2013\u2014\u2039\u203a\u0152\u0153\u0160\u0161\u017d\u017e\u0178\u0192"

    fun detect(head: ByteArray, len: Int, localeLanguage: String): Sniff {
        val n = len.coerceIn(0, head.size)
        fun b(i: Int) = head[i].toInt() and 0xff
        // 1. BOM
        if (n >= 3 && b(0) == 0xEF && b(1) == 0xBB && b(2) == 0xBF) return Sniff(DocEncoding("UTF-8", true), false)
        if (n >= 4 && b(0) == 0xFF && b(1) == 0xFE && b(2) == 0 && b(3) == 0) return Sniff(DocEncoding("ISO-8859-1", false), true)
        if (n >= 2 && b(0) == 0xFF && b(1) == 0xFE) return Sniff(DocEncoding("UTF-16LE", true), false)
        if (n >= 2 && b(0) == 0xFE && b(1) == 0xFF) return Sniff(DocEncoding("UTF-16BE", true), false)
        // 2. UTF-16 without BOM
        val w = minOf(n, 4096) and 1.inv()
        if (w >= 2) {
            var evenZero = 0
            var oddZero = 0
            val pairs = w / 2
            var i = 0
            while (i < w) {
                if (b(i) == 0) evenZero++
                if (b(i + 1) == 0) oddZero++
                i += 2
            }
            if (oddZero * 100 >= pairs * 30 && evenZero * 100 <= pairs * 5) return Sniff(DocEncoding("UTF-16LE", false), false)
            if (evenZero * 100 >= pairs * 30 && oddZero * 100 <= pairs * 5) return Sniff(DocEncoding("UTF-16BE", false), false)
        }
        // 3. binary
        var ctl = 0
        for (i in 0 until n) {
            val c = b(i)
            if (c == 0) return Sniff(DocEncoding("ISO-8859-1", false), true)
            if (c <= 0x08 || c in 0x0E..0x1A || c in 0x1C..0x1F) ctl++
        }
        if (n > 0 && ctl * 100 > n * 5) return Sniff(DocEncoding("ISO-8859-1", false), true)
        // 4. strict UTF-8 (pure ASCII counts)
        if (TextCharsets.strictDecode(Charsets.UTF_8, head, 0, n, allowCutTail = true) != null) return Sniff(DocEncoding("UTF-8", false), false)
        // 5a. mostly ASCII with scattered accented Latin letters: windows-1252 (stops "für" passing as one GBK char)
        val cp = TextCharsets.resolve("windows-1252")
        val cpText = if (cp == null) null else TextCharsets.strictDecode(cp, head, 0, n, allowCutTail = false)
        if (cpText != null && looksLatin(head, n, cpText)) return Sniff(DocEncoding("windows-1252", false), false)
        // 5b. legacy double-byte charsets, scored by the share of non-ASCII chars in their script.
        // Scores within TIE of the best are a tie, broken by the share of the charset's own script
        // (kana for Shift_JIS, hangul for EUC-KR; Han is shared by all), then the locale, then the list order.
        val preferred = localePreference(localeLanguage)
        var best: String? = null
        var bestScore = -1.0
        val scored = ArrayList<Triple<String, Double, Double>>()
        for (name in LEGACY) {
            val cs = TextCharsets.resolve(name) ?: continue
            val s = TextCharsets.strictDecode(cs, head, 0, n, allowCutTail = true) ?: continue
            var nonAscii = 0
            var inScript = 0
            var own = 0
            for (ch in s) {
                if (ch.code < 0x80) continue
                nonAscii++
                val c = ch.code
                val ok = when (name) {
                    "GBK", "Big5" -> c in 0x4E00..0x9FFF
                    "Shift_JIS" -> c in 0x3040..0x30FF || c in 0x4E00..0x9FFF || c in 0x3000..0x303F ||
                        c in 0xFF00..0xFF60 || c in 0xFFE0..0xFFEF   // not halfwidth katakana: Big5 bytes decode to it
                    else -> c in 0xAC00..0xD7AF
                }
                if (ok) inScript++
                val distinct = when (name) {
                    "Shift_JIS" -> c in 0x3040..0x30FF
                    "EUC-KR" -> c in 0xAC00..0xD7AF
                    else -> false
                }
                if (distinct) own++
            }
            if (nonAscii < MIN_LEGACY_CHARS) continue
            val score = inScript.toDouble() / nonAscii
            if (score < 0.6) continue
            scored.add(Triple(name, score, own.toDouble() / nonAscii))
            if (score > bestScore) bestScore = score
        }
        var bestOwn = -1.0
        for ((name, score, own) in scored) {
            if (score < bestScore - TIE) continue
            val better = best == null || own > bestOwn || (own == bestOwn && name == preferred && best != preferred)
            if (better) { best = name; bestOwn = own }
        }
        if (best != null) return Sniff(DocEncoding(best, false), false)
        // 6. windows-1252 when it decodes strictly, else ISO-8859-1 (always decodes, byte-lossless)
        if (cpText != null) return Sniff(DocEncoding("windows-1252", false), false)
        return Sniff(DocEncoding("ISO-8859-1", false), false)
    }

    /**
     * Mostly ASCII (at most 30% high bytes), high bytes in short runs (none over 3 bytes, at least half of them
     * single bytes: a CJK character is always 2 bytes), and every non-ASCII char a Latin letter or common punctuation.
     */
    private fun looksLatin(head: ByteArray, n: Int, text: String): Boolean {
        var high = 0
        var runs = 0
        var singles = 0
        var run = 0
        for (i in 0..n) {
            val isHigh = i < n && (head[i].toInt() and 0x80) != 0
            if (isHigh) { high++; run++; continue }
            if (run > 0) {
                if (run > 3) return false
                runs++
                if (run == 1) singles++
                run = 0
            }
        }
        if (high == 0 || high * 100 > n * 30 || singles * 2 < runs) return false
        for (ch in text) {
            val c = ch.code
            if (c < 0x80) continue
            val letter = c in 0xC0..0xFF && c != 0xD7 && c != 0xF7
            if (!letter && LATIN_EXTRA.indexOf(ch) < 0) return false
        }
        return true
    }

    private fun localePreference(tag: String): String? {
        val parts = tag.split('-', '_').filter { it.isNotEmpty() }
        val lang = parts.firstOrNull()?.lowercase() ?: return null
        val region = parts.drop(1).firstOrNull { it.length == 2 }?.uppercase()
        return when (lang) {
            "zh" -> when (region) { "CN", "SG" -> "GBK"; "TW", "HK" -> "Big5"; else -> null }
            "ja" -> "Shift_JIS"
            "ko" -> "EUC-KR"
            else -> null
        }
    }
}

class Decoded(
    val text: String,
    val ending: LineEnding,
    val mixedEndings: Boolean,
    val lossy: Boolean,
    val longestLine: Int,
    val longestLineNumber: Int,
    val lineCount: Int,
)

sealed class EncodeResult {
    class Ok(val bytes: ByteArray) : EncodeResult()
    class Unmappable(val count: Int, val firstOffset: Int) : EncodeResult()
}

object TextCodec {
    fun decode(bytes: ByteArray, len: Int, enc: DocEncoding): Decoded {
        val n = len.coerceIn(0, bytes.size)
        val bom = TextCharsets.bomBytes(enc)
        var off = 0
        if (bom.isNotEmpty() && n >= bom.size && (bom.indices).all { bytes[it] == bom[it] }) off = bom.size
        val cs = TextCharsets.resolve(enc.charset)
        val charset = cs ?: Charsets.ISO_8859_1
        val strict = TextCharsets.strictDecode(charset, bytes, off, n - off, allowCutTail = false)
        val raw = strict ?: String(bytes, off, n - off, charset)
        var lossy = cs == null || strict == null
        if (!lossy) {
            val again = raw.toByteArray(charset)
            if (again.size != n - off) lossy = true
            else for (i in again.indices) if (again[i] != bytes[off + i]) { lossy = true; break }
        }
        // normalise endings to '\n'
        var lf = 0
        var crlf = 0
        var cr = 0
        val sb = StringBuilder(raw.length)
        var lineLen = 0
        var longest = 0
        var longestNo = 1
        var lineNo = 1
        var terminators = 0
        var i = 0
        val L = raw.length
        while (i < L) {
            val c = raw[i]
            if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < L && raw[i + 1] == '\n') { crlf++; i++ } else if (c == '\r') cr++ else lf++
                sb.append('\n')
                if (lineLen > longest) { longest = lineLen; longestNo = lineNo }
                lineLen = 0
                lineNo++
                terminators++
            } else {
                sb.append(c)
                lineLen++
            }
            i++
        }
        if (lineLen > longest) { longest = lineLen; longestNo = lineNo }
        val lineCount = terminators + if (lineLen > 0) 1 else 0
        return Decoded(sb.toString(), dominant(lf, crlf, cr), mixed(lf, crlf, cr), lossy, longest, longestNo, lineCount)
    }

    fun encode(text: String, enc: DocEncoding, ending: LineEnding): EncodeResult {
        val cs = TextCharsets.charsetOf(enc)
        // '\n' and '\r' map in every supported charset, so unmappable offsets in the '\n' text are the same.
        val first = encodeStrict(cs, text)
        if (first is EncodeResult.Unmappable) return first
        val body = if (ending == LineEnding.LF) (first as EncodeResult.Ok).bytes
        else (encodeStrict(cs, text.replace("\n", ending.chars)) as? EncodeResult.Ok)?.bytes ?: return first
        val bom = TextCharsets.bomBytes(enc)
        if (bom.isEmpty()) return EncodeResult.Ok(body)
        val out = ByteArray(bom.size + body.size)
        System.arraycopy(bom, 0, out, 0, bom.size)
        System.arraycopy(body, 0, out, bom.size, body.size)
        return EncodeResult.Ok(out)
    }

    fun decodeRaw(bytes: ByteArray, off: Int, len: Int, enc: DocEncoding): String {
        val o = off.coerceIn(0, bytes.size)
        val l = len.coerceIn(0, bytes.size - o)
        return String(bytes, o, l, TextCharsets.charsetOf(enc))
    }

    internal fun dominant(lf: Int, crlf: Int, cr: Int): LineEnding = when {
        lf == 0 && crlf == 0 && cr == 0 -> LineEnding.LF
        lf >= crlf && lf >= cr -> LineEnding.LF
        crlf >= cr -> LineEnding.CRLF
        else -> LineEnding.CR
    }

    internal fun mixed(lf: Int, crlf: Int, cr: Int): Boolean =
        (if (lf > 0) 1 else 0) + (if (crlf > 0) 1 else 0) + (if (cr > 0) 1 else 0) > 1

    private fun encodeStrict(cs: Charset, s: String): EncodeResult {
        val enc = cs.newEncoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        val inBuf = CharBuffer.wrap(s)
        var out = ByteBuffer.allocate(maxOf(16, (s.length * enc.averageBytesPerChar()).toInt() + 16))
        var count = 0
        var firstOffset = -1
        fun grow() {
            val bigger = ByteBuffer.allocate(out.capacity() * 2 + 16)
            out.flip()
            bigger.put(out)
            out = bigger
        }
        while (true) {
            val r = enc.encode(inBuf, out, true)
            if (r.isUnderflow) break
            if (r.isOverflow) { grow(); continue }
            count++
            if (firstOffset < 0) firstOffset = inBuf.position()
            inBuf.position(inBuf.position() + r.length())
        }
        while (enc.flush(out).isOverflow) grow()
        if (count > 0) return EncodeResult.Unmappable(count, firstOffset)
        out.flip()
        val bytes = ByteArray(out.remaining())
        out.get(bytes)
        return EncodeResult.Ok(bytes)
    }
}

// ==================================================================== 4.3 paged row index

interface ByteSource : java.io.Closeable {
    val size: Long
    fun read(pos: Long, buf: ByteArray, off: Int, len: Int): Int
}

class FileByteSource(file: File) : ByteSource {
    private val raf = RandomAccessFile(file, "r")
    override val size: Long = raf.length()

    @Synchronized
    override fun read(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
        if (pos >= size) return -1
        if (len <= 0) return 0
        raf.seek(pos)
        return raf.read(buf, off, len)
    }

    @Synchronized
    override fun close() { raf.close() }
}

class ArrayByteSource(private val bytes: ByteArray) : ByteSource {
    override val size: Long = bytes.size.toLong()

    @Synchronized
    override fun read(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
        if (pos >= size || pos < 0) return -1
        val n = minOf(len.toLong(), size - pos).toInt()
        if (n <= 0) return 0
        System.arraycopy(bytes, pos.toInt(), buf, off, n)
        return n
    }

    override fun close() { }
}

class PageText(val page: Int, val firstRow: Int, val rows: Array<String>, val lineNumbers: IntArray)

class RowIndex(val encoding: DocEncoding) {
    @Volatile var rowCount: Int = 0
    @Volatile var lineCount: Int = 0
    @Volatile var done: Boolean = false
    @Volatile var bytesScanned: Long = 0L
    @Volatile var lfCount: Int = 0
    @Volatile var crlfCount: Int = 0
    @Volatile var crCount: Int = 0
    @Volatile var longestRowChars: Int = 0

    /** Window size of the scanner (tests use tiny windows to exercise buffer boundaries). */
    internal var bufferSize: Int = 64 * 1024

    private var pageStart = LongArray(16)
    private var pageFirstLine = IntArray(16)
    private var pageFirstIsCont = BooleanArray(16)

    private val utf16 = encoding.charset == "UTF-16LE" || encoding.charset == "UTF-16BE"
    private val unit = if (utf16) 2 else 1
    private val rowBytes = if (utf16) TextLimits.ROW_BYTES * 2 else TextLimits.ROW_BYTES
    private val family: Int = when (encoding.charset) {
        "UTF-8" -> FAM_UTF8
        "UTF-16LE" -> FAM_UTF16LE
        "UTF-16BE" -> FAM_UTF16BE
        "GBK", "Big5", "EUC-KR" -> FAM_DBCS
        "Shift_JIS" -> FAM_SJIS
        else -> FAM_SINGLE
    }

    fun build(src: ByteSource, isActive: () -> Boolean, onProgress: () -> Unit) {
        val sc = Scanner(src)
        var pos = startOffset(src)
        var rows = 0
        var lines = 0
        var curLine = 1
        var cont = false
        var lf = 0
        var crlf = 0
        var cr = 0
        var longest = 0
        var lastProgress = System.nanoTime()
        var cancelled = false
        rowCount = 0; lineCount = 0; done = false; bytesScanned = 0L
        while (true) {
            if ((rows and 0xFF) == 0 && !isActive()) { cancelled = true; break }
            if (!sc.next(pos)) break
            if (rows % TextLimits.PAGE_ROWS == 0) {
                val page = rows / TextLimits.PAGE_ROWS
                ensurePages(page + 1)
                pageStart[page] = sc.rowStart
                pageFirstLine[page] = curLine
                pageFirstIsCont[page] = cont
            }
            rows++
            if (!cont) lines++
            when (sc.kind) {
                K_LF -> lf++
                K_CRLF -> crlf++
                K_CR -> cr++
            }
            val chars = ((sc.contentEnd - sc.rowStart) / unit).toInt()
            if (chars > longest) longest = minOf(chars, TextLimits.ROW_BYTES)
            cont = sc.kind == K_CHOP
            if (!cont) curLine++
            pos = sc.next
            if ((rows and 0xFF) == 0) {
                publish(rows, lines, pos, lf, crlf, cr, longest)
                val now = System.nanoTime()
                if (now - lastProgress >= 100_000_000L) { lastProgress = now; onProgress() }
            }
        }
        publish(rows, lines, pos, lf, crlf, cr, longest)
        done = !cancelled
        onProgress()
    }

    fun readPage(src: ByteSource, page: Int): PageText {
        val rc = rowCount
        val pages = (rc + TextLimits.PAGE_ROWS - 1) / TextLimits.PAGE_ROWS
        if (page < 0 || page >= pages) return PageText(page, page * TextLimits.PAGE_ROWS, emptyArray(), IntArray(0))
        val first = page * TextLimits.PAGE_ROWS
        val n = minOf(TextLimits.PAGE_ROWS, rc - first)
        val sc = Scanner(src)
        var pos = pageStart[page]
        var cont = pageFirstIsCont[page]
        var line = pageFirstLine[page]
        val rows = ArrayList<String>(n)
        val nums = IntArray(n)
        for (i in 0 until n) {
            if (!sc.next(pos)) break
            val len = (sc.contentEnd - sc.rowStart).toInt()
            val bytes = readBytes(src, sc.rowStart, len)
            rows.add(TextCodec.decodeRaw(bytes, 0, bytes.size, encoding))
            nums[i] = if (cont) 0 else line
            cont = sc.kind == K_CHOP
            if (!cont) line++
            pos = sc.next
        }
        val arr = rows.toTypedArray()
        return PageText(page, first, arr, if (arr.size == n) nums else nums.copyOf(arr.size))
    }

    fun rowOfLine(src: ByteSource, line: Int): Int {
        val rc = rowCount
        if (rc == 0 || line <= 1) return 0
        val pages = (rc + TextLimits.PAGE_ROWS - 1) / TextLimits.PAGE_ROWS
        // key = firstLine * 2 + (continuation ? 1 : 0) is non-decreasing; find the last page with key <= 2 * line.
        val target = line.toLong() * 2
        var lo = 0
        var hi = pages - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            val key = pageFirstLine[mid].toLong() * 2 + if (pageFirstIsCont[mid]) 1 else 0
            if (key <= target) lo = mid else hi = mid - 1
        }
        val pt = readPage(src, lo)
        for (i in pt.lineNumbers.indices) if (pt.lineNumbers[i] == line) return pt.firstRow + i
        // past the end of what is indexed: the last row
        return if (line > lineCount) rc - 1 else (pt.firstRow + pt.rows.size - 1).coerceAtLeast(0)
    }

    fun dominantEnding(): LineEnding = TextCodec.dominant(lfCount, crlfCount, crCount)

    fun mixed(): Boolean = TextCodec.mixed(lfCount, crlfCount, crCount)

    private fun publish(rows: Int, lines: Int, pos: Long, lf: Int, crlf: Int, cr: Int, longest: Int) {
        lfCount = lf; crlfCount = crlf; crCount = cr
        longestRowChars = longest
        bytesScanned = pos
        lineCount = lines
        rowCount = rows   // last: readers read rowCount first, then the page arrays
    }

    private fun ensurePages(n: Int) {
        if (n <= pageStart.size) return
        var cap = pageStart.size
        while (cap < n) cap *= 2
        pageFirstLine = pageFirstLine.copyOf(cap)
        pageFirstIsCont = pageFirstIsCont.copyOf(cap)
        pageStart = pageStart.copyOf(cap)
    }

    private fun startOffset(src: ByteSource): Long {
        val bom = TextCharsets.bomBytes(encoding)
        if (bom.isEmpty()) return 0L
        val head = readBytes(src, 0L, bom.size)
        return if (head.size == bom.size && head.contentEquals(bom)) bom.size.toLong() else 0L
    }

    private fun readBytes(src: ByteSource, pos: Long, len: Int): ByteArray {
        val out = ByteArray(len)
        var got = 0
        while (got < len) {
            val n = src.read(pos + got, out, got, len - got)
            if (n <= 0) break
            got += n
        }
        return if (got == len) out else out.copyOf(got)
    }

    /** Splits rows the same way for build and readPage, so rows always line up. */
    private inner class Scanner(private val src: ByteSource) {
        private val size = src.size
        private val win = ByteArray(maxOf(4, bufferSize))
        private var winStart = 0L
        private var winLen = 0
        var rowStart = 0L
        var contentEnd = 0L
        var next = 0L
        var kind = K_EOF

        private fun byteAt(p: Long): Int {
            if (p < winStart || p >= winStart + winLen) {
                winStart = p
                winLen = 0
                while (winLen < win.size) {
                    val n = src.read(p + winLen, win, winLen, win.size - winLen)
                    if (n <= 0) break
                    winLen += n
                }
                if (winLen == 0) return -1
            }
            return win[(p - winStart).toInt()].toInt() and 0xff
        }

        private fun unitAt(p: Long): Int = when (family) {
            FAM_UTF16LE -> byteAt(p) or (byteAt(p + 1) shl 8)
            FAM_UTF16BE -> (byteAt(p) shl 8) or byteAt(p + 1)
            else -> byteAt(p)
        }

        private fun isLead(b: Int): Boolean =
            if (family == FAM_SJIS) b in 0x81..0x9F || b in 0xE0..0xFC else b in 0x81..0xFE

        /** Scans the row that starts at pos. False when there is no row (end of data). */
        fun next(pos: Long): Boolean {
            if (pos >= size) return false
            rowStart = pos
            var p = pos
            var lastB = pos
            var trail = false
            var prevHigh = false
            while (true) {
                if (p >= size) { contentEnd = size; next = size; kind = K_EOF; return true }
                val w = if (p + unit > size) (size - p).toInt() else unit
                val u = if (w == unit) unitAt(p) else -1
                if (u == 0x0A) { contentEnd = p; next = p + w; kind = K_LF; return true }
                if (u == 0x0D) {
                    contentEnd = p
                    if (p + 2L * unit <= size && unitAt(p + unit) == 0x0A) { next = p + 2L * unit; kind = K_CRLF }
                    else { next = p + w; kind = K_CR }
                    return true
                }
                val boundary = when (family) {
                    FAM_UTF8 -> u < 0 || (u and 0xC0) != 0x80
                    FAM_UTF16LE, FAM_UTF16BE -> !(prevHigh && u in 0xDC00..0xDFFF)
                    FAM_DBCS, FAM_SJIS -> !trail
                    else -> true
                }
                if (boundary) lastB = p
                if (p - rowStart >= rowBytes) {
                    val cut = if (lastB > rowStart) lastB else p
                    contentEnd = cut; next = cut; kind = K_CHOP
                    return true
                }
                when (family) {
                    FAM_UTF16LE, FAM_UTF16BE -> prevHigh = u in 0xD800..0xDBFF
                    FAM_DBCS, FAM_SJIS -> trail = if (trail) false else u >= 0 && isLead(u)
                }
                p += w
            }
        }
    }

    private companion object {
        const val FAM_SINGLE = 0
        const val FAM_UTF8 = 1
        const val FAM_UTF16LE = 2
        const val FAM_UTF16BE = 3
        const val FAM_DBCS = 4
        const val FAM_SJIS = 5
        const val K_EOF = 0
        const val K_LF = 1
        const val K_CRLF = 2
        const val K_CR = 3
        const val K_CHOP = 4
    }
}

// ==================================================================== 4.4 find and replace

data class FindOptions(val matchCase: Boolean = false, val wholeWord: Boolean = false, val regex: Boolean = false)
class FindResult(val starts: IntArray, val ends: IntArray, val capped: Boolean, val error: String?) { val count: Int get() = starts.size }
class ReplaceAllResult(val from: Int, val to: Int, val replacement: String, val count: Int, val error: String?)
class PagedMatches(val rows: IntArray, val starts: IntArray, val ends: IntArray, val capped: Boolean, val error: String?)
class SearchTimeout : RuntimeException()

object TextSearch {
    private const val TOO_SLOW = "Pattern too slow"

    fun compile(query: String, opt: FindOptions): Pattern {
        var flags = Pattern.MULTILINE
        if (!opt.matchCase) flags = flags or Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
        var p = if (opt.regex) query else Pattern.quote(query)
        if (opt.wholeWord) p = "(?<![\\p{L}\\p{N}_])(?:$p)(?![\\p{L}\\p{N}_])"
        return Pattern.compile(p, flags)
    }

    fun findAll(text: CharSequence, query: String, opt: FindOptions, limit: Int = TextLimits.MAX_MATCHES,
                timeoutMs: Long = TextLimits.REGEX_TIMEOUT_MS, isActive: () -> Boolean = { true }): FindResult {
        if (query.isEmpty()) return FindResult(IntArray(0), IntArray(0), false, null)
        val pattern = try { compile(query, opt) } catch (e: PatternSyntaxException) {
            return FindResult(IntArray(0), IntArray(0), false, "Invalid pattern: " + e.description)
        }
        val starts = IntList()
        val ends = IntList()
        var capped = false
        try {
            val m = pattern.matcher(TimedSeq(text, deadline(timeoutMs), isActive))
            var from = 0
            val len = text.length
            while (from <= len && m.find(from)) {
                if (starts.size >= limit) { capped = true; break }
                val s = m.start()
                val e = m.end()
                starts.add(s); ends.add(e)
                from = if (e == s) e + 1 else e
            }
        } catch (t: SearchTimeout) {
            return FindResult(IntArray(0), IntArray(0), false, TOO_SLOW)
        } catch (t: StackOverflowError) {
            return FindResult(IntArray(0), IntArray(0), false, TOO_SLOW)
        }
        return FindResult(starts.toArray(), ends.toArray(), capped, null)
    }

    fun matchAt(text: CharSequence, start: Int, query: String, opt: FindOptions): Int {
        val m = matcherAt(text, start, query, opt) ?: return -1
        return m.end()
    }

    fun expandReplacement(text: CharSequence, start: Int, query: String, opt: FindOptions, replacement: String): String? {
        val m = matcherAt(text, start, query, opt) ?: return null
        return if (opt.regex) expand(m, replacement) else replacement
    }

    fun replaceAll(text: String, query: String, opt: FindOptions, replacement: String,
                   timeoutMs: Long = TextLimits.REGEX_TIMEOUT_MS): ReplaceAllResult {
        if (query.isEmpty()) return ReplaceAllResult(0, 0, "", 0, null)
        val pattern = try { compile(query, opt) } catch (e: PatternSyntaxException) {
            return ReplaceAllResult(0, 0, "", 0, "Invalid pattern: " + e.description)
        }
        val sb = StringBuilder()
        var count = 0
        var first = -1
        var lastEnd = 0
        try {
            val m = pattern.matcher(TimedSeq(text, deadline(timeoutMs)) { true })
            var from = 0
            while (from <= text.length && m.find(from)) {
                val s = m.start()
                val e = m.end()
                if (first < 0) first = s else sb.append(text, lastEnd, s)
                sb.append(if (opt.regex) expand(m, replacement) else replacement)
                lastEnd = e
                count++
                from = if (e == s) e + 1 else e
            }
        } catch (t: SearchTimeout) {
            return ReplaceAllResult(0, 0, "", 0, TOO_SLOW)
        } catch (t: StackOverflowError) {
            return ReplaceAllResult(0, 0, "", 0, TOO_SLOW)
        }
        if (count == 0) return ReplaceAllResult(0, 0, "", 0, null)
        return ReplaceAllResult(first, lastEnd, sb.toString(), count, null)
    }

    fun searchPages(index: RowIndex, src: ByteSource, query: String, opt: FindOptions, limit: Int,
                    isActive: () -> Boolean, onProgress: (found: Int, fraction: Float) -> Unit): PagedMatches {
        val empty = IntArray(0)
        if (query.isEmpty()) return PagedMatches(empty, empty, empty, false, null)
        val pattern = try { compile(query, opt) } catch (e: PatternSyntaxException) {
            return PagedMatches(empty, empty, empty, false, "Invalid pattern: " + e.description)
        }
        val rows = IntList()
        val starts = IntList()
        val ends = IntList()
        var capped = false
        var page = 0
        try {
            outer@ while (isActive()) {
                val rc = index.rowCount
                val pages = (rc + TextLimits.PAGE_ROWS - 1) / TextLimits.PAGE_ROWS
                if (page >= pages) break
                val pt = index.readPage(src, page)
                for (i in pt.rows.indices) {
                    val row = pt.rows[i]
                    val m = pattern.matcher(TimedSeq(row, deadline(TextLimits.REGEX_TIMEOUT_MS), isActive))
                    var from = 0
                    while (from <= row.length && m.find(from)) {
                        if (starts.size >= limit) { capped = true; break@outer }
                        val s = m.start()
                        val e = m.end()
                        rows.add(pt.firstRow + i); starts.add(s); ends.add(e)
                        from = if (e == s) e + 1 else e
                    }
                }
                page++
                val total = if (index.done) pages else maxOf(pages, page + 1)
                onProgress(starts.size, (page.toFloat() / total).coerceIn(0f, 1f))
            }
        } catch (t: SearchTimeout) {
            if (!isActive()) return PagedMatches(rows.toArray(), starts.toArray(), ends.toArray(), capped, null)
            return PagedMatches(rows.toArray(), starts.toArray(), ends.toArray(), capped, TOO_SLOW)
        } catch (t: StackOverflowError) {
            return PagedMatches(rows.toArray(), starts.toArray(), ends.toArray(), capped, TOO_SLOW)
        }
        return PagedMatches(rows.toArray(), starts.toArray(), ends.toArray(), capped, null)
    }

    private fun deadline(timeoutMs: Long): Long = System.nanoTime() + timeoutMs * 1_000_000L

    /** A matcher positioned on a match that starts exactly at start, or null. */
    private fun matcherAt(text: CharSequence, start: Int, query: String, opt: FindOptions): Matcher? {
        if (query.isEmpty() || start < 0 || start > text.length) return null
        val pattern = try { compile(query, opt) } catch (e: PatternSyntaxException) { return null }
        return try {
            val m = pattern.matcher(text)
            m.useTransparentBounds(true)
            m.useAnchoringBounds(false)
            m.region(start, text.length)
            if (m.lookingAt()) m else null
        } catch (t: StackOverflowError) { null }
    }

    /** Regex replacement: $0-$99, ${name}, \n, \t, \\ and \$. Anything else is copied as typed. */
    private fun expand(m: Matcher, r: String): String {
        val sb = StringBuilder(r.length + 16)
        var i = 0
        val n = r.length
        while (i < n) {
            val c = r[i]
            if (c == '\\' && i + 1 < n) {
                when (r[i + 1]) {
                    'n' -> { sb.append('\n'); i += 2; continue }
                    't' -> { sb.append('\t'); i += 2; continue }
                    '\\' -> { sb.append('\\'); i += 2; continue }
                    '$' -> { sb.append('$'); i += 2; continue }
                }
                sb.append(c); i++; continue
            }
            if (c == '$' && i + 1 < n) {
                val d = r[i + 1]
                if (d in '0'..'9') {
                    var g = d - '0'
                    var used = 2
                    if (i + 2 < n && r[i + 2] in '0'..'9') {
                        val two = g * 10 + (r[i + 2] - '0')
                        if (two <= m.groupCount()) { g = two; used = 3 }
                    }
                    if (g <= m.groupCount()) {
                        m.group(g)?.let { sb.append(it) }
                        i += used
                        continue
                    }
                } else if (d == '{') {
                    val close = r.indexOf('}', i + 2)
                    if (close > i + 2) {
                        val name = r.substring(i + 2, close)
                        val v: String? = try { m.group(name) ?: "" } catch (t: IllegalArgumentException) { null }
                        if (v != null) { sb.append(v); i = close + 1; continue }
                    }
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString()
    }

    /** Throws SearchTimeout from charAt once the deadline passes or isActive() turns false. */
    private class TimedSeq(private val s: CharSequence, private val deadline: Long, private val isActive: () -> Boolean) : CharSequence {
        private var calls = 0
        override val length: Int get() = s.length
        override fun get(index: Int): Char {
            if ((++calls and 0x3FF) == 0 && (System.nanoTime() > deadline || !isActive())) throw SearchTimeout()
            return s[index]
        }
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = s.subSequence(startIndex, endIndex)
        override fun toString(): String = s.toString()
    }

    private class IntList {
        private var a = IntArray(16)
        var size = 0
            private set
        fun add(v: Int) {
            if (size == a.size) a = a.copyOf(a.size * 2)
            a[size++] = v
        }
        fun toArray(): IntArray = a.copyOf(size)
    }
}

// ==================================================================== 4.5 undo stack

class TextEdit(val start: Int, val removed: String, val inserted: String, val selBefore: Int, val selAfter: Int, val time: Long)

enum class MergeHint { AUTO, FORCE, NEVER }

class UndoStack(private val maxSteps: Int = TextLimits.UNDO_MAX_STEPS, private val maxChars: Int = TextLimits.UNDO_MAX_CHARS) {
    private class Step(var edit: TextEdit, val id: Long)

    private val steps = ArrayList<Step>()
    private var index = 0              // steps[0 until index] are applied
    private var counter = 0L
    private var baseId = 0L            // id of the state before steps[0]
    private var savedId: Long? = 0L    // null: the saved state is no longer reachable
    private var groupBroken = true
    private var totalChars = 0L

    fun record(e: TextEdit, hint: MergeHint = MergeHint.AUTO) {
        if (e.removed == e.inserted) return
        while (steps.size > index) {
            val s = steps.removeAt(steps.size - 1)
            totalChars -= weight(s.edit)
        }
        val last = if (index > 0 && !groupBroken) steps[index - 1] else null
        if (last != null && hint != MergeHint.NEVER) {
            val ok = hint == MergeHint.FORCE || autoMerges(last.edit, e)
            val merged = if (ok) compose(last.edit, e) else null
            if (merged != null) {
                totalChars += weight(merged) - weight(last.edit)
                last.edit = merged
                trim()
                return
            }
        }
        steps.add(Step(e, ++counter))
        index = steps.size
        totalChars += weight(e)
        groupBroken = hint == MergeHint.NEVER   // paste, replace: the next edit starts its own step
        trim()
    }

    fun canUndo(): Boolean = index > 0
    fun canRedo(): Boolean = index < steps.size

    fun undo(): TextEdit? {
        if (index == 0) return null
        index--
        groupBroken = true
        return steps[index].edit
    }

    fun redo(): TextEdit? {
        if (index >= steps.size) return null
        val e = steps[index].edit
        index++
        groupBroken = true
        return e
    }

    fun breakGroup() { groupBroken = true }

    fun markSaved() {
        savedId = revision()
        breakGroup()
    }

    fun isAtSaved(): Boolean = savedId != null && savedId == revision()

    fun revision(): Long = if (index == 0) baseId else steps[index - 1].id

    /** Forgets every step. The current text becomes the base state and counts as saved. */
    fun clear() {
        steps.clear()
        index = 0
        totalChars = 0L
        baseId = ++counter
        savedId = baseId
        groupBroken = true
    }

    private fun weight(e: TextEdit): Long = e.removed.length.toLong() + e.inserted.length

    private fun autoMerges(last: TextEdit, e: TextEdit): Boolean {
        val dt = e.time - last.time
        if (dt < 0 || dt >= 1_500) return false
        if (last.inserted.endsWith("\n")) return false
        val insEnd = last.start + last.inserted.length
        val typing = e.start in last.start..insEnd && e.start + e.removed.length <= insEnd
        val backspace = last.inserted.isEmpty() && e.inserted.isEmpty() && e.start + e.removed.length == last.start
        return typing || backspace
    }

    /** One edit equal to `a` then `b`, when b touches or overlaps what a inserted; null otherwise. */
    private fun compose(a: TextEdit, b: TextEdit): TextEdit? {
        val aStart = a.start
        val aEnd = a.start + a.inserted.length        // a's inserted text in the document after a
        val bStart = b.start
        val bEnd = b.start + b.removed.length
        if (bStart > aEnd || bEnd < aStart) return null
        val removed = StringBuilder()
        if (bStart < aStart) removed.append(b.removed, 0, aStart - bStart)
        removed.append(a.removed)
        if (bEnd > aEnd) removed.append(b.removed, aEnd - bStart, b.removed.length)
        val inserted = StringBuilder()
        if (bStart > aStart) inserted.append(a.inserted, 0, bStart - aStart)
        inserted.append(b.inserted)
        if (bEnd < aEnd) inserted.append(a.inserted, bEnd - aStart, a.inserted.length)
        return TextEdit(minOf(aStart, bStart), removed.toString(), inserted.toString(), a.selBefore, b.selAfter, b.time)
    }

    private fun trim() {
        while (steps.isNotEmpty() && (steps.size > maxSteps || totalChars > maxChars)) {
            val s = steps.removeAt(0)
            totalChars -= weight(s.edit)
            if (savedId == baseId) savedId = null
            baseId = s.id
            if (index > 0) index--
        }
    }
}

// ==================================================================== 4.6 line starts

class LineStarts private constructor(private var starts: IntArray, private var count: Int) {
    companion object {
        fun of(text: CharSequence): LineStarts {
            var a = IntArray(maxOf(16, text.length / 32))
            var n = 1
            a[0] = 0
            for (i in 0 until text.length) {
                if (text[i] == '\n') {
                    if (n == a.size) a = a.copyOf(a.size * 2)
                    a[n++] = i + 1
                }
            }
            return LineStarts(a, n)
        }
    }

    val lineCount: Int get() = count

    fun lineOf(offset: Int): Int {
        var lo = 0
        var hi = count - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (starts[mid] <= offset) lo = mid else hi = mid - 1
        }
        return lo
    }

    fun startOf(line: Int): Int = starts[line.coerceIn(0, count - 1)]

    fun applyEdit(start: Int, removed: CharSequence, inserted: CharSequence) {
        val rEnd = start + removed.length
        val delta = inserted.length - removed.length
        val i0 = upperBound(start)        // first line start > start
        val i1 = upperBound(rEnd)         // first line start > rEnd
        var k = 0
        for (j in 0 until inserted.length) if (inserted[j] == '\n') k++
        val newCount = count - (i1 - i0) + k
        if (newCount > starts.size) {
            var cap = starts.size
            while (cap < newCount) cap *= 2
            starts = starts.copyOf(cap)
        }
        System.arraycopy(starts, i1, starts, i0 + k, count - i1)
        var w = i0
        for (j in 0 until inserted.length) if (inserted[j] == '\n') starts[w++] = start + j + 1
        if (delta != 0) for (t in i0 + k until newCount) starts[t] += delta
        count = newCount
    }

    private fun upperBound(v: Int): Int {
        var lo = 0
        var hi = count
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (starts[mid] <= v) lo = mid + 1 else hi = mid
        }
        return lo
    }
}

// ==================================================================== 4.7 indentation and tabs

data class IndentStyle(val useTabs: Boolean, val width: Int) { val unit: String get() = if (useTabs) "\t" else " ".repeat(width) }
class LineEditResult(val start: Int, val end: Int, val replacement: String, val selStart: Int, val selEnd: Int)
class ExpandedRow(val text: String, val map: IntArray?)

object TextIndent {
    fun detect(text: CharSequence, maxLines: Int = 2000): IndentStyle {
        var tabLines = 0
        var spaceLines = 0
        val steps = IntArray(9)
        var prevIndent = -1
        var pos = 0
        var lines = 0
        val n = text.length
        while (pos < n && lines < maxLines) {
            var end = pos
            while (end < n && text[end] != '\n') end++
            lines++
            var spaces = 0
            var i = pos
            while (i < end && text[i] == ' ') { spaces++; i++ }
            val blank = (pos until end).all { text[it] == ' ' || text[it] == '\t' || text[it] == '\r' }
            if (!blank) {
                if (text[pos] == '\t') { tabLines++; prevIndent = -1 }
                else {
                    if (spaces > 0) spaceLines++
                    val pureSpaces = i >= end || text[i] != '\t'
                    if (pureSpaces) {
                        if (prevIndent >= 0) {
                            val d = spaces - prevIndent
                            if (d == 2 || d == 4 || d == 8) steps[d]++
                        }
                        prevIndent = spaces
                    } else prevIndent = -1
                }
            }
            pos = end + 1
        }
        if (tabLines > spaceLines) return IndentStyle(true, TextLimits.TAB_WIDTH)
        var best = 4
        for (d in intArrayOf(2, 8)) if (steps[d] > steps[best]) best = d
        return IndentStyle(false, if (steps[best] == 0) 4 else best)
    }

    fun autoIndent(text: CharSequence, newlineAt: Int, style: IndentStyle, bracketIndent: Boolean): String {
        val at = newlineAt.coerceIn(0, text.length)
        var ls = at
        while (ls > 0 && text[ls - 1] != '\n') ls--
        var we = ls
        while (we < at && (text[we] == ' ' || text[we] == '\t')) we++
        val lead = text.subSequence(ls, we).toString()
        if (!bracketIndent) return lead
        var e = at
        while (e > ls && (text[e - 1] == ' ' || text[e - 1] == '\t')) e--
        val opens = e > ls && text[e - 1].let { it == '{' || it == '[' || it == '(' }
        return if (opens) lead + style.unit else lead
    }

    fun indentLines(text: CharSequence, selStart: Int, selEnd: Int, style: IndentStyle): LineEditResult {
        val (a, b) = blockOf(text, selStart, selEnd)
        val unit = style.unit
        val single = lineEndOf(text, a) >= b
        val sb = StringBuilder()
        val inserts = ArrayList<Int>()
        var p = a
        while (true) {
            val e = lineEndOf(text, p)
            if (single || e > p) { sb.append(unit); inserts.add(p) }
            sb.append(text, p, e)
            if (e >= b) break
            sb.append('\n')
            p = e + 1
        }
        fun map(o: Int, inclusive: Boolean): Int {
            var r = o
            for (q in inserts) if (q < o || (inclusive && q == o)) r += unit.length
            return r
        }
        val collapsed = selStart == selEnd
        return LineEditResult(a, b, sb.toString(), map(selStart, collapsed), map(selEnd, true))
    }

    fun outdentLines(text: CharSequence, selStart: Int, selEnd: Int, style: IndentStyle): LineEditResult {
        val (a, b) = blockOf(text, selStart, selEnd)
        val sb = StringBuilder()
        val cuts = ArrayList<IntArray>()     // [position, length] in the original text
        var p = a
        while (true) {
            val e = lineEndOf(text, p)
            var r = 0
            if (p < e && text[p] == '\t') r = 1
            else while (r < style.width && p + r < e && text[p + r] == ' ') r++
            if (r > 0) cuts.add(intArrayOf(p, r))
            sb.append(text, p + r, e)
            if (e >= b) break
            sb.append('\n')
            p = e + 1
        }
        fun map(o: Int): Int {
            var shift = 0
            for (c in cuts) {
                val q = c[0]
                val len = c[1]
                if (o >= q + len) shift += len else if (o > q) shift += o - q
            }
            return o - shift
        }
        return LineEditResult(a, b, sb.toString(), map(selStart), map(selEnd))
    }

    fun expandTabs(raw: String, width: Int = TextLimits.TAB_WIDTH): ExpandedRow {
        if (raw.indexOf('\t') < 0) return ExpandedRow(raw, null)
        val w = width.coerceAtLeast(1)
        val sb = StringBuilder(raw.length + 16)
        val map = IntArray(raw.length + 1)
        for (i in raw.indices) {
            map[i] = sb.length
            val c = raw[i]
            if (c == '\t') {
                val n = w - (sb.length % w)
                for (k in 0 until n) sb.append(' ')
            } else sb.append(c)
        }
        map[raw.length] = sb.length
        return ExpandedRow(sb.toString(), map)
    }

    /** [first line start, last line end) for the selection. A selection that ends at a line start leaves that line out. */
    private fun blockOf(text: CharSequence, selStart: Int, selEnd: Int): Pair<Int, Int> {
        val s = minOf(selStart, selEnd).coerceIn(0, text.length)
        var e = maxOf(selStart, selEnd).coerceIn(0, text.length)
        if (e > s && text[e - 1] == '\n') e--
        var a = s
        while (a > 0 && text[a - 1] != '\n') a--
        return a to lineEndOf(text, e)
    }

    private fun lineEndOf(text: CharSequence, from: Int): Int {
        var e = from
        while (e < text.length && text[e] != '\n') e++
        return e
    }
}

// ==================================================================== 4.8 drafts, versions, per-file memory, URI paths

class DraftMeta(val target: String, val encoding: DocEncoding, val ending: LineEnding,
                val baseSize: Long, val baseModified: Long, val baseHash: String, val savedAt: Long)

class TextDrafts(val dir: File) {
    private val magic = "UNICORN-DRAFT 1"

    fun write(target: String, meta: DraftMeta, text: String): Boolean {
        val f = fileOf(target)
        val tmp = File(dir, "." + f.name + ".tmp")
        return try {
            dir.mkdirs()
            val head = StringBuilder()
            head.append(magic).append('\n')
            fun kv(k: String, v: String) { head.append(k).append('=').append(esc(v)).append('\n') }
            kv("target", meta.target)
            kv("charset", meta.encoding.charset)
            kv("bom", meta.encoding.bom.toString())
            kv("ending", meta.ending.name)
            kv("baseSize", meta.baseSize.toString())
            kv("baseModified", meta.baseModified.toString())
            kv("baseHash", meta.baseHash)
            kv("savedAt", meta.savedAt.toString())
            head.append('\n')
            FileOutputStream(tmp).use { out ->
                out.write(head.toString().toByteArray(Charsets.UTF_8))
                out.write(text.toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            if (tmp.renameTo(f)) true
            else {
                f.delete()
                tmp.renameTo(f)
            }
        } catch (t: Throwable) {
            false
        } finally {
            try { if (tmp.exists()) tmp.delete() } catch (t: Throwable) { }
        }
    }

    fun read(target: String): Pair<DraftMeta, String>? = try {
        val f = fileOf(target)
        if (!f.isFile) null else {
            val bytes = f.readBytes()
            val end = headerEnd(bytes)
            if (end < 0) null else {
                val meta = parse(String(bytes, 0, end, Charsets.UTF_8))
                if (meta == null || meta.target != target) null
                else meta to String(bytes, end + 2, bytes.size - end - 2, Charsets.UTF_8)
            }
        }
    } catch (t: Throwable) { null }

    fun meta(target: String): DraftMeta? = try {
        val f = fileOf(target)
        if (!f.isFile) null else {
            val m = readHeader(f)
            if (m != null && m.target == target) m else null
        }
    } catch (t: Throwable) { null }

    fun delete(target: String) {
        try { fileOf(target).delete() } catch (t: Throwable) { }
    }

    fun prune(now: Long, maxAgeMs: Long = 30L * 24 * 3600 * 1000, maxCount: Int = 20) {
        try {
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".draft") } ?: return
            val dated = ArrayList<Pair<File, Long>>()
            for (f in files) {
                val at = try { readHeader(f)?.savedAt } catch (t: Throwable) { null } ?: f.lastModified()
                if (now - at > maxAgeMs) { try { f.delete() } catch (t: Throwable) { } }
                else dated.add(f to at)
            }
            if (dated.size > maxCount) {
                dated.sortByDescending { it.second }
                for (p in dated.drop(maxCount.coerceAtLeast(0))) try { p.first.delete() } catch (t: Throwable) { }
            }
        } catch (t: Throwable) { }
    }

    private fun fileOf(target: String) = File(dir, TextKeys.sha1Hex(target) + ".draft")

    /** Index of the "\n\n" that ends the header, or -1. */
    private fun headerEnd(b: ByteArray): Int {
        for (i in 0 until b.size - 1) if (b[i] == '\n'.code.toByte() && b[i + 1] == '\n'.code.toByte()) return i
        return -1
    }

    private fun readHeader(f: File): DraftMeta? {
        FileInputStream(f).use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (out.size() < 1 shl 20) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                val b = out.toByteArray()
                val end = headerEnd(b)
                if (end >= 0) return parse(String(b, 0, end, Charsets.UTF_8))
            }
            val b = out.toByteArray()
            val end = headerEnd(b)
            return if (end >= 0) parse(String(b, 0, end, Charsets.UTF_8)) else null
        }
    }

    private fun parse(header: String): DraftMeta? {
        val lines = header.split('\n')
        if (lines.isEmpty() || lines[0] != magic) return null
        val map = HashMap<String, String>()
        for (line in lines.drop(1)) {
            val eq = line.indexOf('=')
            if (eq <= 0) return null
            map[line.substring(0, eq)] = unesc(line.substring(eq + 1))
        }
        val target = map["target"] ?: return null
        val charset = map["charset"] ?: return null
        val bom = when (map["bom"]) { "true" -> true; "false" -> false; else -> return null }
        val ending = LineEnding.values().firstOrNull { it.name == map["ending"] } ?: return null
        val baseSize = map["baseSize"]?.toLongOrNull() ?: return null
        val baseModified = map["baseModified"]?.toLongOrNull() ?: return null
        val baseHash = map["baseHash"] ?: return null
        val savedAt = map["savedAt"]?.toLongOrNull() ?: return null
        return DraftMeta(target, DocEncoding(charset, bom), ending, baseSize, baseModified, baseHash, savedAt)
    }

    private fun esc(v: String): String = v.replace("\\", "\\\\").replace("\n", "\\n")

    private fun unesc(v: String): String {
        if (v.indexOf('\\') < 0) return v
        val sb = StringBuilder(v.length)
        var i = 0
        while (i < v.length) {
            val c = v[i]
            if (c == '\\' && i + 1 < v.length) {
                when (v[i + 1]) {
                    'n' -> { sb.append('\n'); i += 2; continue }
                    '\\' -> { sb.append('\\'); i += 2; continue }
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString()
    }
}

class TextVersionInfo(val file: File, val time: Long, val size: Long)

class TextVersions(val root: File) {
    private val keep = 10
    private val nameRe = Regex("^(\\d+)\\.(txt|bin)$")

    fun save(target: String, bytes: ByteArray, now: Long = System.currentTimeMillis()): Boolean = try {
        val dir = dirOf(target)
        dir.mkdirs()
        var t = now
        while (File(dir, "$t.bin").exists() || File(dir, "$t.txt").exists()) t++
        val f = File(dir, "$t.bin")
        val tmp = File(dir, ".$t.bin.tmp")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            if (!tmp.renameTo(f)) throw java.io.IOException("rename failed")
        } finally {
            try { if (tmp.exists()) tmp.delete() } catch (x: Throwable) { }
        }
        for (old in list(target).drop(keep)) try { old.file.delete() } catch (x: Throwable) { }
        true
    } catch (t: Throwable) { false }

    fun list(target: String): List<TextVersionInfo> = try {
        (dirOf(target).listFiles() ?: emptyArray()).mapNotNull { f ->
            val m = nameRe.matchEntire(f.name)
            val ms = m?.groupValues?.get(1)?.toLongOrNull()
            if (ms == null || !f.isFile) null else TextVersionInfo(f, ms, f.length())
        }.sortedByDescending { it.time }
    } catch (t: Throwable) { emptyList() }

    fun read(v: TextVersionInfo): ByteArray? = try { v.file.readBytes() } catch (t: Throwable) { null }

    /** The file was renamed or moved: its history goes with it. */
    fun moved(from: String, to: String) {
        try {
            val a = dirOf(from)
            val b = dirOf(to)
            if (!a.isDirectory || a == b) return
            if (!b.exists()) { b.parentFile?.mkdirs(); a.renameTo(b) }
        } catch (t: Throwable) { }
    }

    private fun dirOf(target: String) = File(root, TextKeys.sha1Hex(target))
}

class FileMemory(val line: Int, val cursor: Int, val fontTenths: Int, val wrap: Boolean)

object FileMemoryCodec {
    fun encode(m: FileMemory): String = "v1,${m.line},${m.cursor},${m.fontTenths},${if (m.wrap) 1 else 0}"

    fun decode(s: String?): FileMemory? {
        if (s == null) return null
        val p = s.split(',')
        if (p.size != 5 || p[0] != "v1") return null
        val line = p[1].toIntOrNull() ?: return null
        val cursor = p[2].toIntOrNull() ?: return null
        val font = p[3].toIntOrNull() ?: return null
        val wrap = when (p[4]) { "1" -> true; "0" -> false; else -> return null }
        if (line < 0 || cursor < 0 || font <= 0) return null
        return FileMemory(line, cursor, font, wrap)
    }
}

object TextUriPaths {
    fun fromDocumentId(authority: String, docId: String, primaryRoot: String): String? {
        val path: String = when (authority) {
            "com.android.externalstorage.documents" -> {
                val colon = docId.indexOf(':')
                if (colon <= 0) return null
                val type = docId.substring(0, colon)
                val rel = docId.substring(colon + 1).trimStart('/')
                val base = when (type) {
                    "primary" -> primaryRoot.trimEnd('/')
                    "home" -> primaryRoot.trimEnd('/') + "/Documents"
                    else -> "/storage/$type"
                }
                if (rel.isEmpty()) base else "$base/$rel"
            }
            "com.android.providers.downloads.documents" -> {
                if (!docId.startsWith("raw:")) return null
                docId.substring(4)
            }
            else -> return null
        }
        if (!path.startsWith("/") || path.contains("/../") || path.endsWith("/..")) return null
        return path
    }

    fun cleanName(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (c in raw) if (c != '/' && !Character.isISOControl(c)) sb.append(c)
        var name = sb.toString().trim()
        if (name.isEmpty() || name == "." || name == "..") name = "untitled"
        val max = 120
        if (utf8Len(name) <= max) return name
        val dot = name.lastIndexOf('.')
        val ext = if (dot > 0 && utf8Len(name.substring(dot)) <= 32) name.substring(dot) else ""
        val base = if (ext.isEmpty()) name else name.substring(0, dot)
        val room = max - utf8Len(ext)
        val cut = StringBuilder()
        var used = 0
        var i = 0
        while (i < base.length) {
            val cp = base.codePointAt(i)
            val s = String(Character.toChars(cp))
            val l = utf8Len(s)
            if (used + l > room) break
            cut.append(s)
            used += l
            i += Character.charCount(cp)
        }
        val out = cut.toString().trimEnd() + ext
        return if (out.isEmpty() || out == "." || out == ".." || out == ext) "untitled$ext" else out
    }

    private fun utf8Len(s: String): Int = s.toByteArray(Charsets.UTF_8).size
}
