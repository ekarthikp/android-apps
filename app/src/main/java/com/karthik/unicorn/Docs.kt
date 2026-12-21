package com.karthik.unicorn

import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import java.io.File

/** Plain text of documents for previews, search and the AI screen. */
object FileText {
    private val PLAIN = setOf(
        "txt", "md", "markdown", "log", "ini", "cfg", "conf", "properties", "nfo", "srt", "vtt", "lrc", "env",
        "gitignore", "json", "xml", "yml", "yaml", "toml", "kt", "kts", "java", "py", "js", "ts", "jsx", "tsx",
        "c", "h", "cpp", "hpp", "cs", "go", "rs", "rb", "php", "sh", "bash", "bat", "ps1", "sql", "css", "scss",
        "gradle", "swift", "dart", "lua", "pl", "r", "smali", "csv", "tsv", "tex", "rst", "adoc", "mjs", "cjs",
    )
    private val HTML = setOf("html", "htm", "xhtml")
    private val OFFICE = setOf("docx", "odt", "ods", "odp", "pptx", "xlsx", "rtf", "epub")

    fun canExtract(name: String): Boolean {
        val ext = extOf(name)
        if (ext in PLAIN || ext in HTML || ext in OFFICE) return true
        return ext == "pdf" && Build.VERSION.SDK_INT >= 35
    }

    /** Blocking. Null when the type is unsupported or the file cannot be read. */
    fun extract(path: String, maxChars: Int): String? {
        if (maxChars <= 0) return ""
        val ext = extOf(nameOf(path))
        val text: String? = try {
            when {
                ext in PLAIN -> Fs.readText(path, bytesFor(maxChars))
                ext in HTML -> Fs.readText(path, (bytesFor(maxChars) * 3L).coerceAtMost(32L * 1024 * 1024).toInt())?.let { DocParsers.htmlToText(it) }
                ext in OFFICE -> office(path, ext)
                ext == "pdf" -> pdf(path, maxChars)
                else -> null
            }
        } catch (t: Throwable) { null }
        if (text == null) return null
        return if (text.length > maxChars) text.substring(0, maxChars) else text
    }

    private fun bytesFor(maxChars: Int): Int =
        (maxChars.toLong() * 4L).coerceAtMost(32L * 1024 * 1024).toInt()

    private fun office(path: String, ext: String): String? {
        val f = File(path)
        if (!f.isFile || !f.canRead()) return null
        return when (ext) {
            "rtf", "epub" -> DocRich.read(f, ext)?.let { DocRich.plain(it) }
            "docx" -> DocParsers.docxText(f)
            "odt", "ods", "odp" -> DocParsers.odtText(f)
            "pptx" -> DocParsers.slidesText(DocParsers.pptxSlides(f))
            "xlsx" -> DocParsers.sheetsText(DocParsers.xlsxSheets(f))
            else -> null
        }
    }

    /** Page text through PdfRenderer.Page.getTextContents(), available from API 35. */
    private fun pdf(path: String, maxChars: Int): String? {
        if (Build.VERSION.SDK_INT < 35) return null
        val f = File(path)
        if (!f.isFile || !f.canRead()) return null
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        return try {
            val fd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
            pfd = fd
            val r = PdfRenderer(fd)
            renderer = r
            val sb = StringBuilder()
            for (i in 0 until r.pageCount) {
                if (sb.length >= maxChars) break
                val page = r.openPage(i)
                try {
                    val parts = page.textContents
                    for (c in parts) {
                        sb.append(c.text)
                        sb.append('\n')
                    }
                } finally {
                    try { page.close() } catch (t: Throwable) { }
                }
                sb.append('\n')
            }
            sb.toString().trim()
        } catch (t: Throwable) {
            null
        } finally {
            try { renderer?.close() } catch (t: Throwable) { }
            try { pfd?.close() } catch (t: Throwable) { }
        }
    }
}

/** What a highlighted range is. */
enum class HlKind { COMMENT, STRING, NUMBER, KEYWORD, KEY, TAG, ATTR }

/** A highlighted range [start, end) of the text. Spans from [Syntax.spans] are sorted and never overlap. */
data class HlSpan(val start: Int, val end: Int, val kind: HlKind)

/** Syntax highlighting for the text editor and previews. Linear time. */
object Syntax {
    enum class Lang { CLIKE, CSS, PYTHON, SHELL, SQL, JSON, XML }

    /** Inputs larger than this are not highlighted. */
    const val MAX_CHARS = 200 * 1024

    private val CLIKE_KW = setOf(
        "abstract", "as", "async", "await", "break", "case", "catch", "class", "const", "continue", "companion",
        "data", "default", "defer", "delete", "do", "else", "enum", "export", "extends", "extern", "false", "final",
        "finally", "for", "fun", "func", "function", "go", "goto", "if", "impl", "implements", "import", "in", "inline",
        "instanceof", "interface", "internal", "is", "let", "lateinit", "match", "mod", "mut", "namespace", "new", "nil",
        "null", "object", "open", "operator", "override", "package", "private", "protected", "pub", "public", "return",
        "sealed", "self", "static", "struct", "super", "suspend", "switch", "this", "throw", "throws", "trait", "true",
        "try", "typedef", "typeof", "type", "union", "unsigned", "use", "val", "var", "void", "volatile", "when", "where",
        "while", "with", "yield", "int", "long", "short", "char", "byte", "float", "double", "boolean", "bool", "string",
        "undefined", "readonly", "declare", "keyof", "signed", "sizeof", "template", "typename", "virtual", "using",
        "chan", "select", "range", "map", "fn", "loop", "crate", "dyn", "ref", "move", "unsafe", "guard", "protocol",
        "extension", "init", "deinit", "required", "late", "factory", "echo", "foreach", "elseif", "endif",
    )
    private val PY_KW = setOf(
        "and", "as", "assert", "async", "await", "break", "class", "continue", "def", "del", "elif", "else", "except",
        "False", "finally", "for", "from", "global", "if", "import", "in", "is", "lambda", "None", "nonlocal", "not",
        "or", "pass", "raise", "return", "True", "try", "while", "with", "yield", "self", "print", "match", "case",
        "begin", "end", "module", "require", "unless", "until", "then", "nil", "true", "false", "function", "local",
    )
    private val SH_KW = setOf(
        "if", "then", "else", "elif", "fi", "for", "in", "do", "done", "while", "until", "case", "esac", "function",
        "return", "exit", "export", "local", "readonly", "echo", "set", "unset", "source", "alias", "cd", "true", "false",
        "shift", "break", "continue", "eval", "exec", "trap", "declare", "test", "printf", "read",
    )
    private val SQL_KW = setOf(
        "select", "from", "where", "and", "or", "not", "insert", "into", "values", "update", "set", "delete", "create",
        "table", "drop", "alter", "add", "column", "index", "view", "join", "inner", "left", "right", "outer", "full",
        "on", "as", "group", "by", "order", "having", "limit", "offset", "union", "all", "distinct", "null", "is", "in",
        "like", "between", "exists", "case", "when", "then", "else", "end", "primary", "key", "foreign", "references",
        "default", "unique", "check", "constraint", "integer", "int", "text", "varchar", "char", "real", "blob",
        "boolean", "date", "begin", "commit", "rollback", "transaction", "if", "asc", "desc", "count", "sum", "avg",
        "min", "max", "true", "false", "with", "returning", "trigger", "pragma", "autoincrement", "cascade",
    )
    private val CSS_KW = setOf("important", "inherit", "initial", "none", "auto", "media", "import", "keyframes", "from", "to")

    fun langOf(ext: String): Lang? = when (ext.lowercase()) {
        "kt", "kts", "java", "js", "mjs", "cjs", "ts", "jsx", "tsx", "c", "h", "cpp", "hpp", "cc", "cs", "go", "rs",
        "swift", "dart", "gradle", "php", "smali", "scala", "groovy" -> Lang.CLIKE
        "css", "scss", "less" -> Lang.CSS
        "py", "rb", "r", "lua", "pl" -> Lang.PYTHON
        "sh", "bash", "zsh", "yml", "yaml", "toml", "ini", "cfg", "conf", "properties", "env", "gitignore", "ps1", "mk" -> Lang.SHELL
        "sql" -> Lang.SQL
        "json" -> Lang.JSON
        "xml", "html", "htm", "xhtml", "svg", "plist" -> Lang.XML
        else -> null
    }

    /** Highlights the whole text. Returns it unstyled when the language is unknown or the text is over 200 KB. */
    fun highlight(text: String, ext: String, dark: Boolean): AnnotatedString {
        val lang = langOf(ext) ?: return AnnotatedString(text)
        if (text.length > MAX_CHARS) return AnnotatedString(text)
        return styled(text, 0, text.length, spans(text, lang), dark)
    }

    fun colorOf(kind: HlKind, dark: Boolean): Color = if (dark) when (kind) {
        HlKind.COMMENT -> Color(0xFF7F8B99)
        HlKind.STRING -> Color(0xFF98C379)
        HlKind.NUMBER -> Color(0xFFD19A66)
        HlKind.KEYWORD -> Color(0xFFC792EA)
        HlKind.KEY -> Color(0xFF61AFEF)
        HlKind.TAG -> Color(0xFFE06C75)
        HlKind.ATTR -> Color(0xFFE5C07B)
    } else when (kind) {
        HlKind.COMMENT -> Color(0xFF6A737D)
        HlKind.STRING -> Color(0xFF22863A)
        HlKind.NUMBER -> Color(0xFF005CC5)
        HlKind.KEYWORD -> Color(0xFFD73A49)
        HlKind.KEY -> Color(0xFF6F42C1)
        HlKind.TAG -> Color(0xFF22863A)
        HlKind.ATTR -> Color(0xFF6F42C1)
    }

    private fun styleOf(kind: HlKind, dark: Boolean): SpanStyle = when (kind) {
        HlKind.COMMENT -> SpanStyle(color = colorOf(kind, dark), fontStyle = FontStyle.Italic)
        HlKind.KEYWORD -> SpanStyle(color = colorOf(kind, dark), fontWeight = FontWeight.SemiBold)
        else -> SpanStyle(color = colorOf(kind, dark))
    }

    /**
     * The part [start, end) of `text` with the spans that fall inside it. `spans` must come from [spans]
     * (sorted, not overlapping); finding the first span is a binary search, so styling one line is cheap.
     */
    fun styled(text: String, start: Int, end: Int, spans: List<HlSpan>, dark: Boolean): AnnotatedString {
        val s = start.coerceIn(0, text.length)
        val e = end.coerceIn(s, text.length)
        val b = AnnotatedString.Builder(text.substring(s, e))
        var lo = 0
        var hi = spans.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (spans[mid].end <= s) lo = mid + 1 else hi = mid
        }
        var i = lo
        while (i < spans.size && spans[i].start < e) {
            val sp = spans[i]
            val a = maxOf(sp.start, s) - s
            val z = minOf(sp.end, e) - s
            if (z > a) b.addStyle(styleOf(sp.kind, dark), a, z)
            i++
        }
        return b.toAnnotatedString()
    }

    /** Highlight ranges for the text. Empty for texts over 200 KB. */
    fun spans(text: String, lang: Lang): List<HlSpan> {
        if (text.length > MAX_CHARS) return emptyList()
        return try {
            when (lang) {
                Lang.JSON -> jsonSpans(text)
                Lang.XML -> xmlSpans(text)
                else -> codeSpans(text, lang)
            }
        } catch (t: Throwable) { emptyList() }
    }

    private fun isIdStart(c: Char) = c.isLetter() || c == '_' || c == '$'
    private fun isId(c: Char) = c.isLetterOrDigit() || c == '_' || c == '$'

    private fun codeSpans(t: String, lang: Lang): List<HlSpan> {
        val out = ArrayList<HlSpan>()
        val n = t.length
        val kw = when (lang) {
            Lang.PYTHON -> PY_KW
            Lang.SHELL -> SH_KW
            Lang.SQL -> SQL_KW
            Lang.CSS -> CSS_KW
            else -> CLIKE_KW
        }
        val lineComment: String? = when (lang) {
            Lang.CLIKE -> "//"
            Lang.PYTHON, Lang.SHELL -> "#"
            Lang.SQL -> "--"
            else -> null
        }
        val blockComments = lang == Lang.CLIKE || lang == Lang.CSS || lang == Lang.SQL
        var i = 0
        while (i < n) {
            val c = t[i]
            // line comments
            if (lineComment != null && t.startsWith(lineComment, i)) {
                val hashOk = lineComment != "#" || i == 0 || t[i - 1].isWhitespace() || lang == Lang.PYTHON
                if (hashOk) {
                    var e = t.indexOf('\n', i)
                    if (e < 0) e = n
                    out.add(HlSpan(i, e, HlKind.COMMENT))
                    i = e
                    continue
                }
            }
            if (blockComments && c == '/' && i + 1 < n && t[i + 1] == '*') {
                val e0 = t.indexOf("*/", i + 2)
                val e = if (e0 < 0) n else e0 + 2
                out.add(HlSpan(i, e, HlKind.COMMENT))
                i = e
                continue
            }
            // strings
            if (c == '"' || c == '\'' || (c == '`' && lang != Lang.SHELL && lang != Lang.SQL)) {
                val triple = (lang == Lang.PYTHON || lang == Lang.CLIKE) && c != '`' && t.startsWith("$c$c$c", i)
                val e = if (triple) {
                    val q = "$c$c$c"
                    val x = t.indexOf(q, i + 3)
                    if (x < 0) n else x + 3
                } else stringEnd(t, i, c, multiline = c == '`' || lang == Lang.SHELL || lang == Lang.SQL)
                if (e > 0) {
                    out.add(HlSpan(i, e, HlKind.STRING))
                    i = e
                    continue
                }
                i++
                continue
            }
            // numbers
            if (c.isDigit() && (i == 0 || !isId(t[i - 1]))) {
                var e = i + 1
                while (e < n && (t[e].isLetterOrDigit() || t[e] == '.' || t[e] == '_')) {
                    if (t[e] == '.' && (e + 1 >= n || !t[e + 1].isDigit())) break
                    e++
                }
                out.add(HlSpan(i, e, HlKind.NUMBER))
                i = e
                continue
            }
            // shell variables
            if (lang == Lang.SHELL && c == '$' && i + 1 < n && (isIdStart(t[i + 1]) || t[i + 1] == '{')) {
                var e = i + 1
                if (t[e] == '{') {
                    val x = t.indexOf('}', e)
                    e = if (x < 0 || t.substring(e, x).contains('\n')) e + 1 else x + 1
                } else while (e < n && isId(t[e]) && t[e] != '$') e++
                out.add(HlSpan(i, e, HlKind.KEY))
                i = e
                continue
            }
            // identifiers and keywords
            if (isIdStart(c) || (lang == Lang.CLIKE && c == '@')) {
                var e = i + 1
                while (e < n && isId(t[e]) && !(lang == Lang.SHELL && t[e] == '$')) e++
                val word = t.substring(i, e)
                when {
                    c == '@' -> out.add(HlSpan(i, e, HlKind.ATTR))
                    lang == Lang.SQL && word.lowercase() in kw -> out.add(HlSpan(i, e, HlKind.KEYWORD))
                    lang != Lang.SQL && word in kw -> out.add(HlSpan(i, e, HlKind.KEYWORD))
                    lang == Lang.SHELL && i == lineStartNonSpace(t, i) && e < n && (t[e] == '=' || t[e] == ':') ->
                        out.add(HlSpan(i, e, HlKind.KEY))   // KEY=value, yaml "key:"
                }
                i = e
                continue
            }
            if (lang == Lang.SHELL && c == '[' && i == lineStartNonSpace(t, i)) {
                // ini / toml section header
                val e0 = t.indexOf(']', i)
                val nl = t.indexOf('\n', i).let { if (it < 0) n else it }
                if (e0 in 0 until nl) {
                    out.add(HlSpan(i, e0 + 1, HlKind.TAG))
                    i = e0 + 1
                    continue
                }
            }
            i++
        }
        return out
    }

    private fun lineStartNonSpace(t: String, at: Int): Int {
        var s = at
        while (s > 0 && t[s - 1] != '\n') s--
        while (s < at && (t[s] == ' ' || t[s] == '\t' || t[s] == '-')) s++
        return s
    }

    /** End index (exclusive) of the quoted string starting at `start`; -1 when it does not close. */
    private fun stringEnd(t: String, start: Int, q: Char, multiline: Boolean): Int {
        var i = start + 1
        val n = t.length
        while (i < n) {
            val c = t[i]
            if (c == '\\') { i += 2; continue }
            if (c == q) return i + 1
            if (c == '\n' && !multiline) return -1
            i++
        }
        return if (multiline) n else -1
    }

    private fun jsonSpans(t: String): List<HlSpan> {
        val out = ArrayList<HlSpan>()
        val n = t.length
        var i = 0
        while (i < n) {
            val c = t[i]
            when {
                c == '"' -> {
                    var e = stringEnd(t, i, '"', multiline = false)
                    if (e < 0) { e = t.indexOf('\n', i).let { if (it < 0) n else it } }
                    var k = e
                    while (k < n && (t[k] == ' ' || t[k] == '\t' || t[k] == '\r' || t[k] == '\n')) k++
                    out.add(HlSpan(i, e, if (k < n && t[k] == ':') HlKind.KEY else HlKind.STRING))
                    i = e
                }
                c == '-' || c.isDigit() -> {
                    var e = i + 1
                    while (e < n && (t[e].isDigit() || t[e] == '.' || t[e] == 'e' || t[e] == 'E' || t[e] == '+' || t[e] == '-')) e++
                    out.add(HlSpan(i, e, HlKind.NUMBER))
                    i = e
                }
                t.startsWith("true", i) || t.startsWith("null", i) -> { out.add(HlSpan(i, i + 4, HlKind.KEYWORD)); i += 4 }
                t.startsWith("false", i) -> { out.add(HlSpan(i, i + 5, HlKind.KEYWORD)); i += 5 }
                c == '/' && i + 1 < n && t[i + 1] == '/' -> {
                    val e = t.indexOf('\n', i).let { if (it < 0) n else it }
                    out.add(HlSpan(i, e, HlKind.COMMENT)); i = e
                }
                else -> i++
            }
        }
        return out
    }

    private fun xmlSpans(t: String): List<HlSpan> {
        val out = ArrayList<HlSpan>()
        val n = t.length
        var i = 0
        while (i < n) {
            val lt = t.indexOf('<', i)
            if (lt < 0) break
            if (t.startsWith("<!--", lt)) {
                val e0 = t.indexOf("-->", lt + 4)
                val e = if (e0 < 0) n else e0 + 3
                out.add(HlSpan(lt, e, HlKind.COMMENT))
                i = e
                continue
            }
            if (t.startsWith("<![CDATA[", lt)) {
                val e0 = t.indexOf("]]>", lt)
                val e = if (e0 < 0) n else e0 + 3
                out.add(HlSpan(lt, e, HlKind.STRING))
                i = e
                continue
            }
            // tag name
            var k = lt + 1
            if (k < n && (t[k] == '/' || t[k] == '?' || t[k] == '!')) k++
            if (k >= n || !(t[k].isLetter() || t[k] == '_')) { i = lt + 1; continue }
            while (k < n && (t[k].isLetterOrDigit() || t[k] == ':' || t[k] == '-' || t[k] == '_' || t[k] == '.')) k++
            out.add(HlSpan(lt, k, HlKind.TAG))
            // attributes until '>'
            var j = k
            while (j < n && t[j] != '>') {
                val c = t[j]
                when {
                    c == '"' || c == '\'' -> {
                        val e0 = t.indexOf(c, j + 1)
                        val e = if (e0 < 0) n else e0 + 1
                        out.add(HlSpan(j, e, HlKind.STRING))
                        j = e
                    }
                    c.isLetter() || c == '_' -> {
                        var e = j + 1
                        while (e < n && (t[e].isLetterOrDigit() || t[e] == ':' || t[e] == '-' || t[e] == '_' || t[e] == '.')) e++
                        out.add(HlSpan(j, e, HlKind.ATTR))
                        j = e
                    }
                    c == '<' -> break
                    else -> j++
                }
            }
            if (j < n && t[j] == '>') {
                val s = if (j > 0 && (t[j - 1] == '/' || t[j - 1] == '?')) j - 1 else j
                out.add(HlSpan(s, j + 1, HlKind.TAG))
                j++
            }
            i = j
        }
        return out
    }
}
