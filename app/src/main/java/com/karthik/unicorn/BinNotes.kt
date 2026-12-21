package com.karthik.unicorn

/** Where one thing in the bin came from. [from] is its path on its own drive, without the drive's root. */
internal class BinNote(val name: String, val at: Long, val from: String)

/**
 * The list kept next to the deleted files, one line each. With it the bin survives a reinstall, and a card or
 * stick brings its own bin along to any phone. Lines that can't be read are skipped; later lines win.
 */
internal object BinNotes {
    const val FILE = ".where"
    private const val SEP = "\u0001"

    /** null when a name can't be written on one line; [guess] still finds such a file. */
    fun line(n: BinNote): String? =
        if (listOf(n.name, n.from).any { it.isEmpty() || it.contains('\n') || it.contains(SEP) }) null
        else n.name + SEP + n.at + SEP + n.from + "\n"

    fun read(text: String): Map<String, BinNote> {
        val out = LinkedHashMap<String, BinNote>()
        for (l in text.split('\n')) {
            val a = l.split(SEP)
            val at = a.getOrNull(1)?.toLongOrNull()
            if (a.size == 3 && at != null && a[0].isNotEmpty() && a[2].isNotEmpty() && !a[2].split('/').contains("..")) out[a[0]] = BinNote(a[0], at, a[2])
        }
        return out
    }

    /** For a file without a line: its name still says when it was deleted and what it was called ("1766300000000_report.txt"). */
    fun guess(name: String): BinNote? {
        val i = name.indexOf('_')
        val at = if (i in 12..14) name.substring(0, i).toLongOrNull() else null
        val rest = if (at != null) name.substring(i + 1) else ""
        return if (at != null && rest.isNotEmpty()) BinNote(name, at, rest) else null
    }
}
