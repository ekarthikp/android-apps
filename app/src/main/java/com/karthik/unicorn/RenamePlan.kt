package com.karthik.unicorn

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Pure Kotlin (no android imports): the batch rename engine. Tested by tools/tests/RenamePlanTest.kt.

/** One item to rename. `dir` is its folder (only used to group clash checks), `parentName` feeds {parent}. */
data class RenameSource(
    val name: String,
    val isDir: Boolean,
    val modified: Long,
    val dir: String = "",
    val parentName: String = "",
)

enum class RenameMode(val label: String) {
    PATTERN("Pattern"), REPLACE("Find and replace"), CASE("Change case"), AFFIX("Prefix / suffix")
}

enum class CaseStyle(val label: String) { LOWER("lower"), UPPER("UPPER"), TITLE("Title"), SENTENCE("Sentence") }

data class RenameRule(
    val mode: RenameMode = RenameMode.PATTERN,
    /** Pattern tokens: {name} {ext} {n} {n:3} {date} {parent}. */
    val pattern: String = "{name}",
    val start: Int = 1,
    val step: Int = 1,
    val find: String = "",
    val replace: String = "",
    val regex: Boolean = false,
    val ignoreCase: Boolean = false,
    /** Find and replace also looks inside the extension. */
    val includeExt: Boolean = false,
    val case: CaseStyle = CaseStyle.LOWER,
    val prefix: String = "",
    val suffix: String = "",
)

/** One preview line. problem != null means the plan cannot be applied. */
data class RenameRow(val index: Int, val oldName: String, val newName: String, val problem: String?) {
    val changed: Boolean get() = oldName != newName
}

object RenamePlan {
    private val TOKEN = Regex("\\{(name|ext|n|n:(\\d{1,2})|date|parent)\\}")
    private val PATTERN_EXT = Regex("\\.[A-Za-z0-9]{1,10}$")

    /** Base name and extension (with the dot). Folders keep the whole name as base. */
    fun split(name: String, isDir: Boolean): Pair<String, String> {
        if (isDir) return name to ""
        val i = name.lastIndexOf('.')
        return if (i <= 0 || i == name.length - 1) name to "" else name.substring(0, i) to name.substring(i)
    }

    /** True when the pattern decides the extension itself: it has {ext} or ends with a literal ".ext". */
    fun patternSetsExt(pattern: String): Boolean =
        pattern.contains("{ext}") || PATTERN_EXT.containsMatchIn(pattern.replace(TOKEN, "\u0000"))

    fun applyCase(s: String, style: CaseStyle): String = when (style) {
        CaseStyle.LOWER -> s.lowercase(Locale.ROOT)
        CaseStyle.UPPER -> s.uppercase(Locale.ROOT)
        CaseStyle.SENTENCE -> {
            val low = s.lowercase(Locale.ROOT)
            val i = low.indexOfFirst { it.isLetter() }
            if (i < 0) low else low.substring(0, i) + low[i].uppercaseChar() + low.substring(i + 1)
        }
        CaseStyle.TITLE -> {
            val sb = StringBuilder(s.length)
            var startOfWord = true
            for (c in s) {
                if (c.isLetterOrDigit() || c == '\'') {
                    sb.append(if (startOfWord) c.uppercaseChar() else c.lowercaseChar())
                    startOfWord = false
                } else {
                    sb.append(c)
                    startOfWord = true
                }
            }
            sb.toString()
        }
    }

    /** Checks a regex rule; returns an error message or null. */
    fun ruleError(rule: RenameRule): String? {
        if (rule.mode == RenameMode.REPLACE && rule.regex && rule.find.isNotEmpty()) {
            try {
                Regex(rule.find)
            } catch (e: Exception) {
                return "Invalid regular expression"
            }
        }
        if (rule.mode == RenameMode.PATTERN && rule.pattern.isBlank()) return "Enter a pattern"
        return null
    }

    /** The new name for one item, before problems are checked. Throws nothing. */
    fun newName(src: RenameSource, position: Int, rule: RenameRule): String {
        val (base, ext) = split(src.name, src.isDir)
        return when (rule.mode) {
            RenameMode.PATTERN -> {
                val counter = rule.start.toLong() + position.toLong() * rule.step.toLong()
                val extNoDot = ext.removePrefix(".")
                val body = TOKEN.replace(rule.pattern) { m ->
                    val pad = m.groupValues[2]
                    when {
                        m.value == "{name}" -> base
                        m.value == "{ext}" -> extNoDot
                        m.value == "{n}" -> counter.toString()
                        pad.isNotEmpty() -> {
                            val width = pad.toInt()
                            val neg = counter < 0
                            val digits = kotlin.math.abs(counter).toString().padStart(width, '0')
                            if (neg) "-$digits" else digits
                        }
                        m.value == "{date}" -> formatDate(src.modified)
                        m.value == "{parent}" -> src.parentName
                        else -> m.value
                    }
                }
                val cleaned = if (rule.pattern.contains("{ext}") && extNoDot.isEmpty()) body.removeSuffix(".") else body
                if (patternSetsExt(rule.pattern)) cleaned else cleaned + ext
            }
            RenameMode.REPLACE -> {
                if (rule.find.isEmpty()) src.name else {
                    val target = if (rule.includeExt) src.name else base
                    val out = if (rule.regex) {
                        try {
                            val opts = if (rule.ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
                            Regex(rule.find, opts).replace(target, rule.replace)
                        } catch (e: Exception) {
                            target
                        }
                    } else {
                        target.replace(rule.find, rule.replace, rule.ignoreCase)
                    }
                    if (rule.includeExt) out else out + ext
                }
            }
            RenameMode.CASE -> applyCase(base, rule.case) + ext
            RenameMode.AFFIX -> rule.prefix + base + rule.suffix + ext
        }
    }

    private fun formatDate(ms: Long): String = try {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))
    } catch (e: Exception) {
        ""
    }

    private fun key(dir: String, name: String) = dir + "\u0000" + name.lowercase(Locale.ROOT)

    /**
     * Builds the preview. `existing` maps a folder (RenameSource.dir) to the names already in it
     * (it may include the items being renamed; they are ignored). Names are compared ignoring case,
     * because shared storage on Android is case-insensitive.
     */
    fun plan(sources: List<RenameSource>, rule: RenameRule, existing: Map<String, Collection<String>>): List<RenameRow> {
        val err = ruleError(rule)
        val names = sources.mapIndexed { i, s -> newName(s, i, rule) }
        val ownKeys = sources.map { key(it.dir, it.name) }.toSet()
        val counts = HashMap<String, Int>()
        sources.forEachIndexed { i, s -> val k = key(s.dir, names[i]); counts[k] = (counts[k] ?: 0) + 1 }
        val others = HashMap<String, MutableSet<String>>()
        for ((dir, list) in existing) {
            val set = others.getOrPut(dir) { HashSet() }
            for (n in list) {
                val k = key(dir, n)
                if (k !in ownKeys) set.add(k)
            }
        }
        // Current names of selected items that are renamed away: taking one of them is fine
        // unless the items swap names (a cycle), which a plain sequence of renames cannot do.
        val changingFrom = HashMap<String, Int>()
        sources.forEachIndexed { i, s -> if (s.name != names[i]) changingFrom[key(s.dir, s.name)] = i }
        val keepKeys = HashSet<String>()
        sources.forEachIndexed { i, s -> if (s.name == names[i]) keepKeys.add(key(s.dir, s.name)) }

        return sources.mapIndexed { i, s ->
            val n = names[i]
            val k = key(s.dir, n)
            val problem = when {
                err != null -> err
                n.isBlank() -> "Empty name"
                n == "." || n == ".." -> "Not a valid name"
                n.contains('/') -> "Contains '/'"
                n.contains('\u0000') -> "Not a valid name"
                n.length > 255 -> "Name is too long"
                (counts[k] ?: 0) > 1 -> "Duplicate name"
                n != s.name && others[s.dir]?.contains(k) == true -> "Already exists in the folder"
                n != s.name && k != key(s.dir, s.name) && k in keepKeys -> "Already exists in the folder"
                n != s.name && inCycle(i, sources, names, changingFrom) -> "Swaps names with another item"
                else -> null
            }
            RenameRow(i, s.name, n, problem)
        }
    }

    /** Same folder for everything (tests, single-folder selections). */
    fun plan(sources: List<RenameSource>, rule: RenameRule, existing: Collection<String>): List<RenameRow> {
        val dirs = sources.map { it.dir }.toSet()
        return plan(sources, rule, dirs.associateWith { existing })
    }

    private fun inCycle(start: Int, sources: List<RenameSource>, names: List<String>, changingFrom: Map<String, Int>): Boolean {
        var cur = start
        val seen = HashSet<Int>()
        while (true) {
            if (!seen.add(cur)) return false
            val target = key(sources[cur].dir, names[cur])
            if (target == key(sources[cur].dir, sources[cur].name)) return false
            val next = changingFrom[target] ?: return false
            if (next == start) return true
            cur = next
        }
    }

    /**
     * Order in which the changed rows must be applied so that a row taking another selected item's
     * old name runs after that item has moved away. Only call on a plan without problems.
     */
    fun applyOrder(sources: List<RenameSource>, rows: List<RenameRow>): List<Int> {
        val changed = rows.filter { it.changed && it.problem == null }.map { it.index }
        val fromKey = HashMap<String, Int>()
        for (i in changed) fromKey[key(sources[i].dir, sources[i].name)] = i
        val done = HashSet<Int>()
        val out = ArrayList<Int>()
        fun visit(i: Int, depth: Int) {
            if (i in done || depth > changed.size) return
            val blocker = fromKey[key(sources[i].dir, rows[i].newName)]
            if (blocker != null && blocker != i) visit(blocker, depth + 1)
            if (done.add(i)) out.add(i)
        }
        for (i in changed) visit(i, 0)
        return out
    }
}
