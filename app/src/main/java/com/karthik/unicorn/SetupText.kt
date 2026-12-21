package com.karthik.unicorn

/** A saved setup: when, on which phone, and the settings of each store. */
internal class SetupContent(val saved: Long, val from: String, val parts: Map<String, Map<String, Any>>)

/**
 * Colours, tags, places and folder looks as one small text file, so they can move to another phone or outlive a
 * reinstall. Plain text on purpose: anyone can look inside and see there is nothing in it but settings.
 */
internal object SetupText {
    const val EXT = "unicorn"
    private const val FIRST = "Unicorn setup 1"

    /**
     * What travels, and its type: b = yes or no, i = whole number, f = fraction, s = text. Only these are ever read, and
     * only when the type fits: a damaged or home-made file can never put something in a store that breaks the app.
     * Left out on purpose: recent files and searches, what is in the bin, the vault, and Shizuku or root access.
     */
    val KEYS: Map<String, Map<String, Char>> = mapOf(
        "unicorn" to keys("b showHidden grid sortAsc foldersFirst useTrash thumbs swipeActions dualPane colorful; i accent gridSize; s sortBy theme bookmarks tags searches folderViews"),
        "look" to keys(
            "b vivid haptics glass leftHand power folderCounts headings photoNames darkPages readAwake verify; i contrast; " +
                "f corners textScale readScale; s palette iconStyle rows font motion swipeRight swipeLeft readFont home mine folders",
        ),
        "text_editor" to keys("b wrap numbers mono proseNumbers proseMono autosave spelling rich; f font; s theme"),
    )

    private fun keys(spec: String): Map<String, Char> {
        val out = LinkedHashMap<String, Char>()
        for (group in spec.split(';')) {
            val w = group.trim().split(' ')
            for (k in w.drop(1)) out[k] = w[0][0]
        }
        return out
    }

    fun write(parts: Map<String, Map<String, Any?>>, saved: Long, from: String): String = buildString {
        append(FIRST).append('\n').append("saved=").append(saved).append('\n').append("from=").append(esc(from)).append('\n')
        for ((part, allowed) in KEYS) {
            val values = parts[part] ?: continue
            append("\n[").append(part).append("]\n")
            for ((k, type) in allowed) {
                val v = values[k] ?: continue
                val text = when (type) {
                    'b' -> (v as? Boolean)?.toString()
                    'i' -> (v as? Int)?.toString()
                    'f' -> (v as? Float)?.toString()
                    else -> (v as? String)?.let { esc(it) }
                } ?: continue
                append(k).append('=').append(text).append('\n')
            }
        }
    }

    /** null when this isn't a setup file, or one from a version this one doesn't know. */
    fun read(text: String): SetupContent? {
        val lines = text.removePrefix("\uFEFF").split('\n').map { it.removeSuffix("\r") }
        if (lines.firstOrNull() != FIRST) return null
        var saved = 0L
        var from = ""
        var part = ""
        val parts = LinkedHashMap<String, LinkedHashMap<String, Any>>()
        for (l in lines.drop(1)) {
            if (l.startsWith("[") && l.endsWith("]")) { part = l.substring(1, l.length - 1); continue }
            val i = l.indexOf('=')
            if (i <= 0) continue
            val k = l.substring(0, i)
            val v = l.substring(i + 1)
            if (part.isEmpty()) {
                if (k == "saved") saved = v.toLongOrNull() ?: 0L
                if (k == "from") from = unesc(v).take(60)
                continue
            }
            val value: Any = when (KEYS[part]?.get(k)) {
                'b' -> if (v == "true") true else if (v == "false") false else null
                'i' -> v.toIntOrNull()
                'f' -> v.toFloatOrNull()?.takeIf { it.isFinite() }
                's' -> unesc(v)
                else -> null
            } ?: continue
            parts.getOrPut(part) { LinkedHashMap() }[k] = value
        }
        return if (parts.isEmpty()) null else SetupContent(saved, from, parts)
    }

    private fun esc(s: String): String = s.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\u0001", "\\1")

    private fun unesc(s: String): String {
        if ('\\' !in s) return s
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c != '\\' || i == s.length - 1) { out.append(c); i++; continue }
            when (s[i + 1]) { 'n' -> out.append('\n'); 'r' -> out.append('\r'); '1' -> out.append('\u0001'); else -> out.append(s[i + 1]) }
            i += 2
        }
        return out.toString()
    }
}
