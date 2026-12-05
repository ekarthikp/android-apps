package com.karthik.unicorn

// check:allow translationX translationY alpha awaitPointerEvent

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/*
 * The paged viewer (docs/text-editor-design.md 5.4 and 5.7): a LazyColumn over a sparse row index, rows decoded
 * on demand in pages of PAGE_ROWS. Opens any size at once. No Compose selection container in here (rule R1):
 * lines are selected by long-press and tap, and copied through the view model.
 */

/** One styled page: rows with tabs expanded and syntax colours, plus the raw rows and their tab maps. */
class ShownPage(
    val firstRow: Int,
    val texts: Array<AnnotatedString>,
    val raw: Array<String>,
    val maps: Array<IntArray?>,
    val numbers: IntArray,
)

/** The row index and page cache of a file in the paged viewer. Held by TextDoc, scoped to viewModelScope. */
class PagedText(val file: File, val encoding: DocEncoding, val lang: Syntax.Lang?, scope: CoroutineScope) {
    val index = RowIndex(encoding)
    private val src: ByteSource = FileByteSource(file)
    private val scope: CoroutineScope = scope
    var rowCount: Int by mutableIntStateOf(0)
    var lineCount: Int by mutableIntStateOf(0)
    var progress: Float by mutableFloatStateOf(0f)
    var done: Boolean by mutableStateOf(false)
    var longestRowChars: Int by mutableIntStateOf(0)
    val pages = mutableStateMapOf<Int, ShownPage>()
    /** Called on main when the index is complete. */
    var onIndexed: (() -> Unit)? = null

    private val inFlight = HashSet<Int>()
    private val lock = Mutex()
    private var lastRequest = 0
    @Volatile private var closed = false
    private val total = maxOf(1L, file.length())
    private val buildJob: Job

    init {
        buildJob = scope.launch(Dispatchers.IO) {
            try {
                index.build(src, { isActive && !closed }) {
                    val rc = index.rowCount
                    val lc = index.lineCount
                    val pr = (index.bytesScanned.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
                    val lr = index.longestRowChars
                    scope.launch(Dispatchers.Main) {
                        if (!closed) {
                            rowCount = rc
                            lineCount = lc
                            progress = pr
                            longestRowChars = lr
                        }
                    }
                }
            } catch (t: Throwable) { }
            withContext(Dispatchers.Main) {
                if (!closed) {
                    rowCount = index.rowCount
                    lineCount = index.lineCount
                    longestRowChars = index.longestRowChars
                    progress = 1f
                    done = true
                    try { onIndexed?.invoke() } catch (t: Throwable) { }
                }
            }
        }
    }

    /** Loads and styles a page unless it is cached (and complete) or in flight. Main thread. */
    fun request(page: Int, dark: Boolean) {
        if (closed || page < 0) return
        lastRequest = page
        val have: ShownPage? = pages[page]
        if (have != null && (have.texts.size >= TextLimits.PAGE_ROWS || have.firstRow + have.texts.size >= rowCount)) return
        if (!inFlight.add(page)) return
        scope.launch {
            try {
                val pt = withContext(Dispatchers.IO) { lock.withLock { index.readPage(src, page) } }
                val shown = withContext(Dispatchers.Default) { stylePage(pt, dark) }
                if (!closed) {
                    pages[page] = shown
                    evict()
                }
            } catch (t: Throwable) {
            } finally {
                inFlight.remove(page)
            }
        }
    }

    private fun evict() {
        while (pages.size > TextLimits.PAGE_CACHE) {
            var far = -1
            var dist = -1
            for (k in pages.keys) {
                val d = kotlin.math.abs(k - lastRequest)
                if (d > dist) {
                    dist = d
                    far = k
                }
            }
            if (far < 0) break
            pages.remove(far)
        }
    }

    private fun stylePage(pt: PageText, dark: Boolean): ShownPage {
        val n = pt.rows.size
        val expanded = Array(n) { k -> TextIndent.expandTabs(pt.rows[k]) }
        val starts = IntArray(n + 1)
        val sb = StringBuilder()
        for (k in 0 until n) {
            starts[k] = sb.length
            sb.append(expanded[k].text)
            if (k < n - 1) sb.append('\n')
        }
        starts[n] = sb.length
        val joined = sb.toString()
        val l = lang
        val spans: List<HlSpan> = if (l == null) emptyList() else Syntax.spans(joined, l)
        val texts = Array(n) { k ->
            val a = starts[k]
            val b = a + expanded[k].text.length
            if (spans.isEmpty()) AnnotatedString(expanded[k].text) else Syntax.styled(joined, a, b, spans, dark)
        }
        val maps = Array(n) { k -> expanded[k].map }
        return ShownPage(pt.firstRow, texts, pt.rows, maps, pt.lineNumbers)
    }

    /** Theme change: styles must be rebuilt. */
    fun clearStyles() {
        pages.clear()
    }

    fun close() {
        closed = true
        buildJob.cancel()
        pages.clear()
        try { src.close() } catch (t: Throwable) { }
    }

    /** The 1-based line of a row when its page is loaded, else 0. */
    fun lineOfRow(row: Int): Int {
        val p: ShownPage = pages[row / TextLimits.PAGE_ROWS] ?: return 0
        var k = row - p.firstRow
        if (k < 0 || k >= p.numbers.size) return 0
        while (k >= 0) {
            val n = p.numbers[k]
            if (n > 0) return n
            k--
        }
        return 0
    }

    /** Blocking. First row of a 1-based line. */
    fun rowOfLineBlocking(line: Int): Int = try { index.rowOfLine(src, line) } catch (t: Throwable) { 0 }

    /**
     * Blocking. Rows [fromRow, toRow] joined into text: continuation rows join their line without a break.
     * Null when the text would pass `cap` chars.
     */
    fun readRows(fromRow: Int, toRow: Int, cap: Int): String? {
        val a = fromRow.coerceAtLeast(0)
        val b = toRow.coerceAtMost(index.rowCount - 1)
        if (b < a) return ""
        val sb = StringBuilder()
        var page = a / TextLimits.PAGE_ROWS
        var first = true
        while (page * TextLimits.PAGE_ROWS <= b) {
            val pt = index.readPage(src, page)
            for (k in pt.rows.indices) {
                val row = pt.firstRow + k
                if (row < a || row > b) continue
                if (!first && pt.lineNumbers[k] != 0) sb.append('\n')
                sb.append(pt.rows[k])
                first = false
                if (sb.length > cap) return null
            }
            page++
        }
        return sb.toString()
    }

    /** Searches the indexed pages on IO, row by row. */
    suspend fun search(query: String, opt: FindOptions, onProgress: (Int, Float) -> Unit): PagedMatches? =
        withContext(Dispatchers.IO) {
            try {
                TextSearch.searchPages(index, src, query, opt, TextLimits.MAX_MATCHES, { isActive && !closed }, onProgress)
            } catch (t: Throwable) { null }
        }
}

/** First index in the sorted array a[0 until n] whose value is >= v (n when none). */
internal fun textLowerBound(a: IntArray, n: Int, v: Int): Int {
    var lo = 0
    var hi = n.coerceAtMost(a.size)
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (a[mid] < v) lo = mid + 1 else hi = mid
    }
    return lo
}

@Composable
fun PagedTextView(
    paged: PagedText,
    style: EditorStyle,
    listState: LazyListState,
    matches: PagedMatches?,
    currentMatch: Int,
    selection: IntRange?,
    onLongPressRow: (Int) -> Unit,
    onTapRow: (Int) -> Unit,
    onPinch: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val accent = Color(style.currentBg).copy(alpha = 1f)
    val fg = Color(style.fg)
    val textStyle = remember(style.fontSp, style.mono, style.fg) {
        TextStyle(
            fontFamily = if (style.mono) FontFamily.Monospace else FontFamily.Default,
            fontSize = style.fontSp.sp, lineHeight = 1.25.em, color = fg,
        )
    }
    val numberStyle = remember(textStyle, style.gutterFg) { textStyle.copy(color = Color(style.gutterFg), textAlign = TextAlign.End) }
    val measurer = rememberTextMeasurer()
    val charWidthPx: Float = remember(textStyle) { measurer.measure("0000000000", textStyle).size.width / 10f }
    val digits = maxOf(4, paged.lineCount.toString().length)
    val gutter: Dp = if (style.numbers) with(density) { (digits * charWidthPx).toDp() } + 16.dp else 12.dp
    val h: ScrollState = rememberScrollState()
    val screenW = LocalConfiguration.current.screenWidthDp.dp
    val contentW: Dp = maxOf(screenW, gutter + with(density) { (paged.longestRowChars * charWidthPx).toDp() } + 24.dp)
    val pinch: (Float) -> Unit by rememberUpdatedState(onPinch)
    val selBg = accent.copy(alpha = 0.18f)
    val matchBg = Color(style.matchBg)
    val currentBg = Color(style.currentBg)
    val scope = rememberCoroutineScope()

    Box(
        modifier.fillMaxSize().background(Color(style.bg)).pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    if (e.changes.count { c -> c.pressed } >= 2) {
                        pinch(e.calculateZoom())
                        e.changes.forEach { c -> c.consume() }
                    }
                } while (e.changes.any { c -> c.pressed })
            }
        },
    ) {
        key(paged) {
            val listMod = if (style.wrap) Modifier.fillMaxSize() else Modifier.fillMaxSize().horizontalScroll(h).requiredWidth(contentW)
            LazyColumn(state = listState, modifier = listMod) {
                items(count = paged.rowCount) { i ->
                    PagedRow(
                        paged = paged, i = i, style = style, textStyle = textStyle, numberStyle = numberStyle,
                        gutter = gutter, h = if (style.wrap) null else h, matches = matches, currentMatch = currentMatch,
                        selected = selection != null && i in selection, selBg = selBg, matchBg = matchBg, currentBg = currentBg,
                        onLongPress = onLongPressRow, onTap = onTapRow,
                    )
                }
            }
        }
        TextFastScroller(
            fraction = {
                val n = paged.rowCount
                if (n <= 1) 0f else listState.firstVisibleItemIndex.toFloat() / (n - 1).toFloat()
            },
            visible = paged.rowCount > 200,
            onDrag = { f ->
                val row = (f * (paged.rowCount - 1)).toInt().coerceIn(0, maxOf(0, paged.rowCount - 1))
                scope.launch { try { listState.scrollToItem(row) } catch (t: Throwable) { } }
            },
            label = { f ->
                val row = (f * (paged.rowCount - 1)).toInt().coerceAtLeast(0)
                val line = paged.lineOfRow(row)
                if (line > 0) "Line " + "%,d".format(line) else "Row " + "%,d".format(row + 1)
            },
            modifier = Modifier.align(Alignment.TopEnd),
        )
    }
}

@Composable
private fun PagedRow(
    paged: PagedText,
    i: Int,
    style: EditorStyle,
    textStyle: TextStyle,
    numberStyle: TextStyle,
    gutter: Dp,
    h: ScrollState?,
    matches: PagedMatches?,
    currentMatch: Int,
    selected: Boolean,
    selBg: Color,
    matchBg: Color,
    currentBg: Color,
    onLongPress: (Int) -> Unit,
    onTap: (Int) -> Unit,
) {
    val p = i / TextLimits.PAGE_ROWS
    val page: ShownPage? = paged.pages[p]
    val k = if (page == null) -1 else i - page.firstRow
    val has = page != null && k >= 0 && k < page.texts.size
    LaunchedEffect(p, has) { if (!has) paged.request(p, style.darkSyntax) }
    val shown: AnnotatedString = remember(page, k, matches, currentMatch) {
        if (page == null || !has) AnnotatedString("") else highlightRow(page, k, i, matches, currentMatch, matchBg, currentBg)
    }
    val number = if (page != null && has) page.numbers[k] else 0
    val tap: (Int) -> Unit by rememberUpdatedState(onTap)
    val long: (Int) -> Unit by rememberUpdatedState(onLongPress)
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) selBg else Color.Transparent)
            .pointerInput(i) { detectTapGestures(onLongPress = { long(i) }, onTap = { tap(i) }) },
    ) {
        if (style.numbers) {
            val numMod = if (h == null) Modifier else Modifier.graphicsLayer { translationX = h.value.toFloat() }.zIndex(1f)
            Text(
                if (number > 0) number.toString() else "",
                style = numberStyle,
                maxLines = 1,
                modifier = numMod.width(gutter).background(Color(style.gutterBg)).padding(end = 8.dp),
            )
        } else {
            Box(Modifier.width(gutter))
        }
        Text(
            shown,
            style = textStyle,
            softWrap = style.wrap,
            modifier = if (style.wrap) Modifier.weight(1f).padding(end = 12.dp) else Modifier.padding(end = 24.dp),
        )
    }
}

/** Row `i` (index k of its page) with the find matches of that row as background spans. */
private fun highlightRow(
    page: ShownPage, k: Int, i: Int, matches: PagedMatches?, currentMatch: Int, matchBg: Color, currentBg: Color,
): AnnotatedString {
    val base = page.texts[k]
    if (matches == null || matches.rows.isEmpty()) return base
    var m = textLowerBound(matches.rows, matches.rows.size, i)
    if (m >= matches.rows.size || matches.rows[m] != i) return base
    val map = page.maps[k]
    val len = base.length
    val b = AnnotatedString.Builder(base)
    while (m < matches.rows.size && matches.rows[m] == i) {
        val rs = matches.starts[m]
        val re = matches.ends[m]
        val a = (if (map != null && rs in map.indices) map[rs] else rs).coerceIn(0, len)
        val z = (if (map != null && re in map.indices) map[re] else re).coerceIn(a, len)
        if (z > a) b.addStyle(SpanStyle(background = if (m == currentMatch) currentBg else matchBg), a, z)
        m++
    }
    return b.toAnnotatedString()
}

/**
 * A 6 dp thumb on the right edge with a 48 dp touch target. Fades out 1.5 s after the last scroll, stays while
 * dragging, and shows a bubble with `label(f)` while dragging. The position is read in graphicsLayer so
 * scrolling does not recompose.
 */
@Composable
fun TextFastScroller(
    fraction: () -> Float,
    visible: Boolean,
    onDrag: (Float) -> Unit,
    label: (Float) -> String,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    var trackPx: Int by remember { mutableIntStateOf(0) }
    var dragging: Boolean by remember { mutableStateOf(false) }
    var dragF: Float by remember { mutableFloatStateOf(0f) }
    var wake: Int by remember { mutableIntStateOf(0) }
    var awake: Boolean by remember { mutableStateOf(false) }
    val frac: () -> Float by rememberUpdatedState(fraction)
    val drag: (Float) -> Unit by rememberUpdatedState(onDrag)
    // Wake on scroll: a cheap poll of the position (reading it in composition would recompose on every frame).
    LaunchedEffect(Unit) {
        var last = frac()
        while (true) {
            delay(150)
            val v = frac()
            if (v != last) {
                last = v
                wake++
            }
        }
    }
    LaunchedEffect(wake, dragging) {
        if (wake == 0 && !dragging) return@LaunchedEffect
        awake = true
        if (!dragging) {
            delay(1500)
            awake = false
        }
    }
    val fade: Float by animateFloatAsState(if (awake || dragging) 1f else 0f, label = "scroller")
    val thumbH = 56.dp
    val thumbPx = with(LocalDensity.current) { thumbH.toPx() }
    val accent = LocalExtra.current.accent
    Box(modifier.fillMaxHeight().width(48.dp).onSizeChanged { sz -> trackPx = sz.height }) {
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .width(48.dp)
                .height(thumbH)
                .graphicsLayer {
                    alpha = fade
                    translationY = (if (dragging) dragF else frac()).coerceIn(0f, 1f) * (trackPx - thumbPx).coerceAtLeast(0f)
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = {
                            dragging = true
                            dragF = frac().coerceIn(0f, 1f)
                        },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                    ) { change, amount ->
                        change.consume()
                        val range = (trackPx - thumbPx).coerceAtLeast(1f)
                        dragF = (dragF + amount / range).coerceIn(0f, 1f)
                        drag(dragF)
                    }
                },
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 3.dp)
                    .width(6.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(3.dp))
                    .background(accent.copy(alpha = if (dragging) 0.95f else 0.6f)),
            )
        }
        if (dragging) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 56.dp)
                    .graphicsLayer { translationY = dragF * (trackPx - thumbPx).coerceAtLeast(0f) }
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.inverseSurface)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(label(dragF), color = MaterialTheme.colorScheme.inverseOnSurface, fontSize = 13.sp)
            }
        }
    }
}
