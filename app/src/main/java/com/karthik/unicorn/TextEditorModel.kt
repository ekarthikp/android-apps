package com.karthik.unicorn

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.Executors

/*
 * The text editor's state and file work (docs/text-editor-design.md, section 5.2 to 5.3 and 7).
 * The UI never calls Fs or a ContentResolver itself: everything that touches a file lives here, on IO.
 */

enum class DocPhase { LOADING, READY, ERROR }

/** Which surface shows the document: the EditText (DOCUMENT) or the paged row viewer (PAGED). */
enum class DocSurface { NONE, DOCUMENT, PAGED }

sealed class DocOrigin
class PathOrigin(val path: String, val viaShell: Boolean) : DocOrigin()
class UriOrigin(val uri: Uri, val canWrite: Boolean) : DocOrigin()

enum class ReadOnlyReason { BINARY, COPY, URI_READ_ONLY, TOO_LARGE, LONG_LINES, LOSSY, NO_WRITE }

sealed class SaveResult {
    object Saved : SaveResult()
    object ChangedOnDisk : SaveResult()
    class Unmappable(val count: Int, val firstOffset: Int) : SaveResult()
    class Failed(val message: String) : SaveResult()
}

/** One open document. All Compose state; read and written on the main thread. */
class TextDoc(val target: String) {
    var phase: DocPhase by mutableStateOf(DocPhase.LOADING)
    var error: String? by mutableStateOf<String?>(null)
    var title: String by mutableStateOf(nameOf(target))
    var origin: DocOrigin = PathOrigin(target, false)
    var localFile: File? = null
    var size: Long by mutableLongStateOf(0L)
    var modified = 0L
    /** What the last stat said (provider size for URIs), compared by checkDisk. */
    var statSize = -1L
    var encoding: DocEncoding by mutableStateOf(DocEncoding("UTF-8", false))
    var ending: LineEnding by mutableStateOf(LineEnding.LF)
    var mixed: Boolean by mutableStateOf(false)
    var binary = false
    var lossy = false
    var surface: DocSurface by mutableStateOf(DocSurface.NONE)
    var editing: Boolean by mutableStateOf(false)
    /** A tick box was tapped while only reading. The change is saved at once. */
    var ticking: Boolean by mutableStateOf(false)
    var readOnlyReason: ReadOnlyReason? by mutableStateOf<ReadOnlyReason?>(null)
    var editAnyway: Boolean by mutableStateOf(false)
    var text: String? = null
    var lineStarts: LineStarts? = null
    val undo = UndoStack()
    var revision: Long by mutableLongStateOf(0L)
    var metaDirty: Boolean by mutableStateOf(false)
    /** Bumped after a save: markSaved() does not change the revision, so this makes Compose re-read `dirty`. */
    var saveTick: Int by mutableIntStateOf(0)
    val dirty: Boolean
        get() {
            val r = revision
            val t = saveTick
            return (editing || ticking) && r >= 0 && t >= 0 && (!undo.isAtSaved() || metaDirty)
        }
    var baseHash: ByteArray = ByteArray(0)
    var indent = IndentStyle(false, 4)
    var paged: PagedText? by mutableStateOf<PagedText?>(null)
    var draftOffer: DraftMeta? by mutableStateOf<DraftMeta?>(null)
    var draftStale: Boolean by mutableStateOf(false)
    var diskChanged: Boolean by mutableStateOf(false)
    var busy: String? by mutableStateOf<String?>(null)
    var cursor: Int by mutableIntStateOf(0)
    var selEnd: Int by mutableIntStateOf(0)
    var lineOfCursor: Int by mutableIntStateOf(1)
    var colOfCursor: Int by mutableIntStateOf(1)
    var restore: FileMemory? = null

    /** Lines shown in the subtitle (wc -l semantics). */
    var lineTotal: Int by mutableIntStateOf(0)
    var longLine = 0
    var longLineNumber = 0
    var lang: Syntax.Lang? = Syntax.langOf(extOf(nameOf(target)))
    /** Bumped every time a load replaces `text`; the document view reloads when it sees a new value. */
    var loadGen: Int by mutableIntStateOf(0)
    var readOnlyArg = false
    var parked = false
    /** A restored draft waiting for startEditing to finish loading the file. */
    var pendingRestore: String? = null
    /** True while a DocController shows `text` in its EditText: then `text` is stale and the live text is in the view. */
    var viewAttached = false
    internal var loadJob: Job? = null

    /** Notes: the app's own font, spelling help and list keys. Everything else is treated as code. */
    val prose: Boolean get() = isProse(title)
    /** An autosave is on its way to disk. */
    var savingQuietly: Boolean by mutableStateOf(false)
    /** Start in edit mode as soon as the file is loaded. */
    var editOnOpen = false
}

internal fun isProse(name: String): Boolean = when (extOf(name)) { "txt", "md", "markdown", "text" -> true; else -> false }

/** Global editor settings and the per-file memory, SharedPreferences "text_editor". */
object TextEditorPrefs {
    private const val KEEP = 300
    @Volatile private var sp: SharedPreferences? = null

    var font: Float by mutableFloatStateOf(14f)
        private set
    var wrap: Boolean by mutableStateOf(true)
        private set
    var numbers: Boolean by mutableStateOf(true)
        private set
    var mono: Boolean by mutableStateOf(true)
        private set
    var theme: ReadingTheme by mutableStateOf(ReadingTheme.DEFAULT)
        private set
    /** The same two choices for notes, where plain text without line numbers reads better. */
    var proseNumbers: Boolean by mutableStateOf(false)
        private set
    var proseMono: Boolean by mutableStateOf(false)
        private set
    /** Save by itself a moment after typing stops. Notes made in Unicorn Text always do. */
    var autosave: Boolean by mutableStateOf(false)
        private set
    /** Headings, tick boxes and bold shown in notes, instead of the marks that make them. */
    var rich: Boolean by mutableStateOf(true)
        private set
    /** Spelling suggestions and corrections in notes. */
    var spelling: Boolean by mutableStateOf(true)
        private set

    fun init(ctx: Context) {
        if (sp != null) return
        try {
            val p = ctx.applicationContext.getSharedPreferences("text_editor", Context.MODE_PRIVATE)
            font = p.getFloat("font", 14f).coerceIn(8f, 32f)
            wrap = p.getBoolean("wrap", true)
            numbers = p.getBoolean("numbers", true)
            mono = p.getBoolean("mono", true)
            proseNumbers = p.getBoolean("proseNumbers", false)
            proseMono = p.getBoolean("proseMono", false)
            autosave = p.getBoolean("autosave", false)
            spelling = p.getBoolean("spelling", true)
            rich = p.getBoolean("rich", true)
            theme = try { ReadingTheme.valueOf(p.getString("theme", null) ?: "DEFAULT") } catch (t: Throwable) { ReadingTheme.DEFAULT }
            sp = p
        } catch (t: Throwable) { }
    }

    fun reload(ctx: Context) { sp = null; init(ctx) }

    @JvmName("updateFont") // the private setter of `font` already takes setFont on the JVM
    fun setFont(v: Float) {
        font = v.coerceIn(8f, 32f)
        try { sp?.edit()?.putFloat("font", font)?.apply() } catch (t: Throwable) { }
    }

    @JvmName("updateWrap") // the private setter of `wrap` already takes setWrap on the JVM
    fun setWrap(v: Boolean) {
        wrap = v
        try { sp?.edit()?.putBoolean("wrap", v)?.apply() } catch (t: Throwable) { }
    }

    @JvmName("updateNumbers") // the private setter of `numbers` already takes setNumbers on the JVM
    fun setNumbers(v: Boolean) {
        numbers = v
        try { sp?.edit()?.putBoolean("numbers", v)?.apply() } catch (t: Throwable) { }
    }

    @JvmName("updateMono") // the private setter of `mono` already takes setMono on the JVM
    fun setMono(v: Boolean) {
        mono = v
        try { sp?.edit()?.putBoolean("mono", v)?.apply() } catch (t: Throwable) { }
    }

    fun flipNumbers(prose: Boolean) {
        if (!prose) { setNumbers(!numbers); return }
        proseNumbers = !proseNumbers
        try { sp?.edit()?.putBoolean("proseNumbers", proseNumbers)?.apply() } catch (t: Throwable) { }
    }

    fun flipMono(prose: Boolean) {
        if (!prose) { setMono(!mono); return }
        proseMono = !proseMono
        try { sp?.edit()?.putBoolean("proseMono", proseMono)?.apply() } catch (t: Throwable) { }
    }

    fun flipAutosave() {
        autosave = !autosave
        try { sp?.edit()?.putBoolean("autosave", autosave)?.apply() } catch (t: Throwable) { }
    }

    fun flipRich() {
        rich = !rich
        try { sp?.edit()?.putBoolean("rich", rich)?.apply() } catch (t: Throwable) { }
    }

    fun flipSpelling() {
        spelling = !spelling
        try { sp?.edit()?.putBoolean("spelling", spelling)?.apply() } catch (t: Throwable) { }
    }

    @JvmName("updateTheme") // the private setter of `theme` already takes setTheme on the JVM
    fun setTheme(v: ReadingTheme) {
        theme = v
        try { sp?.edit()?.putString("theme", v.name)?.apply() } catch (t: Throwable) { }
    }

    fun memory(target: String): FileMemory? = try {
        FileMemoryCodec.decode(sp?.getString("m:" + TextKeys.sha1Hex(target), null))
    } catch (t: Throwable) { null }

    @Synchronized
    fun savePos(target: String, m: FileMemory) {
        val p = sp ?: return
        try {
            val key = "m:" + TextKeys.sha1Hex(target)
            val order = (p.getString("order", "") ?: "").split('\n').filter { k -> k.isNotEmpty() && k != key }.toMutableList()
            order.add(key)
            val e = p.edit()
            while (order.size > KEEP) e.remove(order.removeAt(0))
            e.putString(key, FileMemoryCodec.encode(m)).putString("order", order.joinToString("\n")).apply()
        } catch (t: Throwable) { }
    }
}

/**
 * Process-wide IO scope for drafts: a draft written at ON_STOP must not die with the view model. One thread, so
 * draft writes and deletes for a file run in the order they were asked for (they share one temp file).
 */
private val quietScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

private val textIoScope = CoroutineScope(SupervisorJob() + Executors.newSingleThreadExecutor().asCoroutineDispatcher())

@Volatile private var textHousekeepingDone = false

/** Everything the load pipeline found, built on IO and applied to the TextDoc on main. */
private class TextLoaded {
    var error: String? = null
    var origin: DocOrigin? = null
    var title: String? = null
    var local: File? = null
    var size = 0L
    var statSize = -1L
    var modified = 0L
    var encoding: DocEncoding? = null
    var binary = false
    var lossy = false
    var ending = LineEnding.LF
    var mixed = false
    var surface = DocSurface.NONE
    var text: String? = null
    var lineStarts: LineStarts? = null
    var indent: IndentStyle? = null
    var baseHash: ByteArray = ByteArray(0)
    var reason: ReadOnlyReason? = null
    var draft: DraftMeta? = null
    var draftStale = false
    var memory: FileMemory? = null
    var lineCount = 0
    var longLine = 0
    var longLineNumber = 0
}

private class TextSaveOut(val result: SaveResult, val bytes: ByteArray?, val statSize: Long, val modified: Long)

private class TextEditLoaded(
    val text: String, val lineStarts: LineStarts, val indent: IndentStyle, val hash: ByteArray,
    val ending: LineEnding, val mixed: Boolean, val lossy: Boolean, val lineCount: Int, val restored: Boolean,
)

class TextEditorViewModel(private val appCtx: Application) : AndroidViewModel(appCtx) {
    private var held: TextDoc? = null
    private val drafts = TextDrafts(File(appCtx.filesDir, "text-drafts"))
    private val versionStore = TextVersions(File(appCtx.filesDir, "versions"))

    init {
        TextEditorPrefs.init(appCtx)
    }

    // ---------------------------------------------------------------- open, park, load

    /** Reuses the held doc when the target matches, otherwise replaces it (the old doc's draft is flushed first). */
    fun open(target: String, readOnly: Boolean): TextDoc {
        val h = held
        if (h != null && h.target == target) {
            if (h.parked || h.phase == DocPhase.ERROR) {
                h.parked = false
                h.readOnlyArg = readOnly
                load(h, null, keepPos = true)
            }
            return h
        }
        if (h != null) retire(h)
        val d = TextDoc(target)
        d.readOnlyArg = readOnly
        held = d
        load(d)
        return d
    }

    private fun retire(h: TextDoc) {
        val t = h.text
        // While a view shows the doc, `text` is the load-time snapshot: writing it would replace a good draft
        // with stale text. The controller flushes the live text itself (ON_STOP, draft timer, detach).
        if (h.dirty && t != null && !h.viewAttached) writeDraft(h, t)
        h.loadJob?.cancel()
        h.paged?.close()
        h.paged = null
    }

    /** The screen left (not a configuration change): drop the big state unless there are unsaved edits. */
    fun park(doc: TextDoc) {
        if (doc.dirty) return
        doc.loadJob?.cancel()
        doc.text = null
        doc.lineStarts = null
        doc.paged?.close()
        doc.paged = null
        doc.editing = false
        doc.ticking = false
        doc.surface = DocSurface.NONE
        doc.phase = DocPhase.LOADING
        doc.parked = true
    }

    /** The user discarded their edits and left: the next open reads the file again. */
    fun forget(doc: TextDoc) {
        if (held === doc) held = null
        // Not dirty any more, so the ON_STOP / dispose draft flush does not write the discarded edits back.
        doc.editing = false
        doc.ticking = false
        doc.loadJob?.cancel()
        doc.paged?.close()
        doc.paged = null
    }

    /** Discard: back to the file on disk, in view mode. */
    fun revert(doc: TextDoc) {
        doc.editing = false
        doc.ticking = false
        load(doc, null, keepPos = true)
    }

    fun load(doc: TextDoc, forceEncoding: DocEncoding? = null, keepPos: Boolean = false, keepEditing: Boolean = false) {
        doc.loadJob?.cancel()
        val first = doc.phase != DocPhase.READY
        if (first) doc.phase = DocPhase.LOADING else doc.busy = "Loading…"
        val target = doc.target
        val ro = doc.readOnlyArg
        val wasEditing = doc.editing
        val dirtyAtStart = doc.dirty
        doc.loadJob = viewModelScope.launch {
            val r = withContext(Dispatchers.IO) {
                try {
                    loadBlocking(target, ro, forceEncoding)
                } catch (t: Throwable) {
                    val x = TextLoaded()
                    x.error = "This file could not be read"
                    x
                }
            }
            if (!dirtyAtStart && doc.dirty) {
                // The user typed while the file was being read (e.g. a reload after checkDisk): never replace
                // those edits with the disk text. Offer the reload through the banner instead.
                if (keepEditing && r.error == null) doc.diskChanged = true
                if (doc.busy == "Loading…") doc.busy = null
                return@launch
            }
            applyLoaded(doc, r, keepPos, keepEditing && wasEditing)
            if (doc.busy == "Loading…") doc.busy = null
        }
    }

    private fun applyLoaded(doc: TextDoc, r: TextLoaded, keepPos: Boolean, keepEditing: Boolean) {
        val err = r.error
        if (err != null) {
            doc.error = err
            doc.phase = DocPhase.ERROR
            return
        }
        val local = r.local
        // Opening the RandomAccessFile can throw (the file vanished since the read): never crash the main thread.
        val newPaged: PagedText? = if (r.surface == DocSurface.PAGED && local != null) {
            try {
                PagedText(local, r.encoding ?: DocEncoding("UTF-8", false), Syntax.langOf(extOf(r.title ?: doc.title)), viewModelScope)
            } catch (t: Throwable) { null }
        } else null
        if (r.surface == DocSurface.PAGED && newPaged == null) {
            doc.error = "This file could not be read"
            doc.phase = DocPhase.ERROR
            return
        }
        doc.paged?.close()
        doc.paged = null
        doc.origin = r.origin ?: PathOrigin(doc.target, false)
        doc.title = r.title ?: doc.title
        doc.lang = Syntax.langOf(extOf(doc.title))
        doc.localFile = r.local
        doc.size = r.size
        doc.statSize = r.statSize
        doc.modified = r.modified
        doc.encoding = r.encoding ?: DocEncoding("UTF-8", false)
        doc.ending = r.ending
        doc.mixed = r.mixed
        doc.binary = r.binary
        doc.lossy = r.lossy
        doc.readOnlyReason = r.reason
        doc.editAnyway = false
        doc.text = r.text
        doc.lineStarts = r.lineStarts
        doc.indent = r.indent ?: IndentStyle(false, 4)
        doc.baseHash = r.baseHash
        doc.undo.clear()
        doc.metaDirty = false
        doc.revision = doc.undo.revision()
        doc.saveTick = doc.saveTick + 1
        doc.diskChanged = false
        doc.lineTotal = r.lineCount
        doc.longLine = r.longLine
        doc.longLineNumber = r.longLineNumber
        doc.draftOffer = r.draft
        doc.draftStale = r.draftStale
        doc.pendingRestore = null
        if (!keepPos) {
            val m = r.memory
            doc.restore = m
            if (m != null) {
                if (m.fontTenths in 80..320) TextEditorPrefs.setFont(m.fontTenths / 10f)
                if (m.wrap != TextEditorPrefs.wrap) TextEditorPrefs.setWrap(m.wrap)
            }
        }
        val p = newPaged
        if (p != null) {
            val fromText = r.text != null || r.longLine > 0
            p.onIndexed = {
                if (doc.paged === p) {
                    if (!fromText) {
                        doc.ending = p.index.dominantEnding()
                        doc.mixed = p.index.mixed()
                    }
                    doc.lineTotal = p.lineCount
                }
            }
            doc.paged = p
        }
        doc.editing = keepEditing && r.surface == DocSurface.DOCUMENT && r.reason == null
        doc.surface = r.surface
        doc.loadGen = doc.loadGen + 1
        doc.parked = false
        doc.error = null
        doc.phase = DocPhase.READY
        if (doc.editOnOpen) {
            doc.editOnOpen = false
            if (r.reason == null && r.draft == null) startEditing(doc)
        }
    }

    /** The load pipeline (5.3). Blocking; runs on IO. */
    private fun loadBlocking(target: String, readOnly: Boolean, force: DocEncoding?): TextLoaded {
        val r = TextLoaded()
        housekeeping()
        var title = nameOf(target)
        var origin: DocOrigin
        var providerSize = -1L
        val isContent = target.startsWith("content://")
        if (isContent) {
            val uri = Uri.parse(target)
            val q = queryOpenable(uri)
            val display = q.first
            if (!display.isNullOrEmpty()) title = display
            providerSize = q.second
            val mapped = mapUriToPath(uri, providerSize)
            origin = if (mapped != null) PathOrigin(mapped, false) else UriOrigin(uri, uriCanWrite(uri))
        } else if (target.startsWith("file://")) {
            val p = Uri.parse(target).path ?: target.removePrefix("file://")
            origin = PathOrigin(p, false)
            title = nameOf(p)
        } else {
            origin = PathOrigin(target, false)
        }
        r.title = title

        // 2. a local readable file
        val o0 = origin
        if (o0 is PathOrigin) {
            val f = File(o0.path)
            if (f.isFile && f.canRead()) {
                r.local = f
                r.size = f.length()
                r.statSize = r.size
                r.modified = f.lastModified()
            } else if (PrivShell.available()) {
                val item = Fs.itemOf(o0.path)
                val copy = if (item == null || item.isDir) null else Fs.localCopyForViewing(appCtx, item)
                if (item == null || copy == null) {
                    r.error = "This file could not be read"
                    return r
                }
                origin = PathOrigin(o0.path, true)
                val lf = File(copy)
                r.local = lf
                r.size = maxOf(item.size, lf.length())
                r.statSize = item.size
                r.modified = item.modified
            } else {
                r.error = "Unicorn can't read this file. Turn on Shizuku or root in Settings to open files in protected folders."
                return r
            }
        } else if (o0 is UriOrigin) {
            val copied = copyUriToCache(o0.uri, target, title)
            val lf = copied.first
            if (lf == null) {
                r.error = copied.second ?: "This file could not be read"
                return r
            }
            r.local = lf
            r.size = lf.length()
            r.statSize = if (providerSize >= 0) providerSize else r.size
            r.modified = queryModified(o0.uri)
        }
        r.origin = origin
        val local = r.local ?: return r.also { it.error = "This file could not be read" }

        // 3. sniff
        val head = ByteArray(TextLimits.SNIFF_BYTES)
        val n = readHead(local, head)
        val sniff = EncodingDetector.detect(head, n, Locale.getDefault().toLanguageTag())
        val enc = if (force == null) sniff.encoding else withActualBom(force, head, n)
        r.binary = force == null && sniff.binary
        r.encoding = enc

        // 4. surface
        if (r.binary) {
            r.surface = DocSurface.PAGED
        } else if (r.size <= TextLimits.DOC_MAX) {
            val bytes = readAll(local, (TextLimits.DOC_MAX * 2).toInt())
            if (bytes == null) {
                r.error = "This file could not be read"
                return r
            }
            val dec = TextCodec.decode(bytes, bytes.size, enc)
            r.baseHash = TextKeys.sha256(bytes)
            r.lossy = dec.lossy
            r.ending = dec.ending
            r.mixed = dec.mixedEndings
            r.lineCount = dec.lineCount
            r.longLine = dec.longestLine
            r.longLineNumber = dec.longestLineNumber
            if (dec.longestLine > TextLimits.LONG_LINE_MAX) {
                r.surface = DocSurface.PAGED
            } else {
                r.text = dec.text
                r.lineStarts = LineStarts.of(dec.text)
                r.indent = TextIndent.detect(dec.text)
                r.surface = DocSurface.DOCUMENT
            }
        } else {
            r.surface = DocSurface.PAGED
        }

        // 5. read-only reason, first match wins
        val o = origin
        r.reason = when {
            r.binary -> ReadOnlyReason.BINARY
            readOnly && o is PathOrigin && !isContent -> ReadOnlyReason.COPY
            o is UriOrigin && !o.canWrite -> ReadOnlyReason.URI_READ_ONLY
            r.size > TextLimits.EDIT_MAX -> ReadOnlyReason.TOO_LARGE
            r.longLine > TextLimits.LONG_LINE_MAX -> ReadOnlyReason.LONG_LINES
            r.lossy -> ReadOnlyReason.LOSSY
            o is PathOrigin && !o.viaShell && !pathWritable(o.path) -> ReadOnlyReason.NO_WRITE
            o is PathOrigin && o.viaShell && !PrivShell.available() -> ReadOnlyReason.NO_WRITE
            else -> null
        }

        // 6. draft, 7. memory
        val meta = try { drafts.meta(target) } catch (t: Throwable) { null }
        r.draft = meta
        r.draftStale = meta != null && r.baseHash.isNotEmpty() && meta.baseHash != TextKeys.hex(r.baseHash)
        r.memory = TextEditorPrefs.memory(target)
        return r
    }

    /**
     * A forced encoding keeps a BOM only when the bytes really start with one. Otherwise decode would keep the BOM
     * as text, or encode would add one that the file never had: the save would not round-trip.
     */
    private fun withActualBom(e: DocEncoding, head: ByteArray, n: Int): DocEncoding {
        if (e.charset != "UTF-8" && e.charset != "UTF-16LE" && e.charset != "UTF-16BE") return DocEncoding(e.charset, false)
        val bom = TextCharsets.bomBytes(DocEncoding(e.charset, true))
        val has = bom.isNotEmpty() && n >= bom.size && bom.indices.all { i -> head[i] == bom[i] }
        return DocEncoding(e.charset, has)
    }

    private fun pathWritable(path: String): Boolean = try {
        val f = File(path)
        f.canWrite() && f.parentFile?.canWrite() == true
    } catch (t: Throwable) { false }

    private fun housekeeping() {
        if (textHousekeepingDone) return
        textHousekeepingDone = true
        try { drafts.prune(System.currentTimeMillis()) } catch (t: Throwable) { }
        try {
            val now = System.currentTimeMillis()
            for (d in File(appCtx.cacheDir, "text-open").listFiles() ?: emptyArray()) {
                if (now - d.lastModified() > 24L * 3600 * 1000) d.deleteRecursively()
            }
            File(appCtx.cacheDir, "text-preview").deleteRecursively()
        } catch (t: Throwable) { }
    }

    // ---------------------------------------------------------------- editing

    /** Edit button. DOCUMENT: switch to edit mode. PAGED (up to EDIT_MAX): read the whole file first. */
    fun startEditing(doc: TextDoc) {
        if (doc.phase != DocPhase.READY || doc.busy != null) return
        if (doc.surface == DocSurface.DOCUMENT) {
            if (doc.lossy && doc.readOnlyReason == ReadOnlyReason.LOSSY) doc.metaDirty = true
            doc.editing = true
            return
        }
        val local = doc.localFile ?: return
        if (doc.size > TextLimits.EDIT_MAX) return
        doc.busy = "Preparing editor…"
        val enc = doc.encoding
        val restoreText = doc.pendingRestore
        // Only the LOSSY banner's confirmed "Edit anyway" allows editing text that does not round-trip.
        val lossyOk = doc.readOnlyReason == ReadOnlyReason.LOSSY && doc.editAnyway
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) {
                try {
                    val bytes = readAll(local, (TextLimits.EDIT_MAX * 2).toInt())
                    if (bytes == null) null else {
                        val dec = TextCodec.decode(bytes, bytes.size, enc)
                        val t = restoreText ?: dec.text
                        TextEditLoaded(
                            t, LineStarts.of(t), TextIndent.detect(t), TextKeys.sha256(bytes),
                            dec.ending, dec.mixedEndings, dec.lossy, dec.lineCount, restoreText != null,
                        )
                    }
                } catch (t: Throwable) { null }
            }
            doc.busy = null
            if (r == null) {
                toast(appCtx, "This file could not be read")
                return@launch
            }
            if (r.lossy && !r.restored && !lossyOk) {
                // Files over DOC_MAX (and long-line files) are decoded only now: a lossy decode must not be saved
                // back without the user's say. Show the LOSSY banner and its confirmed "Edit anyway".
                doc.lossy = true
                doc.readOnlyReason = ReadOnlyReason.LOSSY
                doc.editAnyway = false
                toast(appCtx, "Some bytes are not valid " + TextCharsets.label(enc) + ". Editing would change them.")
                return@launch
            }
            doc.paged?.close()
            doc.paged = null
            doc.text = r.text
            doc.lineStarts = r.lineStarts
            doc.indent = r.indent
            doc.baseHash = r.hash
            doc.ending = r.ending
            doc.mixed = r.mixed
            doc.lossy = r.lossy
            doc.lineTotal = r.lineCount
            doc.undo.clear()
            doc.revision = doc.undo.revision()
            doc.pendingRestore = null
            if (r.restored || r.lossy) doc.metaDirty = true
            doc.loadGen = doc.loadGen + 1
            doc.surface = DocSurface.DOCUMENT
            doc.editing = true
        }
    }

    fun setEnding(doc: TextDoc, e: LineEnding) {
        if (doc.ending == e && !doc.mixed) return
        doc.ending = e
        doc.mixed = false
        doc.metaDirty = true
    }

    fun setSaveEncoding(doc: TextDoc, e: DocEncoding) {
        if (doc.encoding == e) return
        doc.encoding = e
        doc.metaDirty = true
    }

    // ---------------------------------------------------------------- save (section 7)

    /** quiet = an autosave: no overlay and no message, and at most one version kept every five minutes. */
    fun save(doc: TextDoc, text: String, force: Boolean, quiet: Boolean = false, done: (SaveResult) -> Unit) {
        if (doc.busy != null || (quiet && doc.savingQuietly)) return
        // The snapshot was just taken: typing during the save must open a new undo step, so revision() moves
        // and the save does not mark a merged, unsaved keystroke as saved.
        doc.undo.breakGroup()
        val rev = doc.undo.revision()
        val enc = doc.encoding
        val ending = doc.ending
        val origin = doc.origin
        val base = doc.baseHash
        val target = doc.target
        val local = doc.localFile
        if (quiet) doc.savingQuietly = true else doc.busy = "Saving…"
        // An autosave as the screen closes has to finish even though the view model goes away.
        (if (quiet) quietScope else viewModelScope).launch {
            val out = withContext(Dispatchers.IO) {
                try {
                    saveBlocking(target, origin, local, enc, ending, base, text, force, quiet)
                } catch (t: Throwable) {
                    TextSaveOut(SaveResult.Failed(failMessage(origin)), null, 0L, 0L)
                }
            }
            val bytes = out.bytes
            if (out.result is SaveResult.Saved && bytes != null) {
                doc.baseHash = TextKeys.sha256(bytes)
                doc.size = bytes.size.toLong()
                doc.statSize = out.statSize
                doc.modified = out.modified
                if (doc.undo.revision() == rev) doc.undo.markSaved()
                doc.metaDirty = false
                doc.diskChanged = false
                doc.saveTick = doc.saveTick + 1
                if (!doc.dirty) {
                    doc.draftOffer = null
                    deleteDraftFile(doc)
                }
                if (!quiet) toast(appCtx, "Saved")
            }
            if (quiet) doc.savingQuietly = false else doc.busy = null
            done(out.result)
        }
    }

    private fun failMessage(origin: DocOrigin): String =
        if (origin is UriOrigin) "The app that owns this file did not accept the change. Save a copy instead."
        else "Unicorn couldn't write this file."

    private fun saveBlocking(
        target: String, origin: DocOrigin, local: File?, enc: DocEncoding, ending: LineEnding,
        base: ByteArray, text: String, force: Boolean, quiet: Boolean = false,
    ): TextSaveOut {
        val encoded = TextCodec.encode(text, enc, ending)
        val bytes: ByteArray = when (encoded) {
            is EncodeResult.Ok -> encoded.bytes
            is EncodeResult.Unmappable -> return TextSaveOut(SaveResult.Unmappable(encoded.count, encoded.firstOffset), null, 0L, 0L)
            else -> return TextSaveOut(SaveResult.Failed(failMessage(origin)), null, 0L, 0L)
        }
        val current = readCurrent(origin)
        if (!force && (current == null || !TextKeys.sha256(current).contentEquals(base))) {
            return TextSaveOut(SaveResult.ChangedOnDisk, null, 0L, 0L)
        }
        if (current != null && current.contentEquals(bytes)) {
            // Nothing to write (typed and taken back): leave the file and its date alone.
            if (quiet && origin is PathOrigin && !origin.viaShell) return TextSaveOut(SaveResult.Saved, bytes, bytes.size.toLong(), File(origin.path).lastModified())
        } else if (current != null && current.isNotEmpty()) {
            try {
                val last = if (quiet) versionStore.list(target).firstOrNull()?.time ?: 0L else 0L
                if (System.currentTimeMillis() - last > 5 * 60_000L) versionStore.save(target, current)
            } catch (t: Throwable) { }
        }
        if (!writeTo(origin, bytes)) return TextSaveOut(SaveResult.Failed(failMessage(origin)), null, 0L, 0L)
        val incomplete = TextSaveOut(SaveResult.Failed("The file may not be complete. Save a copy to be safe."), null, 0L, 0L)
        var statSize = bytes.size.toLong()
        var modified = System.currentTimeMillis()
        if (origin is PathOrigin) {
            if (!origin.viaShell) {
                val f = File(origin.path)
                if (f.length() != bytes.size.toLong()) return incomplete
                modified = f.lastModified()
            } else {
                val item = Fs.itemOf(origin.path)
                if (item != null && item.size != bytes.size.toLong()) return incomplete
                if (item != null) {
                    modified = item.modified
                    statSize = item.size
                }
                refreshLocal(local, bytes)
            }
        } else if (origin is UriOrigin) {
            val q = queryOpenable(origin.uri)
            if (q.second >= 0 && q.second != bytes.size.toLong()) return incomplete
            modified = queryModified(origin.uri)
            refreshLocal(local, bytes)
        }
        return TextSaveOut(SaveResult.Saved, bytes, statSize, modified)
    }

    private fun refreshLocal(local: File?, bytes: ByteArray) {
        if (local == null) return
        try { FileOutputStream(local).use { out -> out.write(bytes) } } catch (t: Throwable) { }
    }

    /** Blocking. The bytes on disk now (capped at twice EDIT_MAX), or null when missing or unreadable. */
    private fun readCurrent(origin: DocOrigin): ByteArray? {
        val cap = (TextLimits.EDIT_MAX * 2).toInt()
        return when (origin) {
            is PathOrigin -> Fs.readBytes(origin.path, cap)
            is UriOrigin -> readUri(origin.uri, cap)
        }
    }

    private fun writeTo(origin: DocOrigin, bytes: ByteArray): Boolean = when (origin) {
        is PathOrigin -> Fs.writeBytes(origin.path, bytes)
        is UriOrigin -> writeUri(origin.uri, bytes)
    }

    /** SAF result of "Save a copy" / "Save as". `text` is null for the paged viewer: the file's bytes are copied. */
    fun saveCopy(doc: TextDoc, text: String?, dest: Uri, done: (Boolean) -> Unit) {
        if (doc.busy != null) return
        val enc = doc.encoding
        val ending = doc.ending
        val local = doc.localFile
        // DOCUMENT without edits: the file's own bytes are copied (byte-exact, even for lossy or mixed-ending files),
        // and the doc moves to the copy. PAGED: the bytes are streamed, never read whole into memory.
        val isDoc = doc.surface == DocSurface.DOCUMENT
        doc.undo.breakGroup()
        val rev = doc.undo.revision()
        doc.busy = "Saving…"
        viewModelScope.launch {
            var usedUtf8 = false
            if (text == null && !isDoc) {
                val ok = withContext(Dispatchers.IO) { try { local != null && writeUriFromFile(dest, local) } catch (t: Throwable) { false } }
                doc.busy = null
                toast(appCtx, if (ok) "Saved a copy" else "Couldn't save the copy")
                done(ok)
                return@launch
            }
            val res = withContext(Dispatchers.IO) {
                try {
                    val bytes: ByteArray? = if (text == null) {
                        if (local == null) null else readAll(local, (TextLimits.EDIT_MAX * 2).toInt())
                    } else {
                        val e = TextCodec.encode(text, enc, ending)
                        if (e is EncodeResult.Ok) e.bytes else {
                            usedUtf8 = true
                            val u = TextCodec.encode(text, DocEncoding("UTF-8", false), ending)
                            if (u is EncodeResult.Ok) u.bytes else text.toByteArray(Charsets.UTF_8)
                        }
                    }
                    if (bytes == null || !writeUri(dest, bytes)) null else {
                        val q = queryOpenable(dest)
                        val mapped = mapUriToPath(dest, q.second)
                        Triple(bytes, mapped, q)
                    }
                } catch (t: Throwable) { null }
            }
            doc.busy = null
            if (res == null) {
                toast(appCtx, "Couldn't save the copy")
                done(false)
                return@launch
            }
            val bytes = res.first
            run {
                val mapped = res.second
                doc.origin = if (mapped != null) PathOrigin(mapped, false) else UriOrigin(dest, true)
                // Never write into the old localFile: for a path origin it is the original file itself.
                doc.localFile = if (mapped != null) File(mapped)
                else withContext(Dispatchers.IO) { cacheCopyOf(dest, res.third.first ?: doc.title, bytes) }
                val name = res.third.first
                if (!name.isNullOrEmpty()) doc.title = name
                if (usedUtf8) doc.encoding = DocEncoding("UTF-8", false)
                if (text != null) {
                    // The copy holds exactly what the text encodes to, so it round-trips.
                    doc.lossy = false
                    doc.readOnlyReason = null
                } else {
                    // A byte copy keeps the reasons that belong to the bytes (LOSSY needs its confirmation).
                    doc.readOnlyReason = when {
                        doc.lossy -> ReadOnlyReason.LOSSY
                        doc.longLine > TextLimits.LONG_LINE_MAX -> ReadOnlyReason.LONG_LINES
                        else -> null
                    }
                }
                doc.baseHash = TextKeys.sha256(bytes)
                doc.size = bytes.size.toLong()
                doc.statSize = if (res.third.second >= 0) res.third.second else doc.size
                doc.modified = withContext(Dispatchers.IO) { if (mapped != null) File(mapped).lastModified() else queryModified(dest) }
                if (doc.undo.revision() == rev) doc.undo.markSaved()
                doc.metaDirty = false
                doc.saveTick = doc.saveTick + 1
            }
            toast(appCtx, if (usedUtf8) "Saved a copy as UTF-8" else "Saved a copy")
            done(true)
        }
    }

    // ---------------------------------------------------------------- drafts

    fun writeDraft(doc: TextDoc, text: String) {
        val meta = DraftMeta(
            doc.target, doc.encoding, doc.ending, doc.size, doc.modified,
            TextKeys.hex(doc.baseHash), System.currentTimeMillis(),
        )
        val t = doc.target
        textIoScope.launch { try { drafts.write(t, meta, text) } catch (x: Throwable) { } }
    }

    /** Deletes the draft file without touching the offer banner. */
    fun deleteDraftFile(doc: TextDoc) {
        val t = doc.target
        textIoScope.launch { try { drafts.delete(t) } catch (x: Throwable) { } }
    }

    fun discardDraft(doc: TextDoc) {
        doc.draftOffer = null
        deleteDraftFile(doc)
    }

    /** Reads the offered draft; applies its encoding and line ending to the doc. `done(null)` when it is unreadable. */
    fun restoreDraft(doc: TextDoc, done: (String?) -> Unit) {
        val t = doc.target
        viewModelScope.launch {
            val p = withContext(Dispatchers.IO) { try { drafts.read(t) } catch (x: Throwable) { null } }
            if (p == null) {
                toast(appCtx, "That draft could not be read")
                doc.draftOffer = null
                done(null)
                return@launch
            }
            doc.encoding = p.first.encoding
            doc.ending = p.first.ending
            doc.draftOffer = null
            doc.metaDirty = true
            done(p.second)
        }
    }

    // ---------------------------------------------------------------- disk changes

    fun checkDisk(doc: TextDoc) {
        if (doc.phase != DocPhase.READY || doc.busy != null) return
        val origin = doc.origin
        val size0 = doc.statSize
        val mod0 = doc.modified
        viewModelScope.launch {
            val st = withContext(Dispatchers.IO) { try { statOf(origin) } catch (t: Throwable) { null } } ?: return@launch
            if (st.first == size0 && st.second == mod0) return@launch
            if (doc.busy != null || doc.phase != DocPhase.READY) return@launch
            if (doc.dirty) {
                doc.diskChanged = true
            } else {
                load(doc, null, keepPos = true, keepEditing = true)
                toast(appCtx, "Reloaded: the file changed")
            }
        }
    }

    /** Blocking. (size, mtime) of the file now; null when it cannot be told. */
    private fun statOf(origin: DocOrigin): Pair<Long, Long>? = when (origin) {
        is PathOrigin -> if (!origin.viaShell) {
            val f = File(origin.path)
            if (f.exists()) Pair(f.length(), f.lastModified()) else null
        } else {
            val item = Fs.itemOf(origin.path)
            if (item == null) null else Pair(item.size, item.modified)
        }
        is UriOrigin -> {
            val q = queryOpenable(origin.uri)
            if (q.second < 0) null else Pair(q.second, queryModified(origin.uri))
        }
    }

    // ---------------------------------------------------------------- versions, memory

    /** Blocking. Newest first. */
    fun versions(doc: TextDoc): List<TextVersionInfo> = try { versionStore.list(doc.target) } catch (t: Throwable) { emptyList() }

    /** Blocking. The version decoded with the doc's encoding, capped at 20,000 chars. */
    fun versionText(doc: TextDoc, v: TextVersionInfo): String {
        val bytes = try { versionStore.read(v) } catch (t: Throwable) { null } ?: return ""
        val s = TextCodec.decodeRaw(bytes, 0, minOf(bytes.size, 120_000), doc.encoding)
        return if (s.length > 20_000) s.substring(0, 20_000) + "\n…" else s
    }

    fun restoreVersion(doc: TextDoc, v: TextVersionInfo, editorText: String?, done: (Boolean) -> Unit) {
        if (doc.busy != null) return
        val origin = doc.origin
        val target = doc.target
        val enc = doc.encoding
        val ending = doc.ending
        doc.busy = "Saving…"
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val bytes = versionStore.read(v)
                    val current = if (bytes == null) null else readCurrent(origin)
                    // The file exists but could not be read (over the cap, or unreadable): it cannot be backed up
                    // first, so it is not overwritten.
                    if (bytes == null || (current == null && statOf(origin) != null)) false else {
                        val now = System.currentTimeMillis()
                        var backedUp = current == null || versionStore.save(target, current, now)
                        if (backedUp && editorText != null) {
                            // The unsaved edits are dropped after the restore, so they must land in history first,
                            // as UTF-8 when the file's encoding cannot store them.
                            val e = TextCodec.encode(editorText, enc, ending)
                            val eb = if (e is EncodeResult.Ok) e.bytes else editorText.toByteArray(Charsets.UTF_8)
                            if (current == null || !eb.contentEquals(current)) backedUp = versionStore.save(target, eb, now + 1)
                        }
                        backedUp && writeTo(origin, bytes)
                    }
                } catch (t: Throwable) { false }
            }
            doc.busy = null
            if (ok) {
                toast(appCtx, "Version restored")
                deleteDraftFile(doc)
                doc.editing = false
                load(doc, null, keepPos = true)
            } else {
                toast(appCtx, "Could not restore this version")
            }
            done(ok)
        }
    }

    fun memory(doc: TextDoc): FileMemory? = TextEditorPrefs.memory(doc.target)

    fun rememberPos(doc: TextDoc, m: FileMemory) {
        val t = doc.target
        textIoScope.launch { TextEditorPrefs.savePos(t, m) }
    }

    // ---------------------------------------------------------------- paged helpers, preview, share

    /** Reads rows [fromRow, toRow] of the paged view on IO. `done(null)` when they are over CLIP_MAX chars. */
    fun copyLines(doc: TextDoc, fromRow: Int, toRow: Int, done: (String?) -> Unit) {
        val p = doc.paged
        if (p == null) {
            done(null)
            return
        }
        viewModelScope.launch {
            val s = withContext(Dispatchers.IO) { try { p.readRows(fromRow, toRow, TextLimits.CLIP_MAX) } catch (t: Throwable) { null } }
            done(s)
        }
    }

    /** Shares rows of the paged view as a text file. */
    fun shareLines(doc: TextDoc, fromRow: Int, toRow: Int) {
        val p = doc.paged ?: return
        val name = doc.title
        viewModelScope.launch {
            val path = withContext(Dispatchers.IO) {
                try {
                    val s = p.readRows(fromRow, toRow, Int.MAX_VALUE / 4)
                    if (s == null) null else {
                        val dir = File(appCtx.cacheDir, "share")
                        dir.mkdirs()
                        val f = File(dir, TextUriPaths.cleanName(name.substringBeforeLast('.') + "-lines.txt"))
                        f.writeText(s, Charsets.UTF_8)
                        f.absolutePath
                    }
                } catch (t: Throwable) { null }
            }
            if (path == null || !Opener.share(appCtx, listOf(path))) toast(appCtx, "Could not share these lines")
        }
    }

    /** The file to preview. Clean: the file itself. Dirty: the edits in a cache copy, so nothing is saved without asking. */
    fun previewFile(doc: TextDoc, text: String?, done: (String) -> Unit) {
        val local = doc.localFile
        val name = doc.title
        if (text == null) {
            if (local != null) done(local.absolutePath)
            return
        }
        viewModelScope.launch {
            val path = withContext(Dispatchers.IO) {
                try {
                    val dir = File(appCtx.cacheDir, "text-preview")
                    dir.mkdirs()
                    val f = File(dir, TextUriPaths.cleanName(name))
                    f.writeText(text, Charsets.UTF_8)
                    f.absolutePath
                } catch (t: Throwable) { null }
            }
            if (path != null) done(path) else toast(appCtx, "Could not prepare the preview")
        }
    }

    override fun onCleared() {
        val h = held
        if (h != null) {
            val t = h.text
            // onCleared runs before the composition is disposed: see retire().
            if (h.dirty && t != null && !h.viewAttached) writeDraft(h, t)
            h.paged?.close()
        }
        held = null
    }

    // ---------------------------------------------------------------- files and URIs (blocking)

    private fun readHead(f: File, buf: ByteArray): Int = try {
        FileInputStream(f).use { input ->
            var n = 0
            while (n < buf.size) {
                val k = input.read(buf, n, buf.size - n)
                if (k < 0) break
                n += k
            }
            n
        }
    } catch (t: Throwable) { 0 }

    /** The whole file, or null when it is longer than `cap` or unreadable. */
    private fun readAll(f: File, cap: Int): ByteArray? = try {
        FileInputStream(f).use { input -> readCapped(input, cap) }
    } catch (t: Throwable) { null }

    private fun readCapped(input: InputStream, cap: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (out.size().toLong() + n > cap.toLong()) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun readUri(uri: Uri, cap: Int): ByteArray? = try {
        val input = appCtx.contentResolver.openInputStream(uri)
        if (input == null) null else input.use { s -> readCapped(s, cap) }
    } catch (t: Throwable) { null }

    /** Streams a file into a URI ("wt", then "rwt"), for copies too large to hold in memory. */
    private fun writeUriFromFile(uri: Uri, src: File): Boolean {
        for (mode in arrayOf("wt", "rwt")) {
            try {
                val out = appCtx.contentResolver.openOutputStream(uri, mode)
                if (out != null) {
                    try {
                        FileInputStream(src).use { input -> input.copyTo(out, 64 * 1024) }
                        out.flush()
                    } finally {
                        out.close()
                    }
                    return true
                }
            } catch (t: Throwable) { }
        }
        return false
    }

    /** A private cache copy of bytes written to a URI that has no real path; null when it cannot be made. */
    private fun cacheCopyOf(uri: Uri, display: String, bytes: ByteArray): File? = try {
        val dir = File(appCtx.cacheDir, "text-open/" + TextKeys.sha1Hex(uri.toString()))
        dir.mkdirs()
        val f = File(dir, TextUriPaths.cleanName(display))
        FileOutputStream(f).use { out -> out.write(bytes) }
        f
    } catch (t: Throwable) { null }

    /** "wt" first, then "rwt". Never "w": some providers do not truncate, which leaves stale bytes at the end. */
    private fun writeUri(uri: Uri, bytes: ByteArray): Boolean {
        for (mode in arrayOf("wt", "rwt")) {
            try {
                val out = appCtx.contentResolver.openOutputStream(uri, mode)
                if (out != null) {
                    try {
                        out.write(bytes)
                        out.flush()
                    } finally {
                        out.close()
                    }
                    return true
                }
            } catch (t: Throwable) { }
        }
        return false
    }

    private fun queryOpenable(uri: Uri): Pair<String?, Long> = try {
        val c = appCtx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
        if (c == null) Pair(null, -1L) else c.use { cur ->
            if (!cur.moveToFirst()) Pair(null, -1L) else {
                val ni = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val si = cur.getColumnIndex(OpenableColumns.SIZE)
                val name: String? = if (ni >= 0 && !cur.isNull(ni)) cur.getString(ni) else null
                val size: Long = if (si >= 0 && !cur.isNull(si)) cur.getLong(si) else -1L
                Pair(name, size)
            }
        }
    } catch (t: Throwable) { Pair(null, -1L) }

    private fun queryModified(uri: Uri): Long = try {
        val c = appCtx.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)
        if (c == null) 0L else c.use { cur ->
            if (!cur.moveToFirst()) 0L else {
                val i = cur.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                if (i >= 0 && !cur.isNull(i)) cur.getLong(i) else 0L
            }
        }
    } catch (t: Throwable) { 0L }

    private fun queryData(uri: Uri): String? = try {
        val c = appCtx.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)
        if (c == null) null else c.use { cur ->
            if (!cur.moveToFirst()) null else {
                val i = cur.getColumnIndex(MediaStore.MediaColumns.DATA)
                if (i >= 0 && !cur.isNull(i)) cur.getString(i) else null
            }
        }
    } catch (t: Throwable) { null }

    /** A real path for the URI, only for known storage providers and only with all-files access. */
    private fun mapUriToPath(uri: Uri, size: Long): String? = try {
        if (!Fs.hasStorageAccess(appCtx)) null else {
            val auth = uri.authority ?: ""
            val p: String? = when (auth) {
                "com.android.externalstorage.documents", "com.android.providers.downloads.documents" ->
                    if (DocumentsContract.isDocumentUri(appCtx, uri)) {
                        TextUriPaths.fromDocumentId(auth, DocumentsContract.getDocumentId(uri), Fs.primaryRoot())
                    } else null
                "media", "com.android.providers.media.documents" -> queryData(uri)
                else -> null
            }
            if (p == null) null else {
                val f = File(p)
                if (f.isFile && f.canRead() && (size < 0 || f.length() == size)) p else null
            }
        }
    } catch (t: Throwable) { null }

    private fun uriCanWrite(uri: Uri): Boolean = try {
        appCtx.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) { false }

    /** Copies a content URI into cacheDir/text-open/<sha1(target)>/<name>. Returns (file, null) or (null, message). */
    private fun copyUriToCache(uri: Uri, target: String, display: String): Pair<File?, String?> {
        return try {
            val dir = File(appCtx.cacheDir, "text-open/" + TextKeys.sha1Hex(target))
            dir.mkdirs()
            val f = File(dir, TextUriPaths.cleanName(display))
            val input = appCtx.contentResolver.openInputStream(uri) ?: return Pair(null, "This file is no longer available.")
            input.use { i ->
                FileOutputStream(f).use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = i.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                    }
                }
            }
            Pair(f, null)
        } catch (e: SecurityException) {
            Pair(null, "The app that shared this file no longer allows access to it.")
        } catch (e: FileNotFoundException) {
            Pair(null, "This file is no longer available.")
        } catch (e: IOException) {
            val m = e.message ?: ""
            Pair(null, if (m.contains("ENOSPC") || m.contains("No space", ignoreCase = true)) "Not enough free space to open this file." else "This file could not be read")
        } catch (t: Throwable) {
            Pair(null, "This file could not be read")
        }
    }
}
