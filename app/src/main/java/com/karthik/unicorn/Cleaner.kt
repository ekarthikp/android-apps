package com.karthik.unicorn

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import java.io.File
import java.io.FileInputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.PriorityQueue

// ======================= pure part (java.* only; tested with tools/ktrun.sh) =======================

/** Live progress of a long job. Written by the worker thread, polled by the UI. */
class ScanProgress {
    @Volatile var files: Int = 0
    @Volatile var current: String = ""
    @Volatile var done: Int = 0
    @Volatile var total: Int = 0
}

/** One folder in the storage map. Sizes include everything below it. */
class FolderNode(val path: String) {
    var bytes: Long = 0
    var files: Int = 0
    val kindBytes: LongArray = LongArray(FileKind.entries.size)
    /** Paths of the direct sub-folders. */
    val folders: ArrayList<String> = ArrayList()
    /** The biggest files directly in this folder (at most KEEP_DIRECT), biggest first after the scan. */
    val topFiles: ArrayList<FileItem> = ArrayList()
    var directBytes: Long = 0
    var directFiles: Int = 0
    /** True when the size came from the elevated shell (`du`), not from walking. */
    var viaShell: Boolean = false

    /** The file kind that takes the most space in this folder. */
    fun mainKind(): FileKind {
        var best = -1
        var bestBytes = 0L
        for (i in kindBytes.indices) if (kindBytes[i] > bestBytes) { bestBytes = kindBytes[i]; best = i }
        return if (best < 0) FileKind.FOLDER else FileKind.entries[best]
    }

    companion object { const val KEEP_DIRECT = 24 }
}

/** One child of a folder in the storage map: a sub-folder, a file, or the remaining small items. */
data class MapEntry(
    val path: String,
    val name: String,
    val bytes: Long,
    val isDir: Boolean,
    val kind: FileKind,
    val count: Int,
    val rest: Boolean = false,
)

/** Result of a storage scan. `complete` is false when the scan was cancelled. */
class StorageScan(
    val root: String,
    val nodes: Map<String, FolderNode>,
    val largest: List<FileItem>,
    val complete: Boolean,
) {
    val total: Long get() = nodes[root]?.bytes ?: 0L
    val fileCount: Int get() = nodes[root]?.files ?: 0

    fun node(path: String): FolderNode? = nodes[path]

    /** Bytes per file kind under `path`, biggest first, zero kinds left out. */
    fun kindTotals(path: String = root): List<Pair<FileKind, Long>> {
        val n = nodes[path] ?: return emptyList()
        return FileKind.entries.mapNotNull { k -> val b = n.kindBytes[k.ordinal]; if (b > 0) k to b else null }
            .sortedByDescending { it.second }
    }

    /** Children of a folder for the map and the list, biggest first. At most `max` entries; the rest is merged into one. */
    fun children(path: String, max: Int = 80): List<MapEntry> {
        val n = nodes[path] ?: return emptyList()
        val out = ArrayList<MapEntry>()
        for (c in n.folders) {
            val cn = nodes[c] ?: continue
            out.add(MapEntry(c, nameOf(c), cn.bytes, true, cn.mainKind(), cn.files))
        }
        var shownBytes = 0L
        for (f in n.topFiles) {
            out.add(MapEntry(f.path, f.name, f.size, false, f.kind, 1))
            shownBytes += f.size
        }
        val hiddenFiles = n.directFiles - n.topFiles.size
        val hiddenBytes = n.directBytes - shownBytes
        val sorted = out.sortedByDescending { it.bytes }
        val keep = ArrayList(sorted.take(max - 1))
        var restBytes = hiddenBytes.coerceAtLeast(0)
        var restCount = hiddenFiles.coerceAtLeast(0)
        for (e in sorted.drop(max - 1)) { restBytes += e.bytes; restCount += e.count }
        if (restCount > 0 || restBytes > 0) {
            keep.add(MapEntry(path, "$restCount other items", restBytes, false, FileKind.OTHER, restCount, rest = true))
        }
        return keep.sortedByDescending { it.bytes }
    }
}

/** A rectangle of the treemap; `index` points into the values given to `squarify`. */
data class TreeTile(val index: Int, val x: Float, val y: Float, val w: Float, val h: Float) {
    fun contains(px: Float, py: Float): Boolean = px >= x && px < x + w && py >= y && py < y + h
}

/**
 * Squarified treemap layout (Bruls, Huizing, van Wijk). `values` must be sorted biggest first.
 * Values <= 0 get no tile.
 */
fun squarify(values: List<Double>, x: Float, y: Float, w: Float, h: Float): List<TreeTile> {
    val idx = values.indices.filter { values[it] > 0.0 }
    val total = idx.sumOf { values[it] }
    if (idx.isEmpty() || total <= 0.0 || w <= 0f || h <= 0f) return emptyList()
    val scale = w.toDouble() * h.toDouble() / total
    val a = idx.map { values[it] * scale }
    val out = ArrayList<TreeTile>(a.size)
    var rx = x.toDouble()
    var ry = y.toDouble()
    var rw = w.toDouble()
    var rh = h.toDouble()
    var i = 0
    fun worst(sum: Double, maxA: Double, minA: Double, s: Double): Double {
        if (sum <= 0.0 || minA <= 0.0 || s <= 0.0) return Double.MAX_VALUE
        return maxOf(s * s * maxA / (sum * sum), sum * sum / (s * s * minA))
    }
    while (i < a.size) {
        val short = minOf(rw, rh)
        var sum = a[i]
        var j = i + 1
        var best = worst(sum, a[i], a[i], short)
        while (j < a.size) {
            val ns = sum + a[j]
            val wr = worst(ns, a[i], a[j], short)
            if (wr > best) break
            best = wr
            sum = ns
            j++
        }
        val last = j >= a.size
        if (rw >= rh) {
            val sw = if (last) rw else if (rh > 0) sum / rh else 0.0
            var cy = ry
            for (k in i until j) {
                val th = if (k == j - 1) (ry + rh - cy) else if (sw > 0) a[k] / sw else 0.0
                out.add(TreeTile(idx[k], rx.toFloat(), cy.toFloat(), sw.toFloat(), th.toFloat()))
                cy += th
            }
            rx += sw
            rw -= sw
        } else {
            val sh = if (last) rh else if (rw > 0) sum / rw else 0.0
            var cx = rx
            for (k in i until j) {
                val tw = if (k == j - 1) (rx + rw - cx) else if (sh > 0) a[k] / sh else 0.0
                out.add(TreeTile(idx[k], cx.toFloat(), ry.toFloat(), tw.toFloat(), sh.toFloat()))
                cx += tw
            }
            ry += sh
            rh -= sh
        }
        i = j
    }
    return out
}

/** Parses `du -k -d 1` output ("<kb>\t<path>" per line) into (path without trailing slash, bytes). */
fun parseDu(out: String): List<Pair<String, Long>> {
    val rows = ArrayList<Pair<String, Long>>()
    for (raw in out.lineSequence()) {
        val line = raw.trim()
        if (line.isEmpty()) continue
        val cut = line.indexOfFirst { it == '\t' || it == ' ' }
        if (cut <= 0) continue
        val kb = line.substring(0, cut).toLongOrNull() ?: continue
        var p = line.substring(cut + 1).trim()
        if (p.length > 1) p = p.trimEnd('/')
        if (p.isEmpty()) continue
        rows.add(p to kb * 1024L)
    }
    return rows
}

private val JUNK_EXT = setOf("tmp", "temp", "log", "bak", "old", "crdownload")
private val JUNK_NAMES = setOf("thumbs.db", ".ds_store")

/** Temp, log and leftover files the cleaner offers to remove. */
fun isJunkName(name: String): Boolean {
    val low = name.lowercase()
    return low in JUNK_NAMES || extOf(low) in JUNK_EXT
}

/** Extensions of pure temp/cache files: safe to pre-select. (.bak, .old and .log can be the user's own files.) */
private val CACHE_JUNK_EXT = setOf("tmp", "temp", "crdownload")

/** True for temp/cache junk that can be pre-selected: *.tmp, *.temp, *.crdownload, thumbs.db, .DS_Store. */
fun isCacheJunkName(name: String): Boolean {
    val low = name.lowercase()
    return low in JUNK_NAMES || extOf(low) in CACHE_JUNK_EXT
}

/**
 * True when a junk item may be selected by default: temp/cache files and .thumbnails cache folders.
 * Empty folders (`emptyDirs`), *.bak, *.old and *.log files are never pre-selected.
 */
fun isPreselectedJunk(item: FileItem, emptyDirs: Set<String>): Boolean =
    if (item.isDir) item.path !in emptyDirs && item.name == ".thumbnails"
    else isCacheJunkName(item.name)

/** Standard top-level folders of shared storage; never offered as empty-folder junk. */
private val CLEANER_STANDARD_DIRS = setOf(
    "music", "movies", "pictures", "documents", "download", "dcim", "alarms", "notifications",
    "podcasts", "ringtones", "audiobooks", "recordings", "android",
)

/** True when `path` is a standard folder (Music, DCIM, Download, ...) directly inside `root`. */
fun isStandardTopDir(root: String, path: String): Boolean {
    val r = root.trimEnd('/').ifEmpty { "/" }
    val p = path.trimEnd('/')
    return parentOf(p) == r && nameOf(p).lowercase() in CLEANER_STANDARD_DIRS
}

/** 64-bit difference hash from 72 grey values (9 wide, 8 tall, row by row). */
fun dHash(grey: IntArray): Long {
    require(grey.size >= 72) { "need 72 grey values" }
    var h = 0L
    var bit = 0
    for (y in 0 until 8) {
        for (x in 0 until 8) {
            if (grey[y * 9 + x] > grey[y * 9 + x + 1]) h = h or (1L shl bit)
            bit++
        }
    }
    return h
}

fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

/**
 * Groups items whose hashes differ by at most `maxBits` bits from the group's first item.
 * Only groups of two or more are returned; each group is sorted oldest first.
 */
fun groupSimilar(items: List<Pair<FileItem, Long>>, maxBits: Int = 6, isActive: () -> Boolean = { true }): List<List<FileItem>> {
    val used = BooleanArray(items.size)
    val groups = ArrayList<List<FileItem>>()
    for (i in items.indices) {
        if (!isActive()) break
        if (used[i]) continue
        val seed = items[i].second
        val g = ArrayList<FileItem>()
        g.add(items[i].first)
        for (j in i + 1 until items.size) {
            if (!used[j] && hamming(seed, items[j].second) <= maxBits) {
                used[j] = true
                g.add(items[j].first)
            }
        }
        if (g.size > 1) {
            used[i] = true
            groups.add(g.sortedBy { it.modified })
        }
    }
    return groups.sortedByDescending { g -> g.drop(1).sumOf { it.size } }
}

/**
 * Finds identical files: same size, then same hash of the head, then same full hash.
 * Files smaller than `minSize` are ignored. Groups are sorted by reclaimable bytes, each group oldest first.
 */
fun findDuplicates(
    files: List<FileItem>,
    headHash: (FileItem) -> String?,
    fullHash: (FileItem) -> String?,
    minSize: Long = 64L * 1024,
    headBytes: Long = 64L * 1024,
    isActive: () -> Boolean = { true },
    onStep: (done: Int, total: Int) -> Unit = { _, _ -> },
): List<List<FileItem>> {
    val bySize = files.asSequence().filter { !it.isDir && it.size >= minSize }
        .distinctBy { it.path }.groupBy { it.size }.values.filter { it.size > 1 }
    val total = bySize.sumOf { it.size }
    var done = 0
    val result = ArrayList<List<FileItem>>()
    for (sameSize in bySize) {
        if (!isActive()) break
        val byHead = HashMap<String, MutableList<FileItem>>()
        for (f in sameSize) {
            if (!isActive()) break
            val h = headHash(f)
            done++
            onStep(done, total)
            if (h != null) byHead.getOrPut(h) { ArrayList() }.add(f)
        }
        for (cand in byHead.values) {
            if (cand.size < 2) continue
            if (cand[0].size <= headBytes) { result.add(cand.sortedBy { it.modified }); continue }
            val byFull = HashMap<String, MutableList<FileItem>>()
            for (f in cand) {
                if (!isActive()) break
                val h = fullHash(f) ?: continue
                byFull.getOrPut(h) { ArrayList() }.add(f)
            }
            for (g in byFull.values) if (g.size > 1) result.add(g.sortedBy { it.modified })
        }
    }
    return result.sortedByDescending { it[0].size * (it.size - 1) }
}

/** SHA-256 (lowercase hex) of the first `limit` bytes of a file, or of the whole file when limit < 0. */
fun sha256Of(path: String, limit: Long = -1, isActive: () -> Boolean = { true }): String? = try {
    val md = MessageDigest.getInstance("SHA-256")
    FileInputStream(path).use { input ->
        val buf = ByteArray(64 * 1024)
        var left = if (limit < 0) Long.MAX_VALUE else limit
        while (left > 0) {
            if (!isActive()) return null
            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n <= 0) break
            md.update(buf, 0, n)
            left -= n
        }
    }
    md.digest().joinToString("") { String.format("%02x", it.toInt() and 0xff) }
} catch (t: Throwable) { null }

/** Bytes that deleting all but the oldest of each group frees (grouped), or the sum of all sizes (flat). */
fun reclaimable(groups: List<List<FileItem>>, grouped: Boolean): Long =
    if (grouped) groups.sumOf { g -> g.sortedBy { it.modified }.drop(1).sumOf { it.size } }
    else groups.sumOf { g -> g.sumOf { it.size } }

/** Paths of every copy except the kept one (the oldest) in each group. */
fun allButKeptCopy(groups: List<List<FileItem>>): Set<String> =
    groups.flatMap { g -> g.sortedBy { it.modified }.drop(1).map { it.path } }.toSet()

/** Number of groups (of two or more files) in which every copy is selected. */
fun groupsLosingEveryCopy(groups: List<List<FileItem>>, selected: Set<String>): Int =
    groups.count { g -> g.size > 1 && g.all { it.path in selected } }

/** What happened to one item the cleaner was asked to delete. */
enum class CleanOutcome { TRASHED, DELETED, SKIPPED, FAILED }

/**
 * Deletes an "empty folder" only if it is still an empty folder right now. Never recursive:
 * `File.delete()` refuses a folder that gained content after the check. SKIPPED when it is no
 * longer an empty folder (or is gone), DELETED when removed, FAILED otherwise.
 */
fun removeIfStillEmptyDir(path: String): CleanOutcome = try {
    val f = File(path)
    if (isLink(f) || !f.isDirectory) CleanOutcome.SKIPPED
    else {
        val names = f.list()
        when {
            names == null -> CleanOutcome.FAILED
            names.isNotEmpty() -> CleanOutcome.SKIPPED
            f.delete() -> CleanOutcome.DELETED
            !f.exists() -> CleanOutcome.SKIPPED
            (f.list()?.isNotEmpty() ?: false) -> CleanOutcome.SKIPPED
            else -> CleanOutcome.FAILED
        }
    }
} catch (t: Throwable) { CleanOutcome.FAILED }

/** Removes deleted paths (and anything inside deleted folders); grouped results drop groups left with one file. */
fun pruneGroups(groups: List<List<FileItem>>, gone: Set<String>, grouped: Boolean): List<List<FileItem>> {
    if (gone.isEmpty()) return groups
    val dirs = gone.map { it.trimEnd('/') + "/" }
    fun isGone(p: String) = p in gone || dirs.any { p.startsWith(it) }
    return groups.map { g -> g.filter { !isGone(it.path) } }.filter { if (grouped) it.size > 1 else it.isNotEmpty() }
}

/** What one walk of the storage finds for the cleaner. */
class CleanerWalk(
    val root: String,
    /** Files of 64 KB and more, for the duplicate finder. */
    val dupCandidates: List<FileItem>,
    /** Junk files and folders (temp and log files, empty folders, .thumbnails folders). */
    val junk: List<FileItem>,
    /** Files over 100 MB. */
    val large: List<FileItem>,
    /** Every file inside <root>/Download. */
    val downloads: List<FileItem>,
    val complete: Boolean,
    /** Paths in `junk` that are empty folders (re-check before deleting, never delete recursively). */
    val emptyDirs: Set<String> = emptySet(),
)

private fun isLink(f: File): Boolean = try { Files.isSymbolicLink(f.toPath()) } catch (t: Throwable) { false }

/**
 * Walks `root` once for the cleaner. Skips <root>/Android, the recycle bin folder (`trashDir`) and
 * symlinked folders.
 */
fun cleanerWalk(root: String, trashDir: String, largeBytes: Long, isActive: () -> Boolean, p: ScanProgress): CleanerWalk {
    val dup = ArrayList<FileItem>()
    val junk = ArrayList<FileItem>()
    val large = ArrayList<FileItem>()
    val downloads = ArrayList<FileItem>()
    val emptyDirs = HashSet<String>()
    val rootClean = root.trimEnd('/').ifEmpty { "/" }
    val androidDir = joinPath(rootClean, "Android")
    val downloadPrefix = joinPath(rootClean, "Download") + "/"
    val thumbParents = listOf(joinPath(rootClean, "DCIM") + "/", joinPath(rootClean, "Pictures") + "/")
    var stopped = false

    fun walk(dir: File, path: String): Long {
        p.current = path
        val list = try { dir.listFiles() } catch (t: Throwable) { null } ?: return 0L
        if (list.isEmpty() && path != rootClean) {
            if (!isStandardTopDir(rootClean, path)) {
                junk.add(FileItem(path, nameOf(path), true, 0L, dir.lastModified()))
                emptyDirs.add(path)
            }
            return 0L
        }
        var bytes = 0L
        for (f in list) {
            if (!isActive()) { stopped = true; break }
            val name = f.name
            val fp = joinPath(path, name)
            if (isLink(f)) continue
            if (f.isDirectory) {
                if (name == trashDir || fp == androidDir) continue
                val sub = walk(f, fp)
                bytes += sub
                if (name == ".thumbnails" && thumbParents.any { (fp + "/").startsWith(it) }) {
                    junk.add(FileItem(fp, name, true, sub, f.lastModified()))
                }
            } else {
                val len = f.length()
                bytes += len
                p.files++
                val item = FileItem(fp, name, false, len, f.lastModified())
                if (len >= 64L * 1024) dup.add(item)
                if (isJunkName(name)) junk.add(item)
                if (len > largeBytes) large.add(item)
                if (fp.startsWith(downloadPrefix)) downloads.add(item)
            }
        }
        return bytes
    }

    walk(File(rootClean), rootClean)
    // A .thumbnails folder that is also empty must not be listed twice; a file inside a listed folder is fine.
    val junkUnique = junk.distinctBy { it.path }.sortedByDescending { it.size }
    return CleanerWalk(rootClean, dup, junkUnique, large.sortedByDescending { it.size },
        downloads, complete = !stopped, emptyDirs = emptyDirs)
}

/**
 * Walks `root` once for the storage map: folder sizes, bytes per kind, file counts and the
 * `keepLargest` biggest files. Skips symlinked folders and the recycle bin folder.
 */
fun storageWalk(root: String, trashDir: String, isActive: () -> Boolean, p: ScanProgress, keepLargest: Int = 200): StorageScan {
    val rootClean = root.trimEnd('/').ifEmpty { "/" }
    val nodes = HashMap<String, FolderNode>()
    val heap = PriorityQueue<FileItem>(keepLargest + 1, compareBy { it.size })
    var stopped = false

    fun keepTop(list: ArrayList<FileItem>, item: FileItem) {
        if (list.size < FolderNode.KEEP_DIRECT) { list.add(item); return }
        var mi = 0
        for (k in 1 until list.size) if (list[k].size < list[mi].size) mi = k
        if (item.size > list[mi].size) list[mi] = item
    }

    fun walk(dir: File, path: String): FolderNode {
        val node = FolderNode(path)
        nodes[path] = node
        p.current = path
        val list = try { dir.listFiles() } catch (t: Throwable) { null } ?: return node
        for (f in list) {
            if (!isActive()) { stopped = true; break }
            val name = f.name
            if (isLink(f)) continue
            val fp = joinPath(path, name)
            if (f.isDirectory) {
                if (name == trashDir) continue
                val c = walk(f, fp)
                node.folders.add(c.path)
                node.bytes += c.bytes
                node.files += c.files
                for (k in node.kindBytes.indices) node.kindBytes[k] += c.kindBytes[k]
            } else {
                val len = f.length()
                val kind = kindOfName(name)
                node.bytes += len
                node.files++
                node.kindBytes[kind.ordinal] += len
                node.directBytes += len
                node.directFiles++
                p.files++
                val small = node.topFiles.size >= FolderNode.KEEP_DIRECT && node.topFiles.all { it.size >= len }
                val heapFull = heap.size >= keepLargest && (heap.peek()?.size ?: 0L) >= len
                if (!small || !heapFull) {
                    val item = FileItem(fp, name, false, len, f.lastModified())
                    if (!small) keepTop(node.topFiles, item)
                    if (!heapFull) {
                        heap.offer(item)
                        if (heap.size > keepLargest) heap.poll()
                    }
                }
            }
        }
        node.topFiles.sortByDescending { it.size }
        return node
    }

    walk(File(rootClean), rootClean)
    val largest = ArrayList(heap).sortedByDescending { it.size }
    return StorageScan(rootClean, nodes, largest, complete = !stopped)
}

/**
 * Adds `du` results for a folder the app cannot read (Android/data, Android/obb) into the scan and
 * rolls the extra bytes up into every parent up to the root.
 */
fun mergeDu(nodes: MutableMap<String, FolderNode>, root: String, dir: String, rows: List<Pair<String, Long>>) {
    val total = rows.firstOrNull { it.first == dir }?.second ?: return
    var node = nodes[dir]
    if (node == null) {
        val parent = nodes[parentOf(dir)] ?: return
        node = FolderNode(dir)
        nodes[dir] = node
        parent.folders.add(dir)
    }
    node.viaShell = true
    val other = FileKind.OTHER.ordinal
    for ((cp, cb) in rows) {
        if (cp == dir || parentOf(cp) != dir) continue
        val existing = nodes[cp]
        if (existing == null) {
            val c = FolderNode(cp)
            c.bytes = cb
            c.kindBytes[other] = cb
            c.viaShell = true
            nodes[cp] = c
            node.folders.add(cp)
        } else if (existing.bytes < cb) {
            existing.kindBytes[other] += cb - existing.bytes
            existing.bytes = cb
            existing.viaShell = true
        }
    }
    val delta = total - node.bytes
    if (delta <= 0) return
    node.bytes += delta
    node.kindBytes[other] += delta
    var p = parentOf(dir)
    while (true) {
        val n = nodes[p] ?: break
        n.bytes += delta
        n.kindBytes[other] += delta
        if (p == root || p == "/") break
        p = parentOf(p)
    }
}

// ======================= Android part =======================

/** Storage map and cleanup logic. Every function except `willTrash` blocks: call off the main thread. */
object Cleaner {
    const val LARGE_BYTES = 100L * 1024 * 1024
    const val OLD_DOWNLOAD_DAYS = 90
    const val MAX_PHOTOS = 4000

    /** Storage map of `root`, with Android/data and Android/obb sizes from the elevated shell when it is available. */
    fun scan(root: String, isActive: () -> Boolean, p: ScanProgress): StorageScan {
        val s = storageWalk(root, Trash.DIR_NAME, isActive, p)
        val nodes = s.nodes as? MutableMap<String, FolderNode> ?: return s
        try {
            if (isActive() && PrivShell.available()) {
                for (sub in listOf("Android/data", "Android/obb")) {
                    if (!isActive()) break
                    val dir = joinPath(s.root, sub)
                    p.current = dir
                    val r = PrivShell.run("du -k -d 1 " + shq(dir))
                    if (r.out.isBlank()) continue
                    mergeDu(nodes, s.root, dir, parseDu(r.out))
                }
            }
        } catch (t: Throwable) {
            // Elevated sizes are a bonus; the walked sizes stay valid.
        }
        return StorageScan(s.root, nodes, s.largest, s.complete && isActive())
    }

    /** One walk of `root` (Android/ and the recycle bin left out) shared by the junk, large file and download finders. */
    fun walk(root: String, isActive: () -> Boolean, p: ScanProgress): CleanerWalk =
        cleanerWalk(root, Trash.DIR_NAME, LARGE_BYTES, isActive, p)

    /** Files in Download not modified for 90 days, oldest first. */
    fun oldDownloads(w: CleanerWalk, now: Long = System.currentTimeMillis()): List<FileItem> {
        val limit = now - OLD_DOWNLOAD_DAYS * 24L * 3600 * 1000
        return w.downloads.filter { it.modified in 1 until limit }.sortedBy { it.modified }
    }

    /** Groups of identical files among the walk's candidates. */
    fun duplicates(w: CleanerWalk, isActive: () -> Boolean, p: ScanProgress): List<List<FileItem>> =
        findDuplicates(
            w.dupCandidates,
            headHash = { sha256Of(it.path, 64L * 1024, isActive) },
            fullHash = { p.current = it.name; sha256Of(it.path, -1, isActive) },
            isActive = isActive,
            onStep = { d, t -> p.done = d; p.total = t },
        )

    /** Groups of visually similar photos (newest 4000 images from the media index). */
    fun similarPhotos(ctx: Context, isActive: () -> Boolean, p: ScanProgress): List<List<FileItem>> {
        val images = try { MediaIndex.query(ctx, Category.IMAGES) } catch (t: Throwable) { emptyList() }
            .filter { !it.isDir && it.size > 0 && !it.path.contains("/" + Trash.DIR_NAME + "/") }
            .distinctBy { it.path }
            .sortedByDescending { it.modified }
            .take(MAX_PHOTOS)
        p.total = images.size
        val hashed = ArrayList<Pair<FileItem, Long>>()
        for ((i, item) in images.withIndex()) {
            if (!isActive()) break
            p.done = i + 1
            p.current = item.name
            val h = photoHash(item.path) ?: continue
            hashed.add(item to h)
        }
        return groupSimilar(hashed, 6, isActive)
    }

    /** Difference hash of an image file, or null when it cannot be decoded. */
    fun photoHash(path: String): Long? {
        var src: Bitmap? = null
        var small: Bitmap? = null
        return try {
            src = Thumbs.decodeSampled(path, 32) ?: return null
            small = Bitmap.createScaledBitmap(src, 9, 8, true)
            val px = IntArray(72)
            small.getPixels(px, 0, 9, 0, 0, 9, 8)
            val grey = IntArray(72)
            for (i in 0 until 72) {
                val c = px[i]
                val r = (c shr 16) and 0xff
                val g = (c shr 8) and 0xff
                val b = c and 0xff
                grey[i] = (r * 299 + g * 587 + b * 114) / 1000
            }
            dHash(grey)
        } catch (t: Throwable) {
            null
        } finally {
            try {
                if (small != null && small !== src) small.recycle()
                src?.recycle()
            } catch (t: Throwable) { }
        }
    }

    /** Installer APKs in Download whose app is already installed at the same or a newer version. */
    fun installedApks(ctx: Context, w: CleanerWalk, isActive: () -> Boolean): List<FileItem> {
        val pm = ctx.packageManager
        val out = ArrayList<FileItem>()
        for (f in w.downloads) {
            if (!isActive()) break
            if (f.ext != "apk") continue
            try {
                val arch: PackageInfo = pm.getPackageArchiveInfo(f.path, 0) ?: continue
                val inst: PackageInfo = try {
                    pm.getPackageInfo(arch.packageName, 0)
                } catch (e: PackageManager.NameNotFoundException) {
                    null
                } ?: continue
                if (versionOf(inst) >= versionOf(arch)) out.add(f)
            } catch (t: Throwable) {
                // Unreadable or broken APK: leave it alone.
            }
        }
        return out.sortedByDescending { it.size }
    }

    @Suppress("DEPRECATION")
    private fun versionOf(p: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()

    /** True when a delete of `path` goes to the recycle bin. */
    fun willTrash(ctx: Context, path: String): Boolean =
        Store.settings.useTrash && try { Trash.canTrash(ctx, path) } catch (t: Throwable) { false }

    /** Deletes one item: to the recycle bin when enabled and possible, otherwise permanently. */
    fun remove(ctx: Context, item: FileItem, isActive: () -> Boolean = { true }): Boolean = try {
        if (willTrash(ctx, item.path)) Trash.moveToTrash(ctx, item.path) != null
        else Fs.delete(item, OpCallbacks(isActive = isActive))
    } catch (t: Throwable) { false }

    /**
     * Deletes one cleaner item and says how. Paths in `emptyDirs` are deleted only if they are still
     * empty folders right now, and never recursively (SKIPPED when something was added since the scan).
     */
    fun removeItem(ctx: Context, item: FileItem, emptyDirs: Set<String>, isActive: () -> Boolean = { true }): CleanOutcome = try {
        if (item.isDir && item.path in emptyDirs) {
            removeIfStillEmptyDir(item.path)
        } else if (willTrash(ctx, item.path)) {
            if (Trash.moveToTrash(ctx, item.path) != null) CleanOutcome.TRASHED else CleanOutcome.FAILED
        } else {
            if (Fs.delete(item, OpCallbacks(isActive = isActive))) CleanOutcome.DELETED else CleanOutcome.FAILED
        }
    } catch (t: Throwable) { CleanOutcome.FAILED }
}
