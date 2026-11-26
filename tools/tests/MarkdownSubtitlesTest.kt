import com.karthik.unicorn.Cue
import com.karthik.unicorn.Markdown
import com.karthik.unicorn.Subtitles
import kotlin.system.exitProcess

private var failures = 0

private fun check(cond: Boolean, what: String, detail: String = "") {
    if (cond) println("ok   $what") else { println("FAIL $what" + if (detail.isNotEmpty()) "\n     got: $detail" else ""); failures++ }
}

private fun has(html: String, part: String, what: String) = check(html.contains(part), what, html)
private fun lacks(html: String, part: String, what: String) = check(!html.contains(part), what, html)

private fun markdown() {
    val h = Markdown.toHtml("# Title\n\n## Sub ##\n\n###### Six")
    has(h, "<h1>Title</h1>", "md: h1")
    has(h, "<h2>Sub</h2>", "md: h2 with closing hashes")
    has(h, "<h6>Six</h6>", "md: h6")

    val s = Markdown.toHtml("Big\n===\n\nSmall\n---")
    has(s, "<h1>Big</h1>", "md: setext h1")
    has(s, "<h2>Small</h2>", "md: setext h2")

    val e = Markdown.toHtml("This is **bold**, *it*, _also_, ~~gone~~ and `a < b`.")
    has(e, "<strong>bold</strong>", "md: bold")
    has(e, "<em>it</em>", "md: italic star")
    has(e, "<em>also</em>", "md: italic underscore")
    has(e, "<del>gone</del>", "md: strikethrough")
    has(e, "<code>a &lt; b</code>", "md: inline code escaped")
    check(e.startsWith("<p>") && e.trim().endsWith("</p>"), "md: paragraph wrap", e)

    val snake = Markdown.toHtml("snake_case_name stays")
    lacks(snake, "<em>", "md: intraword underscores are not emphasis")

    val code = Markdown.toHtml("```kotlin\nval x = 1 < 2 && **no**\n```\n")
    has(code, "<pre><code class=\"language-kotlin\">val x = 1 &lt; 2 &amp;&amp; **no**\n</code></pre>", "md: fenced code literal and escaped")

    val q = Markdown.toHtml("> quoted **text**\n> more")
    has(q, "<blockquote>", "md: blockquote")
    has(q, "<strong>text</strong>", "md: inline inside quote")

    val ul = Markdown.toHtml("- one\n- two\n  - nested a\n  - nested b\n- three")
    has(ul, "<ul>\n<li>one</li>", "md: tight unordered list")
    check(Regex("<li>two\\s*<ul>\\s*<li>nested a</li>\\s*<li>nested b</li>\\s*</ul></li>").containsMatchIn(ul), "md: nested list", ul)
    has(ul, "<li>three</li>", "md: list continues after nesting")
    check(ul.split("<ul>").size - 1 == 2, "md: exactly two lists", ul)

    val ol = Markdown.toHtml("3. c\n4. d")
    has(ol, "<ol start=\"3\">", "md: ordered list start")
    has(ol, "<li>c</li>", "md: ordered item")

    val task = Markdown.toHtml("- [ ] todo item\n- [x] done item")
    has(task, "<input type=\"checkbox\" disabled> todo item", "md: open task")
    has(task, "<input type=\"checkbox\" disabled checked> done item", "md: done task")

    val links = Markdown.toHtml("See [the *docs*](notes/a_b.md \"Tip\") and <https://example.com>.")
    has(links, "<a href=\"notes/a_b.md\" title=\"Tip\">the <em>docs</em></a>", "md: link with title, underscore url kept")
    has(links, "<a href=\"https://example.com\">https://example.com</a>", "md: autolink")

    val bad = Markdown.toHtml("[x](javascript:alert(1))")
    lacks(bad, "href=\"javascript", "md: javascript links dropped")

    val img = Markdown.toHtml("![cat](pics/cat.png) ![far](https://x.org/a.png)")
    has(img, "<img src=\"pics/cat.png\" alt=\"cat\">", "md: local image")
    lacks(img, "x.org", "md: remote image not loaded")

    val hr = Markdown.toHtml("a\n\n---\n\n* * *\n\nb")
    check(hr.split("<hr>").size - 1 == 2, "md: horizontal rules", hr)

    val tbl = Markdown.toHtml("| Name | Size |\n|:-----|-----:|\n| a.txt | 1 KB |\n| `b|c` | 2 |")
    has(tbl, "<table>", "md: table")
    has(tbl, "<th style=\"text-align:left\">Name</th>", "md: left aligned header")
    has(tbl, "<th style=\"text-align:right\">Size</th>", "md: right aligned header")
    has(tbl, "<td style=\"text-align:left\">a.txt</td>", "md: table cell")
    has(tbl, "<code>b|c</code>", "md: pipe inside code stays in cell")

    val html = Markdown.toHtml("<script>alert('x')</script>\n\n<b>hi</b>")
    lacks(html, "<script>", "md: raw script escaped")
    has(html, "&lt;b&gt;hi&lt;/b&gt;", "md: raw html escaped")

    val br = Markdown.toHtml("line one  \nline two\\\nline three\nsame para")
    check(br.split("<br>").size - 1 == 2, "md: hard line breaks", br)
    check(br.split("<p>").size - 1 == 1, "md: soft breaks stay in one paragraph", br)

    val esc = Markdown.toHtml("\\*not italic\\* and 2 \\< 3")
    lacks(esc, "<em>", "md: backslash escapes")
    has(esc, "*not italic*", "md: escaped stars shown")

    val crlf = Markdown.toHtml("﻿# T\r\n\r\ntext\r\n")
    has(crlf, "<h1>T</h1>", "md: BOM and CRLF")

    val loose = Markdown.toHtml("- a\n\n- b")
    has(loose, "<li><p>a</p>", "md: loose list paragraphs")

    val ind = Markdown.toHtml("text\n\n    code <here>\n\nafter")
    has(ind, "<pre><code>code &lt;here&gt;\n</code></pre>", "md: indented code")
}

private fun subtitles() {
    val srt = "﻿1\r\n00:00:01,000 --> 00:00:03,500\r\n<i>Hello</i> there\r\n\r\n2\r\n00:00:04,000 --> 00:00:06,000\r\n{\\an8}Top <b>line</b>\r\nsecond line\r\n\r\n00:00:07,250 --> 00:00:08,000\r\nNo index\r\n"
    val c = Subtitles.parse(srt)
    check(c.size == 3, "sub: srt cue count", c.toString())
    check(c.getOrNull(0) == Cue(1000, 3500, "Hello there"), "sub: srt first cue, BOM and tags stripped", c.getOrNull(0).toString())
    check(c.getOrNull(1) == Cue(4000, 6000, "Top line\nsecond line"), "sub: {\\an8} stripped, multi-line", c.getOrNull(1).toString())
    check(c.getOrNull(2) == Cue(7250, 8000, "No index"), "sub: missing index tolerated", c.getOrNull(2).toString())

    check(Subtitles.cueAt(c, 500) == null, "sub: before first cue")
    check(Subtitles.cueAt(c, 1000)?.text == "Hello there", "sub: at start")
    check(Subtitles.cueAt(c, 3499)?.text == "Hello there", "sub: just before end")
    check(Subtitles.cueAt(c, 3500) == null, "sub: gap after end")
    check(Subtitles.cueAt(c, 5000)?.startMs == 4000L, "sub: middle cue")
    check(Subtitles.cueAt(c, 7999)?.text == "No index", "sub: last cue")
    check(Subtitles.cueAt(c, 9000) == null, "sub: after last")
    check(Subtitles.cueAt(emptyList(), 10) == null, "sub: empty list")

    val vtt = "WEBVTT\n\nNOTE a comment\n\nintro\n00:01.000 --> 00:02.000 align:start position:10%\n<v Roger>Hi &amp; bye\n\n01:00:00.500 --> 01:00:01.000\n<c.yellow>Late</c>\n"
    val v = Subtitles.parse(vtt)
    check(v.size == 2, "sub: vtt cue count", v.toString())
    check(v.getOrNull(0) == Cue(1000, 2000, "Hi & bye"), "sub: vtt short timestamps, settings, voice tag, entity", v.getOrNull(0).toString())
    check(v.getOrNull(1) == Cue(3600500, 3601000, "Late"), "sub: vtt hours", v.getOrNull(1).toString())

    val unordered = Subtitles.parse("00:00:05,000 --> 00:00:06,000\nB\n\n00:00:01,000 --> 00:00:02,000\nA\n")
    check(unordered.map { it.text } == listOf("A", "B"), "sub: sorted by start", unordered.toString())

    val cramped = Subtitles.parse("1\n00:00:01,000 --> 00:00:02,000\nOne\n2\n00:00:03,000 --> 00:00:04,000\nTwo\n")
    check(cramped.map { it.text } == listOf("One", "Two"), "sub: missing blank line between cues", cramped.toString())

    check(Subtitles.parse("garbage\nmore garbage").isEmpty(), "sub: garbage gives no cues")
}

fun main() {
    try {
        markdown()
        subtitles()
    } catch (t: Throwable) {
        println("FAIL exception: $t")
        t.printStackTrace()
        failures++
    }
    if (failures > 0) {
        println("$failures check(s) failed")
        exitProcess(1)
    }
    println("MD SUB OK")
}
