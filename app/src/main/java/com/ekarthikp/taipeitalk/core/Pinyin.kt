package com.ekarthikp.taipeitalk.core

/** Pinyin helpers: tones, tone marks, joining syllables into words, tone sandhi. */
object Pinyin {
    data class Syl(val base: String, val tone: Int) {
        val numbered: String get() = base.replace('ü', 'v') + tone
    }

    private val MARKS: Map<Char, Pair<Char, Int>> = buildMap {
        val rows = listOf(
            'a' to "āáǎà", 'e' to "ēéěè", 'i' to "īíǐì", 'o' to "ōóǒò", 'u' to "ūúǔù", 'ü' to "ǖǘǚǜ",
        )
        for ((base, marks) in rows) marks.forEachIndexed { idx, c -> put(c, base to idx + 1) }
        put('ń', 'n' to 2); put('ň', 'n' to 3); put('ǹ', 'n' to 4)
    }

    private val MARK_TABLE: Map<Char, String> = mapOf(
        'a' to "āáǎà", 'e' to "ēéěè", 'i' to "īíǐì", 'o' to "ōóǒò", 'u' to "ūúǔù", 'ü' to "ǖǘǚǜ",
    )

    fun isHan(c: Char): Boolean {
        val cp = c.code
        return cp in 0x3400..0x9FFF || cp in 0xF900..0xFAFF
    }

    /** "zhōng" -> Syl("zhong", 1); "ma" -> Syl("ma", 5). Accepts numbered "zhong1" too. */
    fun split(s: String): Syl {
        val lower = s.lowercase()
        val last = lower.lastOrNull()
        if (last != null && last in '1'..'5') {
            return Syl(lower.dropLast(1).replace('v', 'ü'), last - '0')
        }
        var tone = 5
        val sb = StringBuilder()
        for (c in lower) {
            val m = MARKS[c]
            if (m != null) {
                sb.append(m.first)
                tone = m.second
            } else sb.append(c)
        }
        return Syl(sb.toString(), tone)
    }

    fun tone(s: String): Int = split(s).tone

    /** Put a tone mark on a toneless syllable. Tone 5 (neutral) gets no mark. */
    fun mark(base: String, tone: Int): String {
        val b = base.replace('v', 'ü')
        if (tone !in 1..4) return b
        val idx = when {
            b.contains('a') -> b.indexOf('a')
            b.contains('e') -> b.indexOf('e')
            b.contains("ou") -> b.indexOf('o')
            else -> b.indexOfLast { it in "iouü" }
        }
        if (idx < 0) return b
        val marks = MARK_TABLE[b[idx]] ?: return b
        return b.substring(0, idx) + marks[tone - 1] + b.substring(idx + 1)
    }

    fun withTone(syllable: String, tone: Int): String = mark(split(syllable).base, tone)

    /** "zhong1" -> "zhōng" */
    fun fromNumbered(n: String): String {
        val s = split(n)
        return mark(s.base, s.tone)
    }

    /** Join the syllables of one word: ["xī", "ān"] -> "xī'ān". */
    fun joinWord(syllables: List<String>): String {
        val sb = StringBuilder()
        syllables.forEachIndexed { i, syl ->
            if (i > 0) {
                val first = split(syl).base.firstOrNull()
                if (first == 'a' || first == 'e' || first == 'o') sb.append('\'')
            }
            sb.append(syl)
        }
        return sb.toString()
    }

    /**
     * Surface tones heard in speech. Applies the 3-3 rule (a 3rd tone before another 3rd tone
     * is said as a 2nd tone). 一 and 不 changes are already written into the course pinyin.
     */
    fun surfaceTones(tones: List<Int>): List<Int> {
        val out = tones.toMutableList()
        var i = out.size - 2
        while (i >= 0) {
            if (tones[i] == 3 && tones[i + 1] == 3) out[i] = 2
            i--
        }
        return out
    }

    fun hasThirdToneSandhi(tones: List<Int>): Boolean =
        tones.zipWithNext().any { (a, b) -> a == 3 && b == 3 }

    val TONE_NAMES = listOf("", "1st · high", "2nd · rising", "3rd · low", "4th · falling", "neutral")
}
