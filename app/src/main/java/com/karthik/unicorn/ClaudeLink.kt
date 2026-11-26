package com.karthik.unicorn

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import java.io.File
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/** A plan text waiting to be opened (set by the share target, taken by ClaudeLinkScreen). */
object PlanInbox {
    val pending: MutableStateFlow<String?> = MutableStateFlow(null)
}

/** What goes into a file map. depth 0 = all levels. */
data class ClaudeMapOptions(
    val root: String,
    val depth: Int,
    val hidden: Boolean,
    val details: Boolean,
    val preview: Boolean,
    val note: String,
)

/** A finished file map: the whole Markdown text and what is in it. */
data class ClaudeMapResult(
    val text: String,
    val root: String,
    val lines: Int,
    val files: Int,
    val folders: Int,
    val summarised: Int,
    val previews: Int,
    val notListed: Int,
)

/** One thing that was actually done, so it can be undone. */
data class ClaudeStep(
    val kind: String,           // "mkdir" | "move" | "tag" | "trash"
    val a: String,              // mkdir: folder; move: old path; tag: path; trash: path in the recycle bin
    val b: String = "",         // move: new path; trash: original path
    val oldTag: Int = -1,
    val newTag: Int = -1,
    val at: Long = 0,
    val size: Long = 0,
    val isDir: Boolean = false,
)

data class ClaudeJournal(val root: String, val at: Long, val summary: String, val steps: List<ClaudeStep>)

data class ClaudeRunResult(
    val done: Int,
    val skipped: Int,
    val failed: Int,
    val notes: List<String>,
    val cancelled: Boolean,
    val journal: ClaudeJournal?,
)

/** File map export, clipboard, applying a checked plan and undoing it. */
object ClaudeLink {
    const val MAX_LINES = 6000
    private const val MAX_PREVIEWS = 1000
    private const val PREVIEW_CHARS = 300
    private const val JOURNAL_FILE = "claude-undo.json"
    private const val PREFS = "claude_link"

    // ------------------------------------------------------------ small prefs

    fun lastRoot(ctx: Context): String? = try {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("lastRoot", null)
    } catch (t: Throwable) { null }

    fun setLastRoot(ctx: Context, root: String) {
        try {
            ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("lastRoot", root).apply()
        } catch (t: Throwable) { }
    }

    // ------------------------------------------------------------ clipboard

    /** Main thread. Returns false when the text is too large or the clipboard refused it. */
    fun copyText(ctx: Context, label: String, text: String): Boolean = try {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        true
    } catch (t: Throwable) { false }

    /** Main thread; only call when the user asked to paste. */
    fun readClipboard(ctx: Context): String? = try {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        if (clip == null || clip.itemCount == 0) null
        else {
            val sb = StringBuilder()
            for (i in 0 until clip.itemCount) {
                val t = clip.getItemAt(i)?.coerceToText(ctx)
                if (t != null && t.isNotEmpty()) { if (sb.isNotEmpty()) sb.append('\n'); sb.append(t) }
            }
            if (sb.isEmpty()) null else sb.toString()
        }
    } catch (t: Throwable) { null }

    // ------------------------------------------------------------ the file map

    private fun isSymlink(f: File): Boolean = try { Files.isSymbolicLink(f.toPath()) } catch (t: Throwable) { false }

    /**
     * Blocking. True when `path` is not inside `volumeRoot`, or when any part of it below the volume root
     * is a symbolic link (so acting on it could reach another place). Parts that do not exist yet are fine.
     */
    fun linkBelow(volumeRoot: String, path: String): Boolean {
        val vr = volumeRoot.trimEnd('/')
        val p = path.trimEnd('/')
        if (vr.isEmpty() || (p != vr && !p.startsWith("$vr/"))) return true
        var cur = vr
        for (seg in p.substring(vr.length).split('/')) {
            if (seg.isEmpty()) continue
            cur = "$cur/$seg"
            val f = File(cur)
            if (isSymlink(f)) return true
            val there = try { f.exists() } catch (t: Throwable) { false }
            if (!there) break
        }
        return false
    }

    /**
     * Blocking. A plain reason when this folder must not be mapped or changed by a plan, else null:
     * it must be a storage volume or a folder in one, not inside Android/ or the recycle bin, not reached
     * through a link, and it must exist.
     */
    fun rootCheck(ctx: Context, root: String): String? = try {
        val r = root.trim().trimEnd('/')
        val vr = Fs.volumeRootOf(ctx, r)
        ClaudePlan.rootProblemOn(r, vr)
            ?: (if (vr == null || linkBelow(vr, r)) "The plan's folder is reached through a link to another place." else null)
            ?: (if (!File(r).isDirectory) "The plan's folder ($root) does not exist on this phone." else null)
    } catch (t: Throwable) { "The plan's folder could not be checked." }

    /** Blocking. The storage volume that holds root (look it up once, then pass it to safeInside). */
    fun volumeOf(ctx: Context, root: String): String? = try { Fs.volumeRootOf(ctx, root.trim().trimEnd('/')) } catch (t: Throwable) { null }

    /** Blocking. True when the item at rel inside root (and every folder on the way) is not a link. */
    fun safeInside(volumeRoot: String?, root: String, rel: String): Boolean = try {
        volumeRoot != null && !linkBelow(volumeRoot, ClaudePlan.abs(root.trim(), rel))
    } catch (t: Throwable) { false }

    private fun skip(ctx: Context, f: File, hidden: Boolean): Boolean {
        val name = f.name
        if (name.equals(Trash.DIR_NAME, ignoreCase = true)) return true
        if (!hidden && name.startsWith(".")) return true
        if (isSymlink(f)) return true
        if (name.trimEnd(' ', '.').equals("Android", ignoreCase = true)) {
            val parent = f.parent ?: return false
            val vr = try { Fs.volumeRootOf(ctx, f.absolutePath) } catch (t: Throwable) { null }
            if (vr != null && vr.trimEnd('/') == parent.trimEnd('/')) return true
        }
        return false
    }

    private fun relOf(root: String, path: String): String {
        val r = root.trimEnd('/')
        return if (path == r) "" else if (r.isEmpty()) path.trimStart('/') else path.removePrefix("$r/")
    }

    private fun countText(n: Int): String = String.format(Locale.US, "%,d", n)

    /** Walks a folder that is not listed and describes it: "1,234 files, 5.6 GB, mostly jpg". */
    private fun summarise(ctx: Context, dir: File, hidden: Boolean, isActive: () -> Boolean): Pair<Long, String> {
        var files = 0
        var bytes = 0L
        val exts = HashMap<String, Int>()
        val stack = ArrayDeque<File>()
        stack.addLast(dir)
        var visited = 0
        while (stack.isNotEmpty() && isActive()) {
            val d = stack.removeLast()
            val kids = try { d.listFiles() } catch (t: Throwable) { null } ?: continue
            for (k in kids) {
                if (skip(ctx, k, hidden)) continue
                visited++
                if (visited > 400_000) break
                val isDir = try { k.isDirectory } catch (t: Throwable) { false }
                if (isDir) stack.addLast(k)
                else {
                    files++
                    bytes += try { k.length() } catch (t: Throwable) { 0L }
                    val e = extOf(k.name).ifEmpty { "no extension" }
                    exts[e] = (exts[e] ?: 0) + 1
                }
            }
        }
        if (files == 0) return 0L to "empty"
        val top = exts.entries.sortedByDescending { it.value }
        val kinds = StringBuilder("mostly ").append(top[0].key)
        if (top.size > 1 && top[1].value * 4 >= files) kinds.append(", ").append(top[1].key)
        val desc = (if (files == 1) "1 file" else countText(files) + " files") + ", " + formatSize(bytes) + ", " + kinds
        return bytes to desc
    }

    private class MapEntry(val rel: String, var marker: Char, var size: String, var date: String, var preview: String?, val isDir: Boolean)

    private fun segCompare(a: String, b: String): Int {
        val x = a.split('/')
        val y = b.split('/')
        for (i in 0 until minOf(x.size, y.size)) {
            val d = naturalCompare(x[i], y[i])
            if (d != 0) return d
            val e = x[i].compareTo(y[i])
            if (e != 0) return e
        }
        return x.size - y.size
    }

    /**
     * Blocking. Builds the Markdown file map: heading, instructions for the assistant, then the map
     * in a code block. Folders past the depth or the line cap are summarised. Null when cancelled
     * or the folder cannot be read.
     */
    fun buildMap(ctx: Context, o: ClaudeMapOptions, isActive: () -> Boolean, onProgress: (Int, String) -> Unit): ClaudeMapResult? {
        val root = File(o.root)
        if (!root.isDirectory) return null
        if (rootCheck(ctx, root.absolutePath) != null) return null
        val rootPath = root.absolutePath.trimEnd('/').ifEmpty { "/" }
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val entries = ArrayList<MapEntry>()
        val byRel = HashMap<String, MapEntry>()
        val queue = ArrayDeque<Pair<File, Int>>()
        queue.addLast(root to 0)
        var files = 0
        var folders = 0
        var summarised = 0
        var previews = 0
        var notListed = 0
        var lastShown = 0L

        fun describe(f: File, e: MapEntry) {
            val (bytes, desc) = summarise(ctx, f, o.hidden, isActive)
            e.marker = 'S'
            // "Include sizes and dates" off: no sizes in summaries either.
            e.size = if (o.details) formatSize(bytes) else ""
            e.date = if (o.details || bytes == 0L) desc else desc.replace(", " + formatSize(bytes), "")
            summarised++
        }

        while (queue.isNotEmpty()) {
            if (!isActive()) return null
            val (dir, level) = queue.removeFirst()
            val rel = relOf(rootPath, dir.absolutePath)
            val own = byRel[rel]
            val kids = (try { dir.listFiles() } catch (t: Throwable) { null } ?: emptyArray())
                .filter { !skip(ctx, it, o.hidden) }
                .sortedWith(Comparator { a, b -> naturalCompare(a.name, b.name) })
            // Over the cap: describe this folder instead of listing it (the root is always listed, as far as it fits).
            if (own != null && entries.size + kids.size > MAX_LINES) {
                describe(dir, own)
                folders--
                continue
            }
            for (k in kids) {
                if (!isActive()) return null
                if (entries.size >= MAX_LINES) { notListed++; continue }
                val krel = if (rel.isEmpty()) k.name else "$rel/${k.name}"
                val isDir = try { k.isDirectory } catch (t: Throwable) { false }
                val mod = try { k.lastModified() } catch (t: Throwable) { 0L }
                val date = if (mod > 0) day.format(Date(mod)) else ""
                if (isDir) {
                    val e = MapEntry(krel, 'D', "", date, null, true)
                    entries.add(e)
                    byRel[krel] = e
                    folders++
                    if (o.depth == 0 || level + 1 < o.depth) queue.addLast(k to level + 1)
                    else { describe(k, e); folders-- }
                } else {
                    var preview: String? = null
                    if (o.preview && previews < MAX_PREVIEWS && FileText.canExtract(k.name)) {
                        val t = try { FileText.extract(k.absolutePath, PREVIEW_CHARS) } catch (t: Throwable) { null }
                        if (!t.isNullOrBlank()) {
                            preview = t.replace(Regex("\\s+"), " ").trim()
                            previews++
                        }
                    }
                    val size = try { k.length() } catch (t: Throwable) { 0L }
                    entries.add(MapEntry(krel, 'F', formatSize(size), date, preview, false))
                    files++
                }
                val now = System.currentTimeMillis()
                if (now - lastShown > 150) { lastShown = now; onProgress(entries.size, krel) }
            }
        }
        if (!isActive()) return null
        entries.sortWith(Comparator { a, b -> segCompare(a.rel, b.rel) })

        val body = StringBuilder()
        for (e in entries) {
            // A name with a line break or other control character must not be able to fake extra map lines.
            val safeRel = if (e.rel.any { it.code < 0x20 || it.code == 0x7F }) e.rel.map { if (it.code < 0x20 || it.code == 0x7F) '?' else it }.joinToString("") else e.rel
            val shown = if (e.isDir) safeRel + "/" else safeRel
            body.append(ClaudePlan.mapLine(e.marker, shown, e.size, e.date, o.details || e.marker == 'S')).append('\n')
            val p = e.preview
            if (p != null) body.append("  text: ").append(p).append('\n')
        }
        if (notListed > 0) body.append("(").append(countText(notListed)).append(" more items in the root were not listed)\n")
        if (entries.isEmpty()) body.append("(this folder is empty)\n")

        var longestTicks = 0
        var run = 0
        for (c in body) { if (c == '`') { run++; if (run > longestTicks) longestTicks = run } else run = 0 }
        val fence = "`".repeat(maxOf(3, longestTicks + 1))

        val sb = StringBuilder()
        sb.append("# File map: ").append(nameOf(rootPath)).append("\n\n")
        sb.append("Made by Unicorn Explorer on ").append(day.format(Date())).append(". ")
        sb.append(countText(files)).append(" files, ").append(countText(folders)).append(" folders")
        if (summarised > 0) sb.append(", ").append(countText(summarised)).append(" folders summarised")
        sb.append(".\n\n")
        sb.append(ClaudePlan.instructions(rootPath, o.note, o.details)).append('\n')
        sb.append("## The map\n\n")
        sb.append(fence).append('\n').append(body).append(fence).append('\n')
        return ClaudeMapResult(sb.toString(), rootPath, entries.size, files, folders, summarised, previews, notListed)
    }

    /** Blocking. Writes the map to the cache folder for sharing. */
    fun writeShareFile(ctx: Context, text: String): String? = try {
        val dir = File(ctx.cacheDir, "share")
        if (!dir.isDirectory) dir.mkdirs()
        val f = File(dir, "unicorn-file-map.md")
        f.writeText(text, Charsets.UTF_8)
        f.absolutePath
    } catch (t: Throwable) { null }

    // ------------------------------------------------------------ undo journal

    private fun journalFile(ctx: Context): File = File(ctx.applicationContext.filesDir, JOURNAL_FILE)

    /** Blocking. */
    fun loadJournal(ctx: Context): ClaudeJournal? = try {
        val f = journalFile(ctx)
        if (!f.isFile) null else {
            val v = ClaudeJson.parse(f.readText(Charsets.UTF_8)) as? Map<*, *>
            if (v == null || (v["v"] as? Long ?: 0L) != 1L) null else {
                val steps = ArrayList<ClaudeStep>()
                for (s in (v["steps"] as? List<*>) ?: emptyList<Any?>()) {
                    val m = s as? Map<*, *> ?: continue
                    steps.add(
                        ClaudeStep(
                            kind = m["k"] as? String ?: continue,
                            a = m["a"] as? String ?: continue,
                            b = m["b"] as? String ?: "",
                            oldTag = (m["o"] as? Long ?: -1L).toInt(),
                            newTag = (m["n"] as? Long ?: -1L).toInt(),
                            at = m["at"] as? Long ?: 0L,
                            size = m["s"] as? Long ?: 0L,
                            isDir = m["d"] as? Boolean ?: false,
                        )
                    )
                }
                if (steps.isEmpty()) null
                else ClaudeJournal(v["root"] as? String ?: "", v["at"] as? Long ?: 0L, v["summary"] as? String ?: "", steps)
            }
        }
    } catch (t: Throwable) { null }

    /** Blocking. An empty journal removes the file. */
    fun saveJournal(ctx: Context, j: ClaudeJournal?) {
        try {
            val f = journalFile(ctx)
            if (j == null || j.steps.isEmpty()) { f.delete(); return }
            val steps = j.steps.map { s ->
                linkedMapOf<String, Any?>("k" to s.kind, "a" to s.a, "b" to s.b, "o" to s.oldTag.toLong(), "n" to s.newTag.toLong(),
                    "at" to s.at, "s" to s.size, "d" to s.isDir)
            }
            val text = ClaudeJson.write(linkedMapOf<String, Any?>("v" to 1L, "root" to j.root, "at" to j.at, "summary" to j.summary, "steps" to steps))
            val tmp = File(f.parentFile, "$JOURNAL_FILE.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        } catch (t: Throwable) { }
    }

    // ------------------------------------------------------------ apply

    private fun resolve(moved: List<Pair<String, String>>, path: String): String {
        var p = path
        for ((from, to) in moved) {
            if (p == from) p = to
            else if (p.startsWith("$from/")) p = to + p.substring(from.length)
        }
        return p
    }

    private fun isDirIO(path: String): Boolean = try { File(path).isDirectory } catch (t: Throwable) { false }

    /**
     * Blocking. Renames without ever replacing anything: a name that differs only in case may be a
     * different file on a case-sensitive card (Fs.rename does not check that case), so a free name is
     * used instead. Returns the new path or null.
     */
    private fun renameKeepBoth(item: FileItem, newName: String): String? {
        val dir = item.parent
        val clash = newName != item.name && newName.equals(item.name, ignoreCase = true) &&
            (try { File(dir).list()?.contains(newName) } catch (t: Throwable) { null } ?: true)
        return (if (clash) null else Fs.rename(item, newName)) ?: Fs.rename(item, Fs.uniqueName(dir, newName))
    }

    /** Creates every missing folder from root down to rel. Returns the folder path, or null with a reason. */
    private suspend fun ensureDir(root: String, rel: String, steps: MutableList<ClaudeStep>): Pair<String?, String?> {
        var cur = root
        if (rel.isEmpty()) return root to null
        for (seg in rel.split('/')) {
            val next = joinPath(cur, seg)
            val exists = withContext(Dispatchers.IO) { Fs.exists(next) }
            if (exists) {
                if (!withContext(Dispatchers.IO) { isDirIO(next) || Fs.itemOf(next)?.isDir == true }) return null to "A file named \"$seg\" is in the way"
            } else {
                val made = withContext(Dispatchers.IO) { Fs.mkdir(cur, seg) } ?: return null to "Could not create the folder \"$seg\""
                steps.add(ClaudeStep("mkdir", made))
            }
            cur = next
        }
        return cur to null
    }

    private fun show(rel: String): String = if (rel.length > 80) "..." + rel.takeLast(77) else rel

    /**
     * Runs the ticked actions in the order given (already ordered by ClaudePlan.validate). Call from
     * the main thread: file work runs on Dispatchers.IO, tags are written on the main thread.
     * Nothing is ever overwritten (Conflict.KEEP_BOTH) and nothing is deleted permanently.
     */
    suspend fun apply(
        ctx: Context,
        root: String,
        summary: String,
        actions: List<CheckedAction>,
        cancel: AtomicBoolean,
        progress: (OpState) -> Unit,
    ): ClaudeRunResult {
        val app = ctx.applicationContext
        val steps = ArrayList<ClaudeStep>()
        val notes = ArrayList<String>()
        val moved = ArrayList<Pair<String, String>>()
        val at = System.currentTimeMillis()
        var done = 0
        var skipped = 0
        var failed = 0
        val cb = OpCallbacks(isActive = { !cancel.get() })
        fun note(s: String) { if (notes.size < 300) notes.add(s) }
        fun journal() = ClaudeJournal(root, at, summary, steps.toList())

        val rootIssue = withContext(Dispatchers.IO) { rootCheck(app, root) }
        if (rootIssue != null) return ClaudeRunResult(0, 0, actions.size, listOf(rootIssue), false, null)
        val rootAbs = root.trim().trimEnd('/')
        val volume = withContext(Dispatchers.IO) { volumeOf(app, rootAbs) }
        var savedSteps = 0
        var savedAt = System.currentTimeMillis()

        for ((i, a) in actions.withIndex()) {
            if (cancel.get()) break
            if (!a.ok || a.op == null) continue
            // Save the undo record as we go (at most about once a second), so a crash or a killed app keeps it.
            if (steps.size > savedSteps && System.currentTimeMillis() - savedAt > 1000) {
                val j = journal()
                withContext(Dispatchers.IO) { saveJournal(app, j) }
                savedSteps = steps.size
                savedAt = System.currentTimeMillis()
            }
            progress(OpState("Applying the plan", "${i + 1} of ${actions.size}  ·  " + nameOf(a.path), 0, 0))
            // Never act through a link, whatever the plan says (checked again here, just before acting).
            val linked = withContext(Dispatchers.IO) {
                val rels = ArrayList<String>()
                rels.add(resolve(moved, ClaudePlan.abs(rootAbs, a.path)).removePrefix("$rootAbs/"))
                if (a.op == PlanOp.MOVE || a.op == PlanOp.RENAME) rels.add(a.destDir)
                rels.any { r -> r.startsWith("/") || !safeInside(volume, rootAbs, r) }
            }
            if (linked) { skipped++; note("${show(a.path)}: goes through a link to another place, left alone"); continue }
            try {
                when (a.op) {
                    PlanOp.MKDIR -> {
                        val target = ClaudePlan.abs(root, a.path)
                        val existed = withContext(Dispatchers.IO) { Fs.exists(target) && isDirIO(target) }
                        if (existed) { skipped++; note("New folder ${show(a.path)}: already exists") }
                        else {
                            val (dir, why) = ensureDir(root, a.path, steps)
                            if (dir != null) done++ else { failed++; note("New folder ${show(a.path)}: ${why ?: "failed"}") }
                        }
                    }
                    PlanOp.MOVE, PlanOp.RENAME -> {
                        val src = resolve(moved, ClaudePlan.abs(root, a.path))
                        val item = withContext(Dispatchers.IO) { Fs.itemOf(src) }
                        if (item == null) { skipped++; note("${show(a.path)}: no longer exists"); continue }
                        val (destDir, why) = ensureDir(root, a.destDir, steps)
                        if (destDir == null) { failed++; note("${show(a.path)}: ${why ?: "the destination is not usable"}"); continue }
                        val sameFolder = parentOf(src) == destDir.trimEnd('/')
                        var landed: String? = null
                        if (sameFolder) {
                            landed = withContext(Dispatchers.IO) { renameKeepBoth(item, a.newName) }
                        } else {
                            val r = withContext(Dispatchers.IO) { Fs.move(item, destDir, Conflict.KEEP_BOTH, cb) }
                            if (r == null) { failed++; note("${show(a.path)}: could not be moved"); continue }
                            if (r.isEmpty()) { skipped++; note("${show(a.path)}: skipped"); continue }
                            landed = r
                            if (nameOf(r) != a.newName && a.newName != item.name) {
                                val movedItem = withContext(Dispatchers.IO) { Fs.itemOf(r) }
                                if (movedItem != null) {
                                    val rn = withContext(Dispatchers.IO) { renameKeepBoth(movedItem, a.newName) }
                                    if (rn != null) landed = rn else note("${show(a.path)}: moved, but could not be renamed")
                                }
                            }
                        }
                        val f = landed
                        if (f == null) { failed++; note("${show(a.path)}: could not be renamed"); continue }
                        if (f != src) {
                            steps.add(ClaudeStep("move", src, f))
                            moved.add(src to f)
                            Store.pathChanged(src, f)
                            if (nameOf(f) != a.newName) note("${show(a.path)}: something was already there, kept both as \"${nameOf(f)}\"")
                        }
                        done++
                    }
                    PlanOp.TAG -> {
                        val target = resolve(moved, ClaudePlan.abs(root, a.path))
                        val exists = withContext(Dispatchers.IO) { Fs.exists(target) }
                        if (!exists) { skipped++; note("Tag ${show(a.path)}: no longer exists"); continue }
                        val old = Store.tags[target] ?: -1
                        val new = if (a.tag in TagColors.indices) a.tag else -1
                        if (old == new) { skipped++; continue }
                        Store.setTag(target, if (new < 0) null else new)
                        steps.add(ClaudeStep("tag", target, oldTag = old, newTag = new))
                        done++
                    }
                    PlanOp.TRASH -> {
                        val target = resolve(moved, ClaudePlan.abs(root, a.path))
                        val exists = withContext(Dispatchers.IO) { Fs.exists(target) }
                        if (!exists) { skipped++; note("${show(a.path)}: no longer exists"); continue }
                        val can = withContext(Dispatchers.IO) { Trash.canTrash(app, target) }
                        if (!can) { skipped++; note("${show(a.path)}: cannot go to the recycle bin, left in place"); continue }
                        val e = withContext(Dispatchers.IO) { Trash.moveToTrash(app, target) }
                        if (e == null) { skipped++; note("${show(a.path)}: could not be moved to the recycle bin, left in place"); continue }
                        steps.add(ClaudeStep("trash", e.trashPath, e.originalPath, at = e.deletedAt, size = e.size, isDir = e.isDir))
                        done++
                    }
                }
            } catch (t: Throwable) {
                failed++
                note("${show(a.path)}: " + (t.message ?: "failed"))
            }
        }
        val j = if (steps.isEmpty()) null else journal()
        if (j != null) withContext(Dispatchers.IO) { saveJournal(app, j) }
        return ClaudeRunResult(done, skipped, failed, notes, cancel.get(), j)
    }

    // ------------------------------------------------------------ undo

    /**
     * Reverses a journal, newest step first: moves and renames go back, created folders are removed
     * only when empty, tags are restored, recycled items come back. Main thread caller.
     * What could not be undone stays in the saved journal.
     */
    suspend fun undo(ctx: Context, j: ClaudeJournal, cancel: AtomicBoolean, progress: (OpState) -> Unit): ClaudeRunResult {
        val app = ctx.applicationContext
        val notes = ArrayList<String>()
        val left = ArrayList<ClaudeStep>()
        var done = 0
        var skipped = 0
        var failed = 0
        val cb = OpCallbacks(isActive = { !cancel.get() })
        val rootIssue = withContext(Dispatchers.IO) { rootCheck(app, j.root) }
        if (rootIssue != null) return ClaudeRunResult(0, 0, j.steps.size, listOf(rootIssue), false, j)
        val vol = withContext(Dispatchers.IO) { Fs.volumeRootOf(app, j.root.trim().trimEnd('/')) } ?: j.root
        val rev = j.steps.reversed()
        for ((i, s) in rev.withIndex()) {
            if (cancel.get()) { left.addAll(0, rev.subList(i, rev.size).reversed()); break }
            progress(OpState("Undoing the plan", "${i + 1} of ${rev.size}  ·  " + nameOf(s.a), 0, 0))
            // The undo file is checked again: a damaged or changed record is dropped, never acted on.
            val bad = ClaudePlan.journalStepProblem(j.root, s.kind, s.a, s.b)
                ?: withContext(Dispatchers.IO) {
                    val paths = when (s.kind) { "move" -> listOf(s.a, s.b); "trash" -> listOf(s.b); else -> listOf(s.a) }
                    if (paths.any { linkBelow(vol, it) }) "goes through a link to another place" else null
                }
            if (bad != null) { skipped++; notes.add(nameOf(s.a) + ": not undone (" + bad.replaceFirstChar { it.lowercase(Locale.ROOT) } + ")"); continue }
            try {
                when (s.kind) {
                    "move" -> {
                        val item = withContext(Dispatchers.IO) { Fs.itemOf(s.b) }
                        if (item == null) { skipped++; notes.add(nameOf(s.b) + ": no longer there, cannot move it back") }
                        else {
                            val backDir = parentOf(s.a)
                            val backName = nameOf(s.a)
                            val result: String? = withContext(Dispatchers.IO) {
                                if (parentOf(s.b) == backDir) {
                                    renameKeepBoth(item, backName)
                                } else {
                                    if (!File(backDir).isDirectory) File(backDir).mkdirs()
                                    val r = Fs.move(item, backDir, Conflict.KEEP_BOTH, cb)
                                    if (r.isNullOrEmpty()) null
                                    else if (nameOf(r) == backName) r
                                    else {
                                        val mi = Fs.itemOf(r)
                                        (if (mi != null) renameKeepBoth(mi, backName) else null) ?: r
                                    }
                                }
                            }
                            if (result == null) { failed++; left.add(0, s); notes.add(nameOf(s.b) + ": could not be moved back") }
                            else {
                                Store.pathChanged(s.b, result)
                                if (result != s.a) notes.add(nameOf(s.a) + ": something new is in its old place, kept both as \"${nameOf(result)}\"")
                                done++
                            }
                        }
                    }
                    "mkdir" -> {
                        val removed = withContext(Dispatchers.IO) {
                            val f = File(s.a)
                            when {
                                !f.exists() -> true
                                !f.isDirectory -> false
                                f.list()?.isEmpty() == true -> f.delete()
                                else -> false
                            }
                        }
                        if (removed) done++ else { skipped++; notes.add(nameOf(s.a) + ": folder kept because it is not empty") }
                    }
                    "tag" -> {
                        Store.setTag(s.a, if (s.oldTag in TagColors.indices) s.oldTag else null)
                        done++
                    }
                    "trash" -> {
                        val e = TrashEntry(s.a, s.b, s.at, s.size, s.isDir)
                        val r = withContext(Dispatchers.IO) { Trash.restore(app, e) }
                        if (r == null) { failed++; left.add(0, s); notes.add(nameOf(s.b) + ": could not be restored from the recycle bin") }
                        else {
                            if (r != s.b) notes.add(nameOf(s.b) + ": restored as \"${nameOf(r)}\"")
                            done++
                        }
                    }
                    else -> skipped++
                }
            } catch (t: Throwable) {
                failed++
                left.add(0, s)
                notes.add(nameOf(s.a) + ": " + (t.message ?: "failed"))
            }
        }
        val rest = if (left.isEmpty()) null else j.copy(steps = left)
        withContext(Dispatchers.IO) { saveJournal(app, rest) }
        return ClaudeRunResult(done, skipped, failed, notes, cancel.get(), rest)
    }
}
