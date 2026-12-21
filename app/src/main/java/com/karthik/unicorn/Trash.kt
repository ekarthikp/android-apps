package com.karthik.unicorn

import android.content.Context
import android.content.SharedPreferences
import java.io.File

/**
 * Recycle bin: <volume root>/.UnicornTrash, index in SharedPreferences "trash" (key = trash path, value = "<deletedAt>|<originalPath>").
 * The same facts are kept in a list inside the bin (see BinNotes): after a reinstall, or when a drive comes from another
 * phone, nothing is left there unseen, taking room for ever.
 */
object Trash {
    const val DIR_NAME = ".UnicornTrash"
    const val KEEP_DAYS = 30
    /** A drive that hasn't been seen for this long is forgotten. */
    private const val FORGET_MS = 365L * 24 * 60 * 60 * 1000

    private val lock = Any()

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences("trash", Context.MODE_PRIVATE)

    private fun insideTrash(path: String): Boolean = path.split('/').any { it == DIR_NAME }

    fun canTrash(ctx: Context, path: String): Boolean = try {
        val p = path.trimEnd('/')
        val root = Fs.volumeRootOf(ctx, p)
        when {
            root == null -> false
            p == root -> false
            insideTrash(p) -> false
            Fs.isRestricted(p) -> false
            else -> File(p).exists()
        }
    } catch (t: Throwable) { false }

    /** Blocking. Only ever renames within the same volume; null when that is not possible. */
    fun moveToTrash(ctx: Context, path: String): TrashEntry? = try {
        synchronized(lock) {
            val p = path.trimEnd('/')
            if (!canTrash(ctx, p)) return null
            val root = Fs.volumeRootOf(ctx, p) ?: return null
            val dir = File(root, DIR_NAME)
            if (!dir.isDirectory && !dir.mkdirs()) return null
            val nomedia = File(dir, ".nomedia")
            if (!nomedia.exists()) try { nomedia.createNewFile() } catch (t: Throwable) { }
            val f = File(p)
            val isDir = f.isDirectory
            val size = sizeOf(f)
            val deletedAt = System.currentTimeMillis()
            var stamp = deletedAt
            var target = File(dir, "${stamp}_${f.name}")
            while (target.exists()) {
                stamp++
                target = File(dir, "${stamp}_${f.name}")
            }
            // List the files first: once moved, the old paths are gone and a folder's contents can't be listed.
            val oldPaths = if (isDir) ArrayList<String>().also { listTree(f, it) } else listOf(p)
            if (!f.renameTo(target)) return null
            prefs(ctx).edit().putString(target.absolutePath, "$deletedAt|$p").commit()
            try {
                BinNotes.line(BinNote(target.name, deletedAt, p.removePrefix(root).trimStart('/')))?.let { File(dir, BinNotes.FILE).appendText(it) }
            } catch (t: Throwable) { }
            TrashEntry(target.absolutePath, p, deletedAt, size, isDir) to oldPaths
        }
    } catch (t: Throwable) { null }?.let { (entry, oldPaths) ->
        MediaSync.scan(ctx, oldPaths, wait = false) // drops them from Images, Videos and the other Library views
        entry
    }

    private fun listTree(f: File, out: ArrayList<String>) {
        if (out.size >= 2000) return
        out.add(f.absolutePath)
        if (f.isDirectory) for (k in (try { f.listFiles() } catch (t: Throwable) { null } ?: return)) listTree(k, out)
    }

    private fun sizeOf(f: File): Long = try {
        if (f.isDirectory) Fs.totalSize(listOf(Fs.toItem(f))) { true } else f.length()
    } catch (t: Throwable) { 0L }

    /** Newest first. Drops index entries whose file is gone, and picks up files in a bin that this install never saw. */
    fun entries(ctx: Context): List<TrashEntry> = try {
        synchronized(lock) {
            val sp = prefs(ctx)
            val out = ArrayList<TrashEntry>()
            val seen = HashMap<String, TrashEntry>()
            val gone = ArrayList<String>()
            val roots = Fs.roots(ctx)
            for ((key, value) in sp.all) {
                val v = value as? String
                val i = v?.indexOf('|') ?: -1
                if (v == null || i <= 0) { gone.add(key); continue }
                val at = v.substring(0, i).toLongOrNull()
                val orig = v.substring(i + 1)
                val f = File(key)
                if (at == null || orig.isEmpty()) { gone.add(key); continue }
                if (!f.exists()) {
                    // When its drive is only unplugged, the note stays: the bin comes back with the drive.
                    val here = key.substringBefore("/$DIR_NAME/") in roots
                    if (here || at < System.currentTimeMillis() - FORGET_MS) gone.add(key)
                    continue
                }
                val e = TrashEntry(key, orig, at, sizeOf(f), f.isDirectory)
                seen[key] = e
                out.add(e)
            }
            val new = ArrayList<TrashEntry>()
            for (root in roots) new.addAll(unseen(root, seen))
            out.addAll(new)
            if (gone.isNotEmpty() || new.isNotEmpty()) {
                val ed = sp.edit()
                gone.forEach { ed.remove(it) }
                new.forEach { ed.putString(it.trashPath, "${it.deletedAt}|${it.originalPath}") }
                ed.commit()
            }
            out.sortedByDescending { it.deletedAt }
        }
    } catch (t: Throwable) { emptyList() }

    /** One thing in the bin, or null when it isn't there any more. Quick: the size is not counted. */
    fun entry(ctx: Context, trashPath: String): TrashEntry? = try {
        val v: String = prefs(ctx).getString(trashPath, null) ?: ""
        val at: Long? = v.substringBefore('|', "").toLongOrNull()
        val orig: String = v.substringAfter('|', "")
        val f = File(trashPath)
        if (at == null || orig.isEmpty() || !f.exists()) null else TrashEntry(trashPath, orig, at, 0L, f.isDirectory)
    } catch (t: Throwable) { null }

    /** What lies in this drive's bin without being in the index. Also brings the list inside the bin up to date. */
    private fun unseen(root: String, seen: Map<String, TrashEntry>): List<TrashEntry> {
        val out = ArrayList<TrashEntry>()
        try {
            val dir = File(root, DIR_NAME)
            val names = dir.list() ?: return out
            val list = File(dir, BinNotes.FILE)
            val notes = if (list.isFile) BinNotes.read(list.readText()) else emptyMap()
            val now = StringBuilder()
            var same = true
            for (name in names) {
                if (name.startsWith(".")) continue
                val f = File(dir, name)
                val known = seen[f.absolutePath]
                val note = notes[name]
                val n = when {
                    note != null -> note
                    known != null -> BinNote(name, known.deletedAt, known.originalPath.removePrefix(root).trimStart('/'))
                    else -> BinNotes.guess(name)?.let { BinNote(name, it.at, if (root == Fs.primaryRoot()) "Download/" + it.from else it.from) }
                } ?: continue // not put there by Unicorn
                if (note == null) same = false
                BinNotes.line(n)?.let { now.append(it) }
                if (known == null) out.add(TrashEntry(f.absolutePath, joinPath(root, n.from), n.at, sizeOf(f), f.isDirectory))
            }
            if (!same || notes.keys.any { it !in names }) {
                if (now.isEmpty()) list.delete()
                else {
                    val tmp = File(dir, BinNotes.FILE + ".new")
                    tmp.writeText(now.toString())
                    if (!tmp.renameTo(list)) { list.delete(); if (!tmp.renameTo(list)) tmp.delete() }
                }
            }
        } catch (t: Throwable) { }
        return out
    }

    /** Blocking. Returns the restored path (renamed when the original name is taken), or null. */
    fun restore(ctx: Context, e: TrashEntry): String? = try {
        synchronized(lock) {
            val f = File(e.trashPath)
            if (!f.exists()) {
                prefs(ctx).edit().remove(e.trashPath).commit()
                return null
            }
            val parent = parentOf(e.originalPath)
            val pd = File(parent)
            if (!pd.isDirectory && !pd.mkdirs()) return null
            var name = nameOf(e.originalPath)
            if (File(e.originalPath).exists()) name = Fs.uniqueName(parent, name)
            val target = File(parent, name)
            if (!f.renameTo(target)) return null
            prefs(ctx).edit().remove(e.trashPath).commit()
            target.absolutePath
        }
    } catch (t: Throwable) { null }?.also { MediaSync.scan(ctx, listOf(it)) } // back in the Library views

    /** Blocking; permanent. */
    fun purge(ctx: Context, e: TrashEntry): Boolean = try {
        synchronized(lock) {
            val f = File(e.trashPath)
            val ok = !f.exists() || Fs.delete(Fs.toItem(f), OpCallbacks())
            if (ok) prefs(ctx).edit().remove(e.trashPath).commit()
            ok
        }
    } catch (t: Throwable) { false }

    /** Blocking; deletes entries older than KEEP_DAYS. Returns how many were deleted. */
    fun purgeExpired(ctx: Context): Int {
        val cutoff = System.currentTimeMillis() - KEEP_DAYS * 24L * 60 * 60 * 1000
        var n = 0
        for (e in entries(ctx)) if (e.deletedAt < cutoff && purge(ctx, e)) n++
        return n
    }

    /** Blocking; deletes everything in the trash. */
    fun empty(ctx: Context): Int {
        var n = 0
        for (e in entries(ctx)) if (purge(ctx, e)) n++
        entries(ctx) // empties the list inside the bin too: no names of deleted files stay behind
        return n
    }
}
