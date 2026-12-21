@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val MAX_GRID_COLS = 300
private const val MAX_DELIMITED = 16 * 1024 * 1024

private sealed class OfficeDoc {
    class Paragraphs(val blocks: List<String>) : OfficeDoc()
    class Rich(val doc: RichDoc, val file: String) : OfficeDoc() {
        val words: Int = doc.paras.sumOf { p -> var n = 0; var on = false; for (c in p.text) { val w = !c.isWhitespace(); if (w && !on) n++; on = w }; n }
    }
    class Slides(val slides: List<SlideText>) : OfficeDoc()
    class Sheets(val sheets: List<SheetData>) : OfficeDoc()
    class Unsupported(val message: String) : OfficeDoc()
    class Failed(val message: String) : OfficeDoc()
}

/** Blocking. */
private fun loadOffice(ctx: Context, path: String): OfficeDoc {
    val ext = extOf(nameOf(path))
    if (ext == "doc" || ext == "xls" || ext == "ppt") {
        return OfficeDoc.Unsupported("This is an Office file from before 2007 (.$ext). Unicorn reads the newer ." + ext + "x kind. Another app may open it.")
    }
    return try {
        var f = File(path)
        if (!f.canRead()) {
            val item = Fs.itemOf(path) ?: return OfficeDoc.Failed("This file could not be found")
            val local = Fs.localCopyForViewing(ctx, item) ?: return OfficeDoc.Failed("This file could not be read")
            f = File(local)
        }
        if (DocRich.canRead(ext)) DocRich.read(f, ext)?.let { return OfficeDoc.Rich(it, f.absolutePath) }
        when (ext) {
            "docx" -> paragraphs(DocParsers.docxText(f))
            "odt", "ods", "odp" -> paragraphs(DocParsers.odtText(f))
            "rtf" -> OfficeDoc.Failed("There is no text in this document")
            "epub" -> OfficeDoc.Failed(if (Epub.locked(f)) "This book is locked to the shop it came from, so only the shop's own app can open it." else "This book couldn't be read. The file may be damaged.")
            "pptx" -> {
                val s = DocParsers.pptxSlides(f)
                if (s.isEmpty()) OfficeDoc.Failed("No slides were found in this file") else OfficeDoc.Slides(s)
            }
            "xlsx" -> {
                val s = DocParsers.xlsxSheets(f)
                if (s.isEmpty()) OfficeDoc.Failed("No sheets were found in this file") else OfficeDoc.Sheets(s)
            }
            "csv", "tsv", "tab" -> {
                val text = Fs.readText(f.absolutePath, MAX_DELIMITED) ?: return OfficeDoc.Failed("This file could not be read")
                val rows = DocParsers.parseDelimited(text, DocParsers.delimiterFor(f.name, text))
                OfficeDoc.Sheets(listOf(SheetData(nameOf(path), rows)))
            }
            else -> OfficeDoc.Unsupported("This file type cannot be shown here.")
        }
    } catch (t: Throwable) {
        OfficeDoc.Failed("This file could not be read")
    }
}

private fun paragraphs(text: String): OfficeDoc =
    if (text.isBlank()) OfficeDoc.Failed("No text was found in this document") else OfficeDoc.Paragraphs(text.split('\n'))

/** A find hit: block (paragraph, slide or sheet row), position inside it (offset, or column for grids). */
private data class Hit(val block: Int, val pos: Int)

@Composable
fun OfficeViewerScreen(path: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    val doc: OfficeDoc? by produceState<OfficeDoc?>(initialValue = null, path) {
        value = withContext(Dispatchers.IO) { loadOffice(app, path) }
    }
    var menu by remember { mutableStateOf(false) }
    var findOpen by remember { mutableStateOf(false) }
    var query: String by remember { mutableStateOf("") }
    var hits: List<Hit> by remember { mutableStateOf<List<Hit>>(emptyList()) }
    var current by remember { mutableIntStateOf(0) }
    var sheetIndex by remember { mutableIntStateOf(0) }
    var looks by remember { mutableStateOf(false) }
    var contents by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val awake = LocalLook.current.prefs.readAwake
    // A book opens on the page where it was left.
    val place = rememberLazyListState(remember(path) { (Recents.spots[path]?.at ?: 0L).toInt().coerceAtLeast(0) })
    val reader = remember { TextReader(app) }
    DisposableEffect(reader) { onDispose { reader.close() } }

    val d = doc
    val rich = d as? OfficeDoc.Rich
    KeepAwake(awake && rich != null)
    DisposableEffect(path, rich) {
        onDispose { if (rich != null && rich.doc.paras.size > 12) Recents.keepSpot(path, if (place.canScrollForward) place.firstVisibleItemIndex.toLong() else 0L, rich.doc.paras.size.toLong()) }
    }
    val at: Int by remember { derivedStateOf { place.firstVisibleItemIndex } }
    LaunchedEffect(query, findOpen, d, sheetIndex) {
        if (!findOpen || query.isBlank() || d == null) { hits = emptyList(); return@LaunchedEffect }
        delay(200)
        val q = query
        hits = withContext(Dispatchers.Default) { findHits(d, sheetIndex, q) }
        current = 0
    }

    fun openWith() { if (!Opener.openWith(ctx, path)) toast(ctx, "No app can open this file") }

    Scaffold(topBar = {
        UnicornTopBar(title = rich?.doc?.title?.ifEmpty { null } ?: nameOf(path), onBack = onBack, fileName = rich?.doc?.title.isNullOrEmpty(), subtitle = if (rich != null) docSubtitle(rich.doc, at, rich.words) else subtitleOf(d, sheetIndex)) {
            if (rich != null && rich.doc.book && rich.doc.chapters.isNotEmpty()) IconButton(onClick = { contents = true }) { Icon(Ic.Bullets, contentDescription = "Contents") }
            if (rich != null) IconButton(onClick = { looks = true }) { Icon(Ic.FormatSize, contentDescription = "Letter size and font") }
            if (d != null && d !is OfficeDoc.Unsupported && d !is OfficeDoc.Failed && rich?.doc?.book != true) {
                IconButton(onClick = { findOpen = !findOpen; if (!findOpen) query = "" }) { Icon(Ic.Search, contentDescription = "Find") }
            }
            if (rich == null) IconButton(onClick = { if (!Opener.share(ctx, listOf(path))) toast(ctx, "Could not share this file") }) {
                Icon(Ic.Share, contentDescription = "Share")
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Ic.MoreVert, contentDescription = "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (rich != null) {
                        if (rich.doc.book) DropdownMenuItem(text = { Text("Find") }, onClick = { menu = false; findOpen = true })
                        else if (rich.doc.chapters.isNotEmpty()) DropdownMenuItem(text = { Text("Contents") }, onClick = { menu = false; contents = true })
                        DropdownMenuItem(text = { Text(if (reader.on) "Stop reading aloud" else "Read aloud from here") }, onClick = {
                            menu = false
                            if (reader.on) reader.stop() else reader.start(rich.doc.paras.map { it.text }, place.firstVisibleItemIndex)
                        })
                        DropdownMenuItem(text = { Text("Share") }, onClick = { menu = false; if (!Opener.share(ctx, listOf(path))) toast(ctx, "Could not share this file") })
                    }
                    DropdownMenuItem(text = { Text("Open with another app") }, onClick = { menu = false; openWith() })
                }
            }
        }
    }) { pad ->
        Column(Modifier.fillMaxSize().below(pad).padding(bottom = if (rich == null) pad.calculateBottomPadding() else 0.dp).background(MaterialTheme.colorScheme.background)) {
            if (findOpen) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Field(query, { query = it }, "Find", Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Text(if (query.isBlank()) "" else if (hits.isEmpty()) "None" else "${current + 1} of ${hits.size}", style = LocalLook.current.figures)
                    IconButton(onClick = { if (hits.isNotEmpty()) current = (current - 1 + hits.size) % hits.size }, enabled = hits.isNotEmpty()) {
                        Icon(Ic.Up, contentDescription = "Previous match")
                    }
                    IconButton(onClick = { if (hits.isNotEmpty()) current = (current + 1) % hits.size }, enabled = hits.isNotEmpty()) {
                        Icon(Ic.Down, contentDescription = "Next match")
                    }
                    IconButton(onClick = { findOpen = false; query = "" }) { Icon(Ic.Close, contentDescription = "Close find") }
                }
            }
            val q = if (findOpen) query.trim() else ""
            val hit = hits.getOrNull(current)
            when (d) {
                null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Busy() }
                is OfficeDoc.Unsupported -> CannotShow(d.message, ::openWith)
                is OfficeDoc.Failed -> CannotShow(d.message, ::openWith)
                is OfficeDoc.Rich -> {
                    if (reader.on) ReaderBar(reader)
                    Box(Modifier.weight(1f)) {
                        RichDocView(d.doc, d.file, q, if (hit == null) null else DocHit(hit.block, hit.pos), reader.at, place, pad)
                        if (d.doc.paras.size > 80) FastScroller(place, null, { i: Int -> d.doc.chapters.lastOrNull { it.second <= i }?.first ?: (i * 100 / d.doc.paras.size.coerceAtLeast(1)).toString() + "%" }, pad.calculateBottomPadding())
                    }
                }
                is OfficeDoc.Paragraphs -> ParagraphView(d.blocks, q, hit)
                is OfficeDoc.Slides -> SlidesView(d.slides, q, hit)
                is OfficeDoc.Sheets -> {
                    val idx = sheetIndex.coerceIn(0, (d.sheets.size - 1).coerceAtLeast(0))
                    if (d.sheets.size > 1) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            d.sheets.forEachIndexed { i, s ->
                                Chip(s.name, i == idx) { sheetIndex = i }
                            }
                        }
                    }
                    val sheet = d.sheets.getOrNull(idx)
                    if (sheet == null || sheet.rows.isEmpty()) EmptyState(Ic.Grid, "This sheet is empty")
                    else SheetGrid(sheet, q, hit)
                }
            }
        }
    }

    if (looks) DocLookSheet { looks = false }
    if (contents && rich != null) ChaptersSheet(rich.doc, at, { contents = false }) { i: Int -> contents = false; scope.launch { try { place.scrollToItem(i) } catch (t: Throwable) { } } }
}

private fun subtitleOf(d: OfficeDoc?, sheetIndex: Int): String? = when (d) {
    is OfficeDoc.Slides -> "${d.slides.size} slides"
    is OfficeDoc.Sheets -> d.sheets.getOrNull(sheetIndex)?.let { s ->
        val cols = s.rows.maxOfOrNull { it.size } ?: 0
        "${s.rows.size} rows, $cols columns"
    }
    is OfficeDoc.Paragraphs -> "${d.blocks.count { it.isNotBlank() }} paragraphs"
    else -> null
}

private fun findHits(d: OfficeDoc, sheetIndex: Int, query: String): List<Hit> {
    val q = query.trim()
    if (q.isEmpty()) return emptyList()
    val out = ArrayList<Hit>()
    fun scan(i: Int, s: String) {
        var k = s.indexOf(q, 0, ignoreCase = true)
        while (k >= 0 && out.size < 5000) { out.add(Hit(i, k)); k = s.indexOf(q, k + q.length, ignoreCase = true) }
    }
    when (d) {
        is OfficeDoc.Rich -> d.doc.paras.forEachIndexed { i, p -> scan(i, p.text) }
        is OfficeDoc.Paragraphs -> d.blocks.forEachIndexed { i, s -> scan(i, s) }
        is OfficeDoc.Slides -> d.slides.forEachIndexed { i, s -> scan(i, s.text) }
        is OfficeDoc.Sheets -> d.sheets.getOrNull(sheetIndex)?.rows?.forEachIndexed { r, row ->
            row.forEachIndexed { c, cell -> if (out.size < 5000 && c < MAX_GRID_COLS && cell.contains(q, ignoreCase = true)) out.add(Hit(r, c)) }
        }
        else -> {}
    }
    return out
}

private fun marked(text: String, q: String, block: Int, hit: Hit?, bg: Color, strong: Color): AnnotatedString {
    if (q.isEmpty()) return AnnotatedString(text)
    var k = text.indexOf(q, 0, ignoreCase = true)
    if (k < 0) return AnnotatedString(text)
    val b = AnnotatedString.Builder(text)
    while (k >= 0) {
        val isCurrent = hit != null && hit.block == block && hit.pos == k
        b.addStyle(SpanStyle(background = if (isCurrent) strong else bg), k, k + q.length)
        k = text.indexOf(q, k + q.length, ignoreCase = true)
    }
    return b.toAnnotatedString()
}

@Composable
private fun CannotShow(message: String, onOpenWith: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        FileIconBox(FileKind.DOC, 64.dp)
        Spacer(Modifier.height(16.dp))
        Text(message, fontSize = 15.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(16.dp))
        Btn("Open with another app", kind = BtnKind.SOFT, onClick = onOpenWith)
    }
}

@Composable
private fun ParagraphView(blocks: List<String>, q: String, hit: Hit?) {
    val state = rememberLazyListState()
    val bg = LocalExtra.current.accent.copy(alpha = 0.3f)
    val strong = LocalExtra.current.accent.copy(alpha = 0.7f)
    LaunchedEffect(hit) { if (hit != null) try { state.animateScrollToItem((hit.block - 1).coerceAtLeast(0)) } catch (t: Throwable) { } }
    // Each paragraph is selectable on its own: a selection spanning lazy rows crashes Compose
    // when a selected row scrolls away.
    run {
        LazyColumn(state = state, modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            item { Spacer(Modifier.height(12.dp)) }
            items(blocks.size) { i ->
                val p = blocks[i]
                if (p.isBlank()) Spacer(Modifier.height(10.dp))
                else SelectionContainer { Text(
                    marked(p, q, i, hit, bg, strong),
                    fontSize = 16.sp, lineHeight = 26.sp,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                ) }
            }
            item { Spacer(Modifier.height(32.dp)) }
        }
    }
}

@Composable
private fun SlidesView(slides: List<SlideText>, q: String, hit: Hit?) {
    val state = rememberLazyListState()
    val bg = LocalExtra.current.accent.copy(alpha = 0.3f)
    val strong = LocalExtra.current.accent.copy(alpha = 0.7f)
    LaunchedEffect(hit) { if (hit != null) try { state.animateScrollToItem(hit.block) } catch (t: Throwable) { } }
    LazyColumn(state = state, modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item { Spacer(Modifier.height(8.dp)) }
        items(slides.size) { i ->
            val s = slides[i]
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Slide ${s.number}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = LocalExtra.current.accent)
                    Spacer(Modifier.height(8.dp))
                    val lines = s.text.split('\n')
                    if (s.text.isBlank()) {
                        Text("No text on this slide", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else SelectionContainer {
                        Column {
                            // First line as the slide title, the rest as body text.
                            var offset = 0
                            lines.forEachIndexed { li, line ->
                                val start = offset
                                offset += line.length + 1
                                val styled = markedRange(line, q, i, start, hit, bg, strong)
                                Text(
                                    styled,
                                    fontSize = if (li == 0) 18.sp else 15.sp,
                                    fontWeight = if (li == 0) FontWeight.SemiBold else FontWeight.Normal,
                                    lineHeight = if (li == 0) 24.sp else 22.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(bottom = if (li == 0) 6.dp else 2.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

/** Marks matches in one line of a block whose text starts at `start` inside the block. */
private fun markedRange(line: String, q: String, block: Int, start: Int, hit: Hit?, bg: Color, strong: Color): AnnotatedString {
    if (q.isEmpty()) return AnnotatedString(line)
    var k = line.indexOf(q, 0, ignoreCase = true)
    if (k < 0) return AnnotatedString(line)
    val b = AnnotatedString.Builder(line)
    while (k >= 0) {
        val isCurrent = hit != null && hit.block == block && hit.pos == start + k
        b.addStyle(SpanStyle(background = if (isCurrent) strong else bg), k, k + q.length)
        k = line.indexOf(q, k + q.length, ignoreCase = true)
    }
    return b.toAnnotatedString()
}

@Composable
private fun SheetGrid(sheet: SheetData, q: String, hit: Hit?) {
    val rows = sheet.rows
    val cols = (rows.maxOfOrNull { it.size } ?: 0).coerceAtMost(MAX_GRID_COLS).coerceAtLeast(1)
    val widths: List<Dp> = remember(sheet) {
        val sample = rows.take(300)
        List(cols) { c ->
            val longest = sample.maxOfOrNull { r -> r.getOrNull(c)?.length ?: 0 } ?: 0
            (longest * 7.5f + 20f).coerceIn(64f, 260f).dp
        }
    }
    val numWidth = (rows.size.toString().length * 9 + 18).dp
    val h = rememberScrollState()
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val line = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    val headerBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val hitBg = LocalExtra.current.accent.copy(alpha = 0.3f)
    val currentBg = LocalExtra.current.accent.copy(alpha = 0.7f)

    LaunchedEffect(hit) {
        if (hit == null) return@LaunchedEffect
        scope.launch { try { state.animateScrollToItem((hit.row() - 2).coerceAtLeast(0)) } catch (t: Throwable) { } }
        val x = with(density) { widths.take(hit.pos).fold(0.dp) { a, b -> a + b }.roundToPx() }
        try { h.animateScrollTo((x - 40).coerceAtLeast(0)) } catch (t: Throwable) { }
    }

    Column(Modifier.fillMaxSize()) {
        // Header: column letters
        Row(Modifier.background(headerBg)) {
            GridCell("", numWidth, line, headerBg, bold = true)
            Row(Modifier.horizontalScroll(h)) {
                for (c in 0 until cols) GridCell(DocParsers.columnName(c), widths[c], line, headerBg, bold = true, center = true)
            }
        }
        LazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
            items(rows.size) { r ->
                val row = rows[r]
                Row {
                    GridCell((r + 1).toString(), numWidth, line, headerBg, bold = true, center = true)
                    GridRowCells(row, cols, widths, h, line, q, r, hit, hitBg, currentBg)
                }
            }
        }
    }
}

private fun Hit.row(): Int = block

@Composable
private fun GridRowCells(
    row: List<String>, cols: Int, widths: List<Dp>, h: ScrollState, line: Color, q: String, r: Int, hit: Hit?,
    hitBg: Color, currentBg: Color,
) {
    Row(Modifier.horizontalScroll(h)) {
        for (c in 0 until cols) {
            val v = row.getOrNull(c) ?: ""
            val bg = when {
                hit != null && hit.block == r && hit.pos == c -> currentBg
                q.isNotEmpty() && v.contains(q, ignoreCase = true) -> hitBg
                else -> Color.Transparent
            }
            GridCell(v, widths[c], line, bg, numeric = v.isNotEmpty() && v.toDoubleOrNull() != null)
        }
    }
}

@Composable
private fun GridCell(
    text: String, width: Dp, line: Color, bg: Color,
    bold: Boolean = false, center: Boolean = false, numeric: Boolean = false,
) {
    Box(
        Modifier.width(width).height(34.dp).background(bg).border(0.5.dp, line).padding(horizontal = 6.dp),
        contentAlignment = when {
            center -> Alignment.Center
            numeric -> Alignment.CenterEnd
            else -> Alignment.CenterStart
        },
    ) {
        val look = LocalLook.current
        Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = if (bold) look.tiny.copy(fontWeight = FontWeight.SemiBold) else look.figures.copy(color = look.ink))
    }
}
