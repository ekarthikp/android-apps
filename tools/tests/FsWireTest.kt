import com.karthik.unicorn.FileItem
import com.karthik.unicorn.FsWire
import kotlin.system.exitProcess

private var failures = 0

private fun check(what: String, cond: Boolean) {
    if (!cond) { println("FAILED: $what"); failures++ }
}

private fun eq(what: String, actual: Any?, expected: Any?) {
    if (actual != expected) { println("FAILED: $what: expected <$expected> but was <$actual>"); failures++ }
}

/** Pages records the way the helper does (Writer until full), then reads them back like the client. */
private fun roundTrip(recs: List<FsWire.Rec>, maxBytes: Int): Pair<List<FsWire.Rec>, Int> {
    val batches = ArrayList<ByteArray>()
    var i = 0
    while (true) {
        val w = FsWire.Writer(maxBytes)
        while (i < recs.size && w.add(recs[i])) i++
        val end = i >= recs.size
        val b = w.finish(end)
        batches.add(b)
        if (end) break
        if (batches.size > 1_000_000) break
    }
    val out = ArrayList<FsWire.Rec>()
    var sawEnd = false
    for ((n, b) in batches.withIndex()) {
        check("no batch after the end", !sawEnd)
        val (list, end) = FsWire.read(b)
        out.addAll(list)
        if (end) { sawEnd = true; check("end only on the last batch", n == batches.lastIndex) }
        if (list.size > 1) check("batch of ${b.size} bytes within $maxBytes", b.size <= maxBytes)
    }
    check("end flag seen", sawEnd)
    return out to batches.size
}

fun main() {
    // Odd names: unicode (BMP, emoji surrogate pairs), newlines, separators, NUL, empty, very long.
    val odd = listOf(
        "plain.txt", "ünïcödé ñame.pdf", "日本語のファイル.jpg", "emoji 🦄🌈.png", "line\nbreak", "cr\rlf\r\n",
        "pipe|name|x", "tab\tname", "back\\slash", " leading space", "trailing space ", ".hidden", "..dots",
        "nul\u0000inside", "a".repeat(255), "é".repeat(200), "🦄".repeat(60), "",
    )
    val recs = odd.mapIndexed { i, n ->
        FsWire.Rec(if (i % 3 == 0) FsWire.F_DIR else if (i % 5 == 0) FsWire.F_LINK or FsWire.F_DIR else 0,
            i * 1_000_003L, 1_700_000_000_000L + i, n)
    }
    for (max in listOf(64, 100, 4096, 128 * 1024, 256 * 1024)) {
        val (back, _) = roundTrip(recs, max)
        eq("round trip, maxBytes=$max", back, recs)
    }

    // Big values survive.
    val big = listOf(FsWire.Rec(FsWire.F_OTHER, Long.MAX_VALUE, Long.MIN_VALUE, "x"), FsWire.Rec(0xff, -1L, 0L, "y"))
    eq("extreme values", roundTrip(big, 4096).first, big)

    // Empty folder: one batch, no records, end set.
    val empty = FsWire.Writer(128 * 1024).finish(true)
    eq("empty batch size", empty.size, 1)
    val (er, ee) = FsWire.read(empty)
    check("empty folder has no records", er.isEmpty())
    check("empty folder ends", ee)
    // "still working" walk batch: zero records, end = 0
    val (wr, we) = FsWire.read(FsWire.Writer(4096).finish(false))
    check("still-working batch is empty", wr.isEmpty())
    check("still-working batch does not end", !we)

    // Page boundaries: many records split over pages with no loss, duplication or reordering.
    val many = (0 until 20_000).map { FsWire.Rec(it % 2, it.toLong(), it * 7L, "file_$it" + "_x".repeat(it % 40)) }
    for (max in listOf(4 * 1024, 128 * 1024, 256 * 1024)) {
        val (back, pages) = roundTrip(many, max)
        eq("many records, maxBytes=$max", back.size, many.size)
        check("many records equal, maxBytes=$max", back == many)
        check("paged into several batches at $max", pages > 1)
    }
    // A record exactly filling a page and the next starting a new one.
    val w = FsWire.Writer(4096)
    check("first record always fits", w.add(FsWire.Rec(0, 0, 0, "z".repeat(5000))))
    check("second record refused when full", !w.add(FsWire.Rec(0, 0, 0, "next")))
    eq("oversized single record carried alone", FsWire.read(w.finish(false)).first.single().name.length, 5000)

    // Very long full paths (walk records) up to 4096 chars, and a name too long for writeUTF is dropped safely.
    val longPath = "/storage/emulated/0/" + "d/".repeat(2030) + "f.txt"
    val lp = listOf(FsWire.Rec(0, 1, 2, longPath), FsWire.Rec(0, 3, 4, "after"))
    eq("long path round trip", roundTrip(lp, 128 * 1024).first, lp)
    val tooLong = FsWire.Rec(0, 0, 0, "q".repeat(70_000))
    val w2 = FsWire.Writer(256 * 1024)
    check("too-long name dropped, not refused", w2.add(tooLong))
    check("after it", w2.add(FsWire.Rec(0, 5, 6, "ok")))
    eq("too-long name skipped", FsWire.read(w2.finish(true)).first.map { it.name }, listOf("ok"))
    eq("utf length of 3-byte chars", FsWire.utfLength("日本"), 6)
    eq("utf length of NUL", FsWire.utfLength("\u0000"), 2)
    eq("utf length of surrogate pair", FsWire.utfLength("🦄"), 6)

    // utfLength must equal what writeUTF writes, or writeUTF throws after the record header was written
    // (a corrupt batch). Check every encoding boundary against the real DataOutputStream.
    fun realUtf(s: String): Int {
        val b = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(b).writeUTF(s)
        return b.size() - 2
    }
    for (s in listOf("\u007f", "\u0080", "߿", "ࠀ", "￿", "\ud800", "\udfff", "a\u0000b", "🦄x")) {
        eq("utfLength matches writeUTF for ${s.map { it.code }}", FsWire.utfLength(s), realUtf(s))
    }
    // Exactly 65535 bytes is carried; one byte more is dropped without breaking the batch.
    val edge = "日".repeat(21845)                     // 65535 bytes
    val over = "日".repeat(21845) + "a"               // 65536 bytes
    val w3 = FsWire.Writer(256 * 1024)
    check("65535-byte name accepted", w3.add(FsWire.Rec(0, 1, 1, edge)))
    check("65536-byte name dropped", w3.add(FsWire.Rec(0, 2, 2, over)))
    check("record after the dropped one", w3.add(FsWire.Rec(0, 3, 3, "tail")))
    eq("boundary names", FsWire.read(w3.finish(true)).first.map { it.name.length }, listOf(21845, 4))
    // Lone surrogates (invalid UTF-16 a broken file name can decode to) survive the trip unchanged.
    val lone = listOf(FsWire.Rec(0, 1, 1, "bad\ud800name"), FsWire.Rec(0, 2, 2, "\udc00"))
    eq("lone surrogates round trip", roundTrip(lone, 4096).first, lone)
    // The helper clamps to 4 KB..256 KB; with paths < 4096 chars no batch may pass 256 KB + one record.
    val worst = (0 until 2000).map { FsWire.Rec(0, 0, 0, "/" + "日".repeat(1300) + it) }
    var i2 = 0
    while (i2 < worst.size) {
        val w4 = FsWire.Writer(256 * 1024)
        while (i2 < worst.size && w4.add(worst[i2])) i2++
        check("worst-case batch within 256 KB", w4.finish(i2 >= worst.size).size <= 256 * 1024)
    }

    // Malformed input never loops: treated as the end.
    val (mr, me) = FsWire.read(byteArrayOf(0, 1, 2, 3))
    check("malformed ends", me)
    check("malformed gives no records", mr.isEmpty())
    check("null ends", FsWire.read(null).second)
    check("zero bytes ends", FsWire.read(ByteArray(0)).second)

    // toItem: listing (relative name) and walk (full path); folders have size 0; always viaShell.
    val dirRec = FsWire.Rec(FsWire.F_DIR, 4096, 1000, "sub dir")
    eq("toItem dir in listing", FsWire.toItem(dirRec, "/storage/emulated/0/Android/data"),
        FileItem("/storage/emulated/0/Android/data/sub dir", "sub dir", true, 0, 1000, viaShell = true))
    val fileRec = FsWire.Rec(FsWire.F_LINK, 12, 2000, "/storage/emulated/0/Android/obb/a/b.obb")
    eq("toItem walk record", FsWire.toItem(fileRec, null),
        FileItem("/storage/emulated/0/Android/obb/a/b.obb", "b.obb", false, 12, 2000, viaShell = true))
    eq("toItem root dir join", FsWire.toItem(FsWire.Rec(0, 1, 1, "x"), "/").path, "/x")
    eq("toItem unicode", FsWire.toItem(FsWire.Rec(0, 1, 1, "emoji 🦄\nx"), "/d").name, "emoji 🦄\nx")

    if (failures > 0) {
        println("$failures failure(s)")
        exitProcess(1)
    }
    println("FS WIRE OK")
}
