package com.karthik.unicorn

import java.text.Normalizer
import java.util.Calendar
import java.util.Locale

/**
 * Turns what people type into a search: "videos over 500mb", "pdf last week", "invoice 2024", "photos from june".
 * Plain words match file names in any order. Pure Kotlin; tested by SmartQueryTest.
 */
class SmartQuery(
    val words: List<String>,
    val kinds: Set<FileKind>,
    /** Words that named a kind; a file whose name contains one also counts ("my video.txt"). */
    val kindWords: List<String>,
    val exts: Set<String>,
    val minSize: Long,
    val maxSize: Long,
    val since: Long,
    val until: Long,
    /** What was understood, for the chips under the search box. */
    val understood: List<String>,
) {
    val isEmpty: Boolean
        get() = words.isEmpty() && kinds.isEmpty() && exts.isEmpty() && minSize <= 0 && maxSize == Long.MAX_VALUE && since <= 0 && until == Long.MAX_VALUE

    /** The longest plain word, for engines that can only look for one. */
    val anchor: String get() = words.maxByOrNull { it.length } ?: ""

    fun matches(i: FileItem): Boolean = matchesMeta(i) && words.all { flat(i.name).contains(it) }

    /** Everything except the plain words. */
    fun matchesMeta(i: FileItem): Boolean {
        if (exts.isNotEmpty() && (i.isDir || i.ext !in exts)) return false
        if (kinds.isNotEmpty() && i.kind !in kinds) {
            val n = flat(i.name)
            if (kindWords.none { n.contains(it) }) return false
        }
        if (minSize > 0 && (i.isDir || i.size < minSize)) return false
        if (maxSize != Long.MAX_VALUE && (i.isDir || i.size > maxSize)) return false
        if (since > 0 && i.modified < since) return false
        if (until != Long.MAX_VALUE && i.modified >= until) return false
        return true
    }

    /** Best first: name starts with the word, then a word inside starts with it, then the rest; newer first. */
    fun rank(items: List<FileItem>): List<FileItem> {
        val w = words.firstOrNull() ?: return items.sortedByDescending { it.modified }
        fun score(i: FileItem): Int {
            val n = flat(i.name)
            return when {
                n == w || n.substringBeforeLast('.') == w -> 0
                n.startsWith(w) -> 1
                Regex("[^\\p{L}\\p{N}]" + Regex.escape(w)).containsMatchIn(n) -> 2
                else -> 3
            }
        }
        return items.map { Triple(score(it), it.modified, it) }.sortedWith(compareBy<Triple<Int, Long, FileItem>> { it.first }.thenByDescending { it.second }).map { it.third }
    }

    companion object {
        private val MARKS = Regex("\\p{M}+")

        /** Lower case, accents removed: "Résumé" is found by "resume". */
        fun flat(s: String): String {
            val low = s.lowercase(Locale.ROOT)
            if (low.all { it.code < 128 }) return low
            return MARKS.replace(Normalizer.normalize(low, Normalizer.Form.NFD), "").replace('ł', 'l').replace('ø', 'o')
        }

        private val KIND_WORDS: Map<String, Set<FileKind>> = HashMap<String, Set<FileKind>>().also { m ->
            fun add(k: Set<FileKind>, vararg w: String) { for (x in w) m[x] = k }
            add(setOf(FileKind.IMAGE), "photo", "photos", "picture", "pictures", "image", "images", "pic", "pics")
            add(setOf(FileKind.VIDEO), "video", "videos", "movie", "movies", "clip", "clips")
            add(setOf(FileKind.AUDIO), "song", "songs", "music", "audio")
            add(setOf(FileKind.PDF), "pdf", "pdfs")
            add(setOf(FileKind.DOC, FileKind.PDF), "document", "documents", "docs")
            add(setOf(FileKind.DOC), "doc", "word")
            add(setOf(FileKind.SHEET), "spreadsheet", "spreadsheets", "excel", "sheet", "sheets")
            add(setOf(FileKind.SLIDE), "slides", "presentation", "presentations", "powerpoint")
            add(setOf(FileKind.TEXT), "text", "texts")
            add(setOf(FileKind.CODE), "code")
            add(setOf(FileKind.APK), "apk", "apks", "installer", "installers")
            add(setOf(FileKind.ARCHIVE), "zip", "zips", "archive", "archives", "rar")
            add(setOf(FileKind.FOLDER), "folder", "folders")
        }

        /** Filler that carries no meaning once something else was understood. */
        private val FILLER = setOf("from", "in", "the", "of", "with", "files", "file", "all", "my", "show", "find", "than", "me", "on", "that", "are", "and", "a", "larger")

        private val MONTHS = listOf("january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december")
        private val SIZE = Regex("^(\\d+(?:\\.\\d+)?)(b|kb|k|mb|m|gb|g|tb|t)$")
        private val OVER = setOf("over", "above", ">", "bigger", "larger", "more")
        private val UNDER = setOf("under", "below", "<", "smaller", "less")

        private fun bytes(num: Double, unit: String): Long = (num * when (unit[0]) {
            'k' -> 1024.0
            'm' -> 1048576.0
            'g' -> 1073741824.0
            't' -> 1099511627776.0
            else -> 1.0
        }).toLong()

        fun parse(text: String, now: Long = System.currentTimeMillis()): SmartQuery {
            val raw = Regex("\"([^\"]+)\"|(\\S+)").findAll(text.trim()).map { m ->
                if (m.groupValues[1].isNotEmpty()) "\"" + m.groupValues[1] else m.groupValues[2]
            }.toList()
            val words = ArrayList<String>()
            val kinds = LinkedHashSet<FileKind>()
            val kindWords = ArrayList<String>()
            val exts = LinkedHashSet<String>()
            val told = ArrayList<String>()
            var min = 0L
            var max = Long.MAX_VALUE
            var since = 0L
            var until = Long.MAX_VALUE

            fun day(offset: Int): Long {
                val c = Calendar.getInstance()
                c.timeInMillis = now
                for (f in intArrayOf(Calendar.HOUR_OF_DAY, Calendar.MINUTE, Calendar.SECOND, Calendar.MILLISECOND)) c.set(f, 0)
                c.add(Calendar.DAY_OF_MONTH, offset)
                return c.timeInMillis
            }
            fun monthStart(year: Int, month: Int): Long {
                val c = Calendar.getInstance()
                c.clear()
                c.set(year, month, 1)
                return c.timeInMillis
            }
            val cal = Calendar.getInstance()
            cal.timeInMillis = now
            val year = cal.get(Calendar.YEAR)
            val month = cal.get(Calendar.MONTH)
            val weekStart = -((cal.get(Calendar.DAY_OF_WEEK) - cal.firstDayOfWeek + 7) % 7)

            var i = 0
            while (i < raw.size) {
                val t = raw[i]
                if (t.startsWith("\"")) { words.add(flat(t.substring(1))); i++; continue }
                val w = flat(t).trim(',', ';')
                val next = raw.getOrNull(i + 1)?.let { flat(it).trim(',', ';') }
                val after = raw.getOrNull(i + 2)?.let { flat(it).trim(',', ';') }

                // sizes: ">100mb", "over 1gb", "bigger than 50 mb", "500mb"
                var j = i
                var dir = 0
                var core = w
                if (w.startsWith(">") || w.startsWith("<")) {
                    dir = if (w[0] == '>') 1 else -1
                    core = w.substring(1).trimStart('=')
                    if (core.isEmpty()) { j++; core = raw.getOrNull(j)?.let { flat(it) } ?: "" }
                } else if (w in OVER || w in UNDER) {
                    dir = if (w in OVER) 1 else -1
                    j++
                    if (raw.getOrNull(j)?.let { flat(it) } == "than") j++
                    core = raw.getOrNull(j)?.let { flat(it) } ?: ""
                }
                if (dir != 0) {
                    var m = SIZE.find(core)
                    if (m == null && core.toDoubleOrNull() != null) {
                        val u = raw.getOrNull(j + 1)?.let { flat(it) } ?: ""
                        m = SIZE.find(core + u)
                        if (m != null) j++
                    }
                    if (m != null) {
                        val b = bytes(m.groupValues[1].toDouble(), m.groupValues[2])
                        if (dir > 0) { min = b; told.add("Over " + formatSize(b)) } else { max = b; told.add("Under " + formatSize(b)) }
                        i = j + 1
                        continue
                    }
                }
                when (w) {
                    "big", "large" -> { min = 100L * 1048576; told.add("Over 100 MB"); i++; continue }
                    "huge" -> { min = 1073741824L; told.add("Over 1 GB"); i++; continue }
                }

                // dates
                if (w == "today") { since = day(0); told.add("Today"); i++; continue }
                if (w == "yesterday") { since = day(-1); until = day(0); told.add("Yesterday"); i++; continue }
                if ((w == "this" || w == "last" || w == "past") && next != null) {
                    val n = next.toIntOrNull()
                    if (n != null && n in 1..999 && after != null) {
                        val days = when (after.trimEnd('s')) { "day" -> n; "week" -> n * 7; "month" -> n * 30; "year" -> n * 365; else -> 0 }
                        if (days > 0) { since = day(-days); told.add("Last $n $after"); i += 3; continue }
                    }
                    val hit = when (next) {
                        "week" -> { if (w == "this") { since = day(weekStart) } else { since = day(weekStart - 7); until = day(weekStart) }; true }
                        "month" -> {
                            if (w == "this") since = monthStart(year, month) else { since = monthStart(year, month - 1); until = monthStart(year, month) }
                            true
                        }
                        "year" -> { if (w == "this") since = monthStart(year, 0) else { since = monthStart(year - 1, 0); until = monthStart(year, 0) }; true }
                        else -> false
                    }
                    if (hit) { told.add((if (w == "this") "This " else "Last ") + next); i += 2; continue }
                }
                val mi = if (w.length >= 3) MONTHS.indexOfFirst { it == w || (w.length == 3 && it.startsWith(w)) } else -1
                // "may" and "mar" are also ordinary words: only a date when something says so.
                val said = raw.getOrNull(i - 1)?.let { flat(it) } in setOf("from", "in") || next?.toIntOrNull() in 1990..2100
                if (mi >= 0 && (said || w !in setOf("may", "mar", "march", "jan"))) {
                    val y = next?.toIntOrNull()?.takeIf { it in 1990..2100 }
                    val yy = y ?: if (mi > month) year - 1 else year
                    since = monthStart(yy, mi)
                    until = monthStart(yy, mi + 1)
                    told.add(MONTHS[mi].replaceFirstChar { it.uppercase() } + " " + yy)
                    i += if (y != null) 2 else 1
                    continue
                }
                val yr = w.toIntOrNull()
                if (yr != null && yr in 1990..2100 && raw.getOrNull(i - 1)?.let { flat(it) } in setOf("from", "in")) {
                    since = monthStart(yr, 0)
                    until = monthStart(yr + 1, 0)
                    told.add("$yr")
                    i++
                    continue
                }

                // types
                if (w.length in 2..8 && (w.startsWith(".") || w.startsWith("*."))) {
                    val e = w.removePrefix("*").removePrefix(".")
                    if (e.isNotEmpty() && e.all { it.isLetterOrDigit() }) { exts.add(e); told.add(".$e"); i++; continue }
                }
                if (w == "screenshot" || w == "screenshots") { kinds.add(FileKind.IMAGE); words.add("screenshot"); told.add("Screenshots"); i++; continue }
                val k = KIND_WORDS[w]
                if (k != null) {
                    kinds.addAll(k)
                    kindWords.add(w)
                    told.add(k.first().label)
                    i++
                    continue
                }
                words.add(w)
                i++
            }
            // "photos from june": drop the filler, but keep it when it is all there is ("the who").
            val meaningful = words.filter { it !in FILLER }
            val kept = if (told.isNotEmpty() || meaningful.isNotEmpty()) meaningful else words
            return SmartQuery(kept, kinds, kindWords, exts, min, max, since, until, told.distinct())
        }
    }
}
