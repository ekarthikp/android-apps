@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.karthik.unicorn

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.os.Build
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.layout.size

/*
 * Unicorn Text Editor 2.0 (docs/text-editor-design.md, section 5). Contract F: the first four parameters stay
 * in this order; onOpenHex was added at the end with a default, so existing callers still compile.
 * Per-keystroke state (revision, dirty, cursor) is read only in leaf composables (top-bar actions, status bar,
 * extra keys), never in this body, so typing does not recompose the screen.
 */

private val PREVIEWABLE = setOf("md", "markdown", "html", "htm")

/** Walks ContextWrapper.baseContext to the activity. */
private fun findComponentActivity(ctx: Context): ComponentActivity? {
    var c: Context? = ctx
    var guard = 0
    while (c != null && guard < 20) {
        if (c is ComponentActivity) return c
        c = if (c is ContextWrapper) c.baseContext else null
        guard++
    }
    return null
}

/** Clipboard copy that reports whether it worked (a too-large clip throws inside the system). */
private fun textClip(ctx: Context, label: String, text: String): Boolean = try {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
    true
} catch (t: Throwable) { false }

/** Android 13+ shows its own clipboard confirmation; only older versions get our toast. */
private fun copiedToast(ctx: Context) {
    if (Build.VERSION.SDK_INT < 33) toast(ctx, "Copied")
}

/**
 * The type given to CreateDocument: the type the system maps the extension to, else octet-stream. A guessed type
 * (Opener.mimeOf gives text/plain for .kt, .yaml, .conf...) makes the storage provider append ".txt" to the name.
 */
private fun saveMimeOf(name: String): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(extOf(name)) ?: "application/octet-stream"

private fun bomFor(name: String, current: DocEncoding): Boolean =
    if (name == current.charset) current.bom else name.startsWith("UTF-16")

private fun canHaveBom(name: String): Boolean = name == "UTF-8" || name == "UTF-16LE" || name == "UTF-16BE"

/** "N" or "N:C" to (line, col); null when it does not parse or is out of range. */
private fun parseGoto(s: String, total: Int): Pair<Int, Int>? {
    val parts = s.trim().split(':')
    val line = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: return null
    val col = if (parts.size > 1) parts[1].trim().toIntOrNull() ?: return null else 1
    if (line < 1 || line > maxOf(1, total) || col < 1 || parts.size > 2) return null
    return Pair(line, col)
}

private fun countText(query: String, n: Int, cur: Int, capped: Boolean, pct: Int): String = when {
    query.isEmpty() -> ""
    pct >= 0 -> "Searching $pct%"
    n == 0 -> "0"
    else -> (if (cur >= 0) "${cur + 1}/" else "") + (if (capped) "10,000+" else n.toString())
}

@Composable
private fun rememberEditorStyle(prose: Boolean): EditorStyle {
    val look = LocalLook.current
    val font = TextEditorPrefs.font + if (prose) 2f else 0f
    val wrap = TextEditorPrefs.wrap
    val numbers = if (prose) TextEditorPrefs.proseNumbers else TextEditorPrefs.numbers
    val mono = if (prose) TextEditorPrefs.proseMono else TextEditorPrefs.mono
    val theme = TextEditorPrefs.theme
    val faces = if (mono) Fonts.monoFiles else Fonts.files(look.prefs.font)
    return remember(font, wrap, numbers, mono, theme, look, faces) {
        editorStyleOf(font, wrap, numbers, mono, theme, look.dark, look.accent, look.bg, look.ink, look.mute, look.panel, faces)
    }
}

private fun numbersOn(doc: TextDoc) = if (doc.prose) TextEditorPrefs.proseNumbers else TextEditorPrefs.numbers
private fun monoOn(doc: TextDoc) = if (doc.prose) TextEditorPrefs.proseMono else TextEditorPrefs.mono

@Composable
fun TextEditorScreen(
    path: String,
    readOnly: Boolean,
    onBack: () -> Unit,
    onPreview: (String) -> Unit,
    onOpenHex: ((String) -> Unit)? = null,
    onOpenTable: ((String) -> Unit)? = null,
    startEditing: Boolean = false,
    vmKey: String = "unicorn-text-editor",
    /** Notes made in Unicorn Text: always saved as they are typed. */
    note: Boolean = false,
    titleText: String? = null,
    onShowInFolder: ((String) -> Unit)? = null,
    header: (@Composable () -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val vm: TextEditorViewModel = viewModel(key = vmKey)
    val doc: TextDoc = remember(path) {
        val d = vm.open(path, readOnly)
        if (startEditing && !d.editing) { if (d.phase == DocPhase.READY) vm.startEditing(d) else d.editOnOpen = true }
        d
    }
    val autosave = note || TextEditorPrefs.autosave
    val controller: DocController = remember(doc) { DocController(doc, vm).also { c -> c.titled = note; c.rich = note || extOf(doc.title) in setOf("md", "markdown") } }
    val activity: ComponentActivity? = remember(ctx) { findComponentActivity(ctx) }
    DisposableEffect(doc) {
        onDispose {
            controller.detach()
            // Switching to another file by a tab does not go through "leave": save what the last second held.
            if ((note || TextEditorPrefs.autosave || doc.ticking) && doc.dirty && !doc.diskChanged) doc.text?.let { t -> vm.save(doc, t, force = false, quiet = true) { } }
            if (activity?.isChangingConfigurations != true) vm.park(doc)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { controller.flushDraftNow() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.checkDisk(doc) }

    val style = rememberEditorStyle(doc.prose)
    val paged: PagedText? = doc.paged
    val listState: LazyListState = remember(paged) { LazyListState() }
    val ext = extOf(doc.title)

    var menu: Boolean by remember { mutableStateOf(false) }
    var subMenu: Int by remember { mutableIntStateOf(0) }
    var findOpen: Boolean by remember { mutableStateOf(false) }
    var replaceOpen: Boolean by remember { mutableStateOf(false) }
    var query: String by remember { mutableStateOf("") }
    var opts: FindOptions by remember { mutableStateOf(FindOptions()) }
    var replacement: String by remember { mutableStateOf("") }
    var gotoOpen: Boolean by remember { mutableStateOf(false) }
    var historyOpen: Boolean by remember { mutableStateOf(false) }
    var encodingOpen: Boolean by remember { mutableStateOf(false) }
    var pendingLeave: (() -> Unit)? by remember { mutableStateOf<(() -> Unit)?>(null) }
    var leaveIsExit: Boolean by remember { mutableStateOf(true) }
    var changedOnDisk: Boolean by remember { mutableStateOf(false) }
    var unmappable: SaveResult.Unmappable? by remember { mutableStateOf<SaveResult.Unmappable?>(null) }
    var saveFailed: String? by remember { mutableStateOf<String?>(null) }
    var afterSave: (() -> Unit)? by remember { mutableStateOf<(() -> Unit)?>(null) }
    var confirmReload: Boolean by remember { mutableStateOf(false) }
    var confirmLossy: Boolean by remember { mutableStateOf(false) }
    var anchor: Int by remember(doc) { mutableIntStateOf(-1) }
    var selection: IntRange? by remember(doc) { mutableStateOf<IntRange?>(null) }
    var pagedMatches: PagedMatches? by remember { mutableStateOf<PagedMatches?>(null) }
    var pagedCurrent: Int by remember { mutableIntStateOf(-1) }
    var pagedPct: Int by remember { mutableIntStateOf(-1) }
    var formatted: Boolean by remember { mutableStateOf(TextEditorPrefs.rich) }
    /** Off after an autosave ran into something only the user can answer. */
    var autosaveOk: Boolean by remember(doc) { mutableStateOf(true) }

    // Remembered: a new contract object on each recomposition would re-register the launcher every time.
    val createDoc = remember(doc.title) { ActivityResultContracts.CreateDocument(saveMimeOf(doc.title)) }
    val saveCopyLauncher = rememberLauncherForActivityResult(createDoc) { uri: Uri? ->
        if (uri != null) {
            // Unedited: the file's own bytes are copied, so a lossy or mixed-ending file is not rewritten.
            val text = if (doc.surface == DocSurface.DOCUMENT && doc.dirty) controller.snapshot() else null
            vm.saveCopy(doc, text, uri) { ok ->
                val a = afterSave
                afterSave = null
                if (ok) a?.invoke()
            }
        } else afterSave = null
    }

    fun saveCopy(after: (() -> Unit)? = null) {
        afterSave = after
        try { saveCopyLauncher.launch(doc.title) } catch (t: Throwable) { toast(ctx, "No app can save files here") }
    }

    fun doSave(force: Boolean, after: (() -> Unit)?) {
        afterSave = after
        vm.save(doc, controller.snapshot(), force) { r ->
            when (r) {
                is SaveResult.Saved -> {
                    doc.lineTotal = controller.lineTotal()
                    val a = afterSave
                    afterSave = null
                    a?.invoke()
                }
                is SaveResult.ChangedOnDisk -> changedOnDisk = true
                is SaveResult.Unmappable -> unmappable = r
                is SaveResult.Failed -> saveFailed = r.message
            }
        }
    }

    /** Saves without a word. `after` runs once the file is safely on disk; anything that needs an answer still asks. */
    fun quietSave(after: (() -> Unit)?) {
        if (doc.busy != null || doc.savingQuietly) { if (after != null) { afterSave = null; doSave(false, after) }; return }
        afterSave = after
        vm.save(doc, controller.snapshot(), force = false, quiet = true) { r ->
            when (r) {
                is SaveResult.Saved -> { val a = afterSave; afterSave = null; a?.invoke() }
                is SaveResult.ChangedOnDisk -> { autosaveOk = false; if (after != null) changedOnDisk = true else doc.diskChanged = true }
                is SaveResult.Unmappable -> { autosaveOk = false; unmappable = r }
                is SaveResult.Failed -> { autosaveOk = false; saveFailed = r.message }
            }
        }
    }

    // Saves a moment after typing stops, and again while there is anything left unsaved.
    LaunchedEffect(TextEditorPrefs.rich) { if (formatted != TextEditorPrefs.rich) { formatted = TextEditorPrefs.rich; controller.formattingChanged() } }
    LaunchedEffect(doc, autosave, autosaveOk) {
        if (!autosave || !autosaveOk) return@LaunchedEffect
        val edits: Flow<Pair<Long, Boolean>> = snapshotFlow { doc.revision to doc.dirty }
        edits.collectLatest { e: Pair<Long, Boolean> ->
            if (!e.second) return@collectLatest
            while (doc.dirty) {
                delay(1100)
                if (doc.dirty && doc.busy == null && !doc.savingQuietly && !doc.diskChanged) quietSave(null)
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (((autosave && autosaveOk) || !doc.editing) && doc.dirty && !doc.diskChanged) quietSave(null) }

    val reader = remember { TextReader(ctx.applicationContext) }
    DisposableEffect(Unit) { onDispose { reader.close() } }
    var tools: Boolean by remember { mutableStateOf(false) }

    fun printIt() {
        val a = activity ?: return
        PrintText.print(a, doc.title, controller.snapshot())
    }

    fun stopEditing() {
        doc.lineTotal = controller.lineTotal()
        doc.editing = false
    }

    fun leave(exit: Boolean, action: () -> Unit) {
        // A box ticked while reading is saved without asking, like everything in a note.
        if (doc.dirty && ((autosave && autosaveOk) || !doc.editing)) quietSave(action)
        else if (doc.dirty) {
            leaveIsExit = exit
            pendingLeave = action
        } else action()
    }

    fun closeFind() {
        findOpen = false
        replaceOpen = false
        query = ""
        pagedMatches = null
        pagedCurrent = -1
        controller.closeFind()
    }

    fun openFind(replace: Boolean) {
        findOpen = true
        if (replace) replaceOpen = true
    }

    fun showPagedMatch(i: Int) {
        val r = pagedMatches ?: return
        if (r.rows.isEmpty()) return
        val k = ((i % r.rows.size) + r.rows.size) % r.rows.size
        pagedCurrent = k
        scope.launch { try { listState.scrollToItem(maxOf(0, r.rows[k] - 3)) } catch (t: Throwable) { } }
    }

    fun copyAll() {
        if (doc.surface == DocSurface.DOCUMENT) {
            val all = controller.snapshot()
            if (all.length > TextLimits.CLIP_MAX) toast(ctx, "Too much to copy (over 200,000 characters). Use Share instead.")
            else if (textClip(ctx, doc.title, all)) copiedToast(ctx)
            else toast(ctx, "Could not copy")
        } else {
            val p = doc.paged ?: return
            vm.copyLines(doc, 0, p.rowCount - 1) { s ->
                if (s == null) toast(ctx, "Too much to copy (over 200,000 characters). Use Share instead.")
                else if (textClip(ctx, doc.title, s)) copiedToast(ctx)
                else toast(ctx, "Could not copy")
            }
        }
    }

    fun preview() {
        val text = if (doc.dirty) controller.snapshot() else null
        vm.previewFile(doc, text) { p -> onPreview(p) }
    }

    fun restoreDraft() {
        vm.restoreDraft(doc) { t ->
            if (t != null) {
                if (doc.surface == DocSurface.DOCUMENT) {
                    if (!controller.applyRestored(t)) {
                        doc.text = t
                        doc.lineStarts = LineStarts.of(t)
                        doc.editing = true
                        doc.metaDirty = true
                        doc.loadGen = doc.loadGen + 1
                    }
                } else if (doc.size <= TextLimits.EDIT_MAX) {
                    doc.pendingRestore = t
                    doc.editAnyway = true
                    vm.startEditing(doc)
                } else toast(ctx, "This file is too large to edit")
            }
        }
    }

    SideEffect {
        controller.onSaveKey = { if (doc.dirty) doSave(false, null) }
        controller.onTick = { if (!doc.editing) quietSave(null) }
        controller.onFindKey = { openFind(false) }
        controller.onGotoKey = { gotoOpen = true }
    }

    // Paged find: page by page on IO; selects the first match at or after the first visible row.
    LaunchedEffect(paged, findOpen, query, opts, paged?.done) {
        if (paged == null || !findOpen || query.isEmpty()) {
            pagedMatches = null
            pagedCurrent = -1
            pagedPct = -1
            return@LaunchedEffect
        }
        delay(250)
        pagedPct = 0
        val first = listState.firstVisibleItemIndex
        val r = paged.search(query, opts) { _, f -> pagedPct = (f * 100f).toInt().coerceIn(0, 99) }
        pagedPct = -1
        pagedMatches = r
        if (r != null && r.rows.isNotEmpty()) {
            val k = textLowerBound(r.rows, r.rows.size, first)
            showPagedMatch(if (k >= r.rows.size) 0 else k)
        } else pagedCurrent = -1
    }

    EditorBackHandler(doc, controller, findOpen = findOpen, lineSelection = selection != null) {
        when {
            selection != null -> {
                selection = null
                anchor = -1
            }
            doc.surface == DocSurface.DOCUMENT && controller.hasSelection && !findOpen -> controller.collapseSelection()
            findOpen -> closeFind()
            doc.dirty -> leave(true, onBack)
            else -> onBack()
        }
    }

    val reason = doc.readOnlyReason
    val liftable = reason == ReadOnlyReason.LOSSY || (reason == ReadOnlyReason.LONG_LINES && doc.size <= TextLimits.EDIT_MAX)
    val canEdit = doc.phase == DocPhase.READY && (reason == null || (liftable && doc.editAnyway)) &&
        (doc.surface == DocSurface.DOCUMENT || doc.size <= TextLimits.EDIT_MAX)
    val isPath = doc.origin is PathOrigin

    Scaffold(topBar = {
        val sel = selection
        if (sel != null) {
            LineSelectionBar(
                count = sel.last - sel.first + 1,
                onClose = {
                    selection = null
                    anchor = -1
                },
                onCopy = {
                    vm.copyLines(doc, sel.first, sel.last) { s ->
                        if (s == null) toast(ctx, "Too much to copy (over 200,000 characters). Use Share instead.")
                        else if (textClip(ctx, doc.title, s)) copiedToast(ctx)
                        else toast(ctx, "Could not copy")
                        selection = null
                        anchor = -1
                    }
                },
                onShare = {
                    vm.shareLines(doc, sel.first, sel.last)
                    selection = null
                    anchor = -1
                },
            )
        } else {
            Column {
            TextTopBar(doc, titleText, note, controller, onBack = { leave(true, onBack) }) {
                IconButton(onClick = { if (findOpen) closeFind() else openFind(false) }) {
                    Icon(Ic.Search, contentDescription = "Find")
                }
                if (doc.editing) {
                    if (!autosave || !autosaveOk) SaveAction(doc) { doSave(false, null) }
                    IconButton(onClick = { leave(false) { stopEditing() } }) {
                        Icon(Ic.Check, contentDescription = "Stop editing")
                    }
                } else if (canEdit) {
                    IconButton(onClick = { vm.startEditing(doc) }) { Icon(Ic.Edit, contentDescription = "Edit") }
                }
                Box {
                    IconButton(onClick = {
                        subMenu = 0
                        menu = true
                    }) { Icon(Ic.MoreVert, contentDescription = "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        val ready = doc.phase == DocPhase.READY
                        fun close() { menu = false }
                        when {
                            subMenu == 1 -> {
                                for (t in ReadingTheme.values()) {
                                    val label = when (t) {
                                        ReadingTheme.DEFAULT -> "Default"
                                        ReadingTheme.SEPIA -> "Sepia"
                                        ReadingTheme.HIGH_CONTRAST -> "High contrast"
                                    }
                                    TxtMenuItem(label, checked = TextEditorPrefs.theme == t) {
                                        TextEditorPrefs.setTheme(t)
                                        doc.paged?.clearStyles()
                                        close()
                                    }
                                }
                            }
                            subMenu == 2 -> {
                                for (e in LineEnding.values()) {
                                    TxtMenuItem(e.label, checked = doc.ending == e && !doc.mixed) {
                                        vm.setEnding(doc, e)
                                        close()
                                    }
                                }
                            }
                            doc.editing -> {
                                TxtMenuItem("Text tools") { close(); tools = true }
                                TxtMenuItem("Replace") { close(); openFind(true) }
                                TxtMenuItem("Go to line") { close(); gotoOpen = true }
                                TxtMenuItem("Word wrap", checked = TextEditorPrefs.wrap) { close(); TextEditorPrefs.setWrap(!TextEditorPrefs.wrap) }
                                TxtMenuItem("Line numbers", checked = numbersOn(doc)) { close(); TextEditorPrefs.flipNumbers(doc.prose) }
                                if (controller.rich) TxtMenuItem("Formatting", checked = TextEditorPrefs.rich) { close(); TextEditorPrefs.flipRich() }
                                if (doc.prose) TxtMenuItem("Spelling help", checked = TextEditorPrefs.spelling) { close(); TextEditorPrefs.flipSpelling() }
                                if (!note) TxtMenuItem("Save as I type", checked = TextEditorPrefs.autosave) { close(); TextEditorPrefs.flipAutosave() }
                                TxtMenuItem("Larger text") { TextEditorPrefs.setFont(TextEditorPrefs.font + 1f) }
                                TxtMenuItem("Smaller text") { TextEditorPrefs.setFont(TextEditorPrefs.font - 1f) }
                                TxtMenuItem("Line endings  ▸") { subMenu = 2 }
                                TxtMenuItem("Save as…") { close(); saveCopy() }
                                if (ext in PREVIEWABLE) TxtMenuItem("Preview") { close(); preview() }
                                TxtMenuItem("Version history") { close(); historyOpen = true }
                            }
                            else -> {
                                if (ready) {
                                    TxtMenuItem("Go to line") { close(); gotoOpen = true }
                                    TxtMenuItem("Go to top") {
                                        close()
                                        if (doc.surface == DocSurface.DOCUMENT) controller.goTop()
                                        else scope.launch { try { listState.scrollToItem(0) } catch (t: Throwable) { } }
                                    }
                                    TxtMenuItem("Go to end") {
                                        close()
                                        if (doc.surface == DocSurface.DOCUMENT) controller.goEnd()
                                        else {
                                            val n = doc.paged?.rowCount ?: 0
                                            scope.launch { try { listState.scrollToItem(maxOf(0, n - 1)) } catch (t: Throwable) { } }
                                        }
                                    }
                                }
                                TxtMenuItem("Word wrap", checked = TextEditorPrefs.wrap) { close(); TextEditorPrefs.setWrap(!TextEditorPrefs.wrap) }
                                TxtMenuItem("Line numbers", checked = numbersOn(doc)) { close(); TextEditorPrefs.flipNumbers(doc.prose) }
                                if (controller.rich) TxtMenuItem("Formatting", checked = TextEditorPrefs.rich) { close(); TextEditorPrefs.flipRich() }
                                TxtMenuItem("Typewriter font", checked = monoOn(doc)) { close(); TextEditorPrefs.flipMono(doc.prose) }
                                TxtMenuItem("Larger text") { TextEditorPrefs.setFont(TextEditorPrefs.font + 1f) }
                                TxtMenuItem("Smaller text") { TextEditorPrefs.setFont(TextEditorPrefs.font - 1f) }
                                TxtMenuItem("Reading theme  ▸") { subMenu = 1 }
                                if (ready) {
                                    if (doc.surface == DocSurface.DOCUMENT) {
                                        TxtMenuItem("Select all") { close(); controller.selectAll() }
                                    } else {
                                        TxtMenuItem("Select lines") {
                                            close()
                                            val f = listState.firstVisibleItemIndex
                                            anchor = f
                                            selection = f..f
                                        }
                                    }
                                    TxtMenuItem("Copy all") { close(); copyAll() }
                                    if (doc.surface == DocSurface.DOCUMENT) {
                                        TxtMenuItem(if (reader.on) "Stop reading aloud" else "Read aloud") {
                                            close()
                                            if (reader.on) reader.stop() else reader.start(controller.selectedText().ifEmpty { controller.textFromHere() })
                                        }
                                        TxtMenuItem("Print or save as PDF") { close(); printIt() }
                                        TxtMenuItem("Send as a message") {
                                            close()
                                            val t = controller.selectedText().ifEmpty { controller.snapshot() }
                                            if (t.length > TextLimits.CLIP_MAX) toast(ctx, "Too long to send as a message. Share the file instead.")
                                            else if (!shareText(ctx, t)) toast(ctx, "No app can take this text")
                                        }
                                    }
                                    val table = onOpenTable
                                    if (table != null && (ext == "csv" || ext == "tsv")) TxtMenuItem("Show as a table") { close(); doc.localFile?.absolutePath?.let { p -> table(p) } }
                                    TxtMenuItem("Share the file") {
                                        close()
                                        val local = doc.localFile?.absolutePath
                                        if (local == null || !Opener.share(ctx, listOf(local))) toast(ctx, "Could not share this file")
                                    }
                                    if (isPath) {
                                        TxtMenuItem("Open with") {
                                            close()
                                            val local = doc.localFile?.absolutePath
                                            if (local == null || !Opener.openWith(ctx, local)) toast(ctx, "No app can open this file")
                                        }
                                    }
                                    val show = onShowInFolder
                                    val real = (doc.origin as? PathOrigin)?.path
                                    if (show != null && real != null) TxtMenuItem("Show in its folder") { close(); show(real) }
                                    TxtMenuItem("Reopen with encoding") { close(); encodingOpen = true }
                                    if (ext in PREVIEWABLE) TxtMenuItem("Preview") { close(); preview() }
                                    val hex = onOpenHex
                                    if (hex != null) {
                                        TxtMenuItem("Open in hex viewer") {
                                            close()
                                            doc.localFile?.absolutePath?.let { p -> hex(p) }
                                        }
                                    }
                                    TxtMenuItem("Version history") { close(); historyOpen = true }
                                }
                            }
                        }
                    }
                }
            }
            header?.invoke()
            }
        }
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).background(Color(style.bg))) {
            if (findOpen) {
                val isDoc = doc.surface == DocSurface.DOCUMENT
                val fr = controller.findResult
                val pm = pagedMatches
                val count = if (isDoc) countText(query, fr?.count ?: 0, controller.currentMatch, fr?.capped == true, -1)
                else countText(query, pm?.rows?.size ?: 0, pagedCurrent, pm?.capped == true, pagedPct)
                FindReplaceBar(
                    query = query,
                    onQuery = { q ->
                        query = q
                        if (isDoc) controller.findRun(q, opts)
                    },
                    opts = opts,
                    onOpts = { o ->
                        opts = o
                        if (isDoc) controller.findRun(query, o)
                    },
                    count = count,
                    error = if (isDoc) controller.findError else pm?.error,
                    showReplace = replaceOpen && doc.editing && isDoc,
                    replacement = replacement,
                    onReplacement = { r -> replacement = r },
                    onPrev = { if (isDoc) controller.nextMatch(-1) else showPagedMatch(pagedCurrent - 1) },
                    onNext = { if (isDoc) controller.nextMatch(1) else showPagedMatch(pagedCurrent + 1) },
                    onClose = { closeFind() },
                    onReplace = { controller.replaceCurrent(replacement) },
                    onReplaceAll = { controller.replaceAll(replacement) },
                )
            }
            if (doc.phase == DocPhase.READY) {
                TextBanner(
                    doc = doc,
                    hasHex = onOpenHex != null,
                    onRestoreDraft = { restoreDraft() },
                    onDiscardDraft = { vm.discardDraft(doc) },
                    onReload = { confirmReload = true },
                    onKeepMine = { doc.diskChanged = false },
                    onHex = { doc.localFile?.absolutePath?.let { p -> onOpenHex?.invoke(p) } },
                    onSaveCopy = { saveCopy() },
                    onEditAnyway = {
                        if (doc.readOnlyReason == ReadOnlyReason.LOSSY) confirmLossy = true
                        else {
                            doc.editAnyway = true
                            vm.startEditing(doc)
                        }
                    },
                    onEncoding = { encodingOpen = true },
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    doc.phase == DocPhase.ERROR -> EmptyState(Ic.Doc, doc.error ?: "This file could not be read", "Check that the file still exists and can be read.")
                    doc.phase == DocPhase.LOADING -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    doc.surface == DocSurface.DOCUMENT -> {
                        CodeEditorHost(doc, controller, style)
                        TextFastScroller(
                            fraction = { controller.scrollFraction },
                            visible = controller.tall,
                            onDrag = { f -> controller.scrollToFraction(f) },
                            label = { f -> "Line " + controller.lineAtFraction(f) },
                            modifier = Modifier.align(Alignment.TopEnd),
                        )
                    }
                    doc.surface == DocSurface.PAGED && paged != null -> PagedTextView(
                        paged = paged,
                        style = style,
                        listState = listState,
                        matches = pagedMatches,
                        currentMatch = pagedCurrent,
                        selection = selection,
                        onLongPressRow = { i ->
                            anchor = i
                            selection = i..i
                        },
                        onTapRow = { i -> if (anchor >= 0) selection = minOf(anchor, i)..maxOf(anchor, i) },
                        onPinch = { z -> TextEditorPrefs.setFont(TextEditorPrefs.font * z) },
                    )
                }
                val busy = doc.busy
                if (busy != null) BusyOverlay(busy)
            }
            if (reader.on) ReaderBar(reader)
            if (doc.editing && doc.surface == DocSurface.DOCUMENT) { if (doc.prose) NoteKeysRow(controller) else ExtraKeysRow(controller) }
            if (doc.phase == DocPhase.READY) {
                TextStatusBar(
                    doc = doc,
                    controller = controller,
                    listState = listState,
                    onGoto = { gotoOpen = true },
                    onEncoding = { encodingOpen = true },
                    onEnding = { e -> vm.setEnding(doc, e) },
                )
            }
        }
    }

    // ---------------------------------------------------------------- dialogs

    if (tools) ToolsSheet(controller.hasSelection, doc.prose, onPick = { t -> tools = false; controller.runTool(t) }, onDismiss = { tools = false })

    if (gotoOpen) {
        val total = if (doc.surface == DocSurface.DOCUMENT) (doc.lineStarts?.lineCount ?: 1) else (doc.paged?.lineCount ?: 1)
        TextInputDialog(
            title = "Go to line",
            label = "Line (1 to $total)",
            confirmLabel = "Go",
            validate = { s -> if (parseGoto(s, total) == null) "Enter a line from 1 to $total, or line:column" else null },
            onConfirm = { s ->
                gotoOpen = false
                val g = parseGoto(s, total)
                if (g != null) {
                    if (doc.surface == DocSurface.DOCUMENT) controller.goToLine(g.first, g.second)
                    else {
                        val p = doc.paged
                        if (p != null) scope.launch {
                            val row = withContext(Dispatchers.IO) { p.rowOfLineBlocking(g.first) }
                            try { listState.scrollToItem(row) } catch (t: Throwable) { }
                        }
                    }
                }
            },
            onDismiss = { gotoOpen = false },
        )
    }

    val leaveAction = pendingLeave
    if (leaveAction != null) {
        AlertDialog(
            onDismissRequest = { pendingLeave = null },
            title = { Text("Save changes?") },
            text = { Text("You have unsaved changes to " + doc.title + ".") },
            confirmButton = {
                TextButton(onClick = {
                    pendingLeave = null
                    doSave(false, leaveAction)
                }) { Text("Save") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        pendingLeave = null
                        vm.discardDraft(doc)
                        if (leaveIsExit) {
                            vm.forget(doc)
                            leaveAction()
                        } else vm.revert(doc)
                    }) { Text("Discard", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { pendingLeave = null }) { Text("Cancel") }
                }
            },
        )
    }

    if (changedOnDisk) {
        AlertDialog(
            onDismissRequest = { changedOnDisk = false },
            title = { Text("Changed outside the editor") },
            text = { Text(doc.title + " was changed by another app since you opened it.") },
            confirmButton = {
                TextButton(onClick = {
                    changedOnDisk = false
                    doSave(true, afterSave)
                }) { Text("Overwrite") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        changedOnDisk = false
                        saveCopy(afterSave)
                    }) { Text("Save a copy") }
                    TextButton(onClick = {
                        changedOnDisk = false
                        afterSave = null
                    }) { Text("Cancel") }
                }
            },
        )
    }

    val um = unmappable
    if (um != null) {
        val label = TextCharsets.label(doc.encoding)
        AlertDialog(
            onDismissRequest = { unmappable = null },
            title = { Text("$label can't store ${um.count} characters") },
            text = { Text("Save as UTF-8 to keep every character, or go to the first one and change it.") },
            confirmButton = {
                TextButton(onClick = {
                    unmappable = null
                    vm.setSaveEncoding(doc, DocEncoding("UTF-8", false))
                    doSave(false, afterSave)
                }) { Text("Save as UTF-8") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        unmappable = null
                        afterSave = null
                        controller.goToOffset(um.firstOffset)
                    }) { Text("Show first") }
                    TextButton(onClick = {
                        unmappable = null
                        afterSave = null
                    }) { Text("Cancel") }
                }
            },
        )
    }

    val failMsg = saveFailed
    if (failMsg != null) {
        AlertDialog(
            onDismissRequest = { saveFailed = null },
            title = { Text("Couldn't save") },
            text = { Text(failMsg) },
            confirmButton = {
                TextButton(onClick = {
                    saveFailed = null
                    saveCopy(afterSave)
                }) { Text("Save a copy") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        saveFailed = null
                        doSave(false, afterSave)
                    }) { Text("Retry") }
                    TextButton(onClick = {
                        saveFailed = null
                        afterSave = null
                    }) { Text("Cancel") }
                }
            },
        )
    }

    if (confirmReload) {
        ConfirmDialog(
            title = "Discard your edits?",
            text = "The file is read again from disk. Your edits are kept in Version history only if you save them first.",
            confirmLabel = "Reload",
            destructive = true,
            onConfirm = {
                confirmReload = false
                vm.discardDraft(doc)
                vm.revert(doc)
            },
            onDismiss = { confirmReload = false },
        )
    }

    if (confirmLossy) {
        val label = TextCharsets.label(doc.encoding)
        ConfirmDialog(
            title = "Edit anyway?",
            text = "Bytes that aren't valid $label become � when you save. The original stays in Version history.",
            confirmLabel = "Edit anyway",
            onConfirm = {
                confirmLossy = false
                doc.editAnyway = true
                vm.startEditing(doc)
            },
            onDismiss = { confirmLossy = false },
        )
    }

    if (encodingOpen) {
        EncodingSheet(
            doc = doc,
            onReopen = { name ->
                encodingOpen = false
                vm.load(doc, DocEncoding(name, bomFor(name, doc.encoding)), keepPos = true)
            },
            onSaveWith = { e -> vm.setSaveEncoding(doc, e) },
            onDismiss = { encodingOpen = false },
        )
    }

    if (historyOpen) {
        val r = doc.readOnlyReason
        VersionHistorySheet(
            doc = doc,
            vm = vm,
            canRestore = r == null || r == ReadOnlyReason.LONG_LINES || r == ReadOnlyReason.LOSSY || r == ReadOnlyReason.TOO_LARGE,
            onDismiss = { historyOpen = false },
            onRestore = { v ->
                historyOpen = false
                val editorText = if (doc.dirty) controller.snapshot() else null
                vm.restoreVersion(doc, v, editorText) { }
            },
        )
    }
}

/** Back: close the line selection > collapse the selection > close find > ask to save > leave. */
@Composable
private fun EditorBackHandler(doc: TextDoc, controller: DocController, findOpen: Boolean, lineSelection: Boolean, onBack: () -> Unit) {
    val dirty: Boolean by remember(doc) { derivedStateOf { doc.dirty } }
    val enabled = lineSelection || findOpen || (doc.surface == DocSurface.DOCUMENT && controller.hasSelection) || dirty
    BackHandler(enabled = enabled) { onBack() }
}

@Composable
private fun TextTopBar(doc: TextDoc, titleText: String?, note: Boolean, controller: DocController, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit) {
    val dirty: Boolean by remember(doc) { derivedStateOf { doc.dirty } }
    val paged = doc.paged
    val subtitle = when {
        doc.phase == DocPhase.LOADING -> "Loading"
        doc.phase == DocPhase.ERROR -> ""
        doc.editing -> if (dirty) "Edited" else "Editing"
        paged != null && !paged.done -> "Reading the lines…"
        note -> whenLabel(doc.modified)
        else -> countLabel(if (paged != null) paged.lineCount else doc.lineTotal) + " lines, " + formatSize(doc.size)
    }
    // A note shows its title in the page itself; the bar takes over once that has scrolled away.
    val bare = note && TextEditorPrefs.rich && !controller.titleGone && doc.phase == DocPhase.READY
    UnicornTopBar(title = if (bare) "" else titleText ?: doc.title, onBack = onBack, subtitle = subtitle, actions = actions)
}

/** Save button: a leaf, so a keystroke recomposes only this. */
@Composable
private fun SaveAction(doc: TextDoc, onSave: () -> Unit) {
    val dirty: Boolean by remember(doc) { derivedStateOf { doc.dirty } }
    IconButton(onClick = onSave, enabled = dirty && doc.busy == null) { Icon(Ic.Save, contentDescription = "Save") }
}

@Composable
private fun LineSelectionBar(count: Int, onClose: () -> Unit, onCopy: () -> Unit, onShare: () -> Unit) {
    TopAppBar(
        title = { Text(if (count == 1) "1 line selected" else "$count lines selected", fontSize = 19.sp, fontWeight = FontWeight.SemiBold) },
        navigationIcon = { IconButton(onClick = onClose) { Icon(Ic.Close, contentDescription = "Close selection") } },
        actions = {
            IconButton(onClick = onCopy) { Icon(Ic.Copy, contentDescription = "Copy lines") }
            IconButton(onClick = onShare) { Icon(Ic.Share, contentDescription = "Share lines") }
        },
        colors = barColors(),
    )
}

@Composable
private fun TxtMenuItem(text: String, checked: Boolean? = null, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        trailingIcon = if (checked == true) ({ Icon(Ic.Check, contentDescription = null) }) else null,
        onClick = onClick,
    )
}

@Composable
private fun BusyOverlay(text: String) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.28f)), contentAlignment = Alignment.Center) {
        Column(
            Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.medium).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CircularProgressIndicator()
            Spacer(Modifier.height(12.dp))
            Text(text, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun FindReplaceBar(
    query: String,
    onQuery: (String) -> Unit,
    opts: FindOptions,
    onOpts: (FindOptions) -> Unit,
    count: String,
    error: String?,
    showReplace: Boolean,
    replacement: String,
    onReplacement: (String) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    onReplace: () -> Unit,
    onReplaceAll: () -> Unit,
) {
    val bg = MaterialTheme.colorScheme.surfaceContainerHigh
    val fieldColors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent)
    Column(Modifier.fillMaxWidth().background(bg)) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                placeholder = { Text("Find in file") },
                colors = fieldColors,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onSearch = { onNext() }),
                modifier = Modifier.weight(1f).testTag("find-field"),
            )
            FindToggle("Aa", "Match case", opts.matchCase) { onOpts(opts.copy(matchCase = !opts.matchCase)) }
            FindToggle("W", "Whole word", opts.wholeWord) { onOpts(opts.copy(wholeWord = !opts.wholeWord)) }
            FindToggle(".*", "Regular expression", opts.regex) { onOpts(opts.copy(regex = !opts.regex)) }
            Text(count, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.widthIn(min = 28.dp))
            IconButton(onClick = onPrev) { Icon(Ic.Up, contentDescription = "Previous match") }
            IconButton(onClick = onNext) { Icon(Ic.Down, contentDescription = "Next match") }
            IconButton(onClick = onClose) { Icon(Ic.Close, contentDescription = "Close find") }
        }
        if (showReplace) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextField(
                    value = replacement,
                    onValueChange = onReplacement,
                    singleLine = true,
                    placeholder = { Text("Replace with") },
                    colors = fieldColors,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    modifier = Modifier.weight(1f).testTag("replace-field"),
                )
                TextButton(onClick = onReplace) { Text("Replace") }
                TextButton(onClick = onReplaceAll) { Text("All") }
            }
        }
        if (!error.isNullOrEmpty()) {
            Text(error, fontSize = 12.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp))
        }
    }
}

@Composable
private fun FindToggle(glyph: String, cd: String, on: Boolean, onToggle: () -> Unit) {
    IconToggleButton(
        checked = on,
        onCheckedChange = { onToggle() },
        modifier = Modifier.width(36.dp).semantics { contentDescription = cd },
    ) {
        Text(
            glyph,
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
            color = if (on) LocalExtra.current.accent else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** At most one banner: draft offer > disk changed > read-only reason. */
@Composable
private fun TextBanner(
    doc: TextDoc,
    hasHex: Boolean,
    onRestoreDraft: () -> Unit,
    onDiscardDraft: () -> Unit,
    onReload: () -> Unit,
    onKeepMine: () -> Unit,
    onHex: () -> Unit,
    onSaveCopy: () -> Unit,
    onEditAnyway: () -> Unit,
    onEncoding: () -> Unit,
) {
    val draft = doc.draftOffer
    val reason = doc.readOnlyReason
    val lifted = doc.editAnyway && (reason == ReadOnlyReason.LONG_LINES || reason == ReadOnlyReason.LOSSY)
    when {
        draft != null -> BannerRow(
            "Unsaved changes from ${formatDate(draft.savedAt)} were kept." + (if (doc.draftStale) " The file changed since then." else ""),
        ) {
            TextButton(onClick = onRestoreDraft) { Text("Restore") }
            TextButton(onClick = onDiscardDraft) { Text("Discard") }
        }
        doc.diskChanged -> BannerRow("This file changed on disk since you opened it.") {
            TextButton(onClick = onReload) { Text("Reload") }
            TextButton(onClick = onKeepMine) { Text("Keep mine") }
        }
        reason == null || lifted || doc.editing -> { }
        reason == ReadOnlyReason.BINARY -> BannerRow("This looks like a binary file. It is shown read-only.") {
            if (hasHex) TextButton(onClick = onHex) { Text("Hex viewer") }
        }
        reason == ReadOnlyReason.COPY -> BannerRow("This is a temporary copy. Edits here would be lost.") {
            TextButton(onClick = onSaveCopy) { Text("Save a copy") }
        }
        reason == ReadOnlyReason.URI_READ_ONLY -> BannerRow("The app that shared this file allows reading only.") {
            TextButton(onClick = onSaveCopy) { Text("Save a copy") }
        }
        reason == ReadOnlyReason.TOO_LARGE -> BannerRow("Files over 2 MB open read-only so the phone stays fast.") { }
        reason == ReadOnlyReason.LONG_LINES -> BannerRow(
            "Line ${doc.longLineNumber} is ${"%,d".format(doc.longLine)} characters long. Editing it may be slow.",
        ) {
            if (doc.size <= TextLimits.EDIT_MAX) TextButton(onClick = onEditAnyway) { Text("Edit anyway") }
        }
        reason == ReadOnlyReason.LOSSY -> BannerRow("Some bytes are not valid ${TextCharsets.label(doc.encoding)}. Editing would change them.") {
            TextButton(onClick = onEncoding) { Text("Encoding") }
            TextButton(onClick = onEditAnyway) { Text("Edit anyway") }
        }
        reason == ReadOnlyReason.NO_WRITE -> BannerRow("Unicorn can't write to this folder.") {
            TextButton(onClick = onSaveCopy) { Text("Save a copy") }
        }
    }
}

@Composable
private fun BannerRow(text: String, buttons: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Ic.Warning, contentDescription = null, tint = LocalExtra.current.accent)
        Spacer(Modifier.width(10.dp))
        Text(text, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f).padding(vertical = 4.dp))
        buttons()
    }
}

/** Ln/Col (or first visible line), encoding, line ending, size, state. A leaf: reads the cursor and `dirty`. */
@Composable
private fun TextStatusBar(
    doc: TextDoc,
    controller: DocController,
    listState: LazyListState,
    onGoto: () -> Unit,
    onEncoding: () -> Unit,
    onEnding: (LineEnding) -> Unit,
) {
    val dirty: Boolean by remember(doc) { derivedStateOf { doc.dirty } }
    var endingMenu: Boolean by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .height(34.dp)
            .background(LocalLook.current.bg)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val paged = doc.paged
        if (doc.surface == DocSurface.DOCUMENT && !doc.prose) {
            val sel = controller.selectedChars
            StatusChip("Ln ${doc.lineOfCursor}, Col ${doc.colOfCursor}" + (if (sel > 0) " ($sel selected)" else ""), onGoto)
        } else if (paged != null) {
            val first: Int by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex } }
            val line = paged.lineOfRow(first)
            StatusChip("Line ${if (line > 0) line.toString() else "…"} of ${paged.lineCount}", onGoto)
        }
        if (doc.surface == DocSurface.DOCUMENT) WordCount(doc, controller)
        // For notes, only what is out of the ordinary.
        if (!doc.prose || doc.encoding.charset != "UTF-8" || doc.encoding.bom) StatusChip(TextCharsets.label(doc.encoding), onEncoding)
        if (!doc.prose || doc.ending != LineEnding.LF || doc.mixed) Box {
            StatusChip(doc.ending.label + (if (doc.mixed) " (mixed)" else ""), if (doc.editing) ({ endingMenu = true }) else null)
            DropdownMenu(expanded = endingMenu, onDismissRequest = { endingMenu = false }) {
                for (e in LineEnding.values()) {
                    TxtMenuItem(e.label, checked = doc.ending == e && !doc.mixed) {
                        endingMenu = false
                        onEnding(e)
                    }
                }
            }
        }
        if (!doc.prose) StatusChip(formatSize(doc.size), null)
        val reason = doc.readOnlyReason
        val state = when {
            doc.editing && dirty -> "Edited"
            doc.editing -> "Saved"
            reason != null && !doc.editAnyway -> "Read-only"
            else -> "Saved"
        }
        StatusChip(state, null)
        if (paged != null && !paged.done) StatusChip("Indexing ${(paged.progress * 100f).toInt()}%", null)
    }
}

/** Words, counted in the background a moment after typing stops. Tap for the full count. */
@Composable
private fun WordCount(doc: TextDoc, controller: DocController) {
    val ctx = LocalContext.current
    val rev = doc.revision
    val gen = doc.loadGen
    val sel = controller.selectedChars
    val stats: TextStats? by produceState<TextStats?>(null, rev, gen, sel) {
        delay(if (value == null) 60 else 350)
        val t = controller.selectedText().ifEmpty { controller.snapshot() }
        value = if (t.length > 2_000_000) null else withContext(Dispatchers.Default) { NoteText.stats(t) }
    }
    val s = stats ?: return
    StatusChip(countLabel(s.words) + if (s.words == 1) " word" else " words") {
        toast(ctx, countLabel(s.words) + " words, " + countLabel(s.chars) + " characters, " + countLabel(s.lines) + " lines, about " + s.minutes + " min to read")
    }
}

@Composable
private fun ToolsSheet(selection: Boolean, notes: Boolean, onPick: (TextTool) -> Unit, onDismiss: () -> Unit) {
    val look = LocalLook.current
    USheet(onDismiss, "Text tools") {
        Text(if (selection) "Works on the selected text. Undo takes it back." else "Works on the whole text. Select some first to change only that. Undo takes it back.", style = look.small, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp))
        for (pair in TextTool.entries.filter { it.notes == null || it.notes == notes }.chunked(2)) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (t in pair) Column(
                Modifier.weight(1f).height(64.dp).press(look.control, shrink = 0.96f, role = Role.Button) { onPick(t) }.background(look.raised).padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(t.label, style = look.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (t.hint.isNotEmpty()) Text(t.hint, style = look.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun ReaderBar(reader: TextReader) {
    val look = LocalLook.current
    Row(Modifier.fillMaxWidth().background(look.accentSoft).padding(start = 18.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Ic.Speak, contentDescription = null, tint = look.onAccentSoft, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(reader.now.ifEmpty { "Reading aloud" }, style = look.small.copy(color = look.onAccentSoft), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        IconButton(onClick = { reader.stop() }) { Icon(Ic.Stop, contentDescription = "Stop reading", tint = look.onAccentSoft) }
    }
}

@Composable
private fun StatusChip(text: String, onClick: (() -> Unit)?) {
    Text(
        text,
        style = LocalLook.current.tiny,
        maxLines = 1,
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick).padding(vertical = 4.dp) else Modifier,
    )
}

@Composable
private fun EncodingSheet(doc: TextDoc, onReopen: (String) -> Unit, onSaveWith: (DocEncoding) -> Unit, onDismiss: () -> Unit) {
    val dirty: Boolean by remember(doc) { derivedStateOf { doc.dirty } }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text(
                "Reopen with", fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(horizontal = 16.dp),
            )
            if (dirty) {
                Text(
                    "Save or discard your edits first", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            for (name in TextCharsets.NAMES) {
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = !dirty) { onReopen(name) }.padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = doc.encoding.charset == name, onClick = { onReopen(name) }, enabled = !dirty)
                    Text(TextCharsets.longLabel(name), fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (dirty) 0.5f else 1f))
                }
            }
            if (doc.editing) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text(
                    "Save with", fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(horizontal = 16.dp),
                )
                for (name in TextCharsets.NAMES) {
                    val pick = { onSaveWith(DocEncoding(name, if (canHaveBom(name)) bomFor(name, doc.encoding) else false)) }
                    Row(
                        Modifier.fillMaxWidth().clickable { pick() }.padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = doc.encoding.charset == name, onClick = { pick() })
                        Text(TextCharsets.longLabel(name), fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
                if (canHaveBom(doc.encoding.charset)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Byte order mark", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                        Switch(checked = doc.encoding.bom, onCheckedChange = { b -> onSaveWith(DocEncoding(doc.encoding.charset, b)) })
                    }
                }
            }
        }
    }
}

@Composable
private fun VersionHistorySheet(
    doc: TextDoc,
    vm: TextEditorViewModel,
    canRestore: Boolean,
    onDismiss: () -> Unit,
    onRestore: (TextVersionInfo) -> Unit,
) {
    val versions: List<TextVersionInfo>? by produceState<List<TextVersionInfo>?>(initialValue = null, doc) {
        value = withContext(Dispatchers.IO) { vm.versions(doc) }
    }
    var preview: TextVersionInfo? by remember { mutableStateOf<TextVersionInfo?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Text(
                "Version history", fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(horizontal = 16.dp),
            )
            Text(
                "Earlier versions are kept each time you save (newest 10).",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            val v = versions
            when {
                v == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                v.isEmpty() -> Text(
                    "No earlier versions yet.", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
                else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
                    items(v) { ver ->
                        Row(
                            Modifier.fillMaxWidth().clickable { preview = ver }.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Ic.History, contentDescription = null, tint = LocalExtra.current.accent)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(formatDate(ver.time), fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface)
                                Text(formatSize(ver.size), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }
            }
        }
    }
    val p = preview
    if (p != null) {
        val content: String? by produceState<String?>(initialValue = null, p) {
            value = withContext(Dispatchers.IO) { try { vm.versionText(doc, p) } catch (t: Throwable) { null } }
        }
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text(formatDate(p.time)) },
            text = {
                val c = content
                Box(Modifier.heightIn(max = 420.dp)) {
                    if (c == null) CircularProgressIndicator()
                    else Text(
                        c, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                        maxLines = 400, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    )
                }
            },
            confirmButton = {
                if (canRestore) {
                    TextButton(enabled = content != null, onClick = {
                        preview = null
                        onRestore(p)
                    }) { Text("Restore") }
                }
            },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("Close") } },
        )
    }
}
