package com.karthik.unicorn

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/** One worksheet: its name and rows of cell text (rows may have different lengths). */
data class SheetData(val name: String, val rows: List<List<String>>)

/** Text of one presentation slide (number counts from 1). */
data class SlideText(val number: Int, val text: String)

/**
 * Text extraction from office documents (zip archives of XML), HTML and CSV/TSV.
 * Pure JVM, no Android imports. Nothing here throws: on malformed input the text read so far is returned.
 */
object DocParsers {
    /** Largest single XML entry read from an archive. */
    private const val MAX_ENTRY = 48 * 1024 * 1024
    private const val MAX_ROWS = 100_000
    private const val MAX_COLS = 2_000
    private const val MAX_CELLS = 2_000_000

    // ------------------------------------------------------------------ zip access

    /** Reads the entries accepted by `want` from a zip file as UTF-8 text. Empty map on failure. */
    fun zipTexts(file: File, want: (String) -> Boolean): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        try {
            ZipFile(file).use { z ->
                val en = z.entries()
                while (en.hasMoreElements()) {
                    val e = en.nextElement()
                    if (e.isDirectory || !want(e.name)) continue
                    try {
                        z.getInputStream(e).use { out[e.name] = readCapped(it) }
                    } catch (t: Throwable) { }
                }
            }
            return out
        } catch (t: Throwable) { }
        // ZipFile can refuse some archives that a stream reader accepts.
        return try {
            file.inputStream().use { zipStreamTexts(it, want) }
        } catch (t: Throwable) { out }
    }

    /** Same as [zipTexts] for an archive held in memory. */
    fun zipTexts(bytes: ByteArray, want: (String) -> Boolean): Map<String, String> =
        try { zipStreamTexts(ByteArrayInputStream(bytes), want) } catch (t: Throwable) { emptyMap() }

    private fun zipStreamTexts(input: InputStream, want: (String) -> Boolean): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        try {
            val zin = ZipInputStream(input)
            while (true) {
                val e = zin.nextEntry ?: break
                if (!e.isDirectory && want(e.name)) out[e.name] = readCapped(zin)
            }
        } catch (t: Throwable) { }
        return out
    }

    private fun readCapped(input: InputStream): String {
        val bos = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        try {
            while (bos.size() < MAX_ENTRY) {
                val n = input.read(buf, 0, minOf(buf.size, MAX_ENTRY - bos.size()))
                if (n < 0) break
                bos.write(buf, 0, n)
            }
        } catch (t: Throwable) { }
        return String(bos.toByteArray(), Charsets.UTF_8)
    }

    // ------------------------------------------------------------------ tiny XML tokenizer

    private val ATTR = Regex("""([\w:.\-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")

    /** Attributes of a start tag body such as `w:t xml:space="preserve"`. Values are entity-decoded. */
    fun attrs(tagBody: String): Map<String, String> {
        val m = HashMap<String, String>()
        try {
            for (r in ATTR.findAll(tagBody)) {
                m[r.groupValues[1]] = decodeEntities(r.groups[2]?.value ?: r.groups[3]?.value ?: "")
            }
        } catch (t: Throwable) { }
        return m
    }

    internal interface XmlSink {
        fun start(name: String, body: String, selfClosing: Boolean)
        fun end(name: String)
        fun text(raw: String)
    }

    /** Linear scan of XML. Comments, CDATA, processing instructions and doctype are handled. */
    internal fun scanXml(xml: String, sink: XmlSink) {
        val n = xml.length
        var i = 0
        try {
            while (i < n) {
                val lt = xml.indexOf('<', i)
                if (lt < 0) { sink.text(xml.substring(i)); break }
                if (lt > i) sink.text(xml.substring(i, lt))
                if (xml.startsWith("<!--", lt)) {
                    val e = xml.indexOf("-->", lt + 4)
                    i = if (e < 0) n else e + 3
                    continue
                }
                if (xml.startsWith("<![CDATA[", lt)) {
                    val e = xml.indexOf("]]>", lt + 9)
                    val raw = if (e < 0) xml.substring(lt + 9) else xml.substring(lt + 9, e)
                    // Escape so that the sink's entity decoding gives back the literal text.
                    sink.text(raw.replace("&", "&amp;").replace("<", "&lt;"))
                    i = if (e < 0) n else e + 3
                    continue
                }
                val gt = xml.indexOf('>', lt + 1)
                if (gt < 0) break
                val inner = xml.substring(lt + 1, gt)
                i = gt + 1
                if (inner.isEmpty() || inner[0] == '?' || inner[0] == '!') continue
                if (inner[0] == '/') {
                    sink.end(inner.substring(1).trim())
                    continue
                }
                val self = inner.endsWith("/")
                val body = if (self) inner.substring(0, inner.length - 1) else inner
                var k = 0
                while (k < body.length && !body[k].isWhitespace()) k++
                sink.start(body.substring(0, k), body, self)
            }
        } catch (t: Throwable) { }
    }

    // ------------------------------------------------------------------ entities

    private val NAMED = mapOf(
        "lt" to "<", "gt" to ">", "amp" to "&", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "copy" to "©", "reg" to "®", "trade" to "™", "mdash" to "—", "ndash" to "–",
        "hellip" to "…", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”",
        "laquo" to "«", "raquo" to "»", "bull" to "•", "middot" to "·", "euro" to "€",
        "pound" to "£", "yen" to "¥", "cent" to "¢", "sect" to "§", "para" to "¶",
        "deg" to "°", "plusmn" to "±", "times" to "×", "divide" to "÷", "frac12" to "½",
        "frac14" to "¼", "frac34" to "¾", "larr" to "←", "rarr" to "→", "uarr" to "↑",
        "darr" to "↓", "shy" to "", "zwnj" to "", "zwj" to "", "ensp" to " ", "emsp" to " ", "thinsp" to " ",
        "iexcl" to "¡", "iquest" to "¿", "eacute" to "é", "egrave" to "è", "aacute" to "á",
        "agrave" to "à", "auml" to "ä", "ouml" to "ö", "uuml" to "ü", "szlig" to "ß",
        "ccedil" to "ç", "ntilde" to "ñ", "oacute" to "ó", "iacute" to "í", "uacute" to "ú",
        "Auml" to "Ä", "Ouml" to "Ö", "Uuml" to "Ü", "Eacute" to "É",
    )

    /** Decodes `&lt;` `&amp;` `&#65;` `&#x41;` and common HTML named entities. Unknown ones are kept. */
    fun decodeEntities(s: String): String {
        if (s.indexOf('&') < 0) return s
        val sb = StringBuilder(s.length)
        var i = 0
        val n = s.length
        while (i < n) {
            val c = s[i]
            if (c != '&') { sb.append(c); i++; continue }
            val semi = s.indexOf(';', i + 1)
            if (semi < 0 || semi - i > 12) { sb.append(c); i++; continue }
            val name = s.substring(i + 1, semi)
            val rep: String? = try {
                when {
                    name.startsWith("#x") || name.startsWith("#X") -> codePointString(name.substring(2).toInt(16))
                    name.startsWith("#") -> codePointString(name.substring(1).toInt())
                    else -> NAMED[name]
                }
            } catch (t: Throwable) { null }
            if (rep == null) { sb.append(c); i++ } else { sb.append(rep); i = semi + 1 }
        }
        return sb.toString()
    }

    private fun codePointString(cp: Int): String? =
        if (cp <= 0 || cp > 0x10FFFF || cp in 0xD800..0xDFFF) null else String(Character.toChars(cp))

    // ------------------------------------------------------------------ docx

    /** Text of `word/document.xml`: one line per paragraph, tabs and line breaks kept. */
    fun docxDocumentText(xml: String): String {
        val sb = StringBuilder()
        var inText = false
        var inTabs = 0
        scanXml(xml, object : XmlSink {
            override fun start(name: String, body: String, selfClosing: Boolean) {
                when (name) {
                    "w:t" -> if (!selfClosing) inText = true
                    "w:tabs" -> if (!selfClosing) inTabs++
                    "w:tab" -> if (inTabs == 0) sb.append('\t')
                    "w:br", "w:cr" -> sb.append('\n')
                    "w:p" -> if (selfClosing) sb.append('\n')
                    "w:noBreakHyphen" -> sb.append('-')
                }
            }
            override fun end(name: String) {
                when (name) {
                    "w:t" -> inText = false
                    "w:tabs" -> if (inTabs > 0) inTabs--
                    "w:p" -> sb.append('\n')
                    "w:tc" -> if (sb.isNotEmpty() && sb[sb.length - 1] == '\n') { sb.setLength(sb.length - 1); sb.append('\t') }
                    "w:tr" -> {
                        if (sb.isNotEmpty() && sb[sb.length - 1] == '\t') sb.setLength(sb.length - 1)
                        sb.append('\n')
                    }
                }
            }
            override fun text(raw: String) { if (inText) sb.append(decodeEntities(raw)) }
        })
        return tidy(sb)
    }

    fun docxText(entries: Map<String, String>): String {
        val doc = entries["word/document.xml"] ?: return ""
        return docxDocumentText(doc)
    }

    fun docxText(file: File): String = docxText(zipTexts(file) { it == "word/document.xml" })

    // ------------------------------------------------------------------ odt

    /** Text of an OpenDocument `content.xml`: one line per text:p / text:h. */
    fun odtContentText(xml: String): String {
        val sb = StringBuilder()
        var depth = 0
        var skip = 0
        scanXml(xml, object : XmlSink {
            override fun start(name: String, body: String, selfClosing: Boolean) {
                when (name) {
                    "text:p", "text:h" -> if (selfClosing) sb.append('\n') else depth++
                    "office:annotation", "text:note-citation" -> if (!selfClosing) skip++
                    "text:tab" -> if (depth > 0 && skip == 0) sb.append('\t')
                    "text:line-break" -> if (depth > 0 && skip == 0) sb.append('\n')
                    "text:s" -> if (depth > 0 && skip == 0) {
                        val c = attrs(body)["text:c"]?.toIntOrNull() ?: 1
                        repeat(c.coerceIn(1, 200)) { sb.append(' ') }
                    }
                }
            }
            override fun end(name: String) {
                when (name) {
                    "text:p", "text:h" -> if (depth > 0) {
                        depth--
                        if (depth == 0) sb.append('\n') else sb.append(' ')
                    }
                    "office:annotation", "text:note-citation" -> if (skip > 0) skip--
                }
            }
            override fun text(raw: String) { if (depth > 0 && skip == 0) sb.append(decodeEntities(raw)) }
        })
        return tidy(sb)
    }

    fun odtText(entries: Map<String, String>): String = odtContentText(entries["content.xml"] ?: "")

    fun odtText(file: File): String = odtText(zipTexts(file) { it == "content.xml" })

    // ------------------------------------------------------------------ pptx

    private val SLIDE_NAME = Regex("""ppt/slides/slide(\d+)\.xml""")

    /** Text of one slide XML: one line per a:p. */
    fun slideXmlText(xml: String): String {
        val sb = StringBuilder()
        var inText = false
        scanXml(xml, object : XmlSink {
            override fun start(name: String, body: String, selfClosing: Boolean) {
                when (name) {
                    "a:t" -> if (!selfClosing) inText = true
                    "a:br" -> sb.append('\n')
                    "a:tab" -> sb.append('\t')
                }
            }
            override fun end(name: String) {
                when (name) {
                    "a:t" -> inText = false
                    "a:p" -> sb.append('\n')
                }
            }
            override fun text(raw: String) { if (inText) sb.append(decodeEntities(raw)) }
        })
        return tidy(sb)
    }

    fun pptxSlides(entries: Map<String, String>): List<SlideText> {
        val out = ArrayList<SlideText>()
        val slides = entries.keys.mapNotNull { k -> SLIDE_NAME.matchEntire(k)?.let { (it.groupValues[1].toIntOrNull() ?: 0) to k } }
            .sortedBy { it.first }
        for ((i, s) in slides.withIndex()) {
            try { out.add(SlideText(i + 1, slideXmlText(entries[s.second] ?: ""))) } catch (t: Throwable) { }
        }
        return out
    }

    fun pptxSlides(file: File): List<SlideText> = pptxSlides(zipTexts(file) { SLIDE_NAME.matches(it) })

    /** All slides as text, each under a "Slide N" heading. */
    fun slidesText(slides: List<SlideText>): String =
        slides.joinToString("\n\n") { s -> "Slide ${s.number}" + if (s.text.isEmpty()) "" else "\n" + s.text }

    // ------------------------------------------------------------------ xlsx

    /** Strings of `xl/sharedStrings.xml`, in index order. */
    fun sharedStrings(xml: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var inSi = false
        var inT = false
        var inPh = 0
        scanXml(xml, object : XmlSink {
            override fun start(name: String, body: String, selfClosing: Boolean) {
                when (name) {
                    "si" -> if (selfClosing) out.add("") else { inSi = true; cur.setLength(0) }
                    "t" -> if (!selfClosing && inSi) inT = true
                    "rPh" -> if (!selfClosing) inPh++
                }
            }
            override fun end(name: String) {
                when (name) {
                    "si" -> if (inSi) { out.add(cur.toString()); inSi = false }
                    "t" -> inT = false
                    "rPh" -> if (inPh > 0) inPh--
                }
            }
            override fun text(raw: String) { if (inSi && inT && inPh == 0) cur.append(decodeEntities(raw)) }
        })
        return out
    }

    /** "A" -> 0, "AB" -> 27; -1 when there are no letters. */
    fun columnIndex(ref: String): Int {
        var n = 0
        var any = false
        for (c in ref) {
            val u = c.uppercaseChar()
            if (u in 'A'..'Z') { n = n * 26 + (u - 'A' + 1); any = true } else break
        }
        return if (any) n - 1 else -1
    }

    /** 0 -> "A", 27 -> "AB". */
    fun columnName(index: Int): String {
        var i = index + 1
        val sb = StringBuilder()
        while (i > 0) {
            val r = (i - 1) % 26
            sb.append('A' + r)
            i = (i - 1) / 26
        }
        return sb.reverse().toString()
    }

    /** Rows of one worksheet XML, resolving shared strings. */
    fun sheetRows(xml: String, shared: List<String>): List<List<String>> {
        val rows = ArrayList<MutableList<String>>()
        var cells = 0
        var row: MutableList<String>? = null
        var cellType = ""
        var cellCol = -1
        var inValue = false
        var inInline = false
        val value = StringBuilder()
        var nextCol = 0
        var inCell = false
        scanXml(xml, object : XmlSink {
            override fun start(name: String, body: String, selfClosing: Boolean) {
                when (name) {
                    "row" -> {
                        if (rows.size >= MAX_ROWS || cells >= MAX_CELLS) return
                        val r = attrs(body)["r"]?.toIntOrNull()
                        if (r != null) while (rows.size < r - 1 && rows.size < MAX_ROWS) rows.add(ArrayList())
                        val nr = ArrayList<String>()
                        rows.add(nr)
                        row = if (selfClosing) null else nr
                        nextCol = 0
                    }
                    "c" -> {
                        val a = attrs(body)
                        cellType = a["t"] ?: ""
                        val ref = a["r"]
                        cellCol = if (ref != null) columnIndex(ref) else nextCol
                        if (cellCol < 0) cellCol = nextCol
                        value.setLength(0)
                        inCell = !selfClosing
                        if (selfClosing) nextCol = cellCol + 1
                    }
                    "v" -> if (inCell && !selfClosing) inValue = true
                    "is" -> if (inCell && !selfClosing) inInline = true
                    "t" -> if (inInline && !selfClosing) inValue = true
                }
            }
            override fun end(name: String) {
                when (name) {
                    "v", "t" -> inValue = false
                    "is" -> inInline = false
                    "c" -> {
                        if (!inCell) return
                        inCell = false
                        val r = row ?: return
                        if (cellCol >= MAX_COLS || cells >= MAX_CELLS) return
                        val raw = value.toString()
                        val text = when (cellType) {
                            "s" -> raw.trim().toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
                            "b" -> if (raw.trim() == "1") "TRUE" else "FALSE"
                            else -> raw
                        }
                        while (r.size < cellCol) r.add("")
                        if (r.size == cellCol) r.add(text) else r[cellCol] = text
                        cells++
                        nextCol = cellCol + 1
                    }
                    "row" -> row = null
                }
            }
            override fun text(raw: String) { if (inValue) value.append(decodeEntities(raw)) }
        })
        // Drop trailing empty rows.
        while (rows.isNotEmpty() && rows.last().all { it.isEmpty() }) rows.removeAt(rows.size - 1)
        return rows
    }

    private val SHEET_FILE = Regex("""xl/worksheets/sheet(\d+)\.xml""")

    fun xlsxSheets(entries: Map<String, String>): List<SheetData> {
        val out = ArrayList<SheetData>()
        try {
            val shared = entries["xl/sharedStrings.xml"]?.let { sharedStrings(it) } ?: emptyList()
            // Relationship id -> target file
            val rels = HashMap<String, String>()
            entries["xl/_rels/workbook.xml.rels"]?.let { relXml ->
                scanXml(relXml, object : XmlSink {
                    override fun start(name: String, body: String, selfClosing: Boolean) {
                        if (name == "Relationship") {
                            val a = attrs(body)
                            val id = a["Id"]
                            val target = a["Target"]
                            if (id != null && target != null) {
                                rels[id] = if (target.startsWith("/")) target.trimStart('/') else "xl/" + target.removePrefix("./")
                            }
                        }
                    }
                    override fun end(name: String) {}
                    override fun text(raw: String) {}
                })
            }
            val named = ArrayList<Pair<String, String>>()   // name -> entry path
            entries["xl/workbook.xml"]?.let { wb ->
                scanXml(wb, object : XmlSink {
                    override fun start(name: String, body: String, selfClosing: Boolean) {
                        if (name == "sheet") {
                            val a = attrs(body)
                            val nm = a["name"] ?: "Sheet${named.size + 1}"
                            val rid = a["r:id"] ?: a.entries.firstOrNull { it.key.endsWith(":id") }?.value
                            val target = rid?.let { rels[it] } ?: "xl/worksheets/sheet${named.size + 1}.xml"
                            named.add(nm to target)
                        }
                    }
                    override fun end(name: String) {}
                    override fun text(raw: String) {}
                })
            }
            val files = if (named.isNotEmpty() && named.any { entries.containsKey(it.second) }) named
            else entries.keys.mapNotNull { k -> SHEET_FILE.matchEntire(k)?.let { (it.groupValues[1].toIntOrNull() ?: 0) to k } }
                .sortedBy { it.first }.map { "Sheet${it.first}" to it.second }
            for ((nm, path) in files) {
                val xml = entries[path] ?: continue
                try { out.add(SheetData(nm, sheetRows(xml, shared))) } catch (t: Throwable) { }
            }
        } catch (t: Throwable) { }
        return out
    }

    private fun xlsxWanted(name: String): Boolean =
        name == "xl/sharedStrings.xml" || name == "xl/workbook.xml" || name == "xl/_rels/workbook.xml.rels" ||
            (name.startsWith("xl/worksheets/") && name.endsWith(".xml"))

    fun xlsxSheets(file: File): List<SheetData> = xlsxSheets(zipTexts(file, ::xlsxWanted))

    fun xlsxSheets(bytes: ByteArray): List<SheetData> = xlsxSheets(zipTexts(bytes, ::xlsxWanted))

    /** Rows as tab-separated lines. */
    fun rowsText(rows: List<List<String>>): String =
        rows.joinToString("\n") { r -> r.joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') } }

    /** Sheets as text; with several sheets each starts with its name. */
    fun sheetsText(sheets: List<SheetData>): String =
        if (sheets.size == 1) rowsText(sheets[0].rows)
        else sheets.joinToString("\n\n") { s -> s.name + "\n" + rowsText(s.rows) }

    // ------------------------------------------------------------------ html

    private val BLOCK_TAGS = setOf(
        "p", "div", "br", "tr", "h1", "h2", "h3", "h4", "h5", "h6", "table", "section", "article", "header",
        "footer", "ul", "ol", "dl", "dt", "dd", "pre", "blockquote", "hr", "nav", "aside", "main", "figure",
        "figcaption", "form", "fieldset", "address", "title", "caption", "thead", "tbody", "tfoot", "details", "summary",
    )
    private val SKIP_TAGS = setOf("script", "style", "noscript", "template", "svg", "head", "iframe", "object")

    /** Plain text of an HTML page: tags removed, script/style contents dropped, entities decoded. */
    fun htmlToText(html: String): String {
        val sb = StringBuilder()
        val n = html.length
        var i = 0
        var pre = 0
        var title: String? = null
        try {
            while (i < n) {
                val c = html[i]
                if (c == '<') {
                    if (html.startsWith("<!--", i)) {
                        val e = html.indexOf("-->", i + 4)
                        i = if (e < 0) n else e + 3
                        continue
                    }
                    val gt = html.indexOf('>', i + 1)
                    if (gt < 0) { appendHtmlText(sb, html.substring(i), pre > 0); break }
                    val inner = html.substring(i + 1, gt)
                    i = gt + 1
                    if (inner.isEmpty()) { sb.append("<>"); continue }
                    if (inner[0] == '!' || inner[0] == '?') continue
                    val closing = inner[0] == '/'
                    val nameStart = if (closing) 1 else 0
                    var k = nameStart
                    while (k < inner.length && (inner[k].isLetterOrDigit() || inner[k] == '-' || inner[k] == ':')) k++
                    val name = inner.substring(nameStart, k).lowercase()
                    if (name.isEmpty()) { appendHtmlText(sb, "<$inner>", pre > 0); continue }
                    if (!closing && name in SKIP_TAGS && !inner.endsWith("/")) {
                        val end = indexOfIgnoreCase(html, "</$name", i)
                        if (name == "head" && end > 0) {
                            val t1 = indexOfIgnoreCase(html, "<title", i)
                            if (t1in(t1, end)) {
                                val t2 = html.indexOf('>', t1)
                                val t3 = indexOfIgnoreCase(html, "</title", t2 + 1)
                                if (t2 > 0 && t3 > t2) title = decodeEntities(html.substring(t2 + 1, t3)).trim().replace(Regex("\\s+"), " ")
                            }
                        }
                        if (end < 0) { i = n } else {
                            val g = html.indexOf('>', end)
                            i = if (g < 0) n else g + 1
                        }
                        continue
                    }
                    when (name) {
                        "pre", "textarea" -> { if (closing) { if (pre > 0) pre-- } else pre++; newline(sb) }
                        "li" -> if (!closing) { newline(sb); sb.append("• ") }
                        "td", "th" -> if (closing) sb.append('\t')
                        "img" -> if (!closing) {
                            val alt = attrs(inner)["alt"]
                            if (!alt.isNullOrBlank()) sb.append('[').append(alt.trim()).append(']')
                        }
                        else -> if (name in BLOCK_TAGS) {
                            newline(sb)
                            if (!closing && (name == "p" || name.length == 2 && name[0] == 'h' && name[1].isDigit())) blankLine(sb)
                            if (closing && (name == "p" || name.length == 2 && name[0] == 'h' && name[1].isDigit())) blankLine(sb)
                        }
                    }
                } else {
                    val lt = html.indexOf('<', i)
                    val end = if (lt < 0) n else lt
                    appendHtmlText(sb, html.substring(i, end), pre > 0)
                    i = end
                }
            }
        } catch (t: Throwable) { }
        val body = tidy(sb)
        val t = title
        return if (!t.isNullOrEmpty() && !body.startsWith(t)) (t + "\n\n" + body).trim() else body
    }

    private fun t1in(t1: Int, end: Int) = t1 in 0 until end

    private fun indexOfIgnoreCase(s: String, what: String, from: Int): Int {
        var i = from.coerceAtLeast(0)
        val last = s.length - what.length
        while (i <= last) {
            if (s.regionMatches(i, what, 0, what.length, ignoreCase = true)) return i
            i++
        }
        return -1
    }

    private fun appendHtmlText(sb: StringBuilder, raw: String, pre: Boolean) {
        val text = decodeEntities(raw).replace(' ', ' ')
        if (pre) { sb.append(text); return }
        for (ch in text) {
            if (ch == ' ' || ch == '\n' || ch == '\r' || ch == '\t' || ch == '\u000C') {
                if (sb.isNotEmpty() && sb[sb.length - 1] != ' ' && sb[sb.length - 1] != '\n' && sb[sb.length - 1] != '\t') sb.append(' ')
            } else sb.append(ch)
        }
    }

    private fun newline(sb: StringBuilder) {
        while (sb.isNotEmpty() && sb[sb.length - 1] == ' ') sb.setLength(sb.length - 1)
        if (sb.isNotEmpty() && sb[sb.length - 1] != '\n') sb.append('\n')
    }

    private fun blankLine(sb: StringBuilder) {
        newline(sb)
        if (sb.length >= 2 && sb[sb.length - 2] != '\n') sb.append('\n')
    }

    // ------------------------------------------------------------------ csv / tsv

    /** Comma for csv unless the first line has more semicolons; tab for tsv/tab. */
    fun delimiterFor(name: String, text: String): Char {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext == "tsv" || ext == "tab") return '\t'
        val first = text.substringBefore('\n')
        val commas = first.count { it == ',' }
        val semis = first.count { it == ';' }
        val tabs = first.count { it == '\t' }
        return when {
            tabs > commas && tabs > semis -> '\t'
            semis > commas -> ';'
            else -> ','
        }
    }

    /** Splits delimited text into rows, honouring "quoted, fields" with "" escapes and line breaks inside quotes. */
    fun parseDelimited(text: String, delimiter: Char): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        val n = text.length
        var cells = 0
        try {
            if (n > 0 && text[0] == '﻿') i = 1
            while (i < n) {
                val c = text[i]
                if (quoted) {
                    if (c == '"') {
                        if (i + 1 < n && text[i + 1] == '"') { field.append('"'); i += 2; continue }
                        quoted = false
                    } else field.append(c)
                    i++
                    continue
                }
                when (c) {
                    '"' -> if (field.isEmpty()) quoted = true else field.append(c)
                    delimiter -> { row.add(field.toString()); field.setLength(0); cells++ }
                    '\r' -> {}
                    '\n' -> {
                        row.add(field.toString()); field.setLength(0); cells++
                        rows.add(row); row = ArrayList()
                        if (rows.size >= MAX_ROWS || cells >= MAX_CELLS) return rows
                    }
                    else -> field.append(c)
                }
                i++
            }
        } catch (t: Throwable) { }
        if (field.isNotEmpty() || row.isNotEmpty()) { row.add(field.toString()); rows.add(row) }
        return rows
    }

    // ------------------------------------------------------------------ helpers

    /** Trims trailing spaces on each line and collapses runs of more than one blank line. */
    private fun tidy(sb: CharSequence): String {
        val out = StringBuilder(sb.length)
        var blank = 0
        for (line in sb.split('\n')) {
            val l = line.trimEnd(' ', '\t', '\r')
            if (l.isEmpty()) {
                blank++
                if (blank <= 1 && out.isNotEmpty()) out.append('\n')
            } else {
                blank = 0
                out.append(l).append('\n')
            }
        }
        return out.toString().trim('\n')
    }
}
