package com.karthik.unicorn

import java.util.Locale

// Pure JVM logic for "Organise with Claude": a small tolerant JSON reader and writer, pulling a plan
// out of a chat reply, and checking every action before anything touches the disk.
// No android imports: tested with tools/ktrun.sh (tools/tests/ClaudePlanTest.kt).

class ClaudeJsonException(message: String) : Exception(message)

/** Tolerant JSON: objects, arrays, strings (escapes, \uXXXX), numbers, true/false/null; trailing commas allowed. */
object ClaudeJson {
    /** Parses the whole text as one value (whitespace around it allowed). Throws ClaudeJsonException. */
    fun parse(text: String): Any? {
        val p = ClaudeJsonParser(text, 0)
        p.skipWs()
        val v = p.value(0)
        p.skipWs()
        if (p.pos < text.length) throw ClaudeJsonException("Unexpected text after the end at ${p.pos}")
        return v
    }

    /** Parses one value starting at `start`; returns the value and the index just after it. Throws ClaudeJsonException. */
    fun parsePrefix(text: String, start: Int): Pair<Any?, Int> {
        val p = ClaudeJsonParser(text, start)
        p.skipWs()
        val v = p.value(0)
        return v to p.pos
    }

    fun parseOrNull(text: String): Any? = try { parse(text) } catch (e: ClaudeJsonException) { null } catch (e: StackOverflowError) { null }

    fun quote(s: String): String {
        val sb = StringBuilder(s.length + 2)
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c.code < 0x20) sb.append(String.format(Locale.US, "\\u%04x", c.code)) else sb.append(c)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    /** Writes maps, lists, strings, numbers, booleans and null as compact JSON. */
    fun write(v: Any?): String {
        val sb = StringBuilder()
        writeTo(sb, v)
        return sb.toString()
    }

    private fun writeTo(sb: StringBuilder, v: Any?) {
        when (v) {
            null -> sb.append("null")
            is String -> sb.append(quote(v))
            is Boolean -> sb.append(if (v) "true" else "false")
            is Int, is Long -> sb.append(v.toString())
            is Double -> if (v.isNaN() || v.isInfinite()) sb.append("null")
                else if (v == Math.floor(v) && Math.abs(v) < 1e15) sb.append(v.toLong().toString()) else sb.append(v.toString())
            is Number -> sb.append(v.toString())
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, value) in v) {
                    if (!first) sb.append(',')
                    first = false
                    sb.append(quote(k.toString())).append(':')
                    writeTo(sb, value)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (x in v) {
                    if (!first) sb.append(',')
                    first = false
                    writeTo(sb, x)
                }
                sb.append(']')
            }
            else -> sb.append(quote(v.toString()))
        }
    }
}

private class ClaudeJsonParser(val s: String, var pos: Int) {
    fun fail(msg: String): Nothing = throw ClaudeJsonException("$msg at $pos")

    fun skipWs() {
        while (pos < s.length) {
            val c = s[pos]
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == ' ' || c == '﻿') pos++ else break
        }
    }

    fun value(depth: Int): Any? {
        if (depth > 200) fail("Too deeply nested")
        skipWs()
        if (pos >= s.length) fail("Unexpected end")
        return when (val c = s[pos]) {
            '{' -> obj(depth)
            '[' -> arr(depth)
            '"' -> str()
            't' -> word("true", true)
            'f' -> word("false", false)
            'n' -> word("null", null)
            else -> if (c == '-' || c in '0'..'9') num() else fail("Unexpected character '$c'")
        }
    }

    private fun word(w: String, v: Any?): Any? {
        if (!s.startsWith(w, pos)) fail("Unexpected word")
        pos += w.length
        return v
    }

    private fun obj(depth: Int): Map<String, Any?> {
        pos++ // {
        val m = LinkedHashMap<String, Any?>()
        while (true) {
            skipWs()
            if (pos >= s.length) fail("Unclosed object")
            if (s[pos] == '}') { pos++; return m }
            if (s[pos] != '"') fail("Expected a name in quotes")
            val k = str()
            skipWs()
            if (pos >= s.length || s[pos] != ':') fail("Expected ':'")
            pos++
            m[k] = value(depth + 1)
            skipWs()
            if (pos >= s.length) fail("Unclosed object")
            when (s[pos]) {
                ',' -> pos++
                '}' -> { pos++; return m }
                else -> fail("Expected ',' or '}'")
            }
        }
    }

    private fun arr(depth: Int): List<Any?> {
        pos++ // [
        val l = ArrayList<Any?>()
        while (true) {
            skipWs()
            if (pos >= s.length) fail("Unclosed list")
            if (s[pos] == ']') { pos++; return l }
            l.add(value(depth + 1))
            skipWs()
            if (pos >= s.length) fail("Unclosed list")
            when (s[pos]) {
                ',' -> pos++
                ']' -> { pos++; return l }
                else -> fail("Expected ',' or ']'")
            }
        }
    }

    private fun str(): String {
        pos++ // opening quote
        val sb = StringBuilder()
        while (true) {
            if (pos >= s.length) fail("Unclosed text")
            val c = s[pos++]
            when {
                c == '"' -> return sb.toString()
                c == '\\' -> {
                    if (pos >= s.length) fail("Unclosed text")
                    when (val e = s[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > s.length) fail("Bad \\u escape")
                            val hex = s.substring(pos, pos + 4)
                            if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) fail("Bad \\u escape")
                            val code = hex.toIntOrNull(16) ?: fail("Bad \\u escape")
                            sb.append(code.toChar())
                            pos += 4
                        }
                        else -> fail("Bad escape '\\$e'")
                    }
                }
                c == '\n' -> fail("Line break inside text")
                else -> sb.append(c)
            }
        }
    }

    private fun num(): Any {
        val start = pos
        if (s[pos] == '-') pos++
        while (pos < s.length && s[pos].isDigit()) pos++
        var isInt = true
        if (pos < s.length && s[pos] == '.') { isInt = false; pos++; while (pos < s.length && s[pos].isDigit()) pos++ }
        if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
            isInt = false
            pos++
            if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
            while (pos < s.length && s[pos].isDigit()) pos++
        }
        val t = s.substring(start, pos)
        if (t == "-" || t.isEmpty()) fail("Bad number")
        if (isInt) t.toLongOrNull()?.let { return it }
        return t.toDoubleOrNull() ?: fail("Bad number")
    }
}

enum class PlanOp(val label: String) {
    MKDIR("New folders"), MOVE("Moves"), RENAME("Renames"), TAG("Tags"), TRASH("To recycle bin")
}

/** One action exactly as the plan wrote it (fields may be empty). */
data class PlanAction(val index: Int, val op: String, val path: String, val to: String, val name: String, val tag: String)

data class ClaudePlanDoc(
    val version: Int,
    val root: String,
    val summary: String,
    val actions: List<PlanAction>,
    val questions: List<String>,
    /** The plan's JSON text, for "Show details". */
    val json: String,
)

data class ClaudePlanParse(val plan: ClaudePlanDoc?, val error: String?)

/**
 * An action after checking. Paths are relative to the plan's root, normalised.
 * path: the item acted on (for MKDIR the folder to create). dest: where the item ends up (MOVE / RENAME).
 * destDir: the folder it ends up in. newName: its final name. tag: colour index, -1 = remove the tag.
 */
data class CheckedAction(
    val id: Int,
    val op: PlanOp?,
    val opName: String,
    val path: String,
    val dest: String = "",
    val destDir: String = "",
    val newName: String = "",
    val tag: Int = -1,
    val ok: Boolean,
    val reason: String? = null,
)

object ClaudePlan {
    const val MAX_ACTIONS = 2000
    /** Longer replies are refused before any parsing (keeps the reader fast and memory bounded). */
    const val MAX_INPUT_CHARS = 2_000_000
    private const val MAX_PATH_BYTES = 4096
    const val FENCE_LABEL = "unicorn-plan"
    private const val TRASH_DIR = ".UnicornTrash"
    val TAG_WORDS: List<String> = listOf("red", "orange", "yellow", "green", "blue", "purple", "grey")

    // ------------------------------------------------------------ extraction

    /** Finds the plan in a whole chat reply and reads it. Never throws. */
    fun parse(reply: String): ClaudePlanParse {
        if (reply.length > MAX_INPUT_CHARS) return ClaudePlanParse(null, "This text is too long to be a plan.")
        val json = try { extract(reply) } catch (t: Throwable) { null }
            ?: return ClaudePlanParse(null, "No plan was found in this text. Copy Claude's whole reply, including the part that starts with ```unicorn-plan.")
        return try {
            val v = ClaudeJson.parse(json)
            fromJson(v, json)
        } catch (t: Throwable) {
            ClaudePlanParse(null, "The plan could not be read.")
        }
    }

    /** True when the text contains something that reads as a plan. */
    fun looksLikePlan(text: String): Boolean = try { extract(text) != null } catch (t: Throwable) { false }

    /** The JSON text of the plan inside a reply, or null. */
    fun extract(reply: String): String? {
        if (reply.isBlank() || reply.length > MAX_INPUT_CHARS) return null
        val text = reply.replace("\r\n", "\n").replace('\r', '\n')
        val blocks = fencedBlocks(text)
        val labelled = blocks.filter { it.first.lowercase(Locale.ROOT).replace('_', '-').contains(FENCE_LABEL) }
        for (b in labelled) planText(b.second)?.let { return it }
        for (b in blocks) if (b !in labelled) planText(b.second)?.let { return it }
        planText(text)?.let { return it }
        return bareObject(text) ?: bareObject(normaliseQuotes(text))
    }

    /** Returns (label, body) for each ``` or ~~~ fenced block; an unclosed final block runs to the end. */
    private fun fencedBlocks(text: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val lines = text.split('\n')
        var i = 0
        while (i < lines.size) {
            val t = lines[i].trim().trimStart('“', '”', '"', '‘', '’', '\'', '>', ' ')
            val fence = when {
                t.startsWith("```") -> "```"
                t.startsWith("~~~") -> "~~~"
                else -> null
            }
            if (fence == null) { i++; continue }
            val label = t.trimStart(fence[0]).trim()
            // A whole block on one line: ```unicorn-plan {...}```
            val sameLineEnd = label.indexOf(fence)
            if (sameLineEnd >= 0) {
                val inner = label.substring(0, sameLineEnd)
                val sp = inner.indexOfFirst { it == ' ' || it == '{' }
                if (sp >= 0) out.add(inner.substring(0, sp).trim() to inner.substring(sp))
                i++
                continue
            }
            val body = StringBuilder()
            var j = i + 1
            var closed = false
            while (j < lines.size) {
                val lt = lines[j].trim().trimStart('>', ' ')
                if (lt.startsWith(fence) && lt.trimStart(fence[0]).trim().trimEnd('“', '”', '"', '\'', '’').isEmpty()) { closed = true; break }
                body.append(lines[j]).append('\n')
                j++
            }
            var lab = label
            var bodyText = body.toString()
            // "```unicorn-plan {" style: JSON starting on the fence line.
            val brace = lab.indexOf('{')
            if (brace >= 0) { bodyText = lab.substring(brace) + "\n" + bodyText; lab = lab.substring(0, brace).trim() }
            out.add(lab to bodyText)
            i = if (closed) j + 1 else j
        }
        return out
    }

    private fun normaliseQuotes(s: String): String =
        s.replace('“', '"').replace('”', '"').replace('„', '"').replace('″', '"')

    /** The candidate text when it parses (as is, or with smart quotes fixed) into an object with "unicorn_plan". */
    private fun planText(candidate: String): String? {
        val trimmed = candidate.trim().trim('“', '”', '‘', '’').trim()
        if (!trimmed.startsWith("{")) return bareObject(trimmed) ?: bareObject(normaliseQuotes(trimmed))
        for (c in listOf(trimmed, normaliseQuotes(trimmed))) {
            val v = ClaudeJson.parseOrNull(c)
            if (v is Map<*, *> && v.containsKey("unicorn_plan")) return c
        }
        return bareObject(trimmed) ?: bareObject(normaliseQuotes(trimmed))
    }

    /** Scans for a '{' that starts a complete object with "unicorn_plan" inside running text. */
    private fun bareObject(text: String): String? {
        var from = 0
        var tries = 0
        while (tries < 400) {
            val i = text.indexOf('{', from)
            if (i < 0) return null
            tries++
            // Only try objects that could hold the key, to keep this fast on long replies.
            val keyAt = text.indexOf("unicorn_plan", i)
            if (keyAt < 0) return null
            try {
                val (v, end) = ClaudeJson.parsePrefix(text, i)
                if (v is Map<*, *> && v.containsKey("unicorn_plan")) return text.substring(i, end)
            } catch (e: ClaudeJsonException) {
            } catch (e: StackOverflowError) {
            }
            from = i + 1
        }
        return null
    }

    private fun str(v: Any?): String = when (v) {
        null -> ""
        is String -> v
        is Long -> v.toString()
        is Double -> if (v == Math.floor(v) && Math.abs(v) < 1e15) v.toLong().toString() else v.toString()
        else -> "" // objects, lists and true/false are never a path, a name or an op
    }

    private fun fromJson(v: Any?, json: String): ClaudePlanParse {
        if (v !is Map<*, *>) return ClaudePlanParse(null, "The plan could not be read.")
        val ver = when (val x = v["unicorn_plan"]) {
            is Long -> x.toInt()
            is Double -> x.toInt()
            is String -> x.trim().toIntOrNull() ?: 1
            is Boolean -> 1
            else -> 1
        }
        if (ver > 1) return ClaudePlanParse(null, "This plan uses a newer format than this version of Unicorn understands.")
        val root = str(v["root"]).trim()
        val summary = str(v["summary"]).trim()
        val questions = (v["questions"] as? List<*>)?.map { str(it).trim() }?.filter { it.isNotEmpty() } ?: emptyList()
        val rawActions = v["actions"]
        val list = when (rawActions) {
            null -> emptyList<Any?>()
            is List<*> -> rawActions
            else -> return ClaudePlanParse(null, "The plan's list of changes could not be read.")
        }
        val actions = ArrayList<PlanAction>()
        for ((i, a) in list.withIndex()) {
            if (a !is Map<*, *>) { actions.add(PlanAction(i, "", "", "", "", "")); continue }
            actions.add(
                PlanAction(
                    index = i,
                    op = str(a["op"]).trim().lowercase(Locale.ROOT),
                    path = str(a["path"] ?: a["from"]),
                    to = str(a["to"]),
                    name = str(a["name"]),
                    tag = str(a["tag"]).trim().lowercase(Locale.ROOT),
                )
            )
        }
        return ClaudePlanParse(ClaudePlanDoc(ver, root, summary, actions, questions, json), null)
    }

    // ------------------------------------------------------------ paths

    /** Normalised relative path, or an error message. Rejects "..", absolute paths, Android/ and the recycle bin. */
    fun normalise(raw: String): Pair<String?, String?> {
        val s = raw.trim()
        if (s.isEmpty()) return null to "No path given"
        if (s.toByteArray(Charsets.UTF_8).size > MAX_PATH_BYTES) return null to "The path is too long"
        if (s.startsWith("/") || s.startsWith("~") || Regex("^[A-Za-z]:[\\\\/]").containsMatchIn(s)) {
            return null to "Uses a full path instead of a path inside the folder"
        }
        badChar(s)?.let { return null to it }
        val parts = ArrayList<String>()
        for (seg in s.split('/')) {
            when (seg) {
                "", "." -> {}
                ".." -> return null to "Tries to reach outside the folder"
                else -> {
                    if (onlyDots(seg)) return null to "Tries to reach outside the folder"
                    if (seg.toByteArray(Charsets.UTF_8).size > 255) return null to "A name in the path is too long"
                    parts.add(seg)
                }
            }
        }
        if (parts.isEmpty()) return null to "Points at the folder itself"
        if (key(parts[0]) == "android") return null to "Android's own folder is off limits"
        if (parts.any { key(it) == TRASH_DIR.lowercase(Locale.ROOT) }) return null to "The recycle bin is off limits"
        return parts.joinToString("/") to null
    }

    /**
     * How a name is matched by the storage: case-insensitive, and FAT/exFAT cards ignore trailing dots and
     * spaces ("Android. " opens "Android").
     */
    private fun key(seg: String): String = seg.trimEnd(' ', '.').lowercase(Locale.ROOT)

    /** A segment made only of dots and spaces ("...", ". .", ".. "), or of dot look-alikes. */
    private fun onlyDots(seg: String): Boolean =
        seg.isNotEmpty() && seg.all { it == '.' || it == ' ' || it in DOT_LOOKALIKES }

    private const val DOT_LOOKALIKES = "\u2024\u2025\u2026\uFE52\uFF0E\u00B7\u2027"
    private const val SLASH_LOOKALIKES = "\\\u2215\u2044\u29F8\uFF0F\u2571\u29F5\uFE68\uFF3C"

    /**
     * A reason when the text holds a character that could hide what really happens: control characters,
     * backslashes and other slash look-alikes, and invisible or direction-changing characters.
     */
    private fun badChar(s: String): String? {
        for (c in s) {
            val code = c.code
            when {
                code < 0x20 || code == 0x7F || code in 0x80..0x9F -> return "The path has an invalid character"
                c in SLASH_LOOKALIKES -> return "Uses a character that looks like a slash"
                code in 0x200B..0x200F || code in 0x202A..0x202E || code in 0x2066..0x2069 || code == 0xFEFF || code == 0x061C ->
                    return "Has hidden characters that change how the name looks"
            }
        }
        return null
    }

    /** A plain reason when the name cannot be used, else null. */
    fun nameProblem(name: String): String? = when {
        name.isBlank() -> "The new name is empty"
        name.contains('/') -> "A name cannot contain /"
        name == "." || name == ".." || onlyDots(name) -> "Not a valid name"
        name.toByteArray(Charsets.UTF_8).size > 255 -> "The name is too long"
        badChar(name) != null -> badChar(name)
        key(name) == TRASH_DIR.lowercase(Locale.ROOT) -> "That name is reserved for the recycle bin"
        else -> null
    }

    fun parentRel(rel: String): String = if (rel.contains('/')) rel.substringBeforeLast('/') else ""
    fun nameRel(rel: String): String = rel.substringAfterLast('/')
    fun joinRel(dir: String, name: String): String = if (dir.isEmpty()) name else "$dir/$name"
    private fun under(path: String, parent: String): Boolean = path == parent || path.startsWith("$parent/")

    /** Absolute path for a relative one inside root. */
    fun abs(root: String, rel: String): String {
        val r = root.trimEnd('/').ifEmpty { "/" }
        return if (rel.isEmpty()) r else if (r == "/") "/$rel" else "$r/$rel"
    }

    /** A plain reason when the root itself is not usable, else null. */
    fun rootProblem(root: String): String? {
        val r = root.trim()
        val segs = r.trimEnd('/').split('/').drop(1)
        return when {
            r.isEmpty() -> "The plan does not say which folder it is for."
            r != root -> "The plan's folder is not valid."
            !r.startsWith("/") -> "The plan's folder is not a full path."
            r.toByteArray(Charsets.UTF_8).size > MAX_PATH_BYTES -> "The plan's folder is not valid."
            segs.any { it.isEmpty() || it == "." || it == ".." || onlyDots(it) } -> "The plan's folder is not valid."
            badChar(r) != null -> "The plan's folder is not valid."
            segs.any { key(it) == TRASH_DIR.lowercase(Locale.ROOT) } -> "The plan points into the recycle bin."
            Regex("/android(/|$)").containsMatchIn(r.lowercase(Locale.ROOT)) && r.contains("/storage/") -> "The plan points into Android's own folder."
            else -> null
        }
    }

    /**
     * rootProblem plus the storage check: the root must be a storage volume (volumeRoot, from
     * Fs.volumeRootOf; null = not in any) or a folder inside one, and not inside that volume's Android/.
     */
    fun rootProblemOn(root: String, volumeRoot: String?): String? {
        rootProblem(root)?.let { return it }
        val r = root.trim().trimEnd('/')
        val vr = volumeRoot?.trimEnd('/')
        if (vr.isNullOrEmpty() || (r != vr && !r.startsWith("$vr/"))) return "The plan's folder is not in your phone's storage."
        if (r == vr) return null
        val first = r.substring(vr.length + 1).substringBefore('/')
        if (key(first) == "android") return "The plan points into Android's own folder."
        if (key(first) == TRASH_DIR.lowercase(Locale.ROOT)) return "The plan points into the recycle bin."
        return null
    }

    /**
     * A reason when a saved undo step must not be acted on (the undo file is outside the plan's checks,
     * so it is checked again): every path stays inside the plan's root; a recycle bin path sits directly
     * in a recycle bin folder on the same storage as the place it goes back to.
     */
    fun journalStepProblem(root: String, kind: String, a: String, b: String): String? {
        val r = root.trim().trimEnd('/')
        if (rootProblem(r.ifEmpty { "/" }) != null || r.isEmpty()) return "The undo record has no valid folder"
        fun inside(p: String): Boolean =
            p.startsWith("$r/") && normalise(p.substring(r.length + 1)).let { it.first == p.substring(r.length + 1) }
        return when (kind) {
            "move" -> if (inside(a) && inside(b)) null else "The undo record points outside the folder"
            "mkdir", "tag" -> if (inside(a)) null else "The undo record points outside the folder"
            "trash" -> {
                val bin = parentRel(a)
                val vol = parentRel(bin)
                val name = nameRel(a)
                when {
                    !inside(b) -> "The undo record points outside the folder"
                    nameRel(bin) != TRASH_DIR || vol.isEmpty() || !a.startsWith("/") -> "The undo record does not point into the recycle bin"
                    name.isEmpty() || name == "." || name == ".." || onlyDots(name) || badChar(name) != null -> "The undo record is not valid"
                    rootProblem(vol) != null || !(b.startsWith("$vol/")) -> "The undo record mixes two storage places"
                    else -> null
                }
            }
            else -> "Unknown kind of undo step"
        }
    }

    // ------------------------------------------------------------ validation and order

    /**
     * Checks every action and returns them in the order they must run: new folders first, then
     * moves and renames (ordered so chains never collide; cycles rejected), tags, recycle bin last.
     * isFolder(rel) says whether a path inside the root is an existing folder (used to tell
     * "move into this folder" from "move to this new path"); a "to" ending in '/' is always a folder.
     */
    fun validate(plan: ClaudePlanDoc, isFolder: (String) -> Boolean = { false }): List<CheckedAction> {
        val mk = ArrayList<CheckedAction>()
        val mv = ArrayList<CheckedAction>()
        val tg = ArrayList<CheckedAction>()
        val tr = ArrayList<CheckedAction>()
        val other = ArrayList<CheckedAction>()
        val newFolders = HashSet<String>()

        fun reject(a: PlanAction, op: PlanOp?, path: String, reason: String) =
            CheckedAction(a.index, op, a.op, path, ok = false, reason = reason)

        // First pass: new folders, so moves can target them.
        for (a in plan.actions) {
            if (a.index >= MAX_ACTIONS || a.op != "mkdir") continue
            val (p, err) = normalise(a.path)
            if (p == null) { mk.add(reject(a, PlanOp.MKDIR, a.path, err ?: "Bad path")); continue }
            val np = nameProblem(nameRel(p))
            if (np != null) { mk.add(reject(a, PlanOp.MKDIR, p, np)); continue }
            if (p in newFolders) { mk.add(reject(a, PlanOp.MKDIR, p, "The same folder is created twice")); continue }
            newFolders.add(p)
            mk.add(CheckedAction(a.index, PlanOp.MKDIR, a.op, p, ok = true))
        }
        val allFolders = HashSet<String>(newFolders)
        for (f in newFolders) { var x = parentRel(f); while (x.isNotEmpty()) { allFolders.add(x); x = parentRel(x) } }

        val sources = HashSet<String>()
        val dests = HashSet<String>()
        for (a in plan.actions) {
            if (a.index >= MAX_ACTIONS) {
                other.add(reject(a, opOf(a.op), a.path, "Too many changes in one plan (the limit is 2,000)"))
                continue
            }
            when (a.op) {
                "mkdir" -> {}
                "move", "rename" -> {
                    val op = if (a.op == "move") PlanOp.MOVE else PlanOp.RENAME
                    val (src, err) = normalise(a.path)
                    if (src == null) { mv.add(reject(a, op, a.path, err ?: "Bad path")); continue }
                    var destDir: String
                    var newName: String
                    if (op == PlanOp.RENAME) {
                        val name = a.name.trim()
                        val np = nameProblem(name)
                        if (np != null) { mv.add(reject(a, op, src, np)); continue }
                        destDir = parentRel(src)
                        newName = name
                    } else {
                        val rawTo = a.to.trim()
                        if (rawTo.isEmpty()) { mv.add(reject(a, op, src, "No destination given")); continue }
                        val folderOnly = rawTo.endsWith("/") || rawTo == "." || rawTo == "./"
                        if (rawTo == "." || rawTo == "./") {
                            // "./" means the root itself.
                            destDir = ""
                            newName = nameRel(src)
                        } else {
                            val (to, terr) = normalise(rawTo)
                            if (to == null) { mv.add(reject(a, op, src, "Destination: " + (terr ?: "bad path").replaceFirstChar { it.lowercase(Locale.ROOT) })); continue }
                            if (folderOnly || to in allFolders || safeIsFolder(isFolder, to)) {
                                destDir = to
                                newName = nameRel(src)
                            } else {
                                destDir = parentRel(to)
                                newName = nameRel(to)
                            }
                        }
                        val np = nameProblem(newName)
                        if (np != null) { mv.add(reject(a, op, src, np)); continue }
                    }
                    val dest = joinRel(destDir, newName)
                    val destErr = normalise(dest).let { if (it.first == dest) null else (it.second ?: "Not a valid destination") }
                    when {
                        destErr != null -> mv.add(reject(a, op, src, "Destination: " + destErr.replaceFirstChar { it.lowercase(Locale.ROOT) }))
                        dest == src -> mv.add(reject(a, op, src, "Already there"))
                        op == PlanOp.MOVE && under(destDir, src) -> mv.add(reject(a, op, src, "Cannot move a folder into itself"))
                        src in sources -> mv.add(reject(a, op, src, "This item is already changed by an earlier step"))
                        dest in dests -> mv.add(reject(a, op, src, "Another change already puts something at $dest"))
                        else -> {
                            sources.add(src)
                            dests.add(dest)
                            mv.add(CheckedAction(a.index, op, a.op, src, dest = dest, destDir = destDir, newName = newName, ok = true))
                        }
                    }
                }
                "tag" -> {
                    val (p, err) = normalise(a.path)
                    if (p == null) { tg.add(reject(a, PlanOp.TAG, a.path, err ?: "Bad path")); continue }
                    val t = when (a.tag) {
                        "none", "", "clear", "remove" -> -1
                        "gray" -> 6
                        else -> TAG_WORDS.indexOf(a.tag)
                    }
                    if (t == -1 && a.tag !in setOf("none", "", "clear", "remove")) { tg.add(reject(a, PlanOp.TAG, p, "Unknown tag colour \"${a.tag}\"")); continue }
                    if (a.tag.isEmpty()) { tg.add(reject(a, PlanOp.TAG, p, "No tag colour given")); continue }
                    tg.add(CheckedAction(a.index, PlanOp.TAG, a.op, p, tag = t, ok = true))
                }
                "trash", "delete", "remove" -> {
                    val (p, err) = normalise(a.path)
                    if (p == null) { tr.add(reject(a, PlanOp.TRASH, a.path, err ?: "Bad path")); continue }
                    tr.add(CheckedAction(a.index, PlanOp.TRASH, a.op, p, ok = true))
                }
                "" -> other.add(reject(a, null, a.path, "This change could not be read"))
                else -> other.add(reject(a, null, a.path, "Unknown kind of change \"${a.op}\""))
            }
        }

        // Duplicate trash / tag targets: keep the first.
        val seenTrash = HashSet<String>()
        val tr2 = tr.map {
            when {
                it.ok && it.path in sources -> it.copy(ok = false, reason = "This item is also moved or renamed by this plan")
                it.ok && dests.any { d -> under(d, it.path) } ->
                    it.copy(ok = false, reason = "Another change in this plan puts something in it, so it is not sent to the recycle bin")
                it.ok && newFolders.any { f -> under(f, it.path) } ->
                    it.copy(ok = false, reason = "A new folder in this plan is made in it, so it is not sent to the recycle bin")
                it.ok && !seenTrash.add(it.path) -> it.copy(ok = false, reason = "Already in this plan")
                else -> it
            }
        }
        val seenTag = HashSet<String>()
        val tg2 = tg.map { if (it.ok && !seenTag.add(it.path)) it.copy(ok = false, reason = "Tagged twice in this plan") else it }

        val mkSorted = mk.filter { it.ok }.sortedWith(compareBy({ it.path.count { c -> c == '/' } }, { it.id })) + mk.filter { !it.ok }
        return mkSorted + orderMoves(mv) + tg2 + tr2 + other
    }

    private fun safeIsFolder(isFolder: (String) -> Boolean, rel: String): Boolean = try { isFolder(rel) } catch (t: Throwable) { false }

    private fun opOf(op: String): PlanOp? = when (op) {
        "mkdir" -> PlanOp.MKDIR
        "move" -> PlanOp.MOVE
        "rename" -> PlanOp.RENAME
        "tag" -> PlanOp.TAG
        "trash", "delete", "remove" -> PlanOp.TRASH
        else -> null
    }

    /**
     * Orders moves and renames so none trips over another:
     *  - one that vacates a path runs before the one that lands there (a->b, b->c: b->c first),
     *  - one acting on an item inside a folder runs before the folder itself moves,
     *  - one landing inside a folder that moves runs before that folder moves.
     * Actions caught in a cycle are rejected.
     */
    private fun orderMoves(all: List<CheckedAction>): List<CheckedAction> {
        val ok = all.filter { it.ok }
        val bad = all.filter { !it.ok }
        val n = ok.size
        if (n == 0) return bad
        val after = Array(n) { ArrayList<Int>() } // edges i -> j: i must run before j
        val indeg = IntArray(n)
        val bySource = HashMap<String, Int>()
        for ((i, a) in ok.withIndex()) bySource[a.path] = i
        fun edge(i: Int, j: Int) { if (i != j) { after[i].add(j); indeg[j]++ } }
        for ((j, a) in ok.withIndex()) {
            // Whoever currently sits at a.dest must leave first.
            bySource[a.dest]?.let { i -> edge(i, j) }
        }
        // Nested sources and destinations inside moving folders.
        val sortedSources = ok.indices.sortedBy { ok[it].path }
        for (i in ok.indices) {
            val a = ok[i]
            for (q in sortedSources) {
                if (q == i) continue
                val b = ok[q]
                if (a.path != b.path && under(a.path, b.path)) edge(i, q)      // inner item first
                if (under(a.destDir, b.path) && a.dest != b.path) edge(i, q)   // land inside, then folder moves
            }
        }
        val queue = java.util.PriorityQueue<Int>(compareBy { ok[it].id })
        for (i in 0 until n) if (indeg[i] == 0) queue.add(i)
        val order = ArrayList<CheckedAction>()
        val done = BooleanArray(n)
        while (queue.isNotEmpty()) {
            val i = queue.poll()
            done[i] = true
            order.add(ok[i])
            for (j in after[i]) { indeg[j]--; if (indeg[j] == 0) queue.add(j) }
        }
        val cyc = (0 until n).filter { !done[it] }.map { ok[it].copy(ok = false, reason = "These changes go round in a circle, so none of them can be done safely") }
        return order + cyc.sortedBy { it.id } + bad
    }

    // ------------------------------------------------------------ the file map text

    /** One line of the file map. Fields are separated by " | " and the path is always last. */
    fun mapLine(marker: Char, rel: String, size: String, date: String, withDetails: Boolean): String =
        if (withDetails) "$marker | $size | $date | $rel" else "$marker | $rel"

    /** Instructions addressed to the assistant, with the exact reply format and an example. */
    fun instructions(root: String, note: String, withDetails: Boolean): String {
        val sb = StringBuilder()
        sb.append("## For the assistant\n\n")
        sb.append("This is a map of a folder on my Android phone, made by the file manager Unicorn Explorer. ")
        sb.append("Please help me organise it. Unicorn cannot read your reply by itself: I will copy your reply back into the app, ")
        sb.append("which shows me every change and only does what I approve.\n\n")
        sb.append("Folder (the root): `").append(root).append("`\n\n")
        val n = note.trim()
        if (n.isNotEmpty()) sb.append("What I want: ").append(n).append("\n\n")
        else sb.append("What I want: suggest a tidy, sensible arrangement.\n\n")
        sb.append("How to read the map: one line per item, paths relative to the root. ")
        if (withDetails) sb.append("Each line is `type | size | modified (yyyy-MM-dd) | path`. ")
        else sb.append("Each line is `type | path`. ")
        sb.append("Type `D` is a folder, `F` is a file, `S` is a folder that was summarised instead of listed ")
        sb.append("(its size and the number and kind of files inside are given; its contents are not listed, so do not act on items inside it). ")
        sb.append("A line starting with `  text:` under a file is the beginning of that file's contents.\n\n")
        sb.append("### Reply format (important)\n\n")
        sb.append("Reply with a short explanation if you like, then ONE fenced code block labelled `unicorn-plan` containing JSON only, like this:\n\n")
        sb.append("```unicorn-plan\n").append(exampleJson(root)).append("\n```\n\n")
        sb.append("Rules:\n")
        sb.append("- Use only paths that appear in the map, relative to the root. Never invent files.\n")
        sb.append("- Always name an item by its path in the map, even when an earlier change moves or renames it.\n")
        sb.append("- Never use absolute paths or `..`. Do not touch `Android/` or `").append(TRASH_DIR).append("`.\n")
        sb.append("- Kinds of change (\"op\"): `mkdir` {path}, `move` {from, to}, `rename` {path, name}, ")
        sb.append("`tag` {path, tag: red|orange|yellow|green|blue|purple|grey|none}, `trash` {path} (goes to the recycle bin).\n")
        sb.append("- For `move`, \"to\" is a folder (end it with `/`) or a full new path including the new name.\n")
        sb.append("- Create folders with `mkdir` before moving things into them. A `rename` name has no `/`.\n")
        sb.append("- Prefer moves and new folders over deleting. Only use `trash` for things that are clearly junk.\n")
        sb.append("- Put anything you are unsure about in \"questions\" instead of acting on it.\n")
        sb.append("- At most 2,000 changes. Keep \"root\" exactly as given above.\n")
        return sb.toString()
    }

    fun exampleJson(root: String): String =
        "{\n" +
            "  \"unicorn_plan\": 1,\n" +
            "  \"root\": " + ClaudeJson.quote(root) + ",\n" +
            "  \"summary\": \"Sort photos by year and put PDFs in Documents.\",\n" +
            "  \"actions\": [\n" +
            "    {\"op\": \"mkdir\", \"path\": \"Photos/2023\"},\n" +
            "    {\"op\": \"move\", \"from\": \"IMG_0001.jpg\", \"to\": \"Photos/2023/\"},\n" +
            "    {\"op\": \"rename\", \"path\": \"scan1.pdf\", \"name\": \"Passport scan.pdf\"},\n" +
            "    {\"op\": \"tag\", \"path\": \"scan1.pdf\", \"tag\": \"red\"},\n" +
            "    {\"op\": \"trash\", \"path\": \"old.tmp\"}\n" +
            "  ],\n" +
            "  \"questions\": [\"Should the screenshots be kept?\"]\n" +
            "}"
}
