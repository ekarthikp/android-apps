package com.karthik.unicorn

import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** One file or folder. `viaShell` is true when it was listed through the elevated shell (Shizuku/root). */
data class FileItem(
    val path: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
    val viaShell: Boolean = false,
) {
    val isHidden: Boolean get() = name.startsWith(".")
    val ext: String get() = if (isDir) "" else extOf(name)
    val parent: String get() = parentOf(path)
    val kind: FileKind get() = if (isDir) FileKind.FOLDER else kindOfExt(ext)
}

enum class FileKind(val label: String) {
    FOLDER("Folders"), IMAGE("Images"), VIDEO("Videos"), AUDIO("Audio"), PDF("PDF"),
    DOC("Documents"), SHEET("Spreadsheets"), SLIDE("Slides"), TEXT("Text"), CODE("Code"),
    WEB("Web pages"), APK("Apps"), ARCHIVE("Archives"), MODEL("AI models"), OTHER("Other")
}

enum class SortBy(val label: String) { NAME("Name"), SIZE("Size"), DATE("Date modified"), TYPE("Type") }

/** Library categories backed by the system media index. */
enum class Category(val title: String) {
    IMAGES("Images"), VIDEOS("Videos"), AUDIO("Music"), DOCS("Documents"),
    APKS("APKs"), ARCHIVES("Archives"), RECENT("Timeline"), LARGE("Large files")
}

data class Volume(
    val path: String, val label: String, val removable: Boolean, val total: Long, val free: Long,
    val usb: Boolean = false, val readOnly: Boolean = false,
) {
    val used: Long get() = (total - free).coerceAtLeast(0)
}

/** Result of listing a folder. `restricted` = Android hides this folder and no elevated shell is active. */
data class Listing(
    val path: String,
    val items: List<FileItem>,
    val error: String? = null,
    val viaShell: Boolean = false,
    val restricted: Boolean = false,
)

data class DirStats(val bytes: Long, val files: Int, val folders: Int)

/** What to do when the destination already has an item with the same name. */
enum class Conflict(val label: String) {
    KEEP_BOTH("Keep both"), REPLACE("Replace"), SKIP("Skip"), KEEP_NEWER("Keep newer")
}

/** Passed to every long-running operation. Call `isActive()` often and stop when it is false. */
class OpCallbacks(
    val isActive: () -> Boolean = { true },
    val onProgress: (name: String, bytesDelta: Long) -> Unit = { _, _ -> },
    /** Files already at the destination with the same size and time count as done (used to resume a copy). */
    val skipSame: Boolean = false,
    /** Read each copy back and compare it with the original before it counts as done. */
    val verify: Boolean = false,
    /** Called once for every file that could not be handled, with a short reason for people. */
    val onProblem: (path: String, reason: String) -> Unit = { _, _ -> },
    /** Changes names the destination drive cannot store; null when it can store any name. */
    val fixName: ((String) -> String)? = null,
)

/** Progress of the running operation, shown by `ProgressDialog`. total <= 0 means unknown. */
data class OpState(val title: String, val detail: String = "", val done: Long = 0, val total: Long = 0)

data class TrashEntry(
    val trashPath: String,
    val originalPath: String,
    val deletedAt: Long,
    val size: Long,
    val isDir: Boolean,
)

/** Entry inside an archive. `path` uses '/' separators, has no leading or trailing slash. */
data class ArchiveEntry(
    val path: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
)

data class ShellResult(val code: Int, val out: String, val err: String) {
    val ok: Boolean get() = code == 0
}

private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "svg", "ico", "dng", "tif", "tiff")
private val VIDEO_EXT = setOf("mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v", "ts", "flv", "wmv", "mpg", "mpeg")
private val AUDIO_EXT = setOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "wma", "amr", "mid", "midi")
private val DOC_EXT = setOf("doc", "docx", "odt", "rtf", "epub")
private val SHEET_EXT = setOf("xls", "xlsx", "ods", "csv", "tsv")
private val SLIDE_EXT = setOf("ppt", "pptx", "odp")
private val TEXT_EXT = setOf("txt", "md", "markdown", "log", "ini", "cfg", "conf", "properties", "nfo", "srt", "vtt", "lrc", "env", "gitignore")
private val CODE_EXT = setOf(
    "json", "xml", "yml", "yaml", "toml", "kt", "kts", "java", "py", "js", "ts", "jsx", "tsx", "c", "h", "cpp", "hpp", "cs",
    "go", "rs", "rb", "php", "sh", "bash", "bat", "ps1", "sql", "css", "scss", "gradle", "swift", "dart", "lua", "pl", "r", "smali"
)
private val WEB_EXT = setOf("html", "htm", "xhtml", "mht", "mhtml")
/** Archives read by the native library: disc images, cab, lzh, zst, Linux packages and so on. */
internal val MORE_ARCHIVES = setOf("iso", "cab", "lzh", "lha", "tzst", "tlz", "cpio", "deb", "rpm", "xar", "zst", "lz4", "lzma", "lz", "z")
private val ARCHIVE_EXT = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "tbz2", "xz", "txz", "jar") + MORE_ARCHIVES
private val MODEL_EXT = setOf("litertlm", "task", "gguf", "tflite")

fun extOf(name: String): String {
    val i = name.lastIndexOf('.')
    return if (i <= 0 || i == name.length - 1) "" else name.substring(i + 1).lowercase(Locale.ROOT)
}

fun kindOfExt(ext: String): FileKind = when (ext) {
    in IMAGE_EXT -> FileKind.IMAGE
    in VIDEO_EXT -> FileKind.VIDEO
    in AUDIO_EXT -> FileKind.AUDIO
    "pdf" -> FileKind.PDF
    in DOC_EXT -> FileKind.DOC
    in SHEET_EXT -> FileKind.SHEET
    in SLIDE_EXT -> FileKind.SLIDE
    in TEXT_EXT -> FileKind.TEXT
    in CODE_EXT -> FileKind.CODE
    in WEB_EXT -> FileKind.WEB
    "apk", "apks", "xapk", "apkm" -> FileKind.APK
    in ARCHIVE_EXT -> FileKind.ARCHIVE
    in MODEL_EXT -> FileKind.MODEL
    else -> FileKind.OTHER
}

fun kindOfName(name: String): FileKind = kindOfExt(extOf(name))

fun parentOf(path: String): String {
    if (path == "/" || path.isEmpty()) return "/"
    val p = path.trimEnd('/').substringBeforeLast('/', "")
    return if (p.isEmpty()) "/" else p
}

fun nameOf(path: String): String = if (path == "/") "/" else path.trimEnd('/').substringAfterLast('/')

fun joinPath(dir: String, name: String): String = if (dir.endsWith("/")) dir + name else "$dir/$name"

/** "report.final.pdf" -> ("report.final", ".pdf"); folders and dotfiles keep an empty extension. */
fun splitName(name: String): Pair<String, String> {
    val i = name.lastIndexOf('.')
    return if (i <= 0) name to "" else name.substring(0, i) to name.substring(i)
}

fun formatSize(bytes: Long): String {
    if (bytes < 0) return "-"
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var v = bytes / 1024.0
    var i = 0
    while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
    return if (v >= 100) String.format(Locale.US, "%.0f %s", v, units[i]) else String.format(Locale.US, "%.1f %s", v, units[i])
}

fun formatDate(ms: Long): String =
    if (ms <= 0) "" else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

fun formatDay(ms: Long): String =
    if (ms <= 0) "" else DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(ms))

/** 83000 -> "1:23", 3723000 -> "1:02:03" */
fun formatDuration(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
}

/** Case-insensitive compare that orders "file2" before "file10". */
fun naturalCompare(a: String, b: String): Int {
    var i = 0
    var j = 0
    val la = a.length
    val lb = b.length
    while (i < la && j < lb) {
        val ca = a[i]
        val cb = b[j]
        if (ca.isDigit() && cb.isDigit()) {
            var si = i
            while (si < la && a[si] == '0') si++
            var sj = j
            while (sj < lb && b[sj] == '0') sj++
            var ei = si
            while (ei < la && a[ei].isDigit()) ei++
            var ej = sj
            while (ej < lb && b[ej].isDigit()) ej++
            val lenA = ei - si
            val lenB = ej - sj
            if (lenA != lenB) return lenA - lenB
            for (k in 0 until lenA) {
                val d = a[si + k].compareTo(b[sj + k])
                if (d != 0) return d
            }
            i = ei
            j = ej
        } else {
            val d = ca.lowercaseChar().compareTo(cb.lowercaseChar())
            if (d != 0) return d
            i++
            j++
        }
    }
    return (la - i) - (lb - j)
}

fun sortItems(items: List<FileItem>, by: SortBy, asc: Boolean, foldersFirst: Boolean): List<FileItem> {
    val base: Comparator<FileItem> = when (by) {
        SortBy.NAME -> Comparator { a, b -> naturalCompare(a.name, b.name) }
        SortBy.SIZE -> Comparator { a, b ->
            val d = a.size.compareTo(b.size)
            if (d != 0) d else naturalCompare(a.name, b.name)
        }
        SortBy.DATE -> Comparator { a, b ->
            val d = a.modified.compareTo(b.modified)
            if (d != 0) d else naturalCompare(a.name, b.name)
        }
        SortBy.TYPE -> Comparator { a, b ->
            val d = a.ext.compareTo(b.ext)
            if (d != 0) d else naturalCompare(a.name, b.name)
        }
    }
    val directed: Comparator<FileItem> = if (asc) base else Comparator { a, b -> base.compare(b, a) }
    val cmp: Comparator<FileItem> = if (foldersFirst) {
        Comparator { a, b -> if (a.isDir != b.isDir) (if (a.isDir) -1 else 1) else directed.compare(a, b) }
    } else directed
    return items.sortedWith(cmp)
}
