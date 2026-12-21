@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// check:allow awaitPointerEvent maxWidth

/** An open PDF. Every use of `renderer` must hold `lock`: PdfRenderer allows one open page at a time. */
private class PdfDoc(val pfd: ParcelFileDescriptor, val renderer: PdfRenderer, val pageSizes: List<Pair<Int, Int>>) {
    val lock = Mutex()
    @Volatile var closed = false
    val cache = object : LruCache<String, Bitmap>(cacheKb()) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    companion object {
        fun cacheKb(): Int = (Runtime.getRuntime().maxMemory() / 1024 / 8).coerceIn(8 * 1024L, 96 * 1024L).toInt()
    }
}

private sealed class PdfLoad {
    object Loading : PdfLoad()
    class Ready(val doc: PdfDoc) : PdfLoad()
    class Failed(val message: String) : PdfLoad()
}

private fun openPdf(path: String): PdfLoad {
    var pfd: ParcelFileDescriptor? = null
    return try {
        pfd = ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
        val r = PdfRenderer(pfd)
        val sizes = ArrayList<Pair<Int, Int>>(r.pageCount)
        for (i in 0 until r.pageCount) {
            val p = r.openPage(i)
            sizes.add(p.width.coerceAtLeast(1) to p.height.coerceAtLeast(1))
            p.close()
        }
        if (sizes.isEmpty()) {
            r.close(); pfd.close()
            PdfLoad.Failed("This PDF has no pages.")
        } else PdfLoad.Ready(PdfDoc(pfd, r, sizes))
    } catch (e: SecurityException) {
        try { pfd?.close() } catch (t: Throwable) { }
        PdfLoad.Failed("This PDF is password protected. Open it with another app that can unlock it.")
    } catch (e: IOException) {
        try { pfd?.close() } catch (t: Throwable) { }
        PdfLoad.Failed("This PDF is damaged or in a format this viewer can't read.")
    } catch (t: Throwable) {
        try { pfd?.close() } catch (x: Throwable) { }
        PdfLoad.Failed("Can't open this PDF.")
    }
}

/** Renders page `index` at `widthPx` wide. Blocking; call off the main thread. */
private suspend fun renderPage(doc: PdfDoc, index: Int, widthPx: Int): Bitmap? {
    val key = "$index@$widthPx"
    doc.cache.get(key)?.let { return it }
    val (pw, ph) = doc.pageSizes[index]
    // keep a single page under ~16 megapixels
    var w = widthPx.coerceIn(64, 4096)
    var h = (w.toLong() * ph / pw).toInt().coerceAtLeast(1)
    val maxPixels = 16_000_000L
    if (w.toLong() * h > maxPixels) {
        val f = Math.sqrt(maxPixels.toDouble() / (w.toLong() * h))
        w = (w * f).toInt().coerceAtLeast(1)
        h = (h * f).toInt().coerceAtLeast(1)
    }
    val bmp = doc.lock.withLock {
        if (doc.closed) return null
        try {
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            b.eraseColor(AColor.WHITE)
            val page = doc.renderer.openPage(index)
            try {
                page.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            } finally {
                page.close()
            }
            b
        } catch (t: Throwable) {
            null
        }
    }
    if (bmp != null) doc.cache.put(key, bmp)
    return bmp
}

@Composable
fun PdfViewerScreen(path: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val load by produceState<PdfLoad>(initialValue = PdfLoad.Loading, path) {
        value = withContext(Dispatchers.IO) { openPdf(path) }
    }
    DisposableEffect(load) {
        val l = load
        onDispose {
            if (l is PdfLoad.Ready) {
                val d = l.doc
                d.closed = true
                CoroutineScope(Dispatchers.IO).launch {
                    d.lock.withLock {
                        try { d.renderer.close() } catch (t: Throwable) { }
                        try { d.pfd.close() } catch (t: Throwable) { }
                    }
                    d.cache.evictAll()
                }
            }
        }
    }

    var zoom by remember { mutableFloatStateOf(1f) }
    var menu by remember { mutableStateOf(false) }
    var goTo by remember { mutableStateOf(false) }
    val look = LocalLook.current
    val dark = look.prefs.darkPages
    // A long document opens on the page where it was left.
    val listState = rememberLazyListState(remember(path) { (Recents.spots[path]?.at ?: 0L).toInt().coerceAtLeast(0) })
    val l = load
    val pageCount = if (l is PdfLoad.Ready) l.doc.pageSizes.size else 0
    val currentPage by remember { derivedStateOf { listState.firstVisibleItemIndex + 1 } }
    DisposableEffect(path, pageCount) {
        onDispose { if (pageCount > 4) Recents.keepSpot(path, if (listState.canScrollForward) listState.firstVisibleItemIndex.toLong() else 0L, pageCount.toLong()) }
    }

    Scaffold(topBar = {
        UnicornTopBar(nameOf(path), onBack, subtitle = if (pageCount > 0) "Page ${currentPage.coerceAtMost(pageCount)} of $pageCount" else null) {
            IconButton(onClick = { if (!Opener.share(ctx, listOf(path))) toast(ctx, "Can't share this file") }) { Icon(Ic.Share, contentDescription = "Share") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Ic.MoreVert, contentDescription = "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (pageCount > 1) DropdownMenuItem(text = { Text("Go to page") }, onClick = { menu = false; goTo = true })
                    if (pageCount > 0) {
                        DropdownMenuItem(text = { Text("Dark pages") }, trailingIcon = if (dark) ({ Icon(Ic.Check, contentDescription = "On") }) else null, onClick = { menu = false; LookStore.update { it.copy(darkPages = !dark) } })
                        if (zoom < 3f) DropdownMenuItem(text = { Text("Larger") }, onClick = { zoom = (zoom + 0.5f).coerceIn(1f, 3f) })
                        if (zoom > 1f) DropdownMenuItem(text = { Text("Smaller") }, onClick = { zoom = (zoom - 0.5f).coerceIn(1f, 3f) })
                        if (zoom > 1f) DropdownMenuItem(text = { Text("Fit width") }, onClick = { menu = false; zoom = 1f })
                    }
                    DropdownMenuItem(text = { Text("Open with") }, onClick = {
                        menu = false
                        if (!Opener.openWith(ctx, path, "application/pdf")) toast(ctx, "No app can open this file")
                    })
                }
            }
        }
    }) { pad ->
        Box(Modifier.fillMaxSize().below(pad).background(if (dark) Color.Black else look.panel)) {
            when (l) {
                is PdfLoad.Loading -> Busy(Modifier.align(Alignment.Center))
                is PdfLoad.Failed -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Box(Modifier.fillMaxWidth().height(260.dp)) { EmptyState(Ic.Doc, "Can't show this PDF", l.message) }
                    Btn("Open with another app", kind = BtnKind.SOFT) { if (!Opener.openWith(ctx, path, "application/pdf")) toast(ctx, "No app can open this file") }
                }
                is PdfLoad.Ready -> {
                    PdfPages(l.doc, zoom, { zoom = it }, listState, dark, endRoom(pad))
                    if (pageCount > 12) FastScroller(listState, null, { i: Int -> "Page " + (i + 1).coerceIn(1, pageCount) }, endRoom(pad).calculateBottomPadding())
                }
            }
        }
    }

    if (goTo && pageCount > 0) {
        TextInputDialog(
            title = "Go to page",
            label = "1 to $pageCount",
            confirmLabel = "Go",
            validate = { t -> val n = t.trim().toIntOrNull(); if (n == null || n < 1 || n > pageCount) "Enter a number from 1 to $pageCount" else null },
            onConfirm = { t ->
                goTo = false
                val n = (t.trim().toIntOrNull() ?: 1).coerceIn(1, pageCount)
                scope.launch { listState.scrollToItem(n - 1) }
            },
            onDismiss = { goTo = false },
        )
    }
}

@Composable
private fun PdfPages(doc: PdfDoc, zoom: Float, setZoom: (Float) -> Unit, listState: LazyListState, dark: Boolean, room: PaddingValues) {
    val hScroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var liveZoom by remember { mutableFloatStateOf(zoom) }
    LaunchedEffect(zoom) { liveZoom = zoom }
    BoxWithConstraints(
        Modifier.fillMaxSize().pointerInput(Unit) {
            // Two taps: closer to the spot that was tapped, or back to the whole width.
            detectTapGestures(onDoubleTap = { p ->
                val to = if (liveZoom > 1.05f) 1f else 2f
                val ratio = to / liveZoom
                val y = p.y + listState.layoutInfo.viewportStartOffset
                val hit = listState.layoutInfo.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size }
                val x = (p.x + hScroll.value) * ratio - p.x
                liveZoom = to
                setZoom(to)
                scope.launch {
                    // The pages have to be laid out at their new size first.
                    repeat(2) { withFrameNanos { } }
                    if (hit != null) listState.scrollToItem(hit.index, ((y - hit.offset) * ratio - y).roundToInt())
                    hScroll.scrollTo(x.roundToInt().coerceAtLeast(0))
                }
            })
        }.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                var pinched = false
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.count { it.pressed } >= 2) {
                        val z = event.calculateZoom()
                        if (z != 1f) {
                            val was = liveZoom
                            liveZoom = (liveZoom * z).coerceIn(1f, 3f)
                            // Keep what is between the fingers between the fingers.
                            val c = event.calculateCentroid()
                            val grew = liveZoom / was - 1f
                            if (c.isSpecified && grew != 0f) {
                                hScroll.dispatchRawDelta((c.x + hScroll.value) * grew)
                                listState.dispatchRawDelta((c.y + listState.firstVisibleItemScrollOffset) * grew)
                            }
                            pinched = true
                        }
                        event.changes.forEach { it.consume() }
                    }
                } while (event.changes.any { it.pressed })
                if (pinched) setZoom(liveZoom)
            }
        },
    ) {
        val density = LocalDensity.current
        val baseWidth = maxWidth
        val contentWidth = baseWidth * liveZoom
        // render at a quantised zoom so a pinch does not re-render every frame
        val renderZoom = (zoom * 4f).roundToInt() / 4f
        val renderPx = with(density) { (baseWidth * renderZoom).roundToPx() }
        Box(Modifier.fillMaxSize().horizontalScroll(hScroll, enabled = liveZoom > 1.01f)) {
            LazyColumn(
                state = listState,
                modifier = Modifier.width(contentWidth).fillMaxHeight(),
                contentPadding = PaddingValues(top = 8.dp, bottom = room.calculateBottomPadding()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(doc.pageSizes.size, key = { it }) { index ->
                    PdfPage(doc, index, renderPx, dark)
                }
            }
        }
    }
}

/**
 * White becomes nearly black and black nearly white, without pure black on pure white. Turning light into dark also
 * swaps every colour for its opposite, so the hues are turned half way round again: red stays red.
 */
private val NightPages = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.494f, -1.230f, -0.124f, 0f, 238f,
            -0.366f, -0.370f, -0.124f, 0f, 238f,
            -0.366f, -1.230f, 0.736f, 0f, 238f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

@Composable
private fun PdfPage(doc: PdfDoc, index: Int, renderPx: Int, dark: Boolean) {
    val (pw, ph) = doc.pageSizes[index]
    val bmp by produceState<ImageBitmap?>(initialValue = doc.cache.get("$index@$renderPx")?.asImageBitmap(), index, renderPx) {
        // keep showing the previous rendering (other zoom level) until the new one is ready
        val fresh = withContext(Dispatchers.IO) { renderPage(doc, index, renderPx)?.asImageBitmap() }
        if (fresh != null) value = fresh
    }
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = if (dark) Color(0xFF131313) else Color.White,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).aspectRatio(pw.toFloat() / ph.toFloat()),
    ) {
        val b = bmp
        if (b != null) {
            Image(bitmap = b, contentDescription = "Page ${index + 1}", contentScale = ContentScale.FillBounds, colorFilter = if (dark) NightPages else null, modifier = Modifier.fillMaxSize())
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("${index + 1}", color = Color.Gray, fontSize = 14.sp)
            }
        }
    }
}
