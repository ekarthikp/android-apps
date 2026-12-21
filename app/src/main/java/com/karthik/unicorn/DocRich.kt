package com.karthik.unicorn

import java.io.File
import java.util.zip.ZipFile

/*
 * Word files, OpenDocument texts, RTF and e-books, read into paragraphs that keep their headings, lists, bold and
 * pictures. Pure JVM, no Android. Nothing here throws: on a broken file, what was read so far is returned.
 */

enum class ParaKind { TITLE, H1, H2, H3, BODY, LIST, QUOTE, CODE, ROW, PICTURE, RULE }

/** Letters `from` until `to` are bold, italic and so on: a sum of the numbers below. */
class PenMark(val from: Int, val to: Int, val how: Int) {
    companion object {
        const val BOLD = 1
        const val ITALIC = 2
        const val UNDER = 4
        const val STRIKE = 8
        const val LINK = 16
        const val MONO = 32
    }
}

/** `mark` is the bullet or number of a list line. `align`: 0 start, 1 centre, 2 end. A ROW has its cells split by tabs. */
class DocPara(
    val text: String, val kind: ParaKind, val inks: List<PenMark> = emptyList(), val level: Int = 0, val mark: String = "", val align: Int = 0,
    /** Name of the picture inside the file, for PICTURE. */
    val picture: String = "",
)

class RichDoc(val title: String, val paras: List<DocPara>, val chapters: List<Pair<String, Int>> = emptyList(), val book: Boolean = false, val author: String = "")

private const val PARA_CAP = 60_000

/** Collects the letters of one paragraph and how they are written. */
internal class ParaMaker {
    val out = ArrayList<DocPara>()
    private val sb = StringBuilder()
    private val inks = ArrayList<PenMark>()
    private var since = 0
    private var how = 0

    val length: Int get() = sb.length
    val blank: Boolean get() = sb.isBlank()

    fun style(h: Int) {
        if (h == how) return
        cut()
        how = h
    }

    private fun cut() {
        if (how != 0 && sb.length > since) inks.add(PenMark(since, sb.length, how))
        since = sb.length
    }

    fun add(s: String) { sb.append(s) }

    /** HTML text: any run of white space counts as one space, and none at the start of a line. */
    fun addFlowing(s: String) {
        for (c in s) {
            if (c.isWhitespace() && c != '\u00A0') {
                if (sb.isNotEmpty() && !sb[sb.length - 1].isWhitespace()) sb.append(' ')
            } else sb.append(c)
        }
    }

    /** Takes back `c` when it is the last letter. */
    fun drop(c: Char) { if (sb.isNotEmpty() && sb[sb.length - 1] == c) sb.setLength(sb.length - 1) }

    fun end(kind: ParaKind, level: Int = 0, mark: String = "", align: Int = 0, keepEmpty: Boolean = false) {
        cut()
        var a = 0
        var b = sb.length
        while (b > a && sb[b - 1].isWhitespace()) b--
        if (kind != ParaKind.CODE && kind != ParaKind.ROW) while (a < b && sb[a].isWhitespace()) a++
        if (b > a && out.size < PARA_CAP) {
            val cutInks = ArrayList<PenMark>()
            for (i in inks) {
                val f = maxOf(i.from, a) - a
                val t = minOf(i.to, b) - a
                if (t > f) cutInks.add(PenMark(f, t, i.how))
            }
            out.add(DocPara(sb.substring(a, b), kind, cutInks, level, mark, align))
        } else if (keepEmpty && out.isNotEmpty() && out.last().text.isNotEmpty()) out.add(DocPara("", ParaKind.BODY))
        sb.setLength(0)
        inks.clear()
        since = 0
    }

    fun picture(name: String) { if (name.isNotEmpty() && out.size < PARA_CAP) out.add(DocPara("", ParaKind.PICTURE, picture = name)) }

    fun rule() { if (out.isNotEmpty() && out.last().kind != ParaKind.RULE) out.add(DocPara("", ParaKind.RULE)) }
}

object DocRich {
    fun canRead(ext: String): Boolean = ext == "docx" || ext == "odt" || ext == "rtf" || ext == "epub"

    /** Blocking. Null when the file cannot be read or holds nothing. */
    fun read(file: File, ext: String): RichDoc? {
        val d = try {
            when (ext) {
                "docx" -> docx(DocParsers.zipTexts(file) { it == "word/document.xml" || it == "word/styles.xml" || it == "word/numbering.xml" || it == "word/_rels/document.xml.rels" })
                "odt" -> odt(DocParsers.zipTexts(file) { it == "content.xml" || it == "styles.xml" })
                "rtf" -> if (file.length() > 40L * 1024 * 1024) null else rtf(file.readBytes())
                "epub" -> Epub.read(file)
                else -> null
            }
        } catch (t: Throwable) { null }
        return if (d == null || d.paras.none { it.text.isNotEmpty() || it.picture.isNotEmpty() }) null else d
    }

    /** One picture out of the file. Blocking; null when it is missing or far too big. */
    fun picture(file: File, name: String): ByteArray? = try {
        ZipFile(file).use { z ->
            val e = z.getEntry(name) ?: z.entries().asSequence().firstOrNull { it.name.equals(name, ignoreCase = true) }
            if (e == null || e.size > 40L * 1024 * 1024) null else z.getInputStream(e).use { it.readBytes() }
        }
    } catch (t: Throwable) { null }

    fun plain(d: RichDoc): String = d.paras.joinToString("\n") { (if (it.mark.isEmpty()) "" else it.mark + " ") + it.text }.trim()

    /** A path written inside another file: "../Images/a%20b.jpg" seen from "OEBPS/Text/one.xhtml". */
    internal fun resolve(from: String, link: String): String {
        val clean = link.substringBefore('#').substringBefore('?')
        val decoded = try { if (clean.contains('%')) java.net.URLDecoder.decode(clean.replace("+", "%2B"), "UTF-8") else clean } catch (t: Throwable) { clean }
        if (decoded.startsWith("/")) return decoded.trimStart('/')
        val parts = ArrayList<String>(from.substringBeforeLast('/', "").split('/').filter { it.isNotEmpty() })
        for (p in decoded.split('/')) when (p) {
            "", "." -> { }
            ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
            else -> parts.add(p)
        }
        return parts.joinToString("/")
    }

    // ------------------------------------------------------------------ Word

    private fun isOn(body: String): Boolean {
        val v = DocParsers.attrs(body)["w:val"] ?: return true
        return v != "0" && v != "false" && v != "none" && v != "off"
    }

    private fun kindOfStyle(name: String): ParaKind = when {
        name == "title" -> ParaKind.TITLE
        name == "subtitle" -> ParaKind.H3
        name == "heading 1" -> ParaKind.H1
        name == "heading 2" -> ParaKind.H2
        name.startsWith("heading ") -> ParaKind.H3
        name.contains("quote") -> ParaKind.QUOTE
        name.contains("code") || name == "html preformatted" || name == "plain text" -> ParaKind.CODE
        name.startsWith("list bullet") || name.startsWith("list number") -> ParaKind.LIST
        else -> ParaKind.BODY
    }

    private class WordStyle(var name: String = "", var num: String = "", var outline: Int = -1)

    private fun wordStyles(xml: String): Map<String, WordStyle> {
        val m = HashMap<String, WordStyle>()
        var cur: WordStyle? = null
        DocParsers.scanXml(xml, object : DocParsers.XmlSink {
            override fun start(name: String, body: String, selfClosing: Boolean) {
                when (name) {
                    "w:style" -> { val s = WordStyle(); DocParsers.attrs(body)["w:styleId"]?.let { m[it] = s }; cur = if (selfClosing) null else s }
                    "w:name" -> cur?.name = (DocParsers.attrs(body)["w:val"] ?: "").lowercase()
                    "w:numId" -> cur?.num = DocParsers.attrs(body)["w:val"] ?: ""
                    "w:outlineLvl" -> cur?.outline = DocParsers.attrs(body)["w:val"]?.toIntOrNull() ?: -1
                }
            }
            override fun end(name: String) { if (name == "w:style") cur = null }
            override fun text(raw: String) { }
        })
        return m
    }

    /** numId -> how each level counts ("bullet", "decimal", "lowerLetter"...). */
    private fun wordNumbers(xml: String): Map<String, Map<Int, String>> {
        val abstract = HashMap<String, HashMap<Int, String>>()
        val out = HashMap<String, Map<Int, String>>()
        var cur: HashMap<Int, String>? = null
        var lvl = 0
        var num = ""
        DocParsers.scanXml(xml, object : DocParsers.XmlSink {
            override fun start(name: String, body: String, selfClosing: Boolean) {
                val a = DocParsers.attrs(body)
                when (name) {
                    "w:abstractNum" -> cur = HashMap<Int, String>().also { abstract[a["w:abstractNumId"] ?: ""] = it }
                    "w:lvl" -> lvl = a["w:ilvl"]?.toIntOrNull() ?: 0
                    "w:numFmt" -> cur?.put(lvl, a["w:val"] ?: "bullet")
                    "w:num" -> { cur = null; num = a["w:numId"] ?: "" }
                    "w:abstractNumId" -> if (num.isNotEmpty()) abstract[a["w:val"] ?: ""]?.let { out[num] = it }
                }
            }
            override fun end(name: String) { if (name == "w:num") num = "" else if (name == "w:abstractNum") cur = null }
            override fun text(raw: String) { }
        })
        return out
    }

    private fun roman(n: Int): String {
        var k = n.coerceIn(1, 3999)
        val sb = StringBuilder()
        for ((v, s) in listOf(1000 to "m", 900 to "cm", 500 to "d", 400 to "cd", 100 to "c", 90 to "xc", 50 to "l", 40 to "xl", 10 to "x", 9 to "ix", 5 to "v", 4 to "iv", 1 to "i")) while (k >= v) { sb.append(s); k -= v }
        return sb.toString()
    }

    private fun letters(n: Int): String { var k = n; val sb = StringBuilder(); while (k > 0) { k--; sb.insert(0, 'a' + k % 26); k /= 26 }; return sb.toString() }

    internal fun counted(n: Int, how: String): String = when (how) {
        "lowerLetter", "a" -> letters(n) + "."
        "upperLetter", "A" -> letters(n).uppercase() + "."
        "lowerRoman", "i" -> roman(n) + "."
        "upperRoman", "I" -> roman(n).uppercase() + "."
        else -> "$n."
    }

    private fun dot(level: Int): String = when (level % 3) { 0 -> "•"; 1 -> "◦"; else -> "▪" }

    fun docx(files: Map<String, String>): RichDoc {
        val styles = wordStyles(files["word/styles.xml"] ?: "")
        val numbers = wordNumbers(files["word/numbering.xml"] ?: "")
        val rels = HashMap<String, String>()
        DocParsers.scanXml(files["word/_rels/document.xml.rels"] ?: "", object : DocParsers.XmlSink {
            override fun start(name: String, body: String, selfClosing: Boolean) {
                if (name == "Relationship") { val a = DocParsers.attrs(body); if (a["TargetMode"] != "External") rels[a["Id"] ?: ""] = resolve("word/document.xml", a["Target"] ?: "") }
            }
            override fun end(name: String) { }
            override fun text(raw: String) { }
        })
        val p = ParaMaker()
        val counters = HashMap<String, IntArray>()
        val pictures = ArrayList<String>()
        var styleId = ""
        var num = ""
        var lvl = 0
        var align = 0
        var run = 0
        var link = 0
        var inText = false
        var inPara = 0
        var inPPr = 0
        var inRPr = false
        var fallback = 0
        var row = 0

        fun finish() {
            val st = styles[styleId]
            val name = st?.name ?: styleId.lowercase()
            var kind = kindOfStyle(name)
            if (kind == ParaKind.BODY && st != null && st.outline in 0..8) kind = if (st.outline == 0) ParaKind.H1 else if (st.outline == 1) ParaKind.H2 else ParaKind.H3
            val id = num.ifEmpty { st?.num ?: "" }
            var mark = ""
            if (id.isNotEmpty() && id != "0" && !p.blank) {
                val how = numbers[id]?.get(lvl) ?: "bullet"
                if (how == "bullet" || how == "none") mark = if (how == "none") "" else dot(lvl)
                else {
                    val c = counters.getOrPut(id) { IntArray(10) }
                    c[lvl.coerceIn(0, 9)]++
                    for (k in lvl + 1..9) c[k] = 0
                    mark = counted(c[lvl.coerceIn(0, 9)], how)
                }
                if (kind == ParaKind.BODY) kind = ParaKind.LIST
            } else if (kind == ParaKind.LIST && !p.blank) {
                if (name.startsWith("list number")) { val c = counters.getOrPut("style:$name") { IntArray(10) }; c[0]++; mark = counted(c[0], "decimal") } else mark = dot(0)
            }
            p.end(kind, lvl, mark, align, keepEmpty = true)
        }

        DocParsers.scanXml(files["word/document.xml"] ?: "", object : DocParsers.XmlSink {
            override fun start(name: String, body: String, selfClosing: Boolean) {
                if (name == "mc:Fallback") { if (!selfClosing) fallback++; return }
                if (fallback > 0) return
                when (name) {
                    "w:p" -> {
                        if (selfClosing) { if (row == 0) p.end(ParaKind.BODY, keepEmpty = true); return }
                        // A text box holds paragraphs of its own inside this one.
                        if (inPara > 0 && row == 0) finish()
                        inPara++
                        styleId = ""; num = ""; lvl = 0; align = 0; run = 0
                    }
                    "w:pPr" -> if (!selfClosing) inPPr++
                    "w:pStyle" -> styleId = DocParsers.attrs(body)["w:val"] ?: ""
                    "w:numId" -> if (inPPr > 0) num = DocParsers.attrs(body)["w:val"] ?: ""
                    "w:ilvl" -> if (inPPr > 0) lvl = (DocParsers.attrs(body)["w:val"]?.toIntOrNull() ?: 0).coerceIn(0, 8)
                    "w:jc" -> if (inPPr > 0) align = when (DocParsers.attrs(body)["w:val"]) { "center" -> 1; "right", "end" -> 2; else -> 0 }
                    "w:hyperlink" -> if (!selfClosing) link++
                    "w:r" -> run = 0
                    "w:rPr" -> if (!selfClosing) inRPr = true
                    "w:b" -> if (inRPr && inPPr == 0 && isOn(body)) run = run or PenMark.BOLD
                    "w:i" -> if (inRPr && inPPr == 0 && isOn(body)) run = run or PenMark.ITALIC
                    "w:u" -> if (inRPr && inPPr == 0 && isOn(body)) run = run or PenMark.UNDER
                    "w:strike", "w:dstrike" -> if (inRPr && inPPr == 0 && isOn(body)) run = run or PenMark.STRIKE
                    "w:t" -> if (!selfClosing) inText = true
                    "w:tab" -> if (inPPr == 0) p.add("\t".replace('\t', if (row > 0) ' ' else '\t'))
                    "w:br", "w:cr" -> if (DocParsers.attrs(body)["w:type"] == null) p.add(if (row > 0) " " else "\n")
                    "w:noBreakHyphen" -> p.add("-")
                    "w:tr" -> if (!selfClosing) { if (row == 0 && !p.blank) finish(); row++ }
                    "a:blip" -> { val a = DocParsers.attrs(body); rels[a["r:embed"] ?: ""]?.let { pictures.add(it) } }
                }
            }
            override fun end(name: String) {
                if (name == "mc:Fallback") { if (fallback > 0) fallback--; return }
                if (fallback > 0) return
                when (name) {
                    "w:t" -> inText = false
                    "w:pPr" -> if (inPPr > 0) inPPr--
                    "w:rPr" -> inRPr = false
                    "w:hyperlink" -> if (link > 0) link--
                    "w:p" -> {
                        if (inPara > 0) inPara--
                        if (row > 0) p.add(" ") else finish()
                        if (row == 0 && pictures.isNotEmpty()) { for (x in pictures) p.picture(x); pictures.clear() }
                    }
                    "w:tc" -> { p.style(0); if (row == 1) { p.drop(' '); p.add("\t") } }
                    "w:tr" -> {
                        if (row == 1) { p.drop('\t'); p.end(ParaKind.ROW); for (x in pictures) p.picture(x); pictures.clear() }
                        if (row > 0) row--
                    }
                }
            }
            override fun text(raw: String) {
                if (!inText || fallback > 0) return
                p.style(run or (if (link > 0) PenMark.LINK else 0))
                p.add(DocParsers.decodeEntities(raw))
            }
        })
        if (!p.blank) p.end(ParaKind.BODY)
        return finished(p.out)
    }

    /** Title from the first heading, and headings as chapters when there are enough of them to jump between. */
    internal fun finished(paras: List<DocPara>, title: String = "", chapters: List<Pair<String, Int>> = emptyList(), book: Boolean = false, author: String = ""): RichDoc {
        val heads = if (chapters.isNotEmpty()) chapters else paras.withIndex().filter { it.value.kind == ParaKind.H1 || it.value.kind == ParaKind.H2 || it.value.kind == ParaKind.TITLE }.map { it.value.text.replace('\n', ' ') to it.index }
        val last = paras.indexOfLast { it.text.isNotEmpty() || it.picture.isNotEmpty() }
        return RichDoc(title, if (last >= 0) paras.subList(0, last + 1) else emptyList(), if (heads.size >= 3) heads else emptyList(), book, author)
    }

    // ------------------------------------------------------------------ OpenDocument

    fun odt(files: Map<String, String>): RichDoc {
        val ink = HashMap<String, Int>()
        val aligned = HashMap<String, Int>()
        val counting = HashSet<String>()
        var styleName = ""
        var listStyle = ""
        val reader = object : DocParsers.XmlSink {
            override fun start(name: String, body: String, selfClosing: Boolean) {
                when (name) {
                    "style:style" -> styleName = DocParsers.attrs(body)["style:name"] ?: ""
                    "text:list-style" -> listStyle = DocParsers.attrs(body)["style:name"] ?: ""
                    "text:list-level-style-number" -> { val a = DocParsers.attrs(body); if (a["text:level"] == "1" && !a["style:num-format"].isNullOrEmpty()) counting.add(listStyle) }
                    "style:text-properties" -> {
                        val a = DocParsers.attrs(body)
                        var h = 0
                        if (a["fo:font-weight"] == "bold" || (a["fo:font-weight"]?.toIntOrNull() ?: 0) >= 600) h = h or PenMark.BOLD
                        if (a["fo:font-style"] == "italic" || a["fo:font-style"] == "oblique") h = h or PenMark.ITALIC
                        if ((a["style:text-underline-style"] ?: "none") != "none") h = h or PenMark.UNDER
                        if ((a["style:text-line-through-style"] ?: "none") != "none") h = h or PenMark.STRIKE
                        if (h != 0) ink[styleName] = h
                    }
                    "style:paragraph-properties" -> when (DocParsers.attrs(body)["fo:text-align"]) { "center" -> aligned[styleName] = 1; "end", "right" -> aligned[styleName] = 2 }
                }
            }
            override fun end(name: String) { }
            override fun text(raw: String) { }
        }
        val content = files["content.xml"] ?: ""
        DocParsers.scanXml(files["styles.xml"] ?: "", reader)
        DocParsers.scanXml(content.substringBefore("<office:body"), reader)

        val p = ParaMaker()
        val spans = ArrayList<Int>()
        val lists = ArrayList<Pair<Boolean, IntArray>>()
        var depth = 0
        var skip = 0
        var kind = ParaKind.BODY
        var base = 0
        var align = 0
        var row = 0
        var fresh = false
        val pictures = ArrayList<String>()
        fun ink(): Int = spans.fold(base) { a, b -> a or b }
        DocParsers.scanXml(content, object : DocParsers.XmlSink {
            override fun start(name: String, body: String, selfClosing: Boolean) {
                when (name) {
                    "text:p", "text:h" -> {
                        if (selfClosing) { if (row == 0) p.end(ParaKind.BODY, keepEmpty = true); return }
                        depth++
                        if (depth > 1) return
                        val a = DocParsers.attrs(body)
                        val st = a["text:style-name"] ?: ""
                        base = if (name == "text:h") 0 else ink[st] ?: 0
                        align = aligned[st] ?: 0
                        kind = if (name == "text:h") when (a["text:outline-level"]?.toIntOrNull() ?: 1) { 1 -> ParaKind.H1; 2 -> ParaKind.H2; else -> ParaKind.H3 }
                        else if (st == "Title") ParaKind.TITLE else if (st == "Subtitle") ParaKind.H3 else if (st == "Quotations") ParaKind.QUOTE else if (st.startsWith("Preformatted")) ParaKind.CODE else ParaKind.BODY
                    }
                    "text:span" -> if (!selfClosing) spans.add(ink[DocParsers.attrs(body)["text:style-name"] ?: ""] ?: 0)
                    "text:a" -> if (!selfClosing) spans.add(PenMark.LINK)
                    "text:list" -> if (!selfClosing) {
                        val st = DocParsers.attrs(body)["text:style-name"]
                        lists.add((if (st != null) st in counting else lists.lastOrNull()?.first ?: false) to IntArray(1))
                    }
                    "text:list-item" -> { fresh = true; lists.lastOrNull()?.let { it.second[0]++ } }
                    "office:annotation", "text:note", "text:tracked-changes" -> if (!selfClosing) skip++
                    "text:tab" -> if (depth > 0 && skip == 0) p.add(if (row > 0) " " else "\t")
                    "text:line-break" -> if (depth > 0 && skip == 0) p.add(if (row > 0) " " else "\n")
                    "text:s" -> if (depth > 0 && skip == 0) p.add(" ".repeat((DocParsers.attrs(body)["text:c"]?.toIntOrNull() ?: 1).coerceIn(1, 200)))
                    "table:table-row" -> if (!selfClosing) row++
                    "draw:image" -> DocParsers.attrs(body)["xlink:href"]?.let { if (!it.contains("://")) pictures.add(resolve("content.xml", it)) }
                }
            }
            override fun end(name: String) {
                when (name) {
                    "text:p", "text:h" -> if (depth > 0) {
                        depth--
                        if (depth > 0) { p.add(" "); return }
                        spans.clear()
                        if (row > 0) { p.style(0); p.add(" "); return }
                        val l = lists.lastOrNull()
                        if (l != null && kind == ParaKind.BODY) {
                            val at = lists.size - 1
                            p.end(ParaKind.LIST, at, if (!fresh) "" else if (l.first) counted(l.second[0], "decimal") else dot(at), align)
                            fresh = false
                        } else p.end(kind, 0, "", align, keepEmpty = true)
                        for (x in pictures) p.picture(x)
                        pictures.clear()
                    }
                    "text:span", "text:a" -> if (spans.isNotEmpty()) spans.removeAt(spans.size - 1)
                    "text:list" -> if (lists.isNotEmpty()) lists.removeAt(lists.size - 1)
                    "office:annotation", "text:note", "text:tracked-changes" -> if (skip > 0) skip--
                    "table:table-cell" -> if (row == 1) { p.style(0); p.drop(' '); p.add("\t") }
                    "table:table-row" -> { if (row == 1) { p.drop('\t'); p.end(ParaKind.ROW) }; if (row > 0) row-- }
                }
            }
            override fun text(raw: String) {
                if (depth == 0 || skip > 0) return
                p.style(ink())
                p.addFlowing(DocParsers.decodeEntities(raw))
            }
        })
        return finished(p.out)
    }

    // ------------------------------------------------------------------ RTF

    private class RtfState(var ink: Int = 0, var skip: Boolean = false, var size: Int = 24, var uc: Int = 1, var mark: Boolean = false)

    /** Groups that hold no text of the document. */
    private val RTF_SKIP = setOf(
        "fonttbl", "colortbl", "stylesheet", "info", "pict", "header", "headerl", "headerr", "headerf", "footer", "footerl", "footerr", "footerf", "object", "themedata",
        "colorschememapping", "latentstyles", "datastore", "listtable", "listoverridetable", "rsidtbl", "generator", "xmlnstbl", "fldinst", "footnote", "annotation", "datafield", "nonshppict", "filetbl", "revtbl",
    )

    fun rtf(bytes: ByteArray): RichDoc {
        val s = String(bytes, Charsets.ISO_8859_1)
        if (!s.trimStart().startsWith("{\\rtf")) return RichDoc("", emptyList())
        var cs = try { charset("windows-1252") } catch (t: Throwable) { Charsets.ISO_8859_1 }
        val p = ParaMaker()
        val sizes = ArrayList<Int>()
        val stack = ArrayList<RtfState>()
        var st = RtfState()
        var align = 0
        var biggest = 0
        var mark = StringBuilder()
        var inRow = false
        var pending = 0
        fun emit(t: String) {
            if (pending > 0) { pending--; return }
            if (st.skip) return
            if (st.mark) { mark.append(t); return }
            if (t.isNotBlank()) biggest = maxOf(biggest, st.size)
            p.style(st.ink)
            p.add(t)
        }
        fun para() {
            val m = mark.toString().trim()
            mark = StringBuilder()
            if (inRow) { p.add(" "); return }
            val before = p.out.size
            p.end(if (m.isNotEmpty()) ParaKind.LIST else ParaKind.BODY, 0, if (m.isEmpty()) "" else if (m.any { it.isLetterOrDigit() }) m else "•", align, keepEmpty = true)
            while (sizes.size < before) sizes.add(0)
            if (p.out.size > before) sizes.add(biggest)
            biggest = 0
        }
        var i = 0
        val n = s.length
        while (i < n) {
            val c = s[i]
            when (c) {
                '{' -> { stack.add(st); st = RtfState(st.ink, st.skip, st.size, st.uc, st.mark); i++ }
                '}' -> { if (stack.isNotEmpty()) st = stack.removeAt(stack.size - 1); i++ }
                '\r', '\n' -> i++
                '\\' -> {
                    val d = if (i + 1 < n) s[i + 1] else ' '
                    if (d.isLetter()) {
                        var k = i + 1
                        while (k < n && s[k].isLetter() && k - i < 34) k++
                        val word = s.substring(i + 1, k)
                        val a = k
                        if (k < n && s[k] == '-') k++
                        while (k < n && s[k].isDigit()) k++
                        val v: Int? = s.substring(a, k).toIntOrNull()
                        if (k < n && s[k] == ' ') k++
                        i = k
                        when (word) {
                            "par" -> para()
                            "line" -> emit("\n")
                            "tab" -> emit(if (inRow) " " else "\t")
                            "b" -> st.ink = if (v == 0) st.ink and PenMark.BOLD.inv() else st.ink or PenMark.BOLD
                            "i" -> st.ink = if (v == 0) st.ink and PenMark.ITALIC.inv() else st.ink or PenMark.ITALIC
                            "ul" -> st.ink = if (v == 0) st.ink and PenMark.UNDER.inv() else st.ink or PenMark.UNDER
                            "ulnone" -> st.ink = st.ink and PenMark.UNDER.inv()
                            "strike" -> st.ink = if (v == 0) st.ink and PenMark.STRIKE.inv() else st.ink or PenMark.STRIKE
                            "plain" -> { st.ink = 0; st.size = 24 }
                            "fs" -> st.size = v ?: 24
                            "pard" -> { align = 0; inRow = false }
                            "intbl" -> inRow = true
                            "qc" -> align = 1
                            "qr" -> align = 2
                            "ql", "qj" -> align = 0
                            "cell" -> { p.style(0); p.drop(' '); p.add("\t") }
                            "row" -> { p.drop('\t'); val before = p.out.size; p.end(ParaKind.ROW); while (sizes.size < before) sizes.add(0); if (p.out.size > before) sizes.add(0); inRow = false }
                            "ansicpg" -> cs = try { charset("windows-" + (v ?: 1252)) } catch (t: Throwable) { cs }
                            "uc" -> st.uc = v ?: 1
                            "u" -> if (v != null) { pending = 0; emit((if (v < 0) v + 65536 else v).toChar().toString()); pending = st.uc }
                            "bullet" -> emit("•")
                            "emdash" -> emit("—")
                            "endash" -> emit("–")
                            "lquote" -> emit("‘")
                            "rquote" -> emit("’")
                            "ldblquote" -> emit("“")
                            "rdblquote" -> emit("”")
                            "pntext", "listtext" -> { st.mark = true; mark = StringBuilder() }
                            "bin" -> i += (v ?: 0).coerceIn(0, n - i)
                            else -> if (word in RTF_SKIP) st.skip = true
                        }
                    } else {
                        i += 2
                        when (d) {
                            '\'' -> {
                                val hex = if (i + 2 <= n) s.substring(i, i + 2).toIntOrNull(16) else null
                                i += 2
                                if (hex != null) emit(String(byteArrayOf(hex.toByte()), cs))
                            }
                            '*' -> st.skip = true
                            '~' -> emit("\u00A0")
                            '_' -> emit("-")
                            '-' -> { }
                            '\n', '\r' -> para()
                            else -> emit(d.toString())
                        }
                    }
                }
                else -> {
                    var k = i
                    while (k < n && s[k] != '{' && s[k] != '}' && s[k] != '\\' && s[k] != '\r' && s[k] != '\n') k++
                    if (pending > 0) { val eat = minOf(pending, k - i); pending -= eat; i += eat } else { emit(s.substring(i, k)); i = k }
                }
            }
        }
        para()
        // RTF has no headings, only bigger letters: a short line clearly larger than most of the text is one.
        val usual = sizes.zip(p.out).filter { it.first > 0 }.groupBy({ it.first }, { it.second.text.length }).maxByOrNull { it.value.sum() }?.key ?: 24
        val out = p.out.mapIndexed { k, x ->
            val z = sizes.getOrElse(k) { 0 }
            if (x.kind != ParaKind.BODY || x.text.length > 140 || z < usual * 1.2f) x
            else DocPara(x.text, if (z >= usual * 1.9f) ParaKind.TITLE else if (z >= usual * 1.45f) ParaKind.H1 else ParaKind.H2, x.inks.filter { it.how and PenMark.BOLD.inv() != 0 }, 0, "", x.align)
        }
        return finished(out)
    }

    // ------------------------------------------------------------------ web pages inside books

    private val BLOCKS = setOf("p", "div", "section", "article", "header", "footer", "aside", "figure", "figcaption", "dl", "dt", "dd", "address", "center", "main", "nav", "body", "table", "tbody", "thead")

    /** Adds the paragraphs of one XHTML page. `ids` gets where each anchor ended up. */
    internal fun html(xml: String, file: String, p: ParaMaker, ids: MutableMap<String, Int>) {
        val how = ArrayList<Pair<String, Int>>()
        val lists = ArrayList<Pair<String, IntArray>>()
        val body = xml.indexOf("<body").let { if (it < 0) 0 else it }
        var skip = 0
        var head: ParaKind? = null
        var quote = 0
        var pre = 0
        var mark = ""
        var row = 0
        var centre = 0
        fun flush() {
            if (row > 0) return
            val k = head ?: if (pre > 0) ParaKind.CODE else if (lists.isNotEmpty()) ParaKind.LIST else if (quote > 0) ParaKind.QUOTE else ParaKind.BODY
            if (p.blank) { p.end(k); return }
            p.end(k, (lists.size - 1).coerceAtLeast(0), if (k == ParaKind.LIST) mark else "", if (centre > 0) 1 else 0)
            if (k == ParaKind.LIST) mark = ""
        }
        fun ink() = how.fold(0) { a, b -> a or b.second }
        DocParsers.scanXml(xml.substring(body), object : DocParsers.XmlSink {
            override fun start(name: String, body: String, selfClosing: Boolean) {
                val t = name.lowercase().substringAfter(':')
                if (t == "script" || t == "style" || t == "head") { if (!selfClosing) skip++; return }
                if (skip > 0) return
                if (body.contains("id=")) DocParsers.attrs(body)["id"]?.let { ids["$file#$it"] = p.out.size + (if (p.blank) 0 else 1) }
                when (t) {
                    "h1", "h2", "h3", "h4", "h5", "h6" -> { flush(); if (!selfClosing) head = if (t == "h1") ParaKind.H1 else if (t == "h2") ParaKind.H2 else ParaKind.H3 }
                    "ul", "ol" -> { flush(); if (!selfClosing) lists.add((if (t == "ol") DocParsers.attrs(body)["type"] ?: "decimal" else "") to IntArray(1)) }
                    "li" -> { flush(); lists.lastOrNull()?.let { l -> l.second[0]++; mark = if (l.first.isEmpty()) dot(lists.size - 1) else counted(l.second[0], l.first) } }
                    "blockquote" -> { flush(); if (!selfClosing) quote++ }
                    "pre" -> { flush(); if (!selfClosing) pre++ }
                    "center" -> { flush(); if (!selfClosing) centre++ }
                    "br" -> if (!p.blank) p.add(if (row > 0) " " else "\n")
                    "hr" -> { flush(); p.rule() }
                    "img", "image" -> {
                        val a = DocParsers.attrs(body)
                        val src = a["src"] ?: a["xlink:href"] ?: a["href"]
                        // A picture inside a line of text comes after the line.
                        if (src != null && !src.startsWith("data:") && !src.contains("://")) { flush(); p.picture(resolve(file, src)) }
                    }
                    "tr" -> { flush(); if (!selfClosing) row++ }
                    "b", "strong", "th" -> if (!selfClosing) how.add(t to PenMark.BOLD)
                    "i", "em", "cite", "dfn", "var" -> if (!selfClosing) how.add(t to PenMark.ITALIC)
                    "u", "ins" -> if (!selfClosing) how.add(t to PenMark.UNDER)
                    "s", "del", "strike" -> if (!selfClosing) how.add(t to PenMark.STRIKE)
                    "code", "tt", "kbd", "samp" -> if (!selfClosing) how.add(t to PenMark.MONO)
                    "a" -> if (!selfClosing) how.add(t to (if (body.contains("href")) PenMark.LINK else 0))
                    in BLOCKS -> flush()
                }
            }
            override fun end(name: String) {
                val t = name.lowercase().substringAfter(':')
                if (t == "script" || t == "style" || t == "head") { if (skip > 0) skip--; return }
                if (skip > 0) return
                when (t) {
                    "h1", "h2", "h3", "h4", "h5", "h6" -> { flush(); head = null }
                    "ul", "ol" -> { flush(); if (lists.isNotEmpty()) lists.removeAt(lists.size - 1); mark = "" }
                    "li" -> flush()
                    "blockquote" -> { flush(); if (quote > 0) quote-- }
                    "pre" -> { flush(); if (pre > 0) pre-- }
                    "center" -> { flush(); if (centre > 0) centre-- }
                    "td", "th" -> { p.style(0); if (row == 1) { p.drop(' '); p.add("\t") } }
                    "tr" -> { if (row == 1) { p.drop('\t'); p.end(ParaKind.ROW) }; if (row > 0) row-- }
                    in BLOCKS -> flush()
                }
                val i = how.indexOfLast { it.first == t }
                if (i >= 0) how.removeAt(i)
            }
            override fun text(raw: String) {
                if (skip > 0) return
                val s = DocParsers.decodeEntities(raw)
                p.style(ink())
                if (pre > 0) p.add(s) else p.addFlowing(s)
            }
        })
        flush()
    }
}

/** E-books: a zip of web pages, with a list that says in which order to read them. */
internal object Epub {
    private const val MAX_TEXT = 60L * 1024 * 1024

    private class Item(val path: String, val type: String, val props: String)

    /** Bought books are often scrambled for the shop's own app. */
    fun locked(file: File): Boolean = try { ZipFile(file).use { z -> z.getEntry("META-INF/rights.xml") != null || z.getEntry("META-INF/sinf.xml") != null } } catch (t: Throwable) { false }

    /** Blocking. The picture on the front of the book. */
    fun cover(file: File): ByteArray? = try {
        ZipFile(file).use { z ->
            fun text(name: String): String? = z.getEntry(name)?.let { e -> if (e.size > 8L * 1024 * 1024) null else z.getInputStream(e).use { String(it.readBytes(), Charsets.UTF_8) } }
            val opfPath = text("META-INF/container.xml")?.let { Regex("full-path\\s*=\\s*[\"']([^\"']+)").find(it)?.groupValues?.get(1) }
            val opf = if (opfPath == null) null else text(opfPath)
            if (opfPath == null || opf == null) null else {
                val pictures = LinkedHashMap<String, String>()
                var marked = ""
                var named = ""
                DocParsers.scanXml(opf, object : DocParsers.XmlSink {
                    override fun start(name: String, body: String, selfClosing: Boolean) {
                        val a = DocParsers.attrs(body)
                        when (name.substringAfter(':')) {
                            "meta" -> if (a["name"] == "cover") marked = a["content"] ?: ""
                            "item" -> if ((a["media-type"] ?: "").startsWith("image/")) {
                                val p = DocRich.resolve(opfPath, a["href"] ?: "")
                                pictures[a["id"] ?: p] = p
                                if ((a["properties"] ?: "").contains("cover-image")) named = p
                            }
                        }
                    }
                    override fun end(name: String) { }
                    override fun text(raw: String) { }
                })
                val path = named.ifEmpty { pictures[marked] ?: pictures.entries.firstOrNull { it.key.contains("cover", true) || it.value.contains("cover", true) }?.value ?: pictures.values.firstOrNull() ?: "" }
                val e = if (path.isEmpty()) null else z.getEntry(path)
                if (e == null || e.size > 40L * 1024 * 1024) null else z.getInputStream(e).use { it.readBytes() }
            }
        }
    } catch (t: Throwable) { null }

    fun read(file: File): RichDoc? = ZipFile(file).use { z ->
        fun text(name: String): String? {
            val e = z.getEntry(name) ?: z.entries().asSequence().firstOrNull { it.name.equals(name, ignoreCase = true) } ?: return null
            if (e.size > MAX_TEXT) return null
            return z.getInputStream(e).use { String(it.readBytes(), Charsets.UTF_8) }.removePrefix("\uFEFF")
        }
        val box = text("META-INF/container.xml") ?: return null
        val opfPath = Regex("full-path\\s*=\\s*[\"']([^\"']+)").find(box)?.groupValues?.get(1) ?: return null
        val opf = text(opfPath) ?: return null

        val items = HashMap<String, Item>()
        val spine = ArrayList<String>()
        var title = ""
        var toc = ""
        var author = ""
        var inTitle = false
        var inAuthor = false
        DocParsers.scanXml(opf, object : DocParsers.XmlSink {
            override fun start(name: String, body: String, selfClosing: Boolean) {
                val a = DocParsers.attrs(body)
                when (name.substringAfter(':')) {
                    "item" -> items[a["id"] ?: ""] = Item(DocRich.resolve(opfPath, a["href"] ?: ""), a["media-type"] ?: "", a["properties"] ?: "")
                    "itemref" -> a["idref"]?.let { spine.add(it) }
                    "spine" -> toc = a["toc"] ?: ""
                    "title" -> if (!selfClosing && title.isEmpty()) inTitle = true
                    "creator" -> if (!selfClosing && author.isEmpty()) inAuthor = true
                }
            }
            override fun end(name: String) { val n = name.substringAfter(':'); if (n == "title") inTitle = false; if (n == "creator") inAuthor = false }
            override fun text(raw: String) { if (inTitle) title += DocParsers.decodeEntities(raw) else if (inAuthor) author += DocParsers.decodeEntities(raw) }
        })

        val p = ParaMaker()
        val ids = HashMap<String, Int>()
        var used = 0L
        for (id in spine) {
            val it = items[id] ?: continue
            val page = text(it.path) ?: continue
            used += page.length
            if (used > MAX_TEXT) break
            ids[it.path] = p.out.size
            DocRich.html(page, it.path, p, ids)
        }

        val chapters = ArrayList<Pair<String, Int>>()
        fun add(label: String, from: String, link: String) {
            val f = DocRich.resolve(from, link)
            val at = ids[f + "#" + link.substringAfter('#', "")] ?: ids[f] ?: return
            val l = label.replace(Regex("\\s+"), " ").trim()
            if (l.isNotEmpty()) chapters.add(l to at)
        }
        val nav = items.values.firstOrNull { it.props.contains("nav") }
        val ncx = items[toc] ?: items.values.firstOrNull { it.type.contains("ncx") }
        if (nav != null) text(nav.path)?.let { x -> navLinks(x) { label, link -> add(label, nav.path, link) } }
        if (chapters.isEmpty() && ncx != null) text(ncx.path)?.let { x -> ncxLinks(x) { label, link -> add(label, ncx.path, link) } }
        DocRich.finished(p.out, title.trim(), chapters.distinctBy { it.first + it.second }.sortedBy { it.second }, book = true, author = author.trim())
    }

    private fun navLinks(xml: String, found: (String, String) -> Unit) {
        var on = 0
        var link: String? = null
        val sb = StringBuilder()
        DocParsers.scanXml(xml, object : DocParsers.XmlSink {
            override fun start(name: String, body: String, selfClosing: Boolean) {
                if (name == "nav") on = if (body.contains("landmarks") || body.contains("page-list")) 0 else 1
                if (name == "a" && on > 0) { link = DocParsers.attrs(body)["href"]; sb.setLength(0) }
            }
            override fun end(name: String) {
                if (name == "nav") on = 0
                if (name == "a") { link?.let { found(sb.toString(), it) }; link = null }
            }
            override fun text(raw: String) { if (link != null) sb.append(DocParsers.decodeEntities(raw)) }
        })
    }

    private fun ncxLinks(xml: String, found: (String, String) -> Unit) {
        var inText = false
        val sb = StringBuilder()
        DocParsers.scanXml(xml, object : DocParsers.XmlSink {
            override fun start(name: String, body: String, selfClosing: Boolean) {
                when (name.substringAfter(':')) {
                    "navPoint" -> sb.setLength(0)
                    "text" -> inText = true
                    "content" -> { DocParsers.attrs(body)["src"]?.let { found(sb.toString(), it) }; sb.setLength(0) }
                }
            }
            override fun end(name: String) { if (name.substringAfter(':') == "text") inText = false }
            override fun text(raw: String) { if (inText) sb.append(DocParsers.decodeEntities(raw)) }
        })
    }
}
