@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

// check:allow awaitPointerEvent

private const val MAX_SCALE = 6f
private const val DOUBLE_TAP_SCALE = 2.5f
private const val LONG_SIDE_CAP = 3000

@Composable
fun ImageViewerScreen(paths: List<String>, startIndex: Int, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val conf = LocalConfiguration.current
    if (paths.isEmpty()) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            IconButton(onClick = onBack, modifier = Modifier.statusBarsPadding()) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Text("No images", color = Color.White, modifier = Modifier.align(Alignment.Center))
        }
        return
    }
    var index by remember { mutableIntStateOf(startIndex.coerceIn(0, paths.lastIndex)) }
    val path = paths[index.coerceIn(0, paths.lastIndex)]
    var barsVisible by remember { mutableStateOf(true) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset: Offset by remember { mutableStateOf(Offset.Zero) }
    var rotation by remember { mutableIntStateOf(0) }
    var box: IntSize by remember { mutableStateOf(IntSize.Zero) }
    var showInfo by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val cache = remember { mutableStateMapOf<String, ImageBitmap>() }
    val failed = remember { mutableStateMapOf<String, Boolean>() }
    val targetPx = with(density) { maxOf(conf.screenWidthDp, conf.screenHeightDp).dp.roundToPx() }.coerceIn(512, 2560)
    val slop = with(density) { 24.dp.toPx() }
    val swipeDistance = with(density) { 72.dp.toPx() }

    fun resetView() { scale = 1f; offset = Offset.Zero }
    fun go(delta: Int) {
        val n = index + delta
        if (n in paths.indices) { index = n; resetView(); rotation = 0 }
    }
    fun clamp(o: Offset, s: Float): Offset {
        val mx = (box.width * (s - 1f) / 2f).coerceAtLeast(0f)
        val my = (box.height * (s - 1f) / 2f).coerceAtLeast(0f)
        return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
    }

    // Load the current image first, then its neighbours; keep at most three bitmaps.
    LaunchedEffect(index, targetPx) {
        val wanted = listOf(index, index + 1, index - 1).filter { it in paths.indices }.map { paths[it] }
        for (k in cache.keys.toList()) if (k !in wanted) cache.remove(k)
        for (p in wanted) {
            if (cache.containsKey(p) || failed.containsKey(p)) continue
            val bmp = withContext(Dispatchers.IO) { decodeForScreen(p, targetPx) }
            if (bmp != null) cache[p] = bmp else failed[p] = true
        }
    }

    val bmp = cache[path]
    // Fit correction when the view is turned sideways.
    val rotFit = if (bmp != null && rotation % 180 != 0 && box.width > 0 && box.height > 0) {
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        val normal = min(box.width / w, box.height / h)
        val turned = min(box.width / h, box.height / w)
        turned / normal
    } else 1f

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { box = it }
            .pointerInput(index) {
                detectTapGestures(
                    onTap = { barsVisible = !barsVisible },
                    onDoubleTap = { tap ->
                        if (scale > 1.01f) resetView() else {
                            val s = DOUBLE_TAP_SCALE
                            val c = Offset(box.width / 2f, box.height / 2f)
                            scale = s
                            offset = clamp((c - tap) * (s - 1f), s)
                        }
                    },
                )
            }
            .pointerInput(index) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var dragX = 0f
                    var dragY = 0f
                    var transformed = false
                    var swiping = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        if (pressed == 0) break
                        val zoom = event.calculateZoom()
                        val pan = event.calculatePan()
                        if (pressed >= 2 || scale > 1.01f) {
                            val ns = (scale * zoom).coerceIn(1f, MAX_SCALE)
                            scale = ns
                            offset = if (ns <= 1.001f) Offset.Zero else clamp(offset + pan, ns)
                            if (zoom != 1f || pan != Offset.Zero) transformed = true
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else {
                            dragX += pan.x
                            dragY += pan.y
                            if (!swiping && abs(dragX) > slop && abs(dragX) > abs(dragY)) swiping = true
                            if (swiping) event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    }
                    if (!transformed && swiping && scale <= 1.01f) {
                        if (dragX > swipeDistance) go(-1) else if (dragX < -swipeDistance) go(1)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        when {
            bmp != null -> Image(
                bitmap = bmp,
                contentDescription = nameOf(path),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer(
                    scaleX = scale * rotFit,
                    scaleY = scale * rotFit,
                    translationX = offset.x,
                    translationY = offset.y,
                    rotationZ = rotation.toFloat(),
                ),
            )
            failed.containsKey(path) -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
                Text("This image cannot be shown here", color = Color.White, fontSize = 16.sp)
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = { if (!Opener.openWith(ctx, path)) toast(ctx, "No app can open this file") }) {
                    Text("Open with another app")
                }
            }
            else -> CircularProgressIndicator(color = Color.White)
        }

        if (barsVisible) {
            // Top bar
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(nameOf(path), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${index + 1} / ${paths.size}", color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp)
                }
                IconButton(onClick = { rotation = (rotation + 90) % 360; resetView() }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Rotate view", tint = Color.White)
                }
                IconButton(onClick = { if (!Opener.share(ctx, listOf(path))) toast(ctx, "Could not share this file") }) {
                    Icon(Icons.Default.Share, contentDescription = "Share", tint = Color.White)
                }
                IconButton(onClick = { showInfo = true }) { Icon(Icons.Default.Info, contentDescription = "Details", tint = Color.White) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More", tint = Color.White) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Share without location") }, onClick = {
                            menu = false
                            val app = ctx.applicationContext
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) { Opener.share(app, listOf(path), stripLocation = true) }
                                if (!ok) toast(app, "Could not share this file")
                            }
                        })
                        DropdownMenuItem(text = { Text("Open with another app") }, onClick = {
                            menu = false
                            if (!Opener.openWith(ctx, path)) toast(ctx, "No app can open this file")
                        })
                    }
                }
            }
            // Bottom bar
            if (paths.size > 1) {
                Row(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.55f))
                        .navigationBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(onClick = { go(-1) }, enabled = index > 0) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous", tint = if (index > 0) Color.White else Color.White.copy(alpha = 0.3f))
                    }
                    Text("${index + 1} / ${paths.size}", color = Color.White, fontSize = 14.sp)
                    IconButton(onClick = { go(1) }, enabled = index < paths.lastIndex) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next", tint = if (index < paths.lastIndex) Color.White else Color.White.copy(alpha = 0.3f))
                    }
                }
            }
        }
    }

    if (showInfo) {
        ImageInfoSheet(path = path, onDismiss = { showInfo = false })
    }
}

/** Decodes for the screen; the long side is capped at about 3000 px. Blocking. */
private fun decodeForScreen(path: String, targetPx: Int): ImageBitmap? = try {
    val b = Thumbs.decodeSampled(path, targetPx)
    if (b == null) null else {
        val big = maxOf(b.width, b.height)
        val out = if (big > LONG_SIDE_CAP) {
            val f = LONG_SIDE_CAP.toFloat() / big
            val s = Bitmap.createScaledBitmap(b, (b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1), true)
            if (s != b) b.recycle()
            s
        } else b
        out.asImageBitmap()
    }
} catch (t: Throwable) { null }

private data class ImageInfo(val rows: List<Pair<String, String>>)

private fun readImageInfo(path: String): ImageInfo {
    val rows = ArrayList<Pair<String, String>>()
    val f = File(path)
    rows.add("Name" to f.name)
    rows.add("Folder" to (f.parent ?: ""))
    try {
        val o = BitmapFactory.Options()
        o.inJustDecodeBounds = true
        BitmapFactory.decodeFile(path, o)
        if (o.outWidth > 0 && o.outHeight > 0) {
            val mp = o.outWidth.toLong() * o.outHeight / 1_000_000.0
            rows.add("Dimensions" to "${o.outWidth} × ${o.outHeight} (" + String.format(Locale.US, "%.1f", mp) + " MP)")
        }
        val type = o.outMimeType
        if (type != null) rows.add("Type" to type)
    } catch (t: Throwable) { }
    try { rows.add("Size" to formatSize(f.length())) } catch (t: Throwable) { }
    try { rows.add("Modified" to formatDate(f.lastModified())) } catch (t: Throwable) { }
    val ext = extOf(f.name)
    if (ext in setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "dng", "avif")) {
        try {
            val ex = ExifInterface(path)
            fun a(tag: String): String? = ex.getAttribute(tag)?.trim()?.takeIf { it.isNotEmpty() }
            a("DateTimeOriginal")?.let { rows.add("Taken" to it) }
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
            if (parts.isNotEmpty()) rows.add("Exposure" to parts.joinToString("  ·  "))
            val hasGps = a(ExifInterface.TAG_GPS_LATITUDE) != null && a(ExifInterface.TAG_GPS_LONGITUDE) != null
            rows.add("Location" to if (hasGps) "GPS position is stored in this photo" else "No location stored")
        } catch (t: Throwable) { }
    }
    return ImageInfo(rows)
}

@Composable
private fun ImageInfoSheet(path: String, onDismiss: () -> Unit) {
    val info: ImageInfo? by produceState<ImageInfo?>(initialValue = null, path) {
        value = withContext(Dispatchers.IO) { readImageInfo(path) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            Text("Details", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(12.dp))
            val i = info
            if (i == null) {
                CircularProgressIndicator()
            } else {
                for ((k, v) in i.rows) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Text(k, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(110.dp))
                        Text(v, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
            }
        }
    }
}
