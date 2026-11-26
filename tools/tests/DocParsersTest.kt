import com.karthik.unicorn.DocParsers
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.system.exitProcess

private var failures = 0

private fun check(name: String, ok: Boolean, detail: String = "") {
    if (!ok) {
        failures++
        println("FAIL: $name $detail")
    }
}

private fun eq(name: String, actual: Any?, expected: Any?) =
    check(name, actual == expected, "\n  expected: <$expected>\n  actual:   <$actual>")

private fun zip(vararg files: Pair<String, String>): ByteArray {
    val bos = ByteArrayOutputStream()
    ZipOutputStream(bos).use { z ->
        for ((n, t) in files) {
            z.putNextEntry(ZipEntry(n))
            z.write(t.toByteArray(Charsets.UTF_8))
            z.closeEntry()
        }
    }
    return bos.toByteArray()
}

fun main() {
    // ---- docx
    val docXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>
<w:p><w:pPr><w:tabs><w:tab w:val="left" w:pos="720"/></w:tabs></w:pPr><w:r><w:t>Hello</w:t></w:r><w:r><w:t xml:space="preserve"> world &amp; you</w:t></w:r></w:p>
<w:p><w:r><w:t>A</w:t><w:tab/><w:t>B</w:t><w:br/><w:t>C &lt;3</w:t></w:r></w:p>
<w:p/>
<w:p><w:r><w:t>Caf&#233;</w:t></w:r></w:p>
</w:body></w:document>"""
    val docx = zip("[Content_Types].xml" to "<Types/>", "word/document.xml" to docXml)
    val docText = DocParsers.docxText(DocParsers.zipTexts(docx) { it == "word/document.xml" })
    eq("docx text", docText, "Hello world & you\nA\tB\nC <3\n\nCafé")

    // ---- odt
    val odt = """<office:document-content><office:body><office:text>
<text:h text:outline-level="1">Title</text:h><text:p>One<text:s text:c="2"/>two<text:tab/>three</text:p>
<text:p>Line<text:line-break/>break</text:p></office:text></office:body></office:document-content>"""
    eq("odt text", DocParsers.odtContentText(odt), "Title\nOne  two\tthree\nLine\nbreak")

    // ---- pptx (slide10 must come after slide2)
    fun slide(vararg paras: String) = "<p:sld><p:cSld><p:spTree><p:sp><p:txBody>" +
        paras.joinToString("") { "<a:p><a:r><a:t>$it</a:t></a:r></a:p>" } + "</p:txBody></p:sp></p:spTree></p:cSld></p:sld>"
    val pptx = zip(
        "ppt/slides/slide10.xml" to slide("Ten"),
        "ppt/slides/slide1.xml" to slide("First title", "Bullet &quot;one&quot;"),
        "ppt/slides/slide2.xml" to slide("Second"),
        "ppt/slides/_rels/slide1.xml.rels" to "<Relationships/>",
    )
    val slides = DocParsers.pptxSlides(DocParsers.zipTexts(pptx) { Regex("""ppt/slides/slide\d+\.xml""").matches(it) })
    eq("pptx count", slides.size, 3)
    eq("pptx slide1", slides.getOrNull(0)?.text, "First title\nBullet \"one\"")
    eq("pptx order", slides.map { it.text }, listOf("First title\nBullet \"one\"", "Second", "Ten"))
    eq("pptx full text", DocParsers.slidesText(slides), "Slide 1\nFirst title\nBullet \"one\"\n\nSlide 2\nSecond\n\nSlide 3\nTen")

    // ---- xlsx
    val wb = """<workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>
<sheet name="Budget &amp; plan" sheetId="1" r:id="rId1"/><sheet name="Other" sheetId="2" r:id="rId2"/></sheets></workbook>"""
    val rels = """<Relationships><Relationship Id="rId1" Type="x" Target="worksheets/sheet1.xml"/>
<Relationship Id="rId2" Type="x" Target="worksheets/sheet2.xml"/><Relationship Id="rId3" Type="x" Target="sharedStrings.xml"/></Relationships>"""
    val ss = """<sst count="3"><si><t>Name</t></si><si><r><t>Am</t></r><r><t>ount</t></r></si><si><t>Rent &lt;flat&gt;</t></si></sst>"""
    val sheet1 = """<worksheet><sheetData>
<row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row>
<row r="2"><c r="A2" t="s"><v>2</v></c><c r="B2"><v>1200.5</v></c><c r="D2" t="inlineStr"><is><t>note</t></is></c></row>
<row r="4"><c r="A4" t="b"><v>1</v></c><c r="C4" t="str"><f>A1</f><v>calc</v></c></row>
</sheetData></worksheet>"""
    val sheet2 = """<worksheet><sheetData><row r="1"><c r="A1"><v>42</v></c></row></sheetData></worksheet>"""
    val xlsx = zip(
        "xl/workbook.xml" to wb, "xl/_rels/workbook.xml.rels" to rels, "xl/sharedStrings.xml" to ss,
        "xl/worksheets/sheet1.xml" to sheet1, "xl/worksheets/sheet2.xml" to sheet2,
    )
    val sheets = DocParsers.xlsxSheets(xlsx)
    eq("xlsx sheet count", sheets.size, 2)
    eq("xlsx sheet names", sheets.map { it.name }, listOf("Budget & plan", "Other"))
    val r = sheets.getOrNull(0)?.rows ?: emptyList()
    eq("xlsx row count", r.size, 4)
    eq("xlsx row1", r.getOrNull(0), listOf("Name", "Amount"))
    eq("xlsx row2", r.getOrNull(1), listOf("Rent <flat>", "1200.5", "", "note"))
    eq("xlsx row3 empty", r.getOrNull(2), emptyList<String>())
    eq("xlsx row4", r.getOrNull(3), listOf("TRUE", "", "calc"))
    eq("xlsx sheet2", sheets.getOrNull(1)?.rows, listOf(listOf("42")))
    eq("xlsx tsv", DocParsers.rowsText(r.take(2)), "Name\tAmount\nRent <flat>\t1200.5\t\tnote")
    eq("column index", DocParsers.columnIndex("AB12"), 27)
    eq("column name", DocParsers.columnName(27), "AB")
    eq("column name Z", DocParsers.columnName(25), "Z")

    // ---- html
    val html = """<html><head><title>My page</title><style>body{color:red}</style><script>var a = "<p>no</p>";</script></head>
<body><h1>Heading</h1><p>Some   <b>bold</b>
text &amp; more&nbsp;here &lt;tag&gt; &#169; &#x41;</p><!-- hidden --><ul><li>One</li><li>Two</li></ul>
<script type="text/javascript">alert('x')</script><table><tr><td>a</td><td>b</td></tr></table></body></html>"""
    val ht = DocParsers.htmlToText(html)
    check("html title", ht.startsWith("My page"), ht)
    check("html heading", ht.contains("Heading"), ht)
    check("html text", ht.contains("Some bold text & more here <tag> © A"), ht)
    check("html list", ht.contains("• One\n• Two"), ht)
    check("html table", ht.contains("a\tb"), ht)
    check("html no script", !ht.contains("alert") && !ht.contains("var a") && !ht.contains("no"), ht)
    check("html no style", !ht.contains("color:red"), ht)
    check("html no comment", !ht.contains("hidden"), ht)

    // ---- csv
    val csv = "name,quote,n\r\n\"Smith, J\",\"He said \"\"hi\"\"\",3\n\"multi\nline\",,\nlast"
    val rows = DocParsers.parseDelimited(csv, ',')
    eq("csv rows", rows.size, 4)
    eq("csv header", rows.getOrNull(0), listOf("name", "quote", "n"))
    eq("csv quoted", rows.getOrNull(1), listOf("Smith, J", "He said \"hi\"", "3"))
    eq("csv multiline", rows.getOrNull(2), listOf("multi\nline", "", ""))
    eq("csv last", rows.getOrNull(3), listOf("last"))
    eq("tsv", DocParsers.parseDelimited("a\tb\n1\t2\n", '\t'), listOf(listOf("a", "b"), listOf("1", "2")))
    eq("delimiter tsv", DocParsers.delimiterFor("x.tsv", "a,b"), '\t')
    eq("delimiter semicolon", DocParsers.delimiterFor("x.csv", "a;b;c\n1;2;3"), ';')

    // ---- malformed input never throws
    DocParsers.docxDocumentText("<w:p><w:t>broken")
    DocParsers.sheetRows("<row r=\"x\"><c r=\"\" t=\"s\"><v>99</v>", emptyList())
    DocParsers.htmlToText("<div <<< &#xZZ; &unknown; <script>")
    eq("bad zip", DocParsers.xlsxSheets(byteArrayOf(1, 2, 3)), emptyList<Any>())
    eq("entity", DocParsers.decodeEntities("&#xZZ; &bogus; &lt;"), "&#xZZ; &bogus; <")
    eq("partial docx", DocParsers.docxDocumentText("<w:p><w:r><w:t>partial"), "partial")

    if (failures > 0) {
        println("$failures check(s) failed")
        exitProcess(1)
    }
    println("DOC PARSERS OK")
}
