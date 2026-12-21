@file:OptIn(ExperimentalFoundationApi::class)

package com.karthik.unicorn

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/*
 * Unicorn Text: the editor as an app of its own, with its own icon. Opens on your notes; one tap and you are typing.
 * A new note is a real file from the first letter, saves itself, and takes its name from its first line.
 */

/** One line of the notes list. */
class PadItem(val target: String, val title: String, val preview: String, val time: Long, val note: Boolean)

/** Where notes live and how they get their names. Functions block; call them off the main thread. */
object Notes {
    private const val FOLDER = "Unicorn Notes"
    private val UNTITLED = Regex("^New note( \\d+)?\\.(txt|md)$")

    /** Documents/Unicorn Notes, where any app can find them; inside the app until file access is allowed. */
    fun dir(ctx: Context): File =
        if (Fs.hasStorageAccess(ctx)) File(joinPath(joinPath(Fs.primaryRoot(), "Documents"), FOLDER)) else File(ctx.filesDir, "notes")

    fun isNote(ctx: Context, target: String): Boolean = target.startsWith("/") && (parentOf(target) == dir(ctx).absolutePath || parentOf(target) == File(ctx.filesDir, "notes").absolutePath)

    fun isUntitled(target: String): Boolean = UNTITLED.matches(nameOf(target))

    /** Makes the file and returns its path, or null when it could not be written. */
    fun create(ctx: Context, text: String, ext: String): String? = try {
        val d = dir(ctx)
        d.mkdirs()
        val f = File(d, Fs.uniqueName(d.absolutePath, "New note.$ext"))
        f.writeText(text)
        f.absolutePath
    } catch (t: Throwable) { null }

    /**
     * A note was left: an empty one disappears, one still called "New note" takes the name of its first line.
     * Returns where it is now, or null when it is gone.
     */
    fun settle(ctx: Context, path: String): String? {
        if (!isNote(ctx, path)) return path
        val f = File(path)
        if (!f.isFile) return null
        if (!isUntitled(path)) return path
        return try {
            val text = if (f.length() > 200_000) f.inputStream().use { i -> val b = ByteArray(4096); val n = i.read(b); String(b, 0, maxOf(n, 0), Charsets.UTF_8) } else f.readText()
            // A template nobody wrote in is as good as empty.
            if (text.isBlank() || NoteTemplate.entries.any { it.start(f.lastModified()).first.trim() == text.trim() }) { f.delete(); TextVersions(File(ctx.filesDir, "versions")).moved(path, "$path.gone"); return null }
            val name = NoteText.nameFrom(text)
            if (name.isEmpty()) return path
            val to = File(f.parentFile, Fs.uniqueName(f.parent ?: return path, TextUriPaths.cleanName(name + "." + f.extension)))
            if (f.renameTo(to)) { TextVersions(File(ctx.filesDir, "versions")).moved(path, to.absolutePath); to.absolutePath } else path
        } catch (t: Throwable) { path }
    }

    /** Notes written before file access was allowed move to the shared folder, so other apps and a computer can see them. */
    fun moveOut(ctx: Context) {
        if (!Fs.hasStorageAccess(ctx)) return
        try {
            val from = File(ctx.filesDir, "notes")
            val files = from.listFiles()?.filter { it.isFile } ?: return
            if (files.isEmpty()) return
            val to = dir(ctx)
            to.mkdirs()
            for (f in files) {
                val dest = File(to, Fs.uniqueName(to.absolutePath, f.name))
                f.copyTo(dest)
                if (dest.length() == f.length()) { dest.setLastModified(f.lastModified()); f.delete() }
            }
        } catch (t: Throwable) { }
    }

    fun list(ctx: Context): List<PadItem> = try {
        (dir(ctx).listFiles() ?: emptyArray()).filter { it.isFile && !it.name.startsWith(".") && isProse(it.name) }.map { f ->
            val head = try { f.inputStream().use { i -> val b = ByteArray(1500); val n = i.read(b); if (n <= 0) "" else String(b, 0, n, Charsets.UTF_8).removeSuffix("\uFFFD") } } catch (t: Throwable) { "" }
            val stem = f.nameWithoutExtension
            val first = NoteText.nameFrom(head)
            PadItem(f.absolutePath, if (isUntitled(f.absolutePath)) first.ifEmpty { "New note" } else stem, NoteText.preview(head, skipFirst = first == stem || isUntitled(f.absolutePath)), f.lastModified(), true)
        }
    } catch (t: Throwable) { emptyList() }
}

class PadTab(val target: String, val note: Boolean, val readOnly: Boolean, val title: String)

class PadViewModel(private val app: Application) : AndroidViewModel(app) {
    private val sp: SharedPreferences = app.getSharedPreferences("pad", Context.MODE_PRIVATE)

    /** Files that are open, oldest first. */
    var tabs: List<PadTab> by mutableStateOf<List<PadTab>>(emptyList())
        private set
    /** The one on screen, or null for the list of notes. */
    var at: PadTab? by mutableStateOf<PadTab?>(null)
        private set
    /** Something that is not text, shown in its own viewer. */
    var viewing: Handed? by mutableStateOf<Handed?>(null)
    var items: List<PadItem>? by mutableStateOf<List<PadItem>?>(null)
        private set
    var typing = false
        private set
    var busy: Boolean by mutableStateOf(false)
        private set
    /** Message with an optional undo. */
    var said: Pair<String, (() -> Unit)?>? by mutableStateOf<Pair<String, (() -> Unit)?>?>(null)
    private var access = false

    init { Store.init(app); refresh() }

    fun refresh() {
        viewModelScope.launch {
            val open = tabs.map { it.target }.toSet()
            val list = withContext(Dispatchers.IO) {
                Notes.moveOut(app)
                // Notes left without a name because the app was closed while writing.
                for (f in Notes.dir(app).listFiles() ?: emptyArray()) if (Notes.isUntitled(f.absolutePath) && f.absolutePath !in open && System.currentTimeMillis() - f.lastModified() > 3000) Notes.settle(app, f.absolutePath)
                val notes = Notes.list(app)
                val known = notes.map { it.target }.toSet()
                val others = recent().filter { it.target !in known && (!it.target.startsWith("/") || File(it.target).isFile) }
                (notes + others).sortedByDescending { it.time }
            }
            access = Fs.hasStorageAccess(app)
            items = list
        }
    }

    private fun recent(): List<PadItem> = (sp.getString("recent", "") ?: "").split('\n').mapNotNull { l ->
        val a = l.split('\u0001')
        if (a.size != 3) null else PadItem(a[0], a[1], if (a[0].startsWith("/")) "In " + nameOf(parentOf(a[0])) else "From another app", a[2].toLongOrNull() ?: 0L, false)
    }

    private fun remember(target: String, title: String) {
        if (target.contains('\n')) return
        val line = listOf(target, title.replace('\n', ' '), System.currentTimeMillis().toString()).joinToString("\u0001")
        val rest = (sp.getString("recent", "") ?: "").split('\n').filter { it.isNotEmpty() && !it.startsWith(target + "\u0001") }
        sp.edit().putString("recent", (listOf(line) + rest).take(30).joinToString("\n")).apply()
    }

    fun forget(item: PadItem) {
        val rest = (sp.getString("recent", "") ?: "").split('\n').filter { it.isNotEmpty() && !it.startsWith(item.target + "\u0001") }
        sp.edit().putString("recent", rest.joinToString("\n")).apply()
        refresh()
    }

    /** A blank page (or a template) with the keyboard up. */
    fun write(template: NoteTemplate = NoteTemplate.BLANK, text: String? = null) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            val (start, cursor) = template.start()
            val body = text ?: start
            val p = withContext(Dispatchers.IO) { Notes.create(app, body, if (text != null) "txt" else template.ext) }
            busy = false
            if (p == null) { said = "Couldn't make a note. Is the storage full?" to null; return@launch }
            TextEditorPrefs.init(app)
            TextEditorPrefs.savePos(p, FileMemory(1, if (text != null) body.length else cursor, (TextEditorPrefs.font * 10).toInt(), true))
            show(PadTab(p, true, false, "New note"), edit = true)
        }
    }

    fun open(item: PadItem) = show(PadTab(item.target, item.note, false, item.title), edit = false)

    private fun show(t: PadTab, edit: Boolean) {
        typing = edit
        val had = tabs.firstOrNull { it.target == t.target }
        val tab = had ?: t
        if (had == null) tabs = (tabs + t).takeLast(8)
        at = tab
        viewing = null
        if (!t.note) remember(t.target, t.title)
    }

    fun switchTo(t: PadTab) { typing = false; at = t }

    fun close(t: PadTab) {
        val i = tabs.indexOf(t)
        tabs = tabs - t
        if (at === t) { typing = false; at = tabs.getOrNull(i) ?: tabs.lastOrNull(); if (at == null) refresh() }
        // The editor saves what it holds as it closes; name the note after that.
        viewModelScope.launch { delay(700); if (tabs.none { it.target == t.target }) { withContext(Dispatchers.IO) { Notes.settle(app, t.target) }; if (at == null) refresh() } }
    }

    /** Back to the list. The file on screen is already saved. */
    fun shelf() {
        val t = at
        at = null
        viewing = null
        viewModelScope.launch {
            if (t != null && t.note) {
                val now = withContext(Dispatchers.IO) { Notes.settle(app, t.target) }
                tabs = tabs.mapNotNull { x -> if (x !== t) x else if (now == null) null else if (now == t.target) t else PadTab(now, true, false, splitName(nameOf(now)).first) }
            }
            refresh()
        }
    }

    /** A file from Android's file dialog or another app: text in the editor, anything else in its viewer. */
    fun openUri(uri: Uri, readOnly: Boolean) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            var why = "This file couldn't be read."
            val (name, path) = withContext(Dispatchers.IO) {
                val (n, size) = HandedFiles.about(app, uri)
                n to HandedFiles.pathOf(app, uri, size)
            }
            val k = kindOfName(name)
            val mime = withContext(Dispatchers.IO) { try { app.contentResolver.getType(uri) } catch (t: Throwable) { null } } ?: ""
            if (k == FileKind.TEXT || k == FileKind.CODE || k == FileKind.WEB || extOf(name) in setOf("csv", "tsv", "svg") || (k == FileKind.OTHER && (mime.startsWith("text/") || extOf(name).isEmpty()))) {
                busy = false
                val target = path ?: uri.toString()
                show(PadTab(target, withContext(Dispatchers.IO) { Notes.isNote(app, target) }, readOnly && path == null, name), edit = false)
                return@launch
            }
            val h = withContext(Dispatchers.IO) { HandedFiles.open(app, uri) { why = it } }
            busy = false
            if (h == null) said = why to null else viewing = h
        }
    }

    /** The words of a document (Word, slides, a web page, a PDF on Android 15 and later) as a new note. */
    fun importText(h: Handed) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            val t = withContext(Dispatchers.IO) { try { FileText.extract(h.path, 1_500_000) } catch (t: Throwable) { null } }
            busy = false
            if (t.isNullOrBlank()) said = "No text was found in it" to null else write(text = splitName(h.name).first + "\n\n" + t.trim() + "\n")
        }
    }

    fun rename(item: PadItem, name: String) {
        viewModelScope.launch {
            val ext = extOf(nameOf(item.target))
            val to = withContext(Dispatchers.IO) {
                val i = Fs.itemOf(item.target)
                val r = if (i == null) null else Fs.rename(i, TextUriPaths.cleanName(if (ext.isEmpty() || extOf(name) == ext) name else "$name.$ext"))
                if (r != null) TextVersions(File(app.filesDir, "versions")).moved(item.target, r)
                r
            }
            if (to == null) said = "That name is taken" to null
            else tabs = tabs.map { if (it.target == item.target) PadTab(to, it.note, it.readOnly, splitName(nameOf(to)).first) else it }
            refresh()
        }
    }

    /** To the bin, with undo. Notes still inside the app are deleted after the undo time has passed. */
    fun bin(item: PadItem) {
        tabs = tabs.filter { it.target != item.target }
        items = items?.filter { it.target != item.target }
        viewModelScope.launch {
            val e = withContext(Dispatchers.IO) {
                if (Trash.canTrash(app, item.target)) Trash.moveToTrash(app, item.target)?.let { t -> { Trash.restore(app, t); Unit } }
                else {
                    val f = File(item.target)
                    val away = File(app.cacheDir, "pad-bin/" + System.nanoTime() + "-" + f.name)
                    away.parentFile?.mkdirs()
                    if (f.renameTo(away)) ({ away.renameTo(f); Unit }) else null
                }
            }
            if (e == null) said = "Couldn't delete it" to null
            else said = "“${item.title}” moved to the bin" to { viewModelScope.launch { withContext(Dispatchers.IO) { e() }; refresh() } }
            refresh()
        }
    }

    val hasAccess: Boolean get() = access
}

// ---------------------------------------------------------------- the activity

class PadActivity : ComponentActivity() {
    private val vm: PadViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        try { CrashLog.install(this) } catch (t: Throwable) { }
        super.onCreate(savedInstanceState)
        Store.init(this)
        Fs.ownPackage = this.packageName
        try { Access.init(this) } catch (t: Throwable) { }
        themeBars(true)
        if (savedInstanceState == null) handle(this.intent)
        setContent { ThemedActivity(this) { PadRoot(vm) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        try { Motion.init(this); LookStore.refreshPhone(this) } catch (t: Throwable) { }
    }

    private fun handle(i: Intent?) {
        when (i?.action) {
            "com.karthik.unicorn.text.NEW" -> vm.write()
            "com.karthik.unicorn.text.TASKS" -> vm.write(NoteTemplate.TASKS)
            Intent.ACTION_SEND -> {
                val t = i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() ?: ""
                val s = i.getStringExtra(Intent.EXTRA_SUBJECT)?.trim() ?: ""
                if (t.isNotBlank()) vm.write(text = (if (s.isNotEmpty() && !t.startsWith(s)) s + "\n\n" else "") + t)
            }
            Intent.ACTION_PROCESS_TEXT -> {
                val t = i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString() ?: ""
                if (t.isNotBlank()) vm.write(text = t)
            }
        }
    }
}

@Composable
fun PadRoot(vm: PadViewModel) {
    val look = LocalLook.current
    val ctx = LocalContext.current
    val at = vm.at
    val h = vm.viewing
    BackHandler(enabled = at != null || h != null) { vm.shelf() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (vm.at == null) vm.refresh() }
    var preview: String? by remember { mutableStateOf<String?>(null) }
    var hex: String? by remember { mutableStateOf<String?>(null) }
    var table: String? by remember { mutableStateOf<String?>(null) }
    BackHandler(enabled = preview != null || hex != null || table != null) { preview = null; hex = null; table = null }

    Box(Modifier.fillMaxSize().background(look.bg).trackTouch().imePadding()) {
        val p = preview
        val x = hex
        val t = table
        when {
            p != null -> WebViewerScreen(p, onBack = { preview = null })
            x != null -> HexEditorScreen(x, onBack = { hex = null })
            t != null -> OfficeViewerScreen(t, onBack = { table = null })
            h != null -> Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) { ViewHost(h, onBack = { vm.shelf() }) }
                if (FileText.canExtract(h.name)) Box(Modifier.fillMaxWidth().background(look.panel).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Btn("Copy its text into a new note", Modifier.fillMaxWidth(), kind = BtnKind.SOFT, icon = Ic.NoteAdd) { vm.importText(h) }
                }
            }
            at != null -> key(at.target) {
                TextEditorScreen(
                    path = at.target, readOnly = at.readOnly, onBack = { vm.shelf() }, onPreview = { preview = it }, onOpenHex = { hex = it }, onOpenTable = { table = it },
                    startEditing = vm.typing, vmKey = "pad:" + at.target, note = at.note, titleText = if (at.note) at.title else null,
                    onShowInFolder = { path -> showInExplorer(ctx, path) },
                    header = if (vm.tabs.size > 1) ({ PadTabs(vm) }) else null,
                )
            }
            else -> Shelf(vm)
        }
        PadNotice(vm, Modifier.align(Alignment.BottomCenter))
    }
}

private fun showInExplorer(ctx: Context, path: String) {
    try {
        val i = Intent(ctx, MainActivity::class.java)
        i.action = "com.karthik.unicorn.OPEN_DIR"
        i.putExtra("path", parentOf(path))
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    } catch (t: Throwable) { toast(ctx, "Couldn't open Unicorn Explorer") }
}

@Composable
private fun PadTabs(vm: PadViewModel) {
    val look = LocalLook.current
    LazyRow(Modifier.fillMaxWidth().height(48.dp), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        items(vm.tabs, key = { t: PadTab -> t.target }) { t: PadTab ->
            val on = t === vm.at
            Row(
                Modifier.animateItem().height(40.dp).press(look.chip, role = Role.Tab) { if (!on) vm.switchTo(t) }.background(if (on) look.accentSoft else look.panel).padding(start = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(t.title, style = look.label.copy(color = if (on) look.onAccentSoft else look.mute), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 140.dp))
                Box(Modifier.size(40.dp).press(look.chip, role = Role.Button) { vm.close(t) }, contentAlignment = Alignment.Center) {
                    Icon(Ic.Close, contentDescription = "Close " + t.title, tint = if (on) look.onAccentSoft else look.mute, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

// ---------------------------------------------------------------- the list of notes

@Composable
private fun Shelf(vm: PadViewModel) {
    val look = LocalLook.current
    val ctx = LocalContext.current
    val list = vm.items
    var query: String by remember { mutableStateOf("") }
    var more: Boolean by remember { mutableStateOf(false) }
    var held: PadItem? by remember { mutableStateOf<PadItem?>(null) }
    var naming: PadItem? by remember { mutableStateOf<PadItem?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            // Keeps the file in the list after the phone restarts.
            var write = true
            try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } catch (t: Throwable) {
                write = false
                try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (t2: Throwable) { }
            }
            vm.openUri(uri, readOnly = !write)
        }
    }
    val q = query.trim()
    val shown: List<PadItem> = remember(list, q) { val f = SmartQuery.flat(q); (list ?: emptyList()).filter { q.isEmpty() || SmartQuery.flat(it.title + " " + it.preview).contains(f) } }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding(), bottom = 140.dp)) {
            item(key = "top") {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp).height(60.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Unicorn Text", style = look.screenTitle, modifier = Modifier.weight(1f).semantics { heading() })
                    PadButton(Ic.FolderOpen, "Open a file") { try { pick.launch(arrayOf("*/*")) } catch (t: Throwable) { toast(ctx, "No app can pick a file") } }
                }
            }
            if (list != null && list.size > 5) item(key = "find") { Field(query, { query = it }, "Search your notes", Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp), tag = "note-search") }
            if (list != null && list.isEmpty()) item(key = "none") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp)) {
                    Text("Write something", style = look.heading)
                    Spacer(Modifier.height(6.dp))
                    Text("Notes save themselves as ordinary text files, named after their first line. You can also open any text, code, PDF, picture or office file from here.", style = look.body.copy(color = look.mute))
                }
            }
            if (q.isNotEmpty() && shown.isEmpty()) item(key = "nothing") { Text("Nothing with “$q” in it", style = look.small, modifier = Modifier.padding(20.dp)) }
            items(shown, key = { i: PadItem -> i.target }) { i: PadItem ->
                SwipeRow(right = SwipeAct.NONE, left = if (i.note) SwipeAct.DELETE else SwipeAct.NONE, modifier = Modifier.animateItem(), onAct = { vm.bin(i) }) {
                    Row(
                        Modifier.fillMaxWidth().press(shrink = 0.985f, onLong = { held = i }) { vm.open(i) }.background(look.bg).heightIn(min = 72.dp).padding(horizontal = 20.dp, vertical = 11.dp),
                    ) {
                        if (!i.note) { FileIconBox(kindOfName(i.title), 38.dp, ext = extOf(i.title)); Spacer(Modifier.width(14.dp)) }
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(i.title, style = look.subheading, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Spacer(Modifier.width(10.dp))
                                Text(whenLabel(i.time), style = look.small)
                            }
                            if (i.preview.isNotEmpty()) Text(i.preview, style = look.small, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                        }
                    }
                }
            }
        }
        Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp).widthIn(max = 560.dp).fillMaxWidth(),
        ) {
            AnimatedVisibility(more, enter = fadeIn(Motion.enter()) + slideInVertically(Motion.enter()) { it / 3 }, exit = fadeOut(Motion.exit())) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                    items(NoteTemplate.entries.filter { it != NoteTemplate.BLANK }, key = { t: NoteTemplate -> t.name }) { t: NoteTemplate ->
                        Box(Modifier.height(48.dp).press(look.control, role = Role.Button) { more = false; vm.write(t) }.background(look.panel).ring(look.control).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) { Text(t.label, style = look.label) }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val main: @Composable () -> Unit = { Btn("New note", Modifier.weight(1f).height(60.dp), icon = Ic.EditNote) { vm.write() } }
                val other: @Composable () -> Unit = { PadButton(if (more) Ic.Close else Ic.NoteStack, "Start from a template", size = 60.dp, on = more) { more = !more } }
                if (look.prefs.leftHand) { other(); main() } else { main(); other() }
            }
        }
    }

    StatusShade()

    val i = held
    if (i != null) USheet({ held = null }, i.title) {
        if (i.target.startsWith("/")) SheetRow(Ic.Rename, "Rename") { held = null; naming = i }
        SheetRow(Ic.Share, "Share the file") { held = null; if (i.target.startsWith("/")) { if (!Opener.share(ctx, listOf(i.target))) toast(ctx, "No app can share this") } else vm.said = "Open it first, then share it from the menu" to null }
        if (i.target.startsWith("/") && vm.hasAccess) SheetRow(Ic.FolderOpen, "Show in its folder") { held = null; showInExplorer(ctx, i.target) }
        if (i.note) SheetRow(Ic.Delete, "Move to the bin", danger = true) { held = null; vm.bin(i) }
        else SheetRow(Ic.Close, "Take off this list", "The file itself stays where it is") { held = null; vm.forget(i) }
    }
    val n = naming
    if (n != null) TextInputDialog(
        title = "Rename", initial = if (n.note) splitName(nameOf(n.target)).first else nameOf(n.target), label = "Name", confirmLabel = "Rename", nameOnly = !n.note,
        validate = { t: String -> validateFileName(t, emptySet()) }, onConfirm = { t: String -> naming = null; vm.rename(n, t) }, onDismiss = { naming = null },
    )
}

@Composable
private fun PadNotice(vm: PadViewModel, modifier: Modifier) {
    val look = LocalLook.current
    val s = vm.said
    LaunchedEffect(s) { if (s != null) { delay(if (s.second != null) 7000 else 4000); vm.said = null } }
    if (s == null) return
    Row(
        modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 88.dp).widthIn(max = 560.dp).fillMaxWidth().clip(look.panelShape).background(look.ink).padding(start = 16.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(s.first, style = look.label.copy(color = look.bg), maxLines = 3, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
        val undo = s.second
        if (undo != null) Box(Modifier.height(44.dp).press(look.chip, role = Role.Button) { vm.said = null; undo() }.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
            Text("Undo", style = look.label.copy(color = Color(ColorMath.readable(look.c.accent, 4.6, look.c.ink))))
        }
    }
}
