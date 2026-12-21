@file:OptIn(ExperimentalFoundationApi::class)

package com.karthik.unicorn

// check:allow awaitPointerEvent viewConfiguration show scaleX scaleY translationX translationY rotationZ size drawImage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.media.ExifInterface
import android.os.Build
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val LONG_SIDE_CAP = 3000

/** A picture ready to show, and how big the file's own picture is. `moving` for GIFs and moving WebP. */
private class Shown(val bmp: ImageBitmap, val full: IntSize, val rot: Int, val moving: Drawable?)

/** A sharp piece of a zoomed picture: where it goes, as fractions of the whole. */
private class Piece(val bmp: ImageBitmap, val x: Float, val y: Float, val w: Float, val h: Float)

/** How one picture is zoomed, moved and turned. Positions are from the middle of the screen. */
private class Zoom {
    var scale: Float by mutableFloatStateOf(1f)
    var x: Float by mutableFloatStateOf(0f)
    var y: Float by mutableFloatStateOf(0f)
    var turn: Int by mutableIntStateOf(0)
    var piece: Piece? by mutableStateOf<Piece?>(null)
    var most = 6f
    var box = IntSize.Zero
    var fit = IntSize.Zero
    var job: Job? = null

    val still: Boolean get() = scale <= 1.01f

    private fun limitX(s: Float) = max(0f, ((if (turn % 180 == 0) fit.width else fit.height) * s - box.width) / 2f)
    private fun limitY(s: Float) = max(0f, ((if (turn % 180 == 0) fit.height else fit.width) * s - box.height) / 2f)

    fun put(s: Float, nx: Float, ny: Float) {
        scale = s
        x = nx.coerceIn(-limitX(s), limitX(s))
        y = ny.coerceIn(-limitY(s), limitY(s))
    }

    /** Zooms around the point between the fingers, so what is under them stays there. */
    fun by(zoom: Float, pan: Offset, at: Offset) {
        val s = (scale * zoom).coerceIn(0.7f, most * 1.15f)
        val r = s / scale
        val cx = at.x - box.width / 2f
        val cy = at.y - box.height / 2f
        put(s, (x - cx) * r + cx + pan.x, (y - cy) * r + cy + pan.y)
    }

    suspend fun glide(s: Float, nx: Float, ny: Float) {
        val s0 = scale
        val x0 = x
        val y0 = y
        val tx = nx.coerceIn(-limitX(s), limitX(s))
        val ty = ny.coerceIn(-limitY(s), limitY(s))
        animate(0f, 1f, animationSpec = Motion.enter()) { t, _ -> scale = s0 + (s - s0) * t; x = x0 + (tx - x0) * t; y = y0 + (ty - y0) * t }
    }
}

/**
 * Pictures, one per page. Pages follow the finger; pinch or double tap zooms, and a zoomed picture is read again from
 * the file so it stays sharp. Pull down to close, pull up for the details. `onDelete` sends one to the bin and says when it has gone.
 */
@Composable
fun ImageViewerScreen(paths: List<String>, startIndex: Int, onBack: () -> Unit, onDelete: ((String, () -> Unit) -> Unit)? = null) {
    val ctx = LocalContext.current
    val look = LocalLook.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val conf = LocalConfiguration.current
    var list: List<String> by remember { mutableStateOf(paths.distinct()) }
    if (list.isEmpty()) {
        Box(Modifier.fillMaxSize().background(look.bg)) { EmptyState(Ic.Image, "No pictures here", action = "Back", onAction = onBack) }
        return
    }
    val pager = rememberPagerState(list.indexOf(paths.getOrNull(startIndex)).coerceAtLeast(0)) { list.size }
    val index = pager.currentPage.coerceIn(0, list.lastIndex)
    val path = list[index]
    var bars: Boolean by remember { mutableStateOf(true) }
    var showInfo: Boolean by remember { mutableStateOf(false) }
    var menu: Boolean by remember { mutableStateOf(false) }
    var pull: Float by remember { mutableFloatStateOf(0f) }
    var box: IntSize by remember { mutableStateOf(IntSize.Zero) }
    val zooms = remember { HashMap<String, Zoom>() }
    fun zoomOf(p: String): Zoom = zooms.getOrPut(p) { Zoom() }
    val cache = remember { mutableStateMapOf<String, Shown>() }
    val failed = remember { mutableStateMapOf<String, Boolean>() }
    val targetPx = with(density) { maxOf(conf.screenWidthDp, conf.screenHeightDp).dp.roundToPx() }.coerceIn(512, 2560)
    val far = with(density) { 110.dp.toPx() }

    DarkBars(bars)

    // The one on screen first, then its neighbours; at most three are kept.
    LaunchedEffect(index, list, targetPx) {
        val wanted = listOf(index, index + 1, index - 1).filter { it in list.indices }.map { list[it] }
        for (k in cache.keys.toList()) if (k !in wanted) cache.remove(k)
        for (p in wanted) {
            if (cache.containsKey(p) || failed.containsKey(p)) continue
            val s = withContext(Dispatchers.IO) { loadShown(p, targetPx) }
            if (s != null) cache[p] = s else failed[p] = true
        }
    }
    LaunchedEffect(pager.settledPage) { for ((p, z) in zooms) if (p != list.getOrNull(pager.settledPage)) { z.scale = 1f; z.x = 0f; z.y = 0f; z.piece = null } }

    // A zoomed picture is read again from the file, only the part on screen, a moment after the fingers stop.
    LaunchedEffect(path, cache[path], box) {
        val s: Shown = cache[path] ?: return@LaunchedEffect
        val z = zoomOf(path)
        snapshotFlow { Triple(z.scale, z.x, z.y) }.collectLatest { (sc, zx, zy) ->
            if (sc < 1.25f || s.moving != null || z.turn % 360 != 0 || s.full.width <= s.bmp.width * 1.15f) { if (sc < 1.25f) z.piece = null; return@collectLatest }
            delay(140)
            z.piece = withContext(Dispatchers.IO) { sharpPiece(path, s, z.box, z.fit, sc, zx, zy) } ?: z.piece
        }
    }

    fun endPull(speed: Float) {
        val p = pull
        if (p > far || (p > 24f && speed > 1800f)) { onBack(); return }
        if (p < -far * 0.7f) showInfo = true
        scope.launch { animate(p, 0f, animationSpec = Motion.move()) { v, _ -> pull = v } }
    }

    val dim = (1f - max(0f, pull) / (box.height.coerceAtLeast(1) * 0.55f)).coerceIn(0f, 1f)
    Box(Modifier.fillMaxSize().background(look.bg).background(Color.Black.copy(alpha = dim)).onSizeChanged { box = it }) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), pageSpacing = 20.dp, beyondViewportPageCount = 1, key = { i: Int -> list.getOrElse(i) { "$i" } }) { i: Int ->
            val p = list.getOrNull(i) ?: return@HorizontalPager
            val z = zoomOf(p)
            val s: Shown? = cache[p]
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(p) {
                        detectTapGestures(
                            onTap = { bars = !bars },
                            onDoubleTap = { at: Offset ->
                                z.job?.cancel()
                                z.job = scope.launch {
                                    if (!z.still) z.glide(1f, 0f, 0f) else {
                                        // Far enough to fill the screen, or 2.5 times when it already does.
                                        val fill = if (z.fit.width > 0) max(z.box.width / z.fit.width.toFloat(), z.box.height / z.fit.height.coerceAtLeast(1).toFloat()) else 1f
                                        val to = (if (fill > 1.35f) fill else 2.5f).coerceAtMost(z.most)
                                        val cx = at.x - z.box.width / 2f
                                        val cy = at.y - z.box.height / 2f
                                        z.glide(to, -cx * (to - 1f), -cy * (to - 1f))
                                    }
                                }
                            },
                        )
                    }
                    .pointerInput(p) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            z.job?.cancel()
                            val slop = viewConfiguration.touchSlop
                            val speed = VelocityTracker()
                            var dx = 0f
                            var dy = 0f
                            var pulling = false
                            var many = false
                            while (true) {
                                val e = awaitPointerEvent()
                                val n = e.changes.count { it.pressed }
                                if (n == 0) break
                                if (n >= 2) many = true
                                val c = e.changes.firstOrNull { it.pressed } ?: break
                                speed.addPosition(c.uptimeMillis, c.position)
                                if (!pulling && (many || !z.still)) {
                                    val x0 = z.x
                                    val pan = e.calculatePan()
                                    val zoom = e.calculateZoom()
                                    val at = e.calculateCentroid(useCurrent = false)
                                    if (at != Offset.Unspecified) z.by(zoom, pan, at)
                                    // At the edge a sideways drag goes on to the next picture.
                                    if (many || z.x != x0 || abs(pan.y) >= abs(pan.x)) e.changes.forEach { if (it.positionChanged()) it.consume() }
                                } else if (pulling || !pager.isScrollInProgress) {
                                    val d = c.positionChange()
                                    dx += d.x
                                    dy += d.y
                                    if (!pulling && abs(dy) > slop * 1.4f && abs(dy) > abs(dx) * 1.5f) pulling = true
                                    if (pulling) { pull += d.y; c.consume() }
                                }
                            }
                            val v = speed.calculateVelocity()
                            if (pulling) endPull(v.y)
                            else if (z.scale < 1f) z.job = scope.launch { z.glide(1f, 0f, 0f) }
                            else if (z.scale > z.most) z.job = scope.launch { z.glide(z.most, z.x, z.y) }
                            else if (!z.still && !many && (abs(v.x) > 400f || abs(v.y) > 400f)) z.job = scope.launch { z.glide(z.scale, z.x + v.x * 0.16f, z.y + v.y * 0.16f) }
                        }
                    }
                    .onSizeChanged { z.box = it },
                contentAlignment = Alignment.Center,
            ) {
                when {
                    s != null -> Picture(p, s, z, if (i == index) pull else 0f)
                    failed.containsKey(p) -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
                        Text("This picture can't be shown here", style = look.subheading.copy(color = Color.White))
                        Spacer(Modifier.height(14.dp))
                        Btn("Open with another app", kind = BtnKind.SOFT) { if (!Opener.openWith(ctx, p)) toast(ctx, "No app can open this file") }
                    }
                    else -> HornProgress(-1f, Modifier.width(120.dp), color = Color.White, track = Color.White.copy(alpha = 0.2f), height = 14.dp)
                }
            }
        }

        AnimatedVisibility(bars && pull <= 0f, Modifier.align(Alignment.TopCenter), enter = fadeIn(Motion.enter()), exit = fadeOut(Motion.exit())) {
            Row(
                Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent))).statusBarsPadding().padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 26.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) { Icon(Ic.Back, contentDescription = "Back", tint = Color.White) }
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(nameOf(path), style = look.label.copy(color = Color.White), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    if (list.size > 1) Text("${countLabel(index + 1)} of ${countLabel(list.size)}", style = look.small.copy(color = Color.White.copy(alpha = 0.8f)))
                }
                IconButton(onClick = { if (!Opener.share(ctx, listOf(path))) toast(ctx, "No app can share this") }) { Icon(Ic.Share, contentDescription = "Share", tint = Color.White) }
                if (onDelete != null) IconButton(onClick = {
                    onDelete(path) { val rest = list - path; if (rest.isEmpty()) onBack() else list = rest }
                }) { Icon(Ic.Delete, contentDescription = "Move to the bin", tint = Color.White) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Ic.MoreVert, contentDescription = "More", tint = Color.White) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        fun item(run: () -> Unit): () -> Unit = { menu = false; run() }
                        DropdownMenuItem(text = { Text("Details") }, onClick = item { showInfo = true })
                        DropdownMenuItem(text = { Text("Turn the view") }, onClick = item { val z = zoomOf(path); z.turn = (z.turn + 90) % 360; z.put(1f, 0f, 0f); z.piece = null })
                        DropdownMenuItem(text = { Text("Share without the location") }, onClick = item {
                            val app = ctx.applicationContext
                            scope.launch { if (!withContext(Dispatchers.IO) { Opener.share(app, listOf(path), stripLocation = true) }) toast(app, "No app can share this") }
                        })
                        DropdownMenuItem(text = { Text("Use as wallpaper or photo") }, onClick = item { if (!Opener.useAs(ctx, path)) toast(ctx, "No app can use this picture") })
                        DropdownMenuItem(text = { Text("Edit in another app") }, onClick = item { if (!Opener.edit(ctx, path)) toast(ctx, "No app can edit this picture") })
                        DropdownMenuItem(text = { Text("Open with another app") }, onClick = item { if (!Opener.openWith(ctx, path)) toast(ctx, "No app can open this file") })
                    }
                }
            }
        }
        if (list.size > 1) AnimatedVisibility(bars && pull <= 0f, Modifier.align(Alignment.BottomCenter), enter = fadeIn(Motion.enter()), exit = fadeOut(Motion.exit())) {
            Strip(list, index) { i: Int -> scope.launch { if (abs(i - index) < 4 && Motion.on) pager.animateScrollToPage(i) else pager.scrollToPage(i) } }
        }
    }

    if (showInfo) ImageInfoSheet(path = path, onDismiss = { showInfo = false })
}

@Composable
private fun Picture(path: String, s: Shown, z: Zoom, pull: Float) {
    // How the picture sits on the screen before any zoom.
    var area: IntSize by remember { mutableStateOf(IntSize.Zero) }
    val w = s.full.width.coerceAtLeast(1).toFloat()
    val h = s.full.height.coerceAtLeast(1).toFloat()
    val f = min(area.width / w, area.height / h)
    val turned = if (z.turn % 180 != 0) min(area.width / h, area.height / w) / f.coerceAtLeast(0.0001f) else 1f
    val fit = IntSize((w * f * turned).roundToInt(), (h * f * turned).roundToInt())
    z.fit = fit
    z.most = max(6f, if (fit.width > 0) 2f * w / fit.width else 6f).coerceAtMost(24f)
    val shrink = 1f - (max(0f, pull) / (area.height.coerceAtLeast(1) * 2.2f)).coerceIn(0f, 0.35f)
    Box(
        Modifier.fillMaxSize().onSizeChanged { area = it }.graphicsLayer {
            scaleX = z.scale * shrink * turned
            scaleY = z.scale * shrink * turned
            translationX = z.x
            translationY = z.y + if (pull < 0f) pull * 0.35f else pull
            rotationZ = z.turn.toFloat()
        },
        contentAlignment = Alignment.Center,
    ) {
        val m = s.moving
        if (m != null) AndroidView(factory = { c -> ImageView(c).also { v -> v.scaleType = ImageView.ScaleType.FIT_CENTER; v.contentDescription = nameOf(path) } }, modifier = Modifier.fillMaxSize(), update = { v ->
            v.setImageDrawable(m)
            if (Build.VERSION.SDK_INT >= 28 && m is AnimatedImageDrawable) m.start()
        }) else {
            Image(bitmap = s.bmp, contentDescription = nameOf(path), contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            val p = z.piece
            if (p != null && z.turn % 360 == 0) Canvas(Modifier.fillMaxSize()) {
                val fw = w * f
                val fh = h * f
                val left = (size.width - fw) / 2f + p.x * fw
                val top = (size.height - fh) / 2f + p.y * fh
                drawImage(p.bmp, dstOffset = IntOffset(left.roundToInt(), top.roundToInt()), dstSize = IntSize((p.w * fw).roundToInt().coerceAtLeast(1), (p.h * fh).roundToInt().coerceAtLeast(1)), filterQuality = FilterQuality.Medium)
            }
        }
    }
}

/** Small pictures along the bottom, with the one on screen in the middle. */
@Composable
private fun Strip(list: List<String>, index: Int, onPick: (Int) -> Unit) {
    val look = LocalLook.current
    val conf = LocalConfiguration.current
    val state = rememberLazyListState(max(0, index - 3))
    val side = ((conf.screenWidthDp - 56) / 2).coerceAtLeast(16).dp
    LaunchedEffect(index) { try { if (Motion.on) state.animateScrollToItem(index) else state.scrollToItem(index) } catch (t: IllegalArgumentException) { } }
    LazyRow(
        Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)))).navigationBarsPadding().padding(top = 26.dp, bottom = 12.dp),
        state = state, contentPadding = PaddingValues(horizontal = side), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(list, key = { _: Int, p: String -> p }) { i: Int, p: String ->
            val item: FileItem? by produceState<FileItem?>(null, p) { value = withContext(Dispatchers.IO) { Fs.itemOf(p) } }
            val now = i == index
            Box(Modifier.size(if (now) 56.dp else 46.dp).press(look.chip, role = Role.Button, label = "Show " + nameOf(p)) { onPick(i) }, contentAlignment = Alignment.Center) {
                val f = item
                if (f != null) FileThumb(f, if (now) 56.dp else 46.dp)
            }
        }
    }
}

/** Light icons on the dark page, and no system bars while the picture has the screen to itself. */
@Composable
private fun DarkBars(shown: Boolean) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val dark = LocalLook.current.dark
    val a = remember(ctx) { var c: Context? = ctx; while (c is android.content.ContextWrapper && c !is ComponentActivity) c = c.baseContext; c as? ComponentActivity }
    DisposableEffect(a) {
        val w = a?.window
        val ic: WindowInsetsControllerCompat? = if (w == null) null else WindowCompat.getInsetsController(w, view)
        ic?.isAppearanceLightStatusBars = false
        ic?.isAppearanceLightNavigationBars = false
        onDispose {
            ic?.isAppearanceLightStatusBars = !dark
            ic?.isAppearanceLightNavigationBars = !dark
            ic?.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    LaunchedEffect(a, shown) {
        val w = a?.window ?: return@LaunchedEffect
        val ic = WindowCompat.getInsetsController(w, view)
        ic.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (shown) ic.show(WindowInsetsCompat.Type.systemBars()) else ic.hide(WindowInsetsCompat.Type.systemBars())
    }
}

// ---------------------------------------------------------------- reading pictures (blocking)

private fun loadShown(path: String, targetPx: Int): Shown? = try {
    val o = BitmapFactory.Options()
    o.inJustDecodeBounds = true
    BitmapFactory.decodeFile(path, o)
    val ext = extOf(path)
    val rot = if (ext in setOf("jpg", "jpeg", "heic", "heif", "webp")) Thumbs.exifRotation(path) else 0
    val b = Thumbs.decodeSampled(path, targetPx)
    if (b == null) null else {
        val big = maxOf(b.width, b.height)
        val out = if (big > LONG_SIDE_CAP) {
            val f = LONG_SIDE_CAP.toFloat() / big
            val s = Bitmap.createScaledBitmap(b, (b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1), true)
            if (s != b) b.recycle()
            s
        } else b
        val full = if (o.outWidth <= 0) IntSize(out.width, out.height) else if (rot % 180 == 0) IntSize(o.outWidth, o.outHeight) else IntSize(o.outHeight, o.outWidth)
        Shown(out.asImageBitmap(), full, rot, if (ext == "gif" || ext == "webp") movingOf(path) else null)
    }
} catch (t: Throwable) { null }

/** The drawable of a moving picture; null for one that stands still. */
private fun movingOf(path: String): Drawable? {
    if (Build.VERSION.SDK_INT < 28) return null
    return try {
        val d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(File(path)))
        if (d is AnimatedImageDrawable) d else null
    } catch (t: Throwable) { null }
}

/** Reads the part of the file that is on screen, as sharp as the screen can show it. */
private fun sharpPiece(path: String, s: Shown, box: IntSize, fit: IntSize, scale: Float, x: Float, y: Float): Piece? {
    if (box.width <= 0 || fit.width <= 0) return null
    val w = fit.width * scale
    val h = fit.height * scale
    val left = box.width / 2f + x - w / 2f
    val top = box.height / 2f + y - h / 2f
    // A little more than the screen, so small moves need no new read.
    val u0 = ((-left - box.width * 0.15f) / w).coerceIn(0f, 1f)
    val u1 = ((box.width * 1.15f - left) / w).coerceIn(0f, 1f)
    val v0 = ((-top - box.height * 0.1f) / h).coerceIn(0f, 1f)
    val v1 = ((box.height * 1.1f - top) / h).coerceIn(0f, 1f)
    if (u1 - u0 < 0.001f || v1 - v0 < 0.001f) return null
    var dec: BitmapRegionDecoder? = null
    return try {
        @Suppress("DEPRECATION")
        val d = (if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(path) else BitmapRegionDecoder.newInstance(path, false)) ?: return null
        dec = d
        // The file may be stored turned; find the same part in the stored picture.
        val (a, b) = when (s.rot) {
            90 -> Offset(v0, 1f - u1) to Offset(v1, 1f - u0)
            180 -> Offset(1f - u1, 1f - v1) to Offset(1f - u0, 1f - v0)
            270 -> Offset(1f - v1, u0) to Offset(1f - v0, u1)
            else -> Offset(u0, v0) to Offset(u1, v1)
        }
        val r = Rect((a.x * d.width).toInt(), (a.y * d.height).toInt(), (b.x * d.width).roundToInt().coerceAtMost(d.width), (b.y * d.height).roundToInt().coerceAtMost(d.height))
        if (r.width() < 2 || r.height() < 2) return null
        val shownPx = if (s.rot % 180 == 0) (u1 - u0) * w else (v1 - v0) * h
        var sample = 1
        while (r.width() / (sample * 2) >= shownPx * 0.9f) sample *= 2
        while (r.width().toLong() / sample * (r.height() / sample) > 14_000_000L) sample *= 2
        val o = BitmapFactory.Options()
        o.inSampleSize = sample
        val raw = d.decodeRegion(r, o) ?: return null
        val bmp = if (s.rot == 0) raw else { val m = Matrix(); m.postRotate(s.rot.toFloat()); Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true) }
        Piece(bmp.asImageBitmap(), u0, v0, u1 - u0, v1 - v0)
    } catch (t: Throwable) { null } finally { try { dec?.recycle() } catch (t: Throwable) { } }
}

private data class ImageInfo(val rows: List<Pair<String, String>>)

private fun readImageInfo(path: String): ImageInfo {
    val rows = ArrayList<Pair<String, String>>()
    val f = File(path)
    rows.add("Name" to f.name)
    rows.add("Folder" to placePath(f.parent ?: ""))
    try {
        val o = BitmapFactory.Options()
        o.inJustDecodeBounds = true
        BitmapFactory.decodeFile(path, o)
        if (o.outWidth > 0 && o.outHeight > 0) {
            val mp = o.outWidth.toLong() * o.outHeight / 1_000_000.0
            rows.add("Dimensions" to "${o.outWidth} by ${o.outHeight} (" + String.format(Locale.US, "%.1f", mp) + " MP)")
        }
        val type = o.outMimeType
        if (type != null) rows.add("Type" to type.removePrefix("image/").uppercase(Locale.ROOT))
    } catch (t: Throwable) { }
    try { rows.add("Size" to formatSize(f.length())) } catch (t: Throwable) { }
    try { rows.add("Changed" to formatDate(f.lastModified())) } catch (t: Throwable) { }
    val ext = extOf(f.name)
    if (ext in setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "dng", "avif")) {
        try {
            val ex = ExifInterface(path)
            fun a(tag: String): String? = ex.getAttribute(tag)?.trim()?.takeIf { it.isNotEmpty() }
            takenOf(a("DateTimeOriginal"))?.let { rows.add("Taken" to it) }
            val make = a("Make")
            val model = a("Model")
            val camera = when {
                make != null && model != null -> if (model.startsWith(make, ignoreCase = true)) model else "$make $model"
                else -> model ?: make
            }
            if (camera != null) rows.add("Camera" to camera)
            a("LensModel")?.let { rows.add("Lens" to it) }
            val parts = ArrayList<String>()
            a("ExposureTime")?.toDoubleOrNull()?.let { e ->
                parts.add(if (e > 0 && e < 1) "1/" + Math.round(1 / e) + " s" else String.format(Locale.US, "%.1f s", e))
            }
            a("FNumber")?.toDoubleOrNull()?.let { parts.add("f/" + String.format(Locale.US, "%.1f", it)) }
            a("ISOSpeedRatings")?.let { parts.add("ISO $it") }
            a("FocalLength")?.let { fl ->
                val mm = if (fl.contains('/')) {
                    val p = fl.split('/')
                    val num = p[0].toDoubleOrNull()
                    val den = p.getOrNull(1)?.toDoubleOrNull()
                    if (num != null && den != null && den != 0.0) num / den else null
                } else fl.toDoubleOrNull()
                if (mm != null) parts.add(String.format(Locale.US, "%.0f mm", mm))
            }
            if (parts.isNotEmpty()) rows.add("Exposure" to parts.joinToString(", "))
            val hasGps = a(ExifInterface.TAG_GPS_LATITUDE) != null && a(ExifInterface.TAG_GPS_LONGITUDE) != null
            rows.add("Location" to if (hasGps) "Stored in this photo" else "Not stored")
        } catch (t: Throwable) { }
    }
    return ImageInfo(rows)
}

/** "2026:07:14 18:02:11" as the camera writes it, in words. */
private fun takenOf(s: String?): String? = if (s == null) null else try {
    val t = java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(s)?.time
    if (t == null) s else formatDate(t)
} catch (e: Throwable) { s }

@Composable
private fun ImageInfoSheet(path: String, onDismiss: () -> Unit) {
    val info: ImageInfo? by produceState<ImageInfo?>(initialValue = null, path) {
        value = withContext(Dispatchers.IO) { readImageInfo(path) }
    }
    USheet(onDismiss, "Details") {
        val i = info
        if (i == null) Box(Modifier.fillMaxWidth().padding(20.dp)) { HornProgress(-1f) }
        else for ((k, v) in i.rows) InfoLine(k, v)
    }
}
