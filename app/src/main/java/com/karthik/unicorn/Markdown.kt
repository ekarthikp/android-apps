package com.karthik.unicorn

/**
 * Small Markdown to HTML converter (CommonMark-ish plus GitHub tables, task lists and strikethrough).
 * Pure Kotlin. Any HTML in the source is escaped, so the result is safe to show in a WebView.
 * Returns an HTML fragment (no <html>/<body>); the caller wraps it in a page.
 */
object Markdown {
    private val FENCE = Regex("^ {0,3}(`{3,}|~{3,})\\s*([^`\\s]*)[^`]*$")
    private val HEADING = Regex("^ {0,3}(#{1,6})(?:[ \\t]+(.*?))?(?:[ \\t]+#+)?[ \\t]*$")
    private val HR = Regex("^ {0,3}([-*_])(?:[ \\t]*\\1){2,}[ \\t]*$")
    private val QUOTE = Regex("^ {0,3}> ?(.*)$")
    private val LIST_ITEM = Regex("^( *)([-*+]|\\d{1,9}[.)])( +|$)(.*)$")
    private val TABLE_SEP = Regex("^\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)*\\|?\\s*$")
    private val SETEXT_1 = Regex("^ {0,3}=+[ \\t]*$")
    private val SETEXT_2 = Regex("^ {0,3}-+[ \\t]*$")
    private val TASK = Regex("^\\[([ xX])\\][ \\t]+(.*)$", RegexOption.DOT_MATCHES_ALL)

    private const val PH = '\u0000'
    private const val BR = '\u0001'

    fun toHtml(md: String): String {
        val text = md.removePrefix("﻿").replace("\r\n", "\n").replace('\r', '\n')
        val lines = text.split('\n').map { expandLeadingTabs(it) }
        val sb = StringBuilder()
        renderBlocks(lines, false, sb)
        return sb.toString()
    }

    fun escape(s: String): String {
        val sb = StringBuilder(s.length + 16)
        for (c in s) {
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&#39;")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun expandLeadingTabs(line: String): String {
        if (!line.startsWith('\t') && !line.startsWith(' ')) return line
        val sb = StringBuilder()
        var i = 0
        while (i < line.length && (line[i] == ' ' || line[i] == '\t')) {
            if (line[i] == '\t') { val n = 4 - (sb.length % 4); repeat(n) { sb.append(' ') } } else sb.append(' ')
            i++
        }
        return sb.toString() + line.substring(i)
    }

    private fun indentOf(line: String): Int {
        var n = 0
        while (n < line.length && line[n] == ' ') n++
        return n
    }

    private fun isBlank(line: String) = line.isBlank()

    private fun startsBlock(line: String): Boolean =
        FENCE.matches(line) || HEADING.matches(line) || HR.matches(line) || QUOTE.matches(line) || LIST_ITEM.matches(line)

    // ---------------------------------------------------------------- blocks

    private fun renderBlocks(lines: List<String>, tight: Boolean, out: StringBuilder) {
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (isBlank(line)) { i++; continue }

            // fenced code
            val fence = FENCE.matchEntire(line)
            if (fence != null) {
                val marker = fence.groupValues[1]
                val lang = fence.groupValues[2]
                val indent = indentOf(line)
                val code = ArrayList<String>()
                i++
                while (i < lines.size) {
                    val l = lines[i]
                    val t = l.trim()
                    if (t.length >= marker.length && t.all { it == marker[0] } && indentOf(l) <= 3) { i++; break }
                    code.add(l.drop(minOf(indent, indentOf(l))))
                    i++
                }
                out.append("<pre><code")
                if (lang.isNotEmpty()) out.append(" class=\"language-").append(escape(lang)).append('"')
                out.append('>')
                out.append(escape(code.joinToString("\n")))
                if (code.isNotEmpty()) out.append('\n')
                out.append("</code></pre>\n")
                continue
            }

            // indented code (4+ spaces)
            if (indentOf(line) >= 4) {
                val code = ArrayList<String>()
                while (i < lines.size && (indentOf(lines[i]) >= 4 || isBlank(lines[i]))) {
                    code.add(if (isBlank(lines[i])) "" else lines[i].substring(4))
                    i++
                }
                while (code.isNotEmpty() && code.last().isEmpty()) code.removeAt(code.size - 1)
                out.append("<pre><code>").append(escape(code.joinToString("\n"))).append("\n</code></pre>\n")
                continue
            }

            // ATX heading
            val h = HEADING.matchEntire(line)
            if (h != null) {
                val level = h.groupValues[1].length
                out.append("<h").append(level).append('>').append(inline(h.groupValues[2].trim())).append("</h").append(level).append(">\n")
                i++
                continue
            }

            // horizontal rule
            if (HR.matches(line)) {
                out.append("<hr>\n")
                i++
                continue
            }

            // block quote
            if (QUOTE.matches(line)) {
                val inner = ArrayList<String>()
                while (i < lines.size) {
                    val m = QUOTE.matchEntire(lines[i])
                    if (m != null) { inner.add(m.groupValues[1]); i++ }
                    else if (!isBlank(lines[i]) && inner.isNotEmpty() && !isBlank(inner.last()) && !startsBlock(lines[i])) { inner.add(lines[i]); i++ }
                    else break
                }
                out.append("<blockquote>\n")
                renderBlocks(inner, false, out)
                out.append("</blockquote>\n")
                continue
            }

            // list
            if (LIST_ITEM.matches(line)) {
                i = renderList(lines, i, out)
                continue
            }

            // table
            if (line.contains('|') && i + 1 < lines.size && TABLE_SEP.matches(lines[i + 1]) && lines[i + 1].contains('-')) {
                val header = splitRow(line)
                val aligns = splitRow(lines[i + 1]).map { c ->
                    val t = c.trim()
                    when {
                        t.startsWith(":") && t.endsWith(":") -> "center"
                        t.endsWith(":") -> "right"
                        t.startsWith(":") -> "left"
                        else -> ""
                    }
                }
                if (header.size == aligns.size || line.trim().startsWith("|") || header.size > 1) {
                    i += 2
                    out.append("<table>\n<thead>\n<tr>")
                    for ((k, cell) in header.withIndex()) out.append(cellTag("th", aligns.getOrElse(k) { "" })).append(inline(cell.trim())).append("</th>")
                    out.append("</tr>\n</thead>\n<tbody>\n")
                    while (i < lines.size && !isBlank(lines[i]) && lines[i].contains('|')) {
                        val row = splitRow(lines[i])
                        out.append("<tr>")
                        for (k in header.indices) out.append(cellTag("td", aligns.getOrElse(k) { "" })).append(inline(row.getOrElse(k) { "" }.trim())).append("</td>")
                        out.append("</tr>\n")
                        i++
                    }
                    out.append("</tbody>\n</table>\n")
                    continue
                }
            }

            // paragraph (with setext heading detection)
            val para = ArrayList<String>()
            var setext = 0
            while (i < lines.size) {
                val l = lines[i]
                if (isBlank(l)) break
                if (para.isNotEmpty()) {
                    if (SETEXT_1.matches(l)) { setext = 1; i++; break }
                    if (SETEXT_2.matches(l)) { setext = 2; i++; break }
                    if (startsBlock(l)) {
                        val li = LIST_ITEM.matchEntire(l)
                        // an ordered item not starting at 1 does not interrupt a paragraph
                        val interrupts = li == null || !li.groupValues[2][0].isDigit() || li.groupValues[2].dropLast(1) == "1"
                        if (interrupts) break
                    }
                    if (l.contains('|') && i + 1 < lines.size && TABLE_SEP.matches(lines[i + 1]) && lines[i + 1].contains('-')) break
                }
                para.add(l)
                i++
            }
            if (setext > 0) {
                val tag = if (setext == 1) "h1" else "h2"
                out.append('<').append(tag).append('>').append(inline(para.joinToString("\n") { it.trim() })).append("</").append(tag).append(">\n")
            } else {
                val joined = StringBuilder()
                for ((k, l) in para.withIndex()) {
                    val last = k == para.lastIndex
                    val hard = !last && (l.endsWith("  ") || l.endsWith("\\"))
                    var t = l.trim()
                    if (hard && t.endsWith("\\")) t = t.dropLast(1)
                    joined.append(t)
                    if (!last) joined.append(if (hard) "$BR\n" else "\n")
                }
                val html = inline(joined.toString())
                if (tight) out.append(html).append('\n') else out.append("<p>").append(html).append("</p>\n")
            }
        }
    }

    private fun cellTag(tag: String, align: String): String =
        if (align.isEmpty()) "<$tag>" else "<$tag style=\"text-align:$align\">"

    private fun splitRow(line: String): List<String> {
        var s = line.trim()
        if (s.startsWith("|")) s = s.substring(1)
        if (s.endsWith("|") && !s.endsWith("\\|")) s = s.dropLast(1)
        val cells = ArrayList<String>()
        val cur = StringBuilder()
        var inCode = false
        var k = 0
        while (k < s.length) {
            val c = s[k]
            if (c == '\\' && k + 1 < s.length && s[k + 1] == '|') { cur.append('|'); k += 2; continue }
            if (c == '`') inCode = !inCode
            if (c == '|' && !inCode) { cells.add(cur.toString()); cur.setLength(0) } else cur.append(c)
            k++
        }
        cells.add(cur.toString())
        return cells
    }

    /** Renders the list that starts at lines[start]; returns the index of the first line after it. */
    private fun renderList(lines: List<String>, start: Int, out: StringBuilder): Int {
        val first = LIST_ITEM.matchEntire(lines[start])!!
        val baseIndent = first.groupValues[1].length
        val firstMarker = first.groupValues[2]
        val ordered = firstMarker[0].isDigit()
        val delim = firstMarker.last()
        val items = ArrayList<List<String>>()
        var loose = false
        var i = start
        var sawBlankBetween = false

        while (i < lines.size) {
            val m = LIST_ITEM.matchEntire(lines[i]) ?: break
            val ind = m.groupValues[1].length
            val marker = m.groupValues[2]
            if (ind > baseIndent + 3 || ind < baseIndent && items.isNotEmpty()) break
            val sameKind = if (ordered) marker[0].isDigit() && marker.last() == delim else !marker[0].isDigit() && marker == firstMarker
            if (!sameKind) break
            if (sawBlankBetween) loose = true
            val spaces = m.groupValues[3].length
            val content = m.groupValues[4]
            val contentIndent = ind + marker.length + (if (spaces in 1..4) spaces else 1)
            val itemLines = ArrayList<String>()
            itemLines.add(if (spaces > 4) " ".repeat(spaces - 1) + content else content)
            i++
            var blankRun = false
            while (i < lines.size) {
                val l = lines[i]
                if (isBlank(l)) { blankRun = true; itemLines.add(""); i++; continue }
                val li = indentOf(l)
                if (li >= contentIndent) {
                    itemLines.add(l.substring(contentIndent)); blankRun = false; i++; continue
                }
                val nested = LIST_ITEM.matchEntire(l)
                if (nested != null && li > baseIndent && !blankRun) {
                    // nested list indented less than the content column: still belongs to this item
                    itemLines.add(l.substring(minOf(li, contentIndent))); i++; continue
                }
                if (!blankRun && nested == null && !startsBlock(l)) {
                    // lazy continuation of the item's paragraph
                    itemLines.add(l.trimStart()); i++; continue
                }
                break
            }
            // trailing blank lines belong between items, not to the item
            var trailingBlank = false
            while (itemLines.isNotEmpty() && itemLines.last().isEmpty()) { itemLines.removeAt(itemLines.size - 1); trailingBlank = true }
            sawBlankBetween = trailingBlank
            if (itemContainsBlankInside(itemLines)) loose = true
            items.add(itemLines)
            if (trailingBlank && (i >= lines.size || LIST_ITEM.matchEntire(lines[i]) == null)) break
        }
        if (sawBlankBetween && i < lines.size && LIST_ITEM.matches(lines[i])) loose = true

        val tag = if (ordered) "ol" else "ul"
        out.append('<').append(tag)
        if (ordered) {
            val n = firstMarker.dropLast(1).toLongOrNull() ?: 1L
            if (n != 1L) out.append(" start=\"").append(n).append('"')
        }
        out.append(">\n")
        for (item in items) {
            val task = if (item.isNotEmpty()) TASK.matchEntire(item[0]) else null
            if (task != null) {
                val checked = task.groupValues[1] != " "
                out.append("<li class=\"task\"><input type=\"checkbox\" disabled").append(if (checked) " checked" else "").append("> ")
                val rest = ArrayList(item)
                rest[0] = task.groupValues[2]
                renderBlocks(rest, !loose, out)
            } else {
                out.append("<li>")
                renderBlocks(item, !loose, out)
            }
            trimTrailingNewline(out)
            out.append("</li>\n")
        }
        out.append("</").append(tag).append(">\n")
        return i
    }

    /** True when a blank line separates two non-blank parts of the item that are not just a nested list. */
    private fun itemContainsBlankInside(item: List<String>): Boolean {
        var seenText = false
        var blank = false
        for (l in item) {
            if (l.isEmpty()) { if (seenText) blank = true; continue }
            if (blank && seenText) return true
            seenText = true
        }
        return false
    }

    private fun trimTrailingNewline(sb: StringBuilder) {
        while (sb.isNotEmpty() && sb[sb.length - 1] == '\n') sb.setLength(sb.length - 1)
    }

    // ---------------------------------------------------------------- inline

    private val ESCAPABLE = "\\`*_{}[]()#+-.!~|>"
    private val IMAGE = Regex("!\\[([^\\]]*)\\]\\(\\s*([^)\\s]+)(?:\\s+&quot;(.*?)&quot;)?\\s*\\)")
    private val LINK = Regex("\\[([^\\]]+)\\]\\(\\s*([^)\\s]*)(?:\\s+&quot;(.*?)&quot;)?\\s*\\)")
    private val AUTOLINK = Regex("&lt;((?:https?|ftp|mailto|file):[^\\s&]+)&gt;")
    private val BOLD = listOf(Regex("\\*\\*(?=\\S)(.+?)(?<=\\S)\\*\\*"), Regex("(?<![\\w])__(?=\\S)(.+?)(?<=\\S)__(?![\\w])"))
    private val ITALIC = listOf(Regex("\\*(?=\\S)(.+?)(?<=\\S)\\*"), Regex("(?<![\\w])_(?=\\S)(.+?)(?<=\\S)_(?![\\w])"))
    private val STRIKE = Regex("~~(?=\\S)(.+?)(?<=\\S)~~")

    private fun isRemote(url: String): Boolean {
        val u = url.lowercase()
        return u.startsWith("http:") || u.startsWith("https:") || u.startsWith("//") || u.startsWith("ftp:")
    }

    private fun isSafeHref(url: String): Boolean {
        val u = url.trim().lowercase()
        return !(u.startsWith("javascript:") || u.startsWith("vbscript:") || u.startsWith("data:"))
    }

    /** Converts inline Markdown in an already-unescaped string to HTML. */
    fun inline(src: String): String {
        val slots = ArrayList<String>()
        fun hold(html: String): String { slots.add(html); return "$PH${slots.size - 1}$PH" }

        // 1. code spans (content is literal)
        val sb = StringBuilder()
        var k = 0
        while (k < src.length) {
            val c = src[k]
            if (c == '\\' && k + 1 < src.length && src[k + 1] in ESCAPABLE) {
                sb.append(hold(escape(src[k + 1].toString())))
                k += 2
                continue
            }
            if (c == '`') {
                var n = 0
                while (k + n < src.length && src[k + n] == '`') n++
                val ticks = "`".repeat(n)
                var search = k + n
                var close = -1
                while (true) {
                    val f = src.indexOf(ticks, search)
                    if (f < 0) break
                    val after = f + n
                    if (after < src.length && src[after] == '`') { search = after; while (search < src.length && src[search] == '`') search++; continue }
                    close = f
                    break
                }
                if (close >= 0) {
                    var code = src.substring(k + n, close).replace('\n', ' ')
                    if (code.length >= 2 && code.startsWith(" ") && code.endsWith(" ") && code.isNotBlank()) code = code.substring(1, code.length - 1)
                    sb.append(hold("<code>" + escape(code) + "</code>"))
                    k = close + n
                    continue
                }
                sb.append(ticks)
                k += n
                continue
            }
            sb.append(c)
            k++
        }

        // 2. escape everything else
        var s = escape(sb.toString())

        // 3. images (local only), links, autolinks
        s = IMAGE.replace(s) { m ->
            val alt = m.groupValues[1]
            val url = m.groupValues[2]
            val title = m.groupValues[3]
            if (isRemote(url) || !isSafeHref(url)) hold("<span class=\"img-blocked\">" + (if (alt.isEmpty()) "image" else alt) + "</span>")
            else hold("<img src=\"" + url + "\" alt=\"" + alt + "\"" + (if (title.isNotEmpty()) " title=\"$title\"" else "") + ">")
        }
        s = LINK.replace(s) { m ->
            val text = emphasis(m.groupValues[1])
            val url = m.groupValues[2]
            val title = m.groupValues[3]
            if (!isSafeHref(url)) hold(text)
            else hold("<a href=\"" + url + "\"" + (if (title.isNotEmpty()) " title=\"$title\"" else "") + ">" + text + "</a>")
        }
        s = AUTOLINK.replace(s) { m -> hold("<a href=\"" + m.groupValues[1] + "\">" + m.groupValues[1] + "</a>") }

        // 4. emphasis
        s = emphasis(s)

        // 5. hard line breaks, then restore held pieces (they can nest)
        s = s.replace(BR.toString(), "<br>")
        var guard = 0
        while (s.indexOf(PH) >= 0 && guard++ < 8) {
            s = Regex("$PH(\\d+)$PH").replace(s) { m -> slots.getOrNull(m.groupValues[1].toInt()) ?: "" }
        }
        return s
    }

    private fun emphasis(input: String): String {
        var s = input
        for (r in BOLD) s = r.replace(s) { m -> "<strong>" + m.groupValues[1] + "</strong>" }
        s = STRIKE.replace(s) { m -> "<del>" + m.groupValues[1] + "</del>" }
        for (r in ITALIC) s = r.replace(s) { m -> "<em>" + m.groupValues[1] + "</em>" }
        return s
    }
}
