package com.karthik.unicorn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Word files, OpenDocument texts, RTF and e-books keep their headings, lists, bold and pictures. */
class DocRichTest {
    /** One line per paragraph: what it is, its bullet, how it is aligned, its text. */
    private fun RichDoc.show() = paras.filter { it.kind != ParaKind.BODY || it.text.isNotEmpty() }.joinToString("\n") { p ->
        p.kind.name + (if (p.level > 0) p.level.toString() else "") + (if (p.mark.isNotEmpty()) "[" + p.mark + "]" else "") + (if (p.align > 0) "@" + p.align else "") +
            " " + p.picture.ifEmpty { p.text.replace("\t", " | ") }
    }

    private fun bold(p: DocPara) = p.inks.filter { it.how and PenMark.BOLD != 0 }.map { p.text.substring(it.from, it.to) }

    private val w = "xmlns:w=\"x\""

    @Test fun word_headingsListsBoldTablesAndPictures() {
        val doc = """<?xml version="1.0"?><w:document $w><w:body>
<w:p><w:pPr><w:pStyle w:val="Titre"/><w:jc w:val="center"/></w:pPr><w:r><w:t>Project plan</w:t></w:r></w:p>
<w:p><w:pPr><w:pStyle w:val="Heading1"/><w:rPr><w:b/></w:rPr></w:pPr><w:r><w:t>Why</w:t></w:r></w:p>
<w:p><w:r><w:t xml:space="preserve">A </w:t></w:r><w:r><w:rPr><w:b/></w:rPr><w:t>small</w:t></w:r><w:r><w:rPr><w:b w:val="0"/><w:i/></w:rPr><w:t xml:space="preserve"> calm</w:t></w:r><w:r><w:t> site &amp; shop.</w:t></w:r></w:p>
<w:p/>
<w:p><w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr></w:pPr><w:r><w:t>Bread</w:t></w:r></w:p>
<w:p><w:pPr><w:numPr><w:ilvl w:val="1"/><w:numId w:val="1"/></w:numPr></w:pPr><w:r><w:t>Rye</w:t></w:r></w:p>
<w:p><w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="2"/></w:numPr></w:pPr><w:r><w:t>First</w:t></w:r></w:p>
<w:p><w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="2"/></w:numPr></w:pPr><w:r><w:t>Second</w:t></w:r></w:p>
<w:tbl><w:tr><w:tc><w:p><w:r><w:t>Item</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Cost</w:t></w:r></w:p></w:tc></w:tr>
<w:tr><w:tc><w:p><w:r><w:t>Flour</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>4.00</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
<w:p><w:r><w:drawing><a:blip r:embed="rId7"/></w:drawing></w:r><w:r><mc:AlternateContent><mc:Fallback><w:t>twice</w:t></mc:Fallback></mc:AlternateContent></w:r></w:p>
</w:body></w:document>"""
        val d = DocRich.docx(mapOf(
            "word/document.xml" to doc,
            "word/styles.xml" to """<w:styles><w:style w:type="paragraph" w:styleId="Titre"><w:name w:val="Title"/></w:style><w:style w:styleId="Heading1"><w:name w:val="heading 1"/></w:style></w:styles>""",
            "word/numbering.xml" to """<w:numbering><w:abstractNum w:abstractNumId="0"><w:lvl w:ilvl="0"><w:numFmt w:val="bullet"/></w:lvl><w:lvl w:ilvl="1"><w:numFmt w:val="bullet"/></w:lvl></w:abstractNum>
<w:abstractNum w:abstractNumId="1"><w:lvl w:ilvl="0"><w:numFmt w:val="decimal"/></w:lvl></w:abstractNum><w:num w:numId="1"><w:abstractNumId w:val="0"/></w:num><w:num w:numId="2"><w:abstractNumId w:val="1"/></w:num></w:numbering>""",
            "word/_rels/document.xml.rels" to """<Relationships><Relationship Id="rId7" Target="media/image1.png"/></Relationships>""",
        ))
        assertEquals(
            """TITLE@1 Project plan
H1 Why
BODY A small calm site & shop.
LIST[•] Bread
LIST1[◦] Rye
LIST[1.] First
LIST[2.] Second
ROW Item | Cost
ROW Flour | 4.00
PICTURE word/media/image1.png""", d.show(),
        )
        assertEquals(listOf("small"), bold(d.paras.first { it.text.startsWith("A small") }))
        assertTrue("the heading's own mark is not bold text", bold(d.paras.first { it.text == "Why" }).isEmpty())
    }

    @Test fun openDocument() {
        val c = """<office:document-content><office:automatic-styles><style:style style:name="T1" style:family="text"><style:text-properties fo:font-weight="bold"/></style:style>
<text:list-style style:name="L2"><text:list-level-style-number text:level="1" style:num-format="1"/></text:list-style></office:automatic-styles><office:body><office:text>
<text:h text:outline-level="1">Kitchen</text:h><text:p>Paint it <text:span text:style-name="T1">white</text:span>.</text:p>
<text:list text:style-name="L1"><text:list-item><text:p>Brush</text:p></text:list-item><text:list-item><text:p>Tape</text:p></text:list-item></text:list>
<text:list text:style-name="L2"><text:list-item><text:p>Wash</text:p></text:list-item><text:list-item><text:p>Dry</text:p></text:list-item></text:list>
<table:table><table:table-row><table:table-cell><text:p>A</text:p></table:table-cell><table:table-cell><text:p>B</text:p></table:table-cell></table:table-row></table:table>
</office:text></office:body></office:document-content>"""
        val d = DocRich.odt(mapOf("content.xml" to c))
        assertEquals("H1 Kitchen\nBODY Paint it white.\nLIST[•] Brush\nLIST[•] Tape\nLIST[1.] Wash\nLIST[2.] Dry\nROW A | B", d.show())
        assertEquals(listOf("white"), bold(d.paras[1]))
    }

    @Test fun rtf() {
        val r = "{\\rtf1\\ansi\\ansicpg1252\\deff0{\\fonttbl{\\f0 Arial;}}{\\*\\generator Word;}{\\info{\\title Secret}}\\pard\\qc\\b\\fs48 Letter\\b0\\par\n\\pard\\fs24 Dear Zo\\'eb, it\\'92s {\\b really} \\u8364?5.\\line Bye\\par\n{\\pntext\\f1\\'b7\\tab}Milk\\par\n\\trowd\\intbl One\\cell Two\\cell\\row\\pard End \\{x\\}\\par}"
        val d = DocRich.rtf(r.toByteArray(Charsets.ISO_8859_1))
        assertEquals("TITLE@1 Letter\nBODY Dear Zoë, it’s really €5.\nBye\nLIST[•] Milk\nROW One | Two\nBODY End {x}", d.show())
        assertEquals(listOf("really"), bold(d.paras.first { it.text.startsWith("Dear") }))
        assertTrue(DocRich.rtf("hello".toByteArray()).paras.isEmpty())
        for (bad in listOf("{\\rtf1", "{\\rtf1 }}}}", "{\\rtf1 \\'", "{\\rtf1 \\u", "{\\rtf1\\bin99999 x", "{\\rtf1 \\")) DocRich.rtf(bad.toByteArray())
    }

    private fun zip(vararg f: Pair<String, String>): File {
        val out = File.createTempFile("book", ".epub")
        out.deleteOnExit()
        ZipOutputStream(out.outputStream()).use { z -> for ((n, t) in f) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
        return out
    }

    @Test fun eBook_chaptersInReadingOrder() {
        val f = zip(
            "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="OEBPS/book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            "OEBPS/book.opf" to """<package><metadata><dc:title>The Lamp &amp; the Sea</dc:title><dc:creator>A. Writer</dc:creator></metadata><manifest><item id="b" href="Text/two.xhtml" media-type="application/xhtml+xml"/><item id="a" href="Text/one.xhtml" media-type="application/xhtml+xml"/>
<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/><item id="i" href="Images/sea%201.jpg" media-type="image/jpeg"/></manifest><spine toc="ncx"><itemref idref="a"/><itemref idref="b"/></spine></package>""",
            "OEBPS/toc.ncx" to """<ncx><navMap><navPoint><navLabel><text>One</text></navLabel><content src="Text/one.xhtml"/></navPoint><navPoint><navLabel><text>Two</text></navLabel><content src="Text/two.xhtml"/></navPoint>
<navPoint><navLabel><text>Later</text></navLabel><content src="Text/two.xhtml#late"/></navPoint></navMap></ncx>""",
            "OEBPS/Text/one.xhtml" to """<html><head><title>x</title><style>p{}</style></head><body><h1>One</h1><p>It was
   <em>dark</em> &#8212; and wet.</p><div><img src="../Images/sea%201.jpg" alt=""/></div><ul><li>rope</li><li><p>oil</p></li></ul></body></html>""",
            "OEBPS/Text/two.xhtml" to """<html><body><h2>Two</h2><blockquote><p>Hold on.</p></blockquote><hr/><p id="late">Morning<br/>came.</p><table><tr><td>a</td><td>b</td></tr></table></body></html>""",
            "OEBPS/Images/sea 1.jpg" to "not really a picture",
        )
        val d = DocRich.read(f, "epub")!!
        assertEquals("The Lamp & the Sea", d.title)
        assertEquals("A. Writer", d.author)
        assertEquals(
            "H1 One\nBODY It was dark — and wet.\nPICTURE OEBPS/Images/sea 1.jpg\nLIST[•] rope\nLIST[•] oil\nH2 Two\nQUOTE Hold on.\nRULE \nBODY Morning\ncame.\nROW a | b", d.show(),
        )
        assertEquals(listOf("One", "Two", "Later"), d.chapters.map { it.first })
        assertEquals("One", d.paras[d.chapters[0].second].text)
        assertEquals("Two", d.paras[d.chapters[1].second].text)
        assertTrue(d.paras[d.chapters[2].second].text.startsWith("Morning"))
        assertEquals("the only picture is the cover", "not really a picture", String(Epub.cover(f)!!))
        assertNotNull(DocRich.picture(f, "OEBPS/Images/sea 1.jpg"))
        assertNull(DocRich.picture(f, "nope.png"))
        assertTrue(DocRich.plain(d).contains("• rope"))
    }

    @Test fun brokenFiles_giveNothing_notACrash() {
        val f = File.createTempFile("bad", ".docx")
        f.deleteOnExit()
        f.writeText("this is not a zip")
        for (e in listOf("docx", "odt", "rtf", "epub", "xyz")) assertNull(DocRich.read(f, e))
        assertNull(DocRich.read(File("/nowhere/at/all.epub"), "epub"))
        DocRich.docx(mapOf("word/document.xml" to "<w:p><w:r><w:t>half"))
    }
}
