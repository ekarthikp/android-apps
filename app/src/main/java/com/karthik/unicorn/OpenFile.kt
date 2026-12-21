package com.karthik.unicorn

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/** A file handed over by another app or picked in Android's own file dialog, ready for a viewer. */
class Handed(val path: String, val name: String, val copy: Boolean)

/** Turns a content:// or file:// address into a real path, copying the file only when there is no other way. */
object HandedFiles {
    private const val COPY_MAX = 2L * 1024 * 1024 * 1024

    /** Blocking. The name the other app gives the file, and its size (-1 = not told). */
    fun about(ctx: Context, uri: Uri): Pair<String, Long> {
        if (uri.scheme == ContentResolver.SCHEME_FILE) { val f = File(uri.path ?: ""); return f.name to (if (f.isFile) f.length() else -1L) }
        var name = ""
        var size = -1L
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val s = c.getColumnIndex(OpenableColumns.SIZE)
                    if (n >= 0 && !c.isNull(n)) name = c.getString(n) ?: ""
                    if (s >= 0 && !c.isNull(s)) size = c.getLong(s)
                }
            }
        } catch (t: Throwable) { }
        if (name.isBlank()) name = (uri.lastPathSegment ?: "").substringAfterLast('/')
        name = saveToCleanName(name)
        if (extOf(name).isEmpty()) {
            val ext = try { android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(ctx.contentResolver.getType(uri)) } catch (t: Throwable) { null }
            if (!ext.isNullOrEmpty()) name = "$name.$ext"
        }
        return name to size
    }

    /** Blocking. The file's own path when Unicorn may read it directly. */
    fun pathOf(ctx: Context, uri: Uri, size: Long): String? {
        if (uri.scheme == ContentResolver.SCHEME_FILE) return uri.path?.takeIf { File(it).canRead() }
        val guesses = ArrayList<String>()
        try {
            if (DocumentsContract.isDocumentUri(ctx, uri)) TextUriPaths.fromDocumentId(uri.authority ?: "", DocumentsContract.getDocumentId(uri), Fs.primaryRoot())?.let { guesses.add(it) }
        } catch (t: Throwable) { }
        try {
            @Suppress("DEPRECATION") val col = android.provider.MediaStore.MediaColumns.DATA
            ctx.contentResolver.query(uri, arrayOf(col), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getString(0)?.let { guesses.add(it) } }
        } catch (t: Throwable) { }
        return guesses.firstOrNull { p ->
            try { val f = File(p); p.startsWith("/") && !p.contains("/../") && f.isFile && f.canRead() && (size < 0 || f.length() == size) } catch (t: Throwable) { false }
        }
    }

    /** Blocking. Null with a reason in `why` when it cannot be read. */
    fun open(ctx: Context, uri: Uri, why: (String) -> Unit): Handed? {
        val (name, size) = about(ctx, uri)
        pathOf(ctx, uri, size)?.let { return Handed(it, nameOf(it), false) }
        if (size > COPY_MAX) { why("This file is too big to open from here. Save it first."); return null }
        val room = ctx.cacheDir.usableSpace
        if (size > 0 && room < size + 200L * 1024 * 1024) { why("There isn't enough free space to open this."); return null }
        val dir = File(ctx.cacheDir, "handed/" + TextKeys.sha1Hex(uri.toString()))
        return try {
            // Old copies are not needed once something new is opened.
            File(ctx.cacheDir, "handed").listFiles()?.forEach { if (it.name != dir.name && System.currentTimeMillis() - it.lastModified() > 3_600_000L) it.deleteRecursively() }
            dir.mkdirs()
            val out = File(dir, name)
            val input = ctx.contentResolver.openInputStream(uri)
            if (input == null) { why("The other app didn't hand the file over."); return null }
            input.use { i -> FileOutputStream(out).use { o -> i.copyTo(o, 128 * 1024) } }
            Handed(out.absolutePath, name, true)
        } catch (s: SecurityException) { why("The other app no longer allows this file to be read."); null }
        catch (t: Throwable) { why("This file couldn't be read."); null }
    }
}

/** Shows one file in the viewer made for it, and follows it into what it leads to (an entry of a zip, a web page). */
@Composable
fun ViewHost(first: Handed, onBack: () -> Unit, onText: ((String) -> Unit)? = null) {
    val look = LocalLook.current
    val ctx = LocalContext.current
    var stack: List<Pair<String, String>> by remember(first) { mutableStateOf(listOf(first.path to "")) }
    val (path, forced) = stack.last()
    fun up() { if (stack.size > 1) stack = stack.dropLast(1) else onBack() }
    fun into(p: String, how: String = "") { stack = stack + (p to how) }
    BackHandler(enabled = stack.size > 1) { up() }
    val name = nameOf(path)
    val kind = kindOfName(name)
    Box(Modifier.fillMaxSize().background(look.bg).imePadding()) {
        when {
            forced == "text" -> TextEditorScreen(path, first.copy, onBack = { up() }, onPreview = { into(it, "web") }, onOpenHex = { into(it, "hex") }, onOpenTable = { into(it, "table") })
            forced == "hex" -> HexEditorScreen(path, onBack = { up() })
            forced == "web" -> WebViewerScreen(path, onBack = { up() })
            forced == "table" -> OfficeViewerScreen(path, onBack = { up() })
            kind == FileKind.IMAGE && extOf(name) != "svg" -> ImageViewerScreen(listOf(path), 0, onBack = { up() })
            kind == FileKind.PDF -> PdfViewerScreen(path, onBack = { up() })
            kind == FileKind.VIDEO -> VideoPlayerScreen(path, onBack = { up() })
            kind == FileKind.AUDIO -> {
                LaunchedEffect(path) { try { MusicPlayer.play(ctx, listOf(path), 0) } catch (t: Throwable) { toast(ctx, "This can't be played") } }
                MusicPlayerScreen(onBack = { up() })
            }
            kind == FileKind.WEB || extOf(name) == "svg" -> WebViewerScreen(path, onBack = { up() })
            extOf(name) in setOf("docx", "odt", "rtf", "epub", "pptx", "xlsx", "csv", "tsv") -> OfficeViewerScreen(path, onBack = { up() })
            kind == FileKind.ARCHIVE -> ArchiveScreen(path, onBack = { up() }, onOpenExtracted = { into(it) }, onExtractedTo = { toast(ctx, "Extracted to " + nameOf(it)) })
            kind == FileKind.TEXT || kind == FileKind.CODE -> TextEditorScreen(path, first.copy, onBack = { up() }, onPreview = { into(it, "web") }, onOpenHex = { into(it, "hex") }, onOpenTable = { into(it, "table") })
            else -> Scaffold(containerColor = look.bg, topBar = { UnicornTopBar(name, { up() }) }) { pad ->
                Box(Modifier.fillMaxSize()) {
                    EmptyState(
                        kindIcon(kind), "Unicorn has no viewer for this", "You can still look inside it, as text or byte by byte, or hand it to another app.",
                        Modifier.fillMaxSize(), action = "Open as text",
                    ) { val t = onText; if (t != null) t(path) else into(path, "text") }
                    Row(
                        Modifier.align(Alignment.BottomCenter).safeDrawingPadding(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Btn("Look at the bytes", kind = BtnKind.QUIET, small = true) { into(path, "hex") }
                        Btn("Other apps", kind = BtnKind.QUIET, small = true) { if (!Opener.openWith(ctx, path)) toast(ctx, "No app can open this file") }
                    }
                }
            }
        }
    }
}

/** "Open with > Unicorn" for pictures, videos, music, PDFs, office files and archives. */
class OpenActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        try { CrashLog.install(this) } catch (t: Throwable) { }
        super.onCreate(savedInstanceState)
        Store.init(this)
        Fs.ownPackage = this.packageName
        themeBars(true)
        val i: Intent? = this.intent
        val uri: Uri? = i?.data ?: (if (i == null) null else IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java))
        if (uri == null) {
            toast(this, "Nothing to open")
            this.finish()
            return
        }
        val app: Context = this.applicationContext
        val close: () -> Unit = { this.finish() }
        setContent {
            ThemedActivity(this) {
                var file: Handed? by remember { mutableStateOf<Handed?>(null) }
                var bad: String? by remember { mutableStateOf<String?>(null) }
                LaunchedEffect(uri) {
                    var why = "This file couldn't be read."
                    val h = withContext(Dispatchers.IO) { HandedFiles.open(app, uri) { why = it } }
                    if (h == null) bad = why else file = h
                }
                val f = file
                val b = bad
                val look = LocalLook.current
                when {
                    f != null -> ViewHost(f, onBack = close)
                    b != null -> Box(Modifier.fillMaxSize().background(look.bg)) { EmptyState(Ic.Warning, b, null, action = "Close", onAction = close) }
                    else -> Box(Modifier.fillMaxSize().background(look.bg), contentAlignment = Alignment.Center) { HornProgress(-1f, Modifier.safeDrawingPadding(), height = 18.dp) }
                }
            }
        }
    }
}
