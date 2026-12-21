package com.karthik.unicorn

/** What a stretch of a note is. MARK is the punctuation that makes it so (#, **, >): out of sight until the cursor is on its line. */
enum class Ink { HEAD1, HEAD2, HEAD3, BOLD, ITALIC, STRIKE, CODE, LINK, MARK, QUOTE, RULE, ITEM, BOX, BOX_DONE, DONE, DOT, NUMBER }

/** `level`: how many characters a list item is indented. */
class InkRun(val ink: Ink, val start: Int, val end: Int, val level: Int = 0) {
    override fun toString(): String = "$ink $start-$end"
}

/**
 * Finds headings, lists, tick boxes and marks in a note, so it can look finished while it stays plain text on disk.
 * Pure functions (NoteInkTest). Kinder than Markdown: 2*3*4 and snake_case stay as they were typed.
 */
object NoteInk {
    private const val TITLE_MAX = 60

    /** Runs for the whole lines in [from, to). `title` is the offset of the line shown as the note's title, or -1. */
    fun runs(t: CharSequence, from: Int, to: Int, title: Int = -1, fenced: Boolean = false): List<InkRun> {
        val out = ArrayList<InkRun>()
        var a = from
        var code = fenced
        while (a <= to && a <= t.length) {
            var b = a
            while (b < to && t[b] != '\n') b++
            if (b > a) {
                if (isFence(t, a, b)) { code = !code; out.add(InkRun(Ink.CODE, a, b)) }
                else if (code) out.add(InkRun(Ink.CODE, a, b))
                else line(t, a, b, a == title, out)
            }
            a = b + 1
        }
        return out
    }

    /** The first line with words in it, or -1 when it is not within the first 2,000 characters. */
    fun titleAt(t: CharSequence): Int {
        var a = 0
        while (a < t.length && a < 2000) {
            var b = a
            while (b < t.length && t[b] != '\n') { if (!t[b].isWhitespace()) return a; b++ }
            a = b + 1
        }
        return -1
    }

    /** True when the line starting at `at` is inside a ``` block. */
    fun fencedAt(t: CharSequence, at: Int): Boolean {
        var code = false
        var a = 0
        while (a < at) {
            var b = a
            while (b < t.length && t[b] != '\n') b++
            if (isFence(t, a, b)) code = !code
            a = b + 1
        }
        return code
    }

    private fun isFence(t: CharSequence, a: Int, b: Int): Boolean {
        var i = a
        while (i < b && t[i] == ' ') i++
        return b - i >= 3 && i - a < 4 && t[i] == '`' && t[i + 1] == '`' && t[i + 2] == '`'
    }

    /** For a line starting at `a`: the character between the brackets of its tick box, or -1. */
    fun boxAt(t: CharSequence, a: Int): Int {
        var i = a
        while (i < t.length && (t[i] == ' ' || t[i] == '\t')) i++
        if (i + 4 >= t.length || t[i] !in "-*+•" || t[i + 1] != ' ' || t[i + 2] != '[' || t[i + 4] != ']') return -1
        if (i + 5 < t.length && t[i + 5] != ' ' && t[i + 5] != '\n') return -1
        return if (t[i + 3] == ' ' || t[i + 3] == 'x' || t[i + 3] == 'X') i + 3 else -1
    }

    /**
     * The space at `at` was just rubbed out. When it ended a list mark, the rest of the mark goes with it:
     * the box or dot is one thing to the eye, so one press of the key removes it. Null when there is nothing to do.
     */
    fun leftover(t: CharSequence, at: Int): IntRange? {
        var a = at.coerceIn(0, t.length)
        while (a > 0 && t[a - 1] != '\n') a--
        var i = a
        while (i < at && (t[i] == ' ' || t[i] == '\t')) i++
        val n = at - i
        if (n != 1 && n != 5) return null
        if (t[i] !in "-*+•") return null
        if (n == 5 && (t[i + 1] != ' ' || t[i + 2] != '[' || t[i + 3] !in " xX" || t[i + 4] != ']')) return null
        return i until at
    }

    private fun line(t: CharSequence, a: Int, b: Int, isTitle: Boolean, out: ArrayList<InkRun>) {
        var i = a
        while (i < b && (t[i] == ' ' || t[i] == '\t')) i++
        if (i == b) return
        val c = t[i]
        val indent = i - a
        if (c == '#' && indent < 4) {
            var k = i
            while (k < b && t[k] == '#') k++
            var x = k
            while (x < b && t[x] == ' ') x++
            if (k - i <= 6 && x > k && x < b) {
                out.add(InkRun(if (k - i == 1) Ink.HEAD1 else if (k - i == 2) Ink.HEAD2 else Ink.HEAD3, a, b))
                out.add(InkRun(Ink.MARK, i, x))
                inline(t, x, b, out, 0)
                return
            }
        }
        if ((c == '-' || c == '*' || c == '_') && b - i >= 3) {
            var all = true
            for (k in i until b) if (t[k] != c && t[k] != ' ') { all = false; break }
            var n = 0
            if (all) for (k in i until b) if (t[k] == c) n++
            if (all && n >= 3) { out.add(InkRun(Ink.RULE, a, b)); return }
        }
        if (c == '>') {
            var x = i + 1
            if (x < b && t[x] == ' ') x++
            out.add(InkRun(Ink.QUOTE, a, b))
            out.add(InkRun(Ink.MARK, i, x))
            inline(t, x, b, out, 0)
            return
        }
        if ((c == '-' || c == '*' || c == '+' || c == '•') && i + 1 < b && t[i + 1] == ' ') {
            val box = boxAt(t, a)
            if (box in 0 until b) {
                val done = t[box] != ' '
                val x = if (box + 2 < b) box + 3 else box + 2
                out.add(InkRun(Ink.ITEM, a, b, indent))
                out.add(InkRun(if (done) Ink.BOX_DONE else Ink.BOX, i, x, indent))
                if (done && x < b) out.add(InkRun(Ink.DONE, x, b))
                inline(t, x, b, out, 0)
                return
            }
            out.add(InkRun(Ink.ITEM, a, b, indent))
            out.add(InkRun(Ink.DOT, i, i + 1, indent))
            inline(t, i + 2, b, out, 0)
            return
        }
        if (c.isDigit()) {
            var k = i
            while (k < b && t[k].isDigit()) k++
            if (k - i <= 4 && k + 1 < b && (t[k] == '.' || t[k] == ')') && t[k + 1] == ' ') {
                out.add(InkRun(Ink.ITEM, a, b, indent))
                out.add(InkRun(Ink.NUMBER, i, k + 1, indent))
                inline(t, k + 2, b, out, 0)
                return
            }
        }
        if (isTitle && b - a <= TITLE_MAX) out.add(InkRun(Ink.HEAD1, a, b))
        inline(t, i, b, out, 0)
    }

    private fun inline(t: CharSequence, from: Int, to: Int, out: ArrayList<InkRun>, depth: Int) {
        var i = from
        while (i < to) {
            val c = t[i]
            if (c == '\\' && i + 1 < to) { i += 2; continue }
            if (c == '`') {
                var e = i + 1
                while (e < to && t[e] != '`') e++
                if (e < to && e > i + 1) { mark(out, i, i + 1); out.add(InkRun(Ink.CODE, i + 1, e)); mark(out, e, e + 1); i = e + 1 } else i++
                continue
            }
            if (c == '*' || c == '_' || c == '~') {
                val n = if (i + 1 < to && t[i + 1] == c) 2 else 1
                if (c == '~' && n == 1) { i++; continue }
                val before = i == from || !t[i - 1].isLetterOrDigit()
                val opens = i + n < to && !t[i + n].isWhitespace() && t[i + n] != c.takeIf { n == 1 } && (before || (n == 2 && c != '_'))
                val e = if (opens) close(t, c, n, i + n, to) else -1
                if (e > i + n) {
                    mark(out, i, i + n)
                    out.add(InkRun(if (n == 1) Ink.ITALIC else if (c == '~') Ink.STRIKE else Ink.BOLD, i + n, e))
                    mark(out, e, e + n)
                    if (depth < 3) inline(t, i + n, e, out, depth + 1)
                    i = e + n
                } else i += n
                continue
            }
            if (c == '[') {
                var e = i + 1
                while (e < to && t[e] != ']' && t[e] != '[') e++
                if (e + 1 < to && t[e] == ']' && t[e + 1] == '(' && e > i + 1) {
                    var z = e + 2
                    while (z < to && t[z] != ')' && t[z] != ' ') z++
                    if (z < to && t[z] == ')' && z > e + 2) {
                        mark(out, i, i + 1)
                        out.add(InkRun(Ink.LINK, i + 1, e))
                        mark(out, e, z + 1)
                        i = z + 1
                        continue
                    }
                }
                i++
                continue
            }
            if ((c == 'h' || c == 'w') && (i == from || !t[i - 1].isLetterOrDigit())) {
                val head = if (starts(t, i, to, "https://")) 8 else if (starts(t, i, to, "http://")) 7 else if (starts(t, i, to, "www.")) 4 else 0
                if (head > 0) {
                    var e = i + head
                    while (e < to && !t[e].isWhitespace() && t[e] != '<' && t[e] != '"') e++
                    while (e > i + head && t[e - 1] in ".,;:!?)'") e--
                    if (e > i + head) { out.add(InkRun(Ink.LINK, i, e)); i = e; continue }
                }
            }
            i++
        }
    }

    private fun mark(out: ArrayList<InkRun>, a: Int, b: Int) { out.add(InkRun(Ink.MARK, a, b)) }

    private fun starts(t: CharSequence, at: Int, to: Int, s: String): Boolean {
        if (at + s.length > to) return false
        for (k in s.indices) if (t[at + k] != s[k]) return false
        return true
    }

    /** Where the closing mark starts, or -1. */
    private fun close(t: CharSequence, c: Char, n: Int, from: Int, to: Int): Int {
        var j = from
        while (j < to) {
            if (t[j] == '\\') { j += 2; continue }
            if (t[j] != c) { j++; continue }
            if (n == 1) {
                if (j + 1 < to && t[j + 1] == c) { j += 2; continue }
                if (j > from && !t[j - 1].isWhitespace() && (j + 1 >= to || !t[j + 1].isLetterOrDigit())) return j
                j++
            } else {
                if (j + 1 >= to || t[j + 1] != c) { j++; continue }
                var k = j
                while (k + 2 < to && t[k + 2] == c) k++
                if (k > from && !t[k - 1].isWhitespace() && (c != '_' || k + 2 >= to || !t[k + 2].isLetterOrDigit())) return k
                j = k + 2
            }
        }
        return -1
    }
}
