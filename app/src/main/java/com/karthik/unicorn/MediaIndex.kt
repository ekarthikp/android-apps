package com.karthik.unicorn

import android.content.Context
import android.database.Cursor
import android.os.Build
import android.provider.MediaStore
import java.io.File

/** MediaStore-backed queries (instant, all volumes, no hidden files). Blocking; never throws. */
object MediaIndex {
    private val DOC_EXTS = listOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "txt", "rtf", "epub", "csv")
    private val APK_EXTS = listOf("apk")
    private val ARCHIVE_EXTS = listOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "zst", "iso", "cab", "lzh", "deb", "rpm")
    private const val LARGE_BYTES = 52428800L
    private const val TRASH_SEGMENT = "/" + Trash.DIR_NAME + "/"

    private val PROJECTION = arrayOf(
        MediaStore.Files.FileColumns.DATA,
        MediaStore.Files.FileColumns.SIZE,
        MediaStore.Files.FileColumns.DATE_MODIFIED,
    )

    private fun extSelection(exts: List<String>): Pair<String, Array<String>> =
        "(" + exts.joinToString(" OR ") { "_data LIKE ?" } + ")" to exts.map { "%.$it" }.toTypedArray()

    fun query(ctx: Context, cat: Category, limit: Int = 5000): List<FileItem> {
        val sel: String
        val args: Array<String>?
        var order = "date_modified DESC"
        var max = limit
        var dropFolders = false
        when (cat) {
            Category.IMAGES -> { sel = "media_type = ?"; args = arrayOf("1") }
            Category.VIDEOS -> { sel = "media_type = ?"; args = arrayOf("3") }
            Category.AUDIO -> { sel = "media_type = ?"; args = arrayOf("2") }
            Category.DOCS -> { val s = extSelection(DOC_EXTS); sel = s.first; args = s.second }
            Category.APKS -> { val s = extSelection(APK_EXTS); sel = s.first; args = s.second }
            Category.ARCHIVES -> { val s = extSelection(ARCHIVE_EXTS); sel = s.first; args = s.second }
            Category.RECENT -> {
                sel = "mime_type IS NOT NULL AND _size > 0"; args = null
                max = minOf(limit, 300)
                dropFolders = true
            }
            Category.LARGE -> {
                sel = "_size > ?"; args = arrayOf(LARGE_BYTES.toString())
                order = "_size DESC"
            }
        }
        return read(ctx, sel, args, order, max, dropFolders, null)
    }

    fun searchByName(ctx: Context, query: String, limit: Int = 500): List<FileItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val esc = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        return read(ctx, "_data LIKE ? ESCAPE '\\'", arrayOf("%$esc%"), "date_modified DESC", limit, false, q)
    }

    // ---------------------------------------------------------------- 2.0: smart search, home screen

    private fun like(s: String) = s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    /** Everything the index knows that fits the search, newest first, at most 3000. dir = only below this folder. */
    fun find(ctx: Context, q: SmartQuery, dir: String?, hidden: Boolean, isActive: () -> Boolean): List<FileItem> {
        val sel = ArrayList<String>()
        val args = ArrayList<String>()
        if (dir != null) { sel.add("_data LIKE ? ESCAPE '\\'"); args.add(like(dir.trimEnd('/')) + "/%") }
        // The index compares ASCII letters without case; words with accents are checked afterwards.
        for (w in q.words) if (w.all { it.code < 128 }) { sel.add("_data LIKE ? ESCAPE '\\'"); args.add("%" + like(w) + "%") }
        for (e in q.exts.take(1)) if (q.exts.size == 1) { sel.add("_data LIKE ?"); args.add("%.$e") }
        val only = q.kinds.singleOrNull()
        if (q.kindWords.isEmpty() && only != null) when (only) {
            FileKind.IMAGE -> sel.add("media_type = 1")
            FileKind.AUDIO -> sel.add("media_type = 2")
            FileKind.VIDEO -> sel.add("media_type = 3")
            else -> { }
        }
        if (q.minSize > 0) { sel.add("_size >= ?"); args.add(q.minSize.toString()) }
        if (q.maxSize != Long.MAX_VALUE) { sel.add("_size <= ?"); args.add(q.maxSize.toString()) }
        if (q.since > 0) { sel.add("date_modified >= ?"); args.add((q.since / 1000).toString()) }
        if (q.until != Long.MAX_VALUE) { sel.add("date_modified < ?"); args.add((q.until / 1000).toString()) }
        val out = ArrayList<FileItem>()
        scan(ctx, PROJECTION, if (sel.isEmpty()) null else sel.joinToString(" AND "), args.toTypedArray(), "date_modified DESC", isActive) { c ->
            val path = c.getString(0)
            if (path != null && !path.contains(TRASH_SEGMENT) && (hidden || !path.contains("/."))) {
                val size = c.getLong(1)
                val name = nameOf(path)
                val rough = FileItem(path, name, false, size, c.getLong(2) * 1000L)
                // Folders are in the index too, with no size: ask the disk only for those that could match.
                val maybe = size <= 0L || q.kinds.contains(FileKind.FOLDER)
                if (maybe || q.matches(rough)) {
                    val item = if (maybe) Fs.toItem(File(path)) else rough
                    if (q.matches(item) && (item.modified > 0 || File(path).exists())) out.add(item)
                }
            }
            out.size < 3000
        }
        return out
    }

    /** Documents and other files with readable text, newest first. */
    fun documents(ctx: Context, dir: String?, limit: Int = 4000): List<FileItem> {
        val out = ArrayList<FileItem>()
        val sel = if (dir == null) "_size > 0" else "_size > 0 AND _data LIKE ? ESCAPE '\\'"
        val args = if (dir == null) emptyArray() else arrayOf(like(dir.trimEnd('/')) + "/%")
        scan(ctx, PROJECTION, sel, args, "date_modified DESC", { true }) { c ->
            val path = c.getString(0)
            if (path != null && !path.contains(TRASH_SEGMENT) && FileText.canExtract(nameOf(path))) {
                out.add(FileItem(path, nameOf(path), false, c.getLong(1), c.getLong(2) * 1000L))
            }
            out.size < limit
        }
        return out
    }

    /** Bytes and number of files per kind, over everything in the index. */
    class Totals(val bytes: LongArray, val count: IntArray) {
        fun bytes(vararg k: FileKind): Long = k.sumOf { bytes[it.ordinal] }
        fun count(vararg k: FileKind): Int = k.sumOf { count[it.ordinal] }
    }

    fun totals(ctx: Context, root: String): Totals {
        val n = FileKind.entries.size
        val b = LongArray(n)
        val c = IntArray(n)
        val under = root.trimEnd('/') + "/"
        scan(ctx, arrayOf("_data", "_size"), "_size > 0", emptyArray(), null, { true }) { cur ->
            val path = cur.getString(0)
            if (path != null && path.startsWith(under) && !path.contains(TRASH_SEGMENT)) {
                val k = kindOfName(nameOf(path)).ordinal
                b[k] += cur.getLong(1)
                c[k]++
            }
            true
        }
        return Totals(b, c)
    }

    /** A new file and the app that saved it ("" when Android does not say). */
    class Fresh(val item: FileItem, val app: String, val added: Long)

    /** Downloads that aren't finished and scraps that apps leave behind: nobody is waiting to open those. */
    private val HALF_DONE = setOf("tmp", "temp", "part", "partial", "crdownload", "download")

    /** The newest files that arrived on the phone, whatever folder they went to. */
    fun justIn(ctx: Context, limit: Int): List<Fresh> {
        val out = ArrayList<Fresh>()
        val seen = HashSet<String>()
        val owner = Build.VERSION.SDK_INT >= 29
        val cols = if (owner) arrayOf("_data", "_size", "date_modified", "date_added", "owner_package_name") else arrayOf("_data", "_size", "date_modified", "date_added")
        scan(ctx, cols, "_size > 0 AND mime_type IS NOT NULL", emptyArray(), "date_added DESC", { true }) { c ->
            val path = c.getString(0)
            if (path != null && !path.contains(TRASH_SEGMENT) && !path.contains("/.") && !path.contains("/Android/") && extOf(nameOf(path)) !in HALF_DONE && seen.add(path)) {
                val f = File(path)
                if (f.isFile) {
                    val pkg = if (owner && !c.isNull(4)) c.getString(4) else null
                    out.add(Fresh(FileItem(path, f.name, false, f.length(), f.lastModified()), sourceOf(ctx, pkg, path), c.getLong(3) * 1000L))
                }
            }
            out.size < limit
        }
        return out
    }

    /** "WhatsApp", "Camera", "Chrome": from the app Android names, else from the folder. */
    private fun sourceOf(ctx: Context, pkg: String?, path: String): String {
        val low = path.lowercase()
        when {
            low.contains("/dcim/camera/") -> return "Camera"
            low.contains("/screenshots/") -> return "Screenshot"
            low.contains("whatsapp") -> return "WhatsApp"
            low.contains("telegram") -> return "Telegram"
        }
        if (pkg != null && pkg != ctx.packageName) {
            try {
                val pm = ctx.packageManager
                return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            } catch (t: Throwable) { }
        }
        return nameOf(parentOf(path))
    }

    private fun scan(
        ctx: Context, cols: Array<String>, sel: String?, args: Array<String>, order: String?, isActive: () -> Boolean, row: (Cursor) -> Boolean,
    ) {
        try {
            val c = ctx.contentResolver.query(MediaStore.Files.getContentUri("external"), cols, sel, if (args.isEmpty()) null else args, order) ?: return
            c.use { cur ->
                while (isActive() && cur.moveToNext()) {
                    val go = try { row(cur) } catch (t: Throwable) { true }
                    if (!go) break
                }
            }
        } catch (t: Throwable) { }
    }

    /** Reads rows until `max` items are collected. nameFilter: keep only rows whose file name contains it. */
    private fun read(
        ctx: Context, sel: String, args: Array<String>?, order: String, max: Int,
        dropFolders: Boolean, nameFilter: String?,
    ): List<FileItem> {
        val out = ArrayList<FileItem>()
        if (max <= 0) return out
        try {
            val uri = MediaStore.Files.getContentUri("external")
            val c = ctx.contentResolver.query(uri, PROJECTION, sel, args, order) ?: return out
            c.use { cur ->
                while (out.size < max && cur.moveToNext()) {
                    try {
                        if (cur.isNull(0)) continue
                        val path = cur.getString(0) ?: continue
                        if (path.isEmpty() || path.contains(TRASH_SEGMENT)) continue
                        val name = nameOf(path)
                        if (nameFilter != null && !name.contains(nameFilter, ignoreCase = true)) continue
                        val size = if (cur.isNull(1)) 0L else cur.getLong(1)
                        val modified = if (cur.isNull(2)) 0L else cur.getLong(2) * 1000L
                        val isDir = when {
                            dropFolders -> File(path).isDirectory
                            nameFilter != null -> size <= 0L && File(path).isDirectory
                            else -> false
                        }
                        if (isDir && dropFolders) continue
                        out.add(FileItem(path, name, isDir, if (isDir) 0L else size, modified))
                    } catch (t: Throwable) { }
                }
            }
        } catch (t: Throwable) { }
        return out
    }
}
