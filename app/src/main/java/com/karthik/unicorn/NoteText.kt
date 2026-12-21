package com.karthik.unicorn

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class NoteMark { BULLET, NUMBER, CHECK, HEADING, QUOTE }

/** Things that can be done to the selected lines, or to the whole text. `notes`: only offered in notes (true) or code (false). */
enum class TextTool(val label: String, val hint: String, val notes: Boolean? = null) {
    TICKED_DOWN("Ticked items last", "Open ones move up", true),
    NO_TICKED("Clear ticked items", "Removes what is done", true),
    SORT("Sort lines", "A to Z"),
    SORT_BACK("Sort lines", "Z to A"),
    DEDUPE("Remove repeats", "Keeps the first of each line"),
    NO_BLANKS("Remove empty lines", ""),
    TRIM("Tidy spaces", "Extra spaces and line ends"),
    NUMBER("Number the lines", "1. 2. 3."),
    JOIN("Join into one line", ""),
    REVERSE("Reverse the order", "Last line first"),
    UPPER("UPPER CASE", ""),
    LOWER("lower case", ""),
    TITLE("Title Case", ""),
    SENTENCE("Sentence case", ""),
    JSON("Lay out JSON", "Two-space steps", false),
    JSON_SMALL("Squeeze JSON", "No spaces", false),
}

class TextStats(val words: Int, val chars: Int, val lines: Int) {
    /** At 220 words a minute, rounded up. */
    val minutes: Int get() = if (words == 0) 0 else (words + 219) / 220
}

/** Lists, marks and text tools for notes. Pure functions (NoteTextTest). Selections are offsets into the text. */
object NoteText {
    private val ITEM = Regex("^([ \\t]*)([-*+•]|\\d{1,9}[.)])([ \\t]+)(\\[[ xX]] )?(.*)$")
    private val HEAD = Regex("^(#{1,6}) +(.*)$")
    private val QUOTE = Regex("^> ?(.*)$")

    private fun lineStart(t: CharSequence, i: Int): Int { var k = i.coerceIn(0, t.length); while (k > 0 && t[k - 1] != '\n') k--; return k }
    private fun lineEnd(t: CharSequence, i: Int): Int { var k = i.coerceIn(0, t.length); while (k < t.length && t[k] != '\n') k++; return k }

    /** Adds, changes or removes a list mark, heading or quote on every line the selection touches. */
    fun mark(t: CharSequence, s: Int, e: Int, kind: NoteMark): LineEditResult {
        val a = lineStart(t, minOf(s, e))
        val b = lineEnd(t, maxOf(s, e).let { if (it > a && it <= t.length && t[it - 1] == '\n' && s != e) it - 1 else it })
        val lines = t.subSequence(a, b).toString().split('\n')
        val full = lines.filter { it.isNotBlank() }
        fun plain(l: String): Pair<String, String> { val m = ITEM.matchEntire(l); return if (m == null) l.takeWhile { it == ' ' || it == '\t' } to l.trimStart() else m.groupValues[1] to m.groupValues[5] }
        val allBullets = full.isNotEmpty() && full.all { val m = ITEM.matchEntire(it); m != null && m.groupValues[4].isEmpty() && !m.groupValues[2][0].isDigit() }
        val allNumbers = full.isNotEmpty() && full.all { val m = ITEM.matchEntire(it); m != null && m.groupValues[2][0].isDigit() }
        val allQuotes = full.isNotEmpty() && full.all { QUOTE.matches(it) }
        var n = 0
        val out = lines.map { l ->
            if (l.isBlank() && lines.size > 1) l else when (kind) {
                NoteMark.BULLET -> { val (i, x) = plain(l); if (allBullets) i + x else "$i- $x" }
                NoteMark.NUMBER -> { val (i, x) = plain(l); n++; if (allNumbers) i + x else "$i$n. $x" }
                NoteMark.CHECK -> {
                    val m = ITEM.matchEntire(l)
                    val box = m?.groupValues?.get(4) ?: ""
                    when {
                        m != null && box == "[ ] " -> m.groupValues[1] + "- [x] " + m.groupValues[5]
                        m != null && box.isNotEmpty() -> m.groupValues[1] + "- [ ] " + m.groupValues[5]
                        else -> { val (i, x) = plain(l); "$i- [ ] $x" }
                    }
                }
                NoteMark.HEADING -> {
                    val m = HEAD.matchEntire(l)
                    if (m == null) "# " + l.trimStart() else if (m.groupValues[1].length >= 3) m.groupValues[2] else m.groupValues[1] + "# " + m.groupValues[2]
                }
                NoteMark.QUOTE -> if (allQuotes) QUOTE.matchEntire(l)?.groupValues?.get(1) ?: l else "> $l"
            }
        }
        val r = out.joinToString("\n")
        if (s != e) return LineEditResult(a, b, r, a, a + r.length)
        // A single cursor stays with the letter it was next to.
        val fromEnd = b - s
        val cur = (a + r.length - fromEnd).coerceIn(a, a + r.length)
        return LineEditResult(a, b, r, cur, cur)
    }

    /** Puts **, *, ~~ or ` around the selection (or the word at the cursor); takes them off when they are there. */
    fun wrap(t: CharSequence, s0: Int, e0: Int, mark: String): LineEditResult {
        var s = minOf(s0, e0).coerceIn(0, t.length)
        var e = maxOf(s0, e0).coerceIn(0, t.length)
        val k = mark.length
        if (s == e) {
            fun word(c: Char) = c.isLetterOrDigit() || c == '\'' || c == '’'
            var a = s
            var b = e
            while (a > 0 && word(t[a - 1])) a--
            while (b < t.length && word(t[b])) b++
            if (a == b) return LineEditResult(s, e, mark + mark, s + k, s + k)
            s = a
            e = b
        }
        // Spaces at the edges stay outside the marks, or Markdown ignores them.
        while (s < e && t[s].isWhitespace()) s++
        while (e > s && t[e - 1].isWhitespace()) e--
        val inside = t.subSequence(s, e).toString()
        fun same(at: Int) = at >= 0 && at + k <= t.length && t.subSequence(at, at + k).toString() == mark
        // "**bold**" also starts with "*": only an exact run counts as this mark.
        fun exact(from: Int, to: Int): Boolean { val c = mark[0]; return (from == 0 || t[from - 1] != c) && (to >= t.length || t[to] != c) }
        if (same(s - k) && same(e) && exact(s - k, e + k)) return LineEditResult(s - k, e + k, inside, s - k, s - k + inside.length)
        if (inside.length > 2 * k && inside.startsWith(mark) && inside.endsWith(mark)) { val x = inside.substring(k, inside.length - k); return LineEditResult(s, e, x, s, s + x.length) }
        return LineEditResult(s, e, mark + inside + mark, s + k, s + k + inside.length)
    }

    /**
     * Called when Enter was pressed and the new line is at `nl`: carries a list on to the next line, or ends the list
     * when the item was empty. Null when the line above is not a list item.
     */
    fun continueList(t: CharSequence, nl: Int): LineEditResult? {
        if (nl < 0 || nl >= t.length || t[nl] != '\n') return null
        val a = lineStart(t, nl)
        if (nl - a > 2000) return null
        val m = ITEM.matchEntire(t.subSequence(a, nl).toString()) ?: return null
        val (indent, sign, gap, box, rest) = m.destructured
        if (rest.isBlank()) return LineEditResult(a, nl + 1, "", a, a)
        val next = if (sign[0].isDigit()) { val num = sign.dropLast(1).toLongOrNull() ?: return null; "${num + 1}${sign.last()}" } else sign
        val add = indent + next + (if (gap.length > 4) " " else gap) + if (box.isEmpty()) "" else "[ ] "
        return LineEditResult(nl + 1, nl + 1, add, nl + 1 + add.length, nl + 1 + add.length)
    }

    fun apply(tool: TextTool, text: String): String {
        val end = if (text.endsWith("\n")) "\n" else ""
        fun lines(): List<String> = text.removeSuffix("\n").split('\n')
        return when (tool) {
            TextTool.SORT -> lines().sortedWith { a, b -> naturalCompare(a, b) }.joinToString("\n") + end
            TextTool.SORT_BACK -> lines().sortedWith { a, b -> naturalCompare(b, a) }.joinToString("\n") + end
            TextTool.DEDUPE -> { val seen = HashSet<String>(); lines().filter { it.isBlank() || seen.add(it.trim()) }.joinToString("\n") + end }
            TextTool.NO_BLANKS -> lines().filter { it.isNotBlank() }.joinToString("\n") + end
            TextTool.TRIM -> lines().joinToString("\n") { l -> l.takeWhile { it == ' ' || it == '\t' } + l.trim().replace(Regex("[ \\t]{2,}"), " ") }.replace(Regex("\n{3,}"), "\n\n") + end
            TextTool.NUMBER -> { var n = 0; lines().joinToString("\n") { if (it.isBlank()) it else { n++; "$n. $it" } } + end }
            TextTool.JOIN -> lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ") + end
            TextTool.REVERSE -> lines().reversed().joinToString("\n") + end
            TextTool.UPPER -> text.uppercase(Locale.getDefault())
            TextTool.LOWER -> text.lowercase(Locale.getDefault())
            TextTool.TITLE -> title(text)
            TextTool.SENTENCE -> sentence(text)
            TextTool.TICKED_DOWN -> tickedDown(lines()).joinToString("\n") + end
            TextTool.NO_TICKED -> noTicked(lines()).joinToString("\n") + end
            TextTool.JSON -> json(text, false)
            TextTool.JSON_SMALL -> json(text, true)
        }
    }

    private val LISTED = Regex("^[ \\t]*(?:[-*+•]|\\d{1,4}[.)]) .*$")
    private val TICKED = Regex("^[ \\t]*[-*+•] \\[[xX]](?: .*)?$")
    private fun depth(l: String): Int = l.indexOfFirst { it != ' ' && it != '\t' }.coerceAtLeast(0)

    /** In each run of list lines, ticked items go to the end. An item takes the deeper lines under it along. */
    private fun tickedDown(lines: List<String>): List<String> {
        val out = ArrayList<String>(lines.size)
        var i = 0
        while (i < lines.size) {
            if (!LISTED.matches(lines[i])) { out.add(lines[i]); i++; continue }
            val done = ArrayList<String>()
            while (i < lines.size && LISTED.matches(lines[i])) {
                val to = if (TICKED.matches(lines[i])) done else out
                val d = depth(lines[i])
                to.add(lines[i])
                i++
                while (i < lines.size && LISTED.matches(lines[i]) && depth(lines[i]) > d) { to.add(lines[i]); i++ }
            }
            out.addAll(done)
        }
        return out
    }

    private fun noTicked(lines: List<String>): List<String> {
        val out = ArrayList<String>(lines.size)
        var i = 0
        while (i < lines.size) {
            if (!TICKED.matches(lines[i])) { out.add(lines[i]); i++; continue }
            val d = depth(lines[i])
            i++
            while (i < lines.size && LISTED.matches(lines[i]) && depth(lines[i]) > d) i++
        }
        return out
    }

    private fun title(t: String): String {
        val sb = StringBuilder(t.length)
        var start = true
        for (c in t) {
            if (c.isLetterOrDigit()) { sb.append(if (start) c.titlecaseChar() else c.lowercaseChar()); start = false }
            else { sb.append(c); if (c != '\'' && c != '’') start = true }
        }
        return sb.toString()
    }

    private fun sentence(t: String): String {
        val sb = StringBuilder(t.length)
        var start = true
        for ((i, c) in t.withIndex()) {
            if (c.isLetter()) {
                // "I" on its own keeps its capital.
                val alone = (c == 'i' || c == 'I') && (i == 0 || !t[i - 1].isLetterOrDigit()) && (i + 1 >= t.length || !t[i + 1].isLetterOrDigit())
                sb.append(if (start || alone) c.titlecaseChar() else c.lowercaseChar())
                start = false
            } else {
                sb.append(c)
                if (c == '.' || c == '!' || c == '?' || c == '\n') start = true
                else if (c.isDigit()) start = false
            }
        }
        return sb.toString()
    }

    /** Re-spaces JSON without changing anything inside strings. Text that is not JSON comes back the way it was. */
    private fun json(t: String, small: Boolean): String {
        val s = t.trim()
        if (s.isEmpty() || (s[0] != '{' && s[0] != '[')) return t
        val sb = StringBuilder(s.length * 2)
        var depth = 0
        var i = 0
        fun line() { if (!small) { sb.append('\n'); repeat(depth) { sb.append("  ") } } }
        while (i < s.length) {
            val c = s[i]
            when {
                c == '"' -> {
                    var k = i + 1
                    while (k < s.length && s[k] != '"') { if (s[k] == '\\') k++; k++ }
                    if (k >= s.length) return t
                    sb.append(s, i, k + 1)
                    i = k
                }
                c.isWhitespace() -> {}
                c == '{' || c == '[' -> {
                    var k = i + 1
                    while (k < s.length && s[k].isWhitespace()) k++
                    if (k < s.length && (s[k] == '}' || s[k] == ']')) { sb.append(c).append(s[k]); i = k } else { sb.append(c); depth++; line() }
                }
                c == '}' || c == ']' -> { depth--; if (depth < 0) return t; line(); sb.append(c) }
                c == ',' -> { sb.append(c); line() }
                c == ':' -> sb.append(if (small) ":" else ": ")
                else -> sb.append(c)
            }
            i++
        }
        return if (depth != 0) t else sb.toString() + if (t.endsWith("\n")) "\n" else ""
    }

    private fun ideograph(c: Char): Boolean = c in '\u3040'..'\u30ff' || c in '\u3400'..'\u9fff' || c in '\uf900'..'\ufaff'

    fun stats(t: CharSequence): TextStats {
        var words = 0
        var chars = 0
        var lines = if (t.isEmpty()) 0 else 1
        var inside = false
        for (i in t.indices) {
            val c = t[i]
            if (!Character.isLowSurrogate(c) && c != '\n' && c != '\r') chars++
            if (c == '\n' && i < t.length - 1) lines++
            if (ideograph(c)) { words++; inside = false }
            else if (c.isLetterOrDigit()) { if (!inside) words++; inside = true }
            else if (c != '\'' && c != '’' && c != '-') inside = false
        }
        return TextStats(words, chars, lines)
    }

    /** A file name from the first line of a note: what people would have typed themselves. Empty when there is no text. */
    fun nameFrom(text: String): String {
        for (raw in text.lineSequence().take(60)) {
            var l = raw.trim()
            HEAD.matchEntire(l)?.let { l = it.groupValues[2] }
            ITEM.matchEntire(l)?.let { l = it.groupValues[5] }
            l = l.replace(Regex("[*_`~]{1,3}"), "").filter { it != '/' && it != '\\' && it != ':' && it != '?' && it != '"' && it != '<' && it != '>' && it != '|' && !it.isISOControl() }.trim().trim('.', ',', ';', '-').trim()
            if (l.none { it.isLetterOrDigit() }) continue
            if (l.length <= 48) return l
            val cut = l.lastIndexOf(' ', 48)
            return l.substring(0, if (cut >= 20) cut else 48).trim().trim('.', ',', ';', '-').trim()
        }
        return ""
    }

    /** One or two lines of a note for a list, without the marks. */
    fun preview(text: String, skipFirst: Boolean): String {
        val out = ArrayList<String>()
        var first = skipFirst
        for (raw in text.lineSequence().take(40)) {
            var l = raw.trim()
            if (l.isEmpty()) continue
            if (first) { first = false; continue }
            HEAD.matchEntire(l)?.let { l = it.groupValues[2] }
            ITEM.matchEntire(l)?.let { m -> l = (if (m.groupValues[4].isEmpty()) "" else if (m.groupValues[4][1] == ' ') "☐ " else "☑ ") + m.groupValues[5] }
            out.add(l.replace(Regex("[*_`~]{1,3}"), ""))
            if (out.size == 3) break
        }
        return out.joinToString("  ").take(200)
    }
}

/** Ready-made starts for a new note. */
enum class NoteTemplate(val label: String, val ext: String) {
    BLANK("Blank", "txt"), TASKS("To-do list", "md"), SHOPPING("Shopping", "md"), MEETING("Meeting", "md"), JOURNAL("Journal", "md"), LETTER("Letter", "txt");

    /** The text, and where the cursor goes. */
    fun start(now: Long = System.currentTimeMillis()): Pair<String, Int> {
        val day = SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).format(Date(now))
        val full = SimpleDateFormat("d MMMM yyyy", Locale.getDefault()).format(Date(now))
        return when (this) {
            BLANK -> "" to 0
            TASKS -> "# To do\n\n- [ ] ".let { it to it.length }
            SHOPPING -> "# Shopping\n\n- [ ] ".let { it to it.length }
            MEETING -> ("# Meeting, $day\n\nWho: " to 0).let { (a, _) -> a + "\n\n## Notes\n\n- \n\n## To do\n\n- [ ] \n" to a.length }
            JOURNAL -> "# $day\n\n".let { it to it.length }
            LETTER -> "$full\n\nDear ".let { (it + ",\n\n\n\nKind regards,\n") to it.length }
        }
    }
}
