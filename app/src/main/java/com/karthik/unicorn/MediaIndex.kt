package com.karthik.unicorn

import android.content.Context
import android.provider.MediaStore
import java.io.File

/** MediaStore-backed queries (instant, all volumes, no hidden files). Blocking; never throws. */
object MediaIndex {
    private val DOC_EXTS = listOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "txt", "rtf", "epub", "csv")
    private val APK_EXTS = listOf("apk")
    private val ARCHIVE_EXTS = listOf("zip", "rar", "7z", "tar", "gz")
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
