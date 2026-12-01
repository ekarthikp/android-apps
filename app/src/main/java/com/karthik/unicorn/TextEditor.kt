@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

private const val MAX_LOAD = 2 * 1024 * 1024
private const val MAX_EDIT = 300 * 1024
/** Largest text shown in "Select text" mode and copied by "Copy all" (bigger texts are slow to lay out and too big for the clipboard). */
private const val MAX_SELECT = 512 * 1024
private const val KEEP_VERSIONS = 10
private const val CHUNK = 4000
private const val MAX_MATCHES = 10000

/** One displayed row: a line, or a piece of a very long line. number = 0 for continuation pieces. */
private data class DLine(val start: Int, val end: Int, val number: Int)

private class LineModel(val rows: List<DLine>, val firstRowOfLine: IntArray, val lineStarts: IntArray)

private fun buildLines(text: String): LineModel {
    val rows = ArrayList<DLine>()
    val first = ArrayList<Int>()
    val starts = ArrayList<Int>()
    var s = 0
    var no = 1
    val n = text.length
    while (true) {
        var e = text.indexOf('\n', s)
        if (e < 0) e = n
        first.add(rows.size)
        starts.add(s)
        var a = s
        var lineEnd = e
        if (lineEnd > a && text[lineEnd - 1] == '\r') lineEnd--
        if (lineEnd == a) rows.add(DLine(a, a, no))
        var firstPiece = true
        while (a < lineEnd) {
            val z = minOf(lineEnd, a + CHUNK)
            rows.add(DLine(a, z, if (firstPiece) no else 0))
            firstPiece = false
            a = z
        }
        no++
        if (e >= n) break
        s = e + 1
    }
    return LineModel(rows, first.toIntArray(), starts.toIntArray())
}

private fun looksBinary(text: String): Boolean {
    val head = if (text.length > 8192) text.substring(0, 8192) else text
    if (head.isEmpty()) return false
    var nul = 0
    var bad = 0
    for (c in head) {
        if (c == '\u0000') nul++
        else if (c == '�') bad++
    }
    return nul >= 4 || nul * 100 > head.length || bad * 10 > head.length
}

private fun findAll(text: String, q: String): List<Int> {
    if (q.isEmpty()) return emptyList()
    val out = ArrayList<Int>()
    var i = text.indexOf(q, 0, ignoreCase = true)
    while (i >= 0 && out.size < MAX_MATCHES) {
        out.add(i)
        i = text.indexOf(q, i + q.length.coerceAtLeast(1), ignoreCase = true)
    }
    return out
}

// ---------------------------------------------------------------- version history

/** A saved earlier state of a file. */
private data class TextVersion(val file: File, val time: Long, val size: Long)

private fun sha1Hex(s: String): String = try {
    MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) }
} catch (t: Throwable) { s.hashCode().toString(16) }

private fun versionsDir(ctx: Context, path: String): File = File(ctx.filesDir, "versions/" + sha1Hex(path))

/** Blocking. Stores `content` as a version of `path` and keeps the newest ten. */
private fun saveVersion(ctx: Context, path: String, content: String): Boolean = try {
    val dir = versionsDir(ctx, path)
    dir.mkdirs()
    var t = System.currentTimeMillis()
    while (File(dir, "$t.txt").exists()) t++
    File(dir, "$t.txt").writeText(content, Charsets.UTF_8)
    val all = listVersions(ctx, path)
    for (old in all.drop(KEEP_VERSIONS)) try { old.file.delete() } catch (x: Throwable) { }
    true
} catch (t: Throwable) { false }

/** Blocking. Newest first. */
private fun listVersions(ctx: Context, path: String): List<TextVersion> = try {
    val dir = versionsDir(ctx, path)
    (dir.listFiles() ?: emptyArray()).mapNotNull { f ->
        val ms = f.name.removeSuffix(".txt").toLongOrNull()
        if (ms == null || !f.isFile) null else TextVersion(f, ms, f.length())
    }.sortedByDescending { it.time }
} catch (t: Throwable) { emptyList() }

// ---------------------------------------------------------------- screen

@Composable
fun TextEditorScreen(path: String, readOnly: Boolean, onBack: () -> Unit, onPreview: (String) -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    val scope = rememberCoroutineScope()
    val dark = LocalExtra.current.dark
    val ext = extOf(nameOf(path))
    val previewable = ext in setOf("md", "markdown", "html", "htm")

    var loading by remember { mutableStateOf(true) }
    var loadError: String? by remember { mutableStateOf<String?>(null) }
    var text: String by remember { mutableStateOf("") }          // content as last loaded / saved
    var fileSize: Long by remember { mutableStateOf(0L) }
    var binary by remember { mutableStateOf(false) }
    var lossy by remember { mutableStateOf(false) }   // not valid UTF-8: saving would replace the bad bytes
    var editing by remember { mutableStateOf(false) }
    var field: TextFieldValue by remember { mutableStateOf(TextFieldValue("")) }
    // "Select text" mode: the whole text in one read-only field, so a selection can span many lines.
    // (Selecting across the rows of the scrolling list crashes Compose once a selected row scrolls away.)
    var selecting by remember { mutableStateOf(false) }
    var selField: TextFieldValue by remember { mutableStateOf(TextFieldValue("")) }
    var saving by remember { mutableStateOf(false) }

    var wrap by remember { mutableStateOf(true) }
    var fontSize by remember { mutableFloatStateOf(13f) }
    var menu by remember { mutableStateOf(false) }
    var findOpen by remember { mutableStateOf(false) }
    var query: String by remember { mutableStateOf("") }
    var matches: List<Int> by remember { mutableStateOf<List<Int>>(emptyList()) }
    var current: Int by remember { mutableIntStateOf(0) }
    var gotoOpen by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(false) }
    var pendingLeave: (() -> Unit)? by remember { mutableStateOf<(() -> Unit)?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }

    val listState = rememberLazyListState()
    val hScroll = rememberScrollState()

    LaunchedEffect(path, reloadKey) {
        loading = true
        val r = withContext(Dispatchers.IO) {
            val size = try { File(path).length() } catch (t: Throwable) { 0L }
            Pair(Fs.readText(path, MAX_LOAD), size)
        }
        val t = r.first
        if (t == null) {
            loadError = "This file could not be read"
        } else {
            loadError = null
            text = t
            fileSize = r.second
            binary = withContext(Dispatchers.Default) { looksBinary(t) }
            lossy = t.indexOf('\uFFFD') >= 0
            field = TextFieldValue(t)
        }
        loading = false
    }

    val truncated = fileSize > MAX_LOAD
    val canEdit = !readOnly && !binary && !lossy && !truncated && text.length <= MAX_EDIT && loadError == null
    val dirty = editing && field.text != text
    val shown = if (editing) field.text else text

    val lines: LineModel by produceState(initialValue = LineModel(emptyList(), IntArray(0), IntArray(0)), text) {
        value = withContext(Dispatchers.Default) { buildLines(text) }
    }
    val spans: List<HlSpan> by produceState(initialValue = emptyList<HlSpan>(), text, ext) {
        val lang = Syntax.langOf(ext)
        value = if (lang == null || text.length > Syntax.MAX_CHARS) emptyList()
        else withContext(Dispatchers.Default) { Syntax.spans(text, lang) }
    }

    LaunchedEffect(query, shown, findOpen) {
        if (!findOpen || query.isEmpty()) { matches = emptyList(); return@LaunchedEffect }
        delay(200)
        val q = query
        val src = shown
        matches = withContext(Dispatchers.Default) { findAll(src, q) }
        if (current >= matches.size) current = 0
    }

    fun rowOfOffset(off: Int): Int {
        val rows = lines.rows
        var lo = 0
        var hi = rows.size - 1
        var ans = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (rows[mid].start <= off) { ans = mid; lo = mid + 1 } else hi = mid - 1
        }
        return ans
    }

    fun showMatch(i: Int) {
        if (matches.isEmpty()) return
        val k = ((i % matches.size) + matches.size) % matches.size
        current = k
        val off = matches[k]
        if (editing) {
            field = field.copy(selection = TextRange(off, (off + query.length).coerceAtMost(field.text.length)))
        } else if (selecting) {
            selField = selField.copy(selection = TextRange(off, (off + query.length).coerceAtMost(selField.text.length)))
        } else {
            val row = rowOfOffset(off)
            scope.launch { try { listState.animateScrollToItem((row - 3).coerceAtLeast(0)) } catch (t: Throwable) { } }
        }
    }

    fun doSave(after: () -> Unit) {
        if (saving) return
        val newText = field.text
        saving = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                val previous = Fs.readText(path, MAX_LOAD) ?: text
                if (previous != newText) saveVersion(app, path, previous)
                Fs.writeText(path, newText)
            }
            saving = false
            if (ok) {
                text = newText
                fileSize = newText.toByteArray(Charsets.UTF_8).size.toLong()
                toast(app, "Saved")
                after()
            } else {
                toast(app, "Could not save this file")
            }
        }
    }

    fun leave(action: () -> Unit) { if (dirty) pendingLeave = action else action() }

    BackHandler(enabled = dirty || findOpen || selecting) {
        when {
            findOpen && !dirty -> { findOpen = false; query = "" }
            selecting -> selecting = false
            else -> pendingLeave = onBack
        }
    }

    Scaffold(topBar = {
        UnicornTopBar(
            title = nameOf(path),
            onBack = { leave(onBack) },
            subtitle = when {
                loading -> "Loading"
                editing -> if (dirty) "Edited" else "Editing"
                selecting -> "Long-press, then drag the handles"
                else -> "${lines.lineStarts.size} lines  ·  ${formatSize(fileSize)}"
            },
        ) {
            IconButton(onClick = { findOpen = !findOpen; if (!findOpen) query = "" }) { Icon(Icons.Default.Search, contentDescription = "Find") }
            if (selecting) {
                IconButton(onClick = { selecting = false }) { Icon(Icons.Default.Check, contentDescription = "Done selecting") }
            } else if (editing) {
                IconButton(onClick = { doSave {} }, enabled = dirty && !saving) { Icon(Ic.Save, contentDescription = "Save") }
                IconButton(onClick = { leave { editing = false; field = TextFieldValue(text) } }) { Icon(Icons.Default.Check, contentDescription = "Stop editing") }
            } else if (canEdit) {
                IconButton(onClick = { selecting = false; field = TextFieldValue(text); editing = true }) { Icon(Icons.Default.Edit, contentDescription = "Edit") }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (previewable) {
                        DropdownMenuItem(text = { Text("Preview") }, onClick = {
                            menu = false
                            if (dirty) doSave { onPreview(path) } else onPreview(path)
                        })
                    }
                    if (!editing) {
                        DropdownMenuItem(
                            text = { Text("Word wrap") },
                            trailingIcon = { if (wrap) Icon(Icons.Default.Check, contentDescription = null) },
                            onClick = { menu = false; wrap = !wrap },
                        )
                    }
                    DropdownMenuItem(text = { Text("Larger text") }, onClick = { fontSize = (fontSize + 1f).coerceAtMost(28f) })
                    DropdownMenuItem(text = { Text("Smaller text") }, onClick = { fontSize = (fontSize - 1f).coerceAtLeast(8f) })
                    if (!editing && !selecting && !loading && loadError == null) {
                        DropdownMenuItem(text = { Text("Select text") }, onClick = {
                            menu = false
                            if (text.length > MAX_SELECT) toast(ctx, "This file is too large to select all at once. Long-press a line to copy from it.")
                            else { selField = TextFieldValue(text); selecting = true }
                        })
                    }
                    if (!loading && loadError == null) {
                        DropdownMenuItem(text = { Text("Copy all") }, onClick = {
                            menu = false
                            val all = if (editing) field.text else text
                            if (all.length > MAX_SELECT) toast(ctx, "Too large to copy. Use Share instead.")
                            else { copyText(ctx, nameOf(path), all); toast(ctx, "Copied") }
                        })
                    }
                    DropdownMenuItem(text = { Text("Go to line") }, onClick = { menu = false; gotoOpen = true })
                    DropdownMenuItem(text = { Text("Version history") }, onClick = { menu = false; historyOpen = true })
                    DropdownMenuItem(text = { Text("Share") }, onClick = {
                        menu = false
                        if (!Opener.share(ctx, listOf(path))) toast(ctx, "Could not share this file")
                    })
                }
            }
        }
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).background(MaterialTheme.colorScheme.background)) {
            if (findOpen) {
                FindBar(
                    query = query,
                    onQuery = { query = it; current = 0 },
                    count = matches.size,
                    current = current,
                    onNext = { showMatch(current + 1) },
                    onPrev = { showMatch(current - 1) },
                    onSubmit = { showMatch(current) },
                    onClose = { findOpen = false; query = "" },
                )
            }
            if (binary) Banner("This looks like a binary file. It is shown read-only.")
            else if (truncated) Banner("Showing the first 2 MB of " + formatSize(fileSize) + ". Read-only.")
            else if (lossy && !readOnly) Banner("This file is not plain UTF-8 text, so it opens read-only to keep its bytes intact.")
            else if (!readOnly && text.length > MAX_EDIT && !editing && loadError == null && !loading) Banner("Files over 300 KB open read-only.")

            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                loadError != null -> EmptyState(Ic.Doc, loadError ?: "", "Check that the file still exists and can be read.")
                editing -> BasicTextField(
                    value = field,
                    onValueChange = { field = it },
                    textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace, fontSize = fontSize.sp, lineHeight = (fontSize * 1.45f).sp,
                        color = MaterialTheme.colorScheme.onBackground,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Text),
                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
                )
                selecting -> BasicTextField(
                    value = selField,
                    onValueChange = { v -> if (v.text == selField.text) selField = v },
                    readOnly = true,
                    textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace, fontSize = fontSize.sp, lineHeight = (fontSize * 1.45f).sp,
                        color = MaterialTheme.colorScheme.onBackground,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
                )
                else -> {
                    val rows = lines.rows
                    val numWidth = (rows.size.toString().length * fontSize * 0.62f + 14f).dp
                    val q = if (findOpen) query else ""
                    val currentOff = if (matches.isNotEmpty() && current < matches.size) matches[current] else -1
                    val matchBg = LocalExtra.current.accent.copy(alpha = 0.35f)
                    val currentBg = LocalExtra.current.accent.copy(alpha = 0.75f)
                    val numColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    val textColor = MaterialTheme.colorScheme.onBackground
                    // No SelectionContainer around the list: one that spans lazy rows crashes when a selected
                    // row scrolls out of view. Each line is selectable on its own; "Select text" spans lines.
                    run {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize().let { if (wrap) it else it.horizontalScroll(hScroll) },
                        ) {
                            items(rows.size) { i ->
                                val r = rows[i]
                                val styled = remember(r, spans, text, q, matches, currentOff, dark) {
                                    lineText(text, r, spans, dark, q, matches, currentOff, matchBg, currentBg)
                                }
                                Row(Modifier.padding(vertical = 1.dp)) {
                                    Text(
                                        if (r.number > 0) r.number.toString() else "",
                                        fontFamily = FontFamily.Monospace, fontSize = fontSize.sp, color = numColor,
                                        textAlign = TextAlign.End,
                                        modifier = Modifier.width(numWidth).padding(end = 10.dp),
                                    )
                                    Box(if (wrap) Modifier.weight(1f).padding(end = 12.dp) else Modifier.padding(end = 24.dp)) {
                                        SelectionContainer {
                                            Text(
                                                styled,
                                                fontFamily = FontFamily.Monospace, fontSize = fontSize.sp,
                                                lineHeight = (fontSize * 1.45f).sp, color = textColor,
                                                softWrap = wrap,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (gotoOpen) {
        val total = lines.lineStarts.size
        TextInputDialog(
            title = "Go to line",
            label = "Line (1 to $total)",
            confirmLabel = "Go",
            validate = { s -> val n = s.trim().toIntOrNull(); if (n == null || n < 1 || n > total) "Enter a number from 1 to $total" else null },
            onConfirm = { s ->
                gotoOpen = false
                val n = (s.trim().toIntOrNull() ?: 1).coerceIn(1, total.coerceAtLeast(1)) - 1
                if (editing) {
                    val off = buildLines(field.text).lineStarts.getOrNull(n) ?: 0
                    field = field.copy(selection = TextRange(off))
                } else {
                    val row = lines.firstRowOfLine.getOrNull(n) ?: 0
                    scope.launch { try { listState.scrollToItem(row) } catch (t: Throwable) { } }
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
            text = { Text("You have unsaved changes to " + nameOf(path) + ".") },
            confirmButton = {
                TextButton(onClick = { pendingLeave = null; doSave(leaveAction) }) { Text("Save") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        pendingLeave = null
                        field = TextFieldValue(text)
                        leaveAction()
                    }) { Text("Discard", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { pendingLeave = null }) { Text("Cancel") }
                }
            },
        )
    }

    if (historyOpen) {
        VersionHistorySheet(
            path = path,
            canRestore = !readOnly && !binary && !lossy && !truncated,
            onDismiss = { historyOpen = false },
            onRestore = { content ->
                historyOpen = false
                val editorText = field.text
                val wasDirty = dirty
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        val disk = Fs.readText(path, MAX_LOAD) ?: text
                        saveVersion(app, path, disk)
                        if (wasDirty && editorText != disk) saveVersion(app, path, editorText)
                        Fs.writeText(path, content)
                    }
                    if (ok) {
                        text = content
                        field = TextFieldValue(content)
                        fileSize = content.toByteArray(Charsets.UTF_8).size.toLong()
                        toast(app, "Version restored")
                    } else toast(app, "Could not restore this version")
                }
            },
        )
    }
}

private fun lineText(
    text: String, r: DLine, spans: List<HlSpan>, dark: Boolean, q: String, matches: List<Int>, currentOff: Int,
    matchBg: Color, currentBg: Color,
): AnnotatedString {
    val base = if (spans.isNotEmpty()) Syntax.styled(text, r.start, r.end, spans, dark)
    else AnnotatedString(text.substring(r.start.coerceIn(0, text.length), r.end.coerceIn(0, text.length)))
    if (q.isEmpty() || matches.isEmpty()) return base
    // first match that can reach into this row
    var lo = 0
    var hi = matches.size
    val from = r.start - q.length + 1
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (matches[mid] < from) lo = mid + 1 else hi = mid
    }
    if (lo >= matches.size || matches[lo] >= r.end) return base
    val b = AnnotatedString.Builder(base)
    var i = lo
    while (i < matches.size && matches[i] < r.end) {
        val m = matches[i]
        val a = maxOf(m, r.start) - r.start
        val z = minOf(m + q.length, r.end) - r.start
        if (z > a) b.addStyle(SpanStyle(background = if (m == currentOff) currentBg else matchBg), a, z)
        i++
    }
    return b.toAnnotatedString()
}

@Composable
private fun Banner(msg: String) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Warning, contentDescription = null, tint = LocalExtra.current.accent)
        Spacer(Modifier.width(10.dp))
        Text(msg, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun FindBar(
    query: String, onQuery: (String) -> Unit, count: Int, current: Int,
    onNext: () -> Unit, onPrev: () -> Unit, onSubmit: () -> Unit, onClose: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(start = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextField(
            value = query, onValueChange = onQuery, singleLine = true,
            placeholder = { Text("Find in file") },
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
            ),
            modifier = Modifier.weight(1f),
        )
        Text(
            if (query.isEmpty()) "" else if (count == 0) "0" else "${current + 1}/$count",
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(min = 36.dp).clickable { onSubmit() },
        )
        IconButton(onClick = onPrev, enabled = count > 0) { Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Previous match") }
        IconButton(onClick = onNext, enabled = count > 0) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Next match") }
        IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "Close find") }
    }
}

@Composable
private fun VersionHistorySheet(path: String, canRestore: Boolean, onDismiss: () -> Unit, onRestore: (String) -> Unit) {
    val app = LocalContext.current.applicationContext
    val versions by produceState<List<TextVersion>?>(initialValue = null, path) {
        value = withContext(Dispatchers.IO) { listVersions(app, path) }
    }
    var preview by remember { mutableStateOf<TextVersion?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Text(
                "Version history", fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(horizontal = 16.dp),
            )
            Text(
                "Earlier versions are kept each time you save (newest $KEEP_VERSIONS).",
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
        val content by produceState<String?>(initialValue = null, p) {
            value = withContext(Dispatchers.IO) { try { p.file.readText(Charsets.UTF_8) } catch (t: Throwable) { null } }
        }
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text(formatDate(p.time)) },
            text = {
                val c = content
                Box(Modifier.heightIn(max = 420.dp)) {
                    if (c == null) CircularProgressIndicator()
                    else Text(
                        if (c.length > 20000) c.substring(0, 20000) + "\n…" else c,
                        fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                        maxLines = 400, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    )
                }
            },
            confirmButton = {
                if (canRestore) {
                    TextButton(enabled = content != null, onClick = {
                        val c = content
                        preview = null
                        if (c != null) onRestore(c)
                    }) { Text("Restore") }
                }
            },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("Close") } },
        )
    }
}
