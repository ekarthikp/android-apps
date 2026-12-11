package com.ekarthikp.taipeitalk.core

/** Character -> readings in numbered pinyin ("zhong1"), loaded from assets/hanzi.txt. */
class HanziDict(private val map: HashMap<Char, Array<String>>) {
    fun readings(c: Char): Array<String>? = map[c]
    fun first(c: Char): String? = map[c]?.firstOrNull()
    val size: Int get() = map.size

    companion object {
        fun parse(lines: Sequence<String>): HanziDict {
            val m = HashMap<Char, Array<String>>(32000)
            for (line in lines) {
                if (line.length < 3 || line[1] != ':') continue
                m[line[0]] = line.substring(2).trim().split(',').toTypedArray()
            }
            return HanziDict(m)
        }
    }
}

/** status: 0 = good, 1 = close (tone or accent), 2 = missed / wrong. */
data class SylMark(val text: String, val status: Int)

data class SpeechScore(
    val score: Float,
    val marks: List<SylMark>,
    val heard: String,
    val heardPinyin: String,
    val byPattern: Boolean,
    val option: Int,
) {
    val passed: Boolean get() = score >= SpeechScorer.PASS
}

object SpeechScorer {
    const val PASS = 0.75f
    private const val DEL = 1f
    private const val INS = 0.25f
    private const val DIGITS = "零一二三四五六七八九"

    private class Exp(val text: String, val han: Boolean, val numbered: String?, val display: String)
    private class Rec(val text: String, val han: Boolean)

    private fun expectedUnits(phrase: Phrase): List<Exp> {
        val out = ArrayList<Exp>()
        for (t in phrase.tokens) {
            if (t.isPunct) continue
            if (t.isLatin) {
                out += Exp(t.chars.lowercase().filter { it.isLetterOrDigit() }, false, null, t.chars)
                continue
            }
            val syls = t.syllables
            var k = 0
            for (c in t.chars) {
                if (!Pinyin.isHan(c)) continue
                val s = syls.getOrNull(k++) ?: ""
                out += Exp(c.toString(), true, Pinyin.split(s).numbered, s)
            }
        }
        return out
    }

    private fun recognizedUnits(text: String): List<Rec> {
        val out = ArrayList<Rec>()
        val latin = StringBuilder()
        fun flush() {
            if (latin.isNotEmpty()) {
                out += Rec(latin.toString().lowercase(), false)
                latin.clear()
            }
        }
        for (c in text) {
            when {
                Pinyin.isHan(c) -> { flush(); out += Rec(c.toString(), true) }
                c.isLetterOrDigit() && c.code < 0x2000 -> latin.append(c)
                c == '-' && latin.isNotEmpty() -> Unit
                else -> flush()
            }
        }
        flush()
        return out
    }

    /** zh/ch/sh -> z/c/s and -ng -> -n: how Taiwan accents often sound. */
    private fun loose(base: String): String {
        var b = base
        if (b.startsWith("zh") || b.startsWith("ch") || b.startsWith("sh")) b = b[0] + b.substring(2)
        if (b.endsWith("ng") && b.length > 2) b = b.dropLast(1)
        return b
    }

    private fun sub(e: Exp, r: Rec, dict: HanziDict?): Pair<Float, Int> {
        if (!e.han || !r.han) return if (e.text == r.text) 0f to 0 else 1f to 2
        if (e.text == r.text) return 0f to 0
        val exp = e.numbered ?: return 1f to 2
        val rs = dict?.readings(r.text[0]) ?: return 1f to 2
        val expBase = exp.dropLast(1)
        val expTone = exp.last()
        var best: Pair<Float, Int> = 1f to 2
        for (rd in rs) {
            if (rd == exp) return 0f to 0
            val b = rd.dropLast(1)
            val t = rd.last()
            val cand: Pair<Float, Int> = when {
                b == expBase && (expTone == '5' || t == '5') -> 0.1f to 0
                b == expBase -> 0.4f to 1
                loose(b) == loose(expBase) && t == expTone -> 0.3f to 1
                loose(b) == loose(expBase) -> 0.6f to 1
                else -> 1f to 2
            }
            if (cand.first < best.first) best = cand
        }
        return best
    }

    private fun align(exp: List<Exp>, rec: List<Rec>, dict: HanziDict?): Pair<Float, IntArray> {
        val n = exp.size
        val m = rec.size
        val dp = Array(n + 1) { FloatArray(m + 1) }
        val op = Array(n + 1) { IntArray(m + 1) }
        val st = Array(n + 1) { IntArray(m + 1) }
        for (i in 1..n) { dp[i][0] = i * DEL; op[i][0] = 1 }
        for (j in 1..m) { dp[0][j] = j * INS; op[0][j] = 2 }
        for (i in 1..n) for (j in 1..m) {
            val (c, s) = sub(exp[i - 1], rec[j - 1], dict)
            var best = dp[i - 1][j - 1] + c
            var o = 0
            val d = dp[i - 1][j] + DEL
            if (d < best) { best = d; o = 1 }
            val ins = dp[i][j - 1] + INS
            if (ins < best) { best = ins; o = 2 }
            dp[i][j] = best
            op[i][j] = o
            st[i][j] = if (o == 0) s else 2
        }
        val status = IntArray(n) { 2 }
        var i = n
        var j = m
        while (i > 0 || j > 0) {
            val o = if (i == 0) 2 else if (j == 0) 1 else op[i][j]
            when (o) {
                0 -> { status[i - 1] = st[i][j]; i--; j-- }
                1 -> { status[i - 1] = 2; i-- }
                else -> j--
            }
        }
        return dp[n][m] to status
    }

    fun toChinese(n: Long): String {
        if (n == 0L) return "零"
        if (n >= 100_000_000L) return n.toString().map { DIGITS[it - '0'] }.joinToString("")
        val wan = n / 10000
        val rest = (n % 10000).toInt()
        val sb = StringBuilder()
        if (wan > 0) {
            sb.append(under10000(wan.toInt(), true))
            sb.append('萬')
        }
        if (rest > 0) {
            if (wan > 0 && rest < 1000) sb.append('零')
            sb.append(under10000(rest, wan == 0L))
        }
        return sb.toString()
    }

    private fun under10000(n: Int, leading: Boolean): String {
        val d = intArrayOf(n / 1000, n / 100 % 10, n / 10 % 10, n % 10)
        val units = arrayOf("千", "百", "十", "")
        val sb = StringBuilder()
        var zero = false
        var started = false
        for (i in 0..3) {
            val v = d[i]
            if (v == 0) {
                if (started) zero = true
                continue
            }
            if (zero) { sb.append('零'); zero = false }
            if (i == 2 && v == 1 && !started && leading) sb.append('十')
            else { sb.append(DIGITS[v]); sb.append(units[i]) }
            started = true
        }
        return sb.toString()
    }

    private fun liang(chinese: String): String = when {
        chinese == "二" -> "兩"
        chinese.startsWith("二百") || chinese.startsWith("二千") || chinese.startsWith("二萬") -> "兩" + chinese.substring(1)
        else -> chinese
    }

    /** Recognisers often write numbers as digits. Try the ways they can be read. */
    fun numberVariants(text: String): List<String> {
        if (text.none { it in '0'..'9' }) return listOf(text)
        val re = Regex("[0-9]+")
        fun read(s: String): String = if (s.length > 1 && s.startsWith("0")) s.map { DIGITS[it - '0'] }.joinToString("")
        else s.toLongOrNull()?.let { toChinese(it) } ?: s.map { DIGITS[it - '0'] }.joinToString("")
        val standard = re.replace(text) { read(it.value) }
        val withLiang = re.replace(text) { liang(read(it.value)) }
        val digits = re.replace(text) { m -> m.value.map { DIGITS[it - '0'] }.joinToString("") }
        return listOf(standard, withLiang, digits).distinct()
    }

    fun pinyinOf(text: String, dict: HanziDict?): String {
        val parts = ArrayList<String>()
        val latin = StringBuilder()
        for (c in text) {
            if (Pinyin.isHan(c)) {
                if (latin.isNotEmpty()) { parts += latin.toString(); latin.clear() }
                parts += dict?.first(c)?.let { Pinyin.fromNumbered(it) } ?: c.toString()
            } else if (c.isLetterOrDigit()) latin.append(c)
            else if (latin.isNotEmpty()) { parts += latin.toString(); latin.clear() }
        }
        if (latin.isNotEmpty()) parts += latin.toString()
        return parts.joinToString(" ")
    }

    private fun patternMatches(pattern: String, compact: String): Boolean {
        val sb = StringBuilder()
        for (c in pattern.lowercase()) {
            if (c == '*') sb.append(".*") else if (c.isLetterOrDigit() || Pinyin.isHan(c)) sb.append(Regex.escape(c.toString()))
        }
        return try { Regex(sb.toString()).matches(compact) } catch (_: Exception) { false }
    }

    /**
     * Score what the recogniser heard against the expected phrase(s).
     * [alternatives] are the recogniser's n-best results. [accept] holds wildcard patterns like "我是*人".
     */
    fun score(options: List<Phrase>, accept: List<String>, alternatives: List<String>, dict: HanziDict?): SpeechScore {
        val alts = alternatives.map { it.trim() }.filter { it.isNotEmpty() }.take(5)
        val firstExp = options.firstOrNull()?.let { expectedUnits(it) }.orEmpty()
        if (alts.isEmpty()) return SpeechScore(0f, firstExp.map { SylMark(it.display, 2) }, "", "", false, 0)
        var best: SpeechScore? = null
        var pattern: SpeechScore? = null
        for (raw in alts) {
            for (variant in numberVariants(raw)) {
                val rec = recognizedUnits(variant)
                options.forEachIndexed { oi, ph ->
                    val exp = expectedUnits(ph)
                    if (exp.isEmpty()) return@forEachIndexed
                    val (cost, status) = align(exp, rec, dict)
                    val sc = (1f - cost / exp.size).coerceIn(0f, 1f)
                    val cur = best
                    if (cur == null || sc > cur.score) {
                        best = SpeechScore(sc, exp.mapIndexed { k, e -> SylMark(e.display, status[k]) }, raw, pinyinOf(variant, dict), false, oi)
                    }
                }
                if (pattern == null && accept.isNotEmpty()) {
                    val compact = rec.joinToString("") { it.text }
                    if (accept.any { patternMatches(it, compact) }) {
                        pattern = SpeechScore(0.9f, emptyList(), raw, pinyinOf(variant, dict), true, -1)
                    }
                }
            }
        }
        val b = best ?: SpeechScore(0f, firstExp.map { SylMark(it.display, 2) }, alts.first(), pinyinOf(alts.first(), dict), false, 0)
        val p = pattern
        return if (b.score < PASS && p != null) p else b
    }
}
