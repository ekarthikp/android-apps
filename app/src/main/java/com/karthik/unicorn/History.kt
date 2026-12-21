package com.karthik.unicorn

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.io.File

enum class ActKind { COPY, MOVE, RENAME, BIN, DELETE, CREATE, ZIP, UNZIP, VAULT, HIDE }

/**
 * Something Unicorn did to your files. `pairs` is (where it was, where it is now) for each item, which is all that
 * is needed to put things back. `cut` = more items were touched than are remembered, so it cannot be undone.
 */
class Act(
    val id: Long, val time: Long, val kind: ActKind, val text: String, val place: String,
    val pairs: List<Pair<String, String>>, val undone: Boolean = false, val cut: Boolean = false,
) {
    val canUndo: Boolean
        get() = !undone && !cut && pairs.isNotEmpty() && kind != ActKind.DELETE && kind != ActKind.VAULT &&
            (kind != ActKind.BIN || System.currentTimeMillis() - time < Trash.KEEP_DAYS * 86_400_000L)
}

/** The last 300 things done, kept in one text file. All functions block; any thread. */
object HistoryLog {
    private const val KEEP = 300
    private const val MAX_PAIRS = 2000
    private const val F = '\u0001'
    private const val P = '\u0002'
    private const val Q = '\u0003'
    private val lock = Any()
    private var cache: ArrayList<Act>? = null

    /** Goes up on every change, so a screen can reload. */
    var tick: Int by mutableIntStateOf(0)
        private set

    private fun file(ctx: Context) = File(ctx.filesDir, "history.txt")

    internal fun encode(a: Act): String = listOf(
        a.id.toString(), a.time.toString(), a.kind.name, CopyNote.esc(a.text), CopyNote.esc(a.place),
        if (a.undone) "1" else "0", if (a.cut) "1" else "0",
        a.pairs.joinToString(P.toString()) { CopyNote.esc(it.first) + Q + CopyNote.esc(it.second) },
    ).joinToString(F.toString())

    internal fun decode(line: String): Act? {
        val p = line.split(F)
        if (p.size != 8) return null
        val kind = ActKind.entries.firstOrNull { it.name == p[2] } ?: return null
        val pairs = if (p[7].isEmpty()) emptyList() else p[7].split(P).mapNotNull {
            val i = it.indexOf(Q)
            if (i < 0) null else CopyNote.unesc(it.substring(0, i)) to CopyNote.unesc(it.substring(i + 1))
        }
        return Act(
            p[0].toLongOrNull() ?: return null, p[1].toLongOrNull() ?: return null, kind,
            CopyNote.unesc(p[3]), CopyNote.unesc(p[4]), pairs, p[5] == "1", p[6] == "1",
        )
    }

    private fun load(ctx: Context): ArrayList<Act> {
        cache?.let { return it }
        val out = ArrayList<Act>()
        try {
            val f = file(ctx)
            if (f.isFile) f.forEachLine { l -> decode(l)?.let { out.add(it) } }
        } catch (t: Throwable) { }
        cache = out
        return out
    }

    private fun save(ctx: Context, list: List<Act>) {
        try {
            val f = file(ctx)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.bufferedWriter().use { w -> for (a in list) { w.write(encode(a)); w.write("\n") } }
            tmp.renameTo(f)
        } catch (t: Throwable) { }
        tick++
    }

    fun add(ctx: Context, kind: ActKind, text: String, place: String, pairs: List<Pair<String, String>>): Act = synchronized(lock) {
        val list = load(ctx)
        val now = System.currentTimeMillis()
        val id = maxOf(now, (list.lastOrNull()?.id ?: 0L) + 1)
        val a = Act(id, now, kind, text, place, pairs.take(MAX_PAIRS), cut = pairs.size > MAX_PAIRS)
        list.add(a)
        while (list.size > KEEP) list.removeAt(0)
        save(ctx, list)
        a
    }

    /** Newest first. */
    fun all(ctx: Context): List<Act> = synchronized(lock) { load(ctx).reversed() }

    fun find(ctx: Context, id: Long): Act? = synchronized(lock) { load(ctx).firstOrNull { it.id == id } }

    fun setUndone(ctx: Context, id: Long) = synchronized(lock) {
        val list = load(ctx)
        val i = list.indexOfFirst { it.id == id }
        if (i >= 0) {
            val a = list[i]
            list[i] = Act(a.id, a.time, a.kind, a.text, a.place, a.pairs, undone = true, cut = a.cut)
            save(ctx, list)
        }
    }

    fun clear(ctx: Context) = synchronized(lock) {
        cache = ArrayList()
        save(ctx, emptyList())
    }
}
