package com.karthik.unicorn

/** Finds words inside documents. Blocking. */
object InsideSearch {
    /** The line of the document that holds the first of the words, when the document holds all of them. */
    fun lineIn(path: String, words: List<String>): String? {
        val text = FileText.extract(path, 300_000) ?: return null
        return lineOf(text, words)
    }

    internal fun lineOf(text: String, words: List<String>): String? {
        if (words.isEmpty()) return null
        val flat = SmartQuery.flat(text)
        if (words.any { !flat.contains(it) }) return null
        for (raw in text.lineSequence()) {
            val f = SmartQuery.flat(raw)
            val at = f.indexOf(words[0])
            if (at < 0) continue
            val from = (at - 28).coerceIn(0, raw.length)
            val to = (at + 90).coerceIn(from, raw.length)
            val cut = raw.substring(from, to).trim().replace(Regex("\\s+"), " ")
            return (if (from > 0) "\u2026" else "") + cut + (if (to < raw.length) "\u2026" else "")
        }
        return "Found inside"
    }
}
