@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlinx.coroutines.*

/** Storage map: folder sizes as a treemap or list, file kinds, and the largest files under `startPath`. */
@Composable
fun AnalyzerScreen(startPath: String, onBack: () -> Unit, onBrowse: (String) -> Unit) {
    val ctx = LocalContext.current
    val root = remember(startPath) { startPath.trimEnd('/').ifEmpty { "/" } }
    var runId: Int by remember { mutableStateOf(0) }
    var scan: StorageScan? by remember(root) { mutableStateOf<StorageScan?>(null) }
    var scanning: Boolean by remember(root) { mutableStateOf(true) }
    var failed: Boolean by remember(root) { mutableStateOf(false) }
    var progressText: String by remember { mutableStateOf("") }
    var volume: Volume? by remember(root) { mutableStateOf<Volume?>(null) }
    var cur: String by remember(root) { mutableStateOf(root) }
    var tab: Int by remember { mutableStateOf(0) }
    var asList: Boolean by remember { mutableStateOf(false) }
    var menuFor: MapEntry? by remember { mutableStateOf<MapEntry?>(null) }
    val progress: ScanProgress = remember(root, runId) { ScanProgress() }
    val stop: AtomicBoolean = remember(root, runId) { AtomicBoolean(false) }

    LaunchedEffect(root, runId) {
        scanning = true
        failed = false
        val result = withContext(Dispatchers.IO) {
            val job = this
            try {
                Cleaner.scan(root, { job.isActive && !stop.get() }, progress)
            } catch (t: Throwable) {
                null
            }
        }
        scan = result
        failed = result == null
        if (result != null && result.node(cur) == null) cur = root
        scanning = false
    }

    LaunchedEffect(root, runId, scanning) {
        while (scanning) {
            val where = progress.current.removePrefix(root).ifEmpty { "/" }
            progressText = "${progress.files} files  ·  $where"
            delay(250)
        }
    }

    LaunchedEffect(root) {
        volume = withContext(Dispatchers.IO) {
            try {
                Fs.volumes(ctx).filter { v ->
                    val vp = v.path.trimEnd('/')
                    root == vp || root.startsWith("$vp/") || vp.isEmpty()
                }.maxByOrNull { it.path.length }
            } catch (t: Throwable) {
                null
            }
        }
    }

    BackHandler(enabled = cur != root && tab == 0) { cur = parentOf(cur) }

    Scaffold(topBar = {
        UnicornTopBar("Storage map", onBack, subtitle = root, actions = {
            if (tab == 0) {
                IconButton(onClick = { asList = !asList }) {
                    Icon(if (asList) Ic.Grid else Ic.ListView, contentDescription = if (asList) "Show map" else "Show list")
                }
            }
            IconButton(enabled = !scanning, onClick = { runId++ }) {
                Icon(Icons.Default.Refresh, contentDescription = "Scan again")
            }
        })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (scanning) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Scanning: $progressText", maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { stop.set(true) }) { Text("Cancel") }
                    }
                }
            }
            val s = scan
            if (s == null) {
                if (!scanning && failed) {
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                        EmptyState(Ic.Storage, "Could not scan this folder", "Check that the app has access to all files.", Modifier.weight(1f))
                        TextButton(onClick = { runId++ }, modifier = Modifier.padding(16.dp)) { Text("Try again") }
                    }
                } else if (!scanning) {
                    EmptyState(Ic.Storage, "Nothing scanned")
                }
            } else {
                if (!s.complete) {
                    Text(
                        "Scan stopped early. Sizes are partial.", fontSize = 12.sp, color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                TabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Map") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Largest files") })
                }
                if (tab == 0) {
                    UsageCard(volume, s, cur)
                    Breadcrumb(root, cur, onGo = { cur = it }, onBrowse = { onBrowse(cur) })
                    val entries: List<MapEntry> = remember(s, cur) { s.children(cur) }
                    if (entries.isEmpty() || entries.all { it.bytes <= 0L }) {
                        EmptyState(Ic.FolderOpen, "Empty folder", "Nothing here takes up space.", Modifier.weight(1f))
                    } else if (asList) {
                        val maxBytes = entries.maxOf { it.bytes }.coerceAtLeast(1L)
                        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                            items(entries, key = { x: MapEntry -> (if (x.rest) "rest|" else "") + x.path }) { e: MapEntry ->
                                MapRow(
                                    e, maxBytes,
                                    onClick = {
                                        if (e.isDir && s.node(e.path) != null) cur = e.path else menuFor = e
                                    },
                                    onBrowse = { onBrowse(if (e.isDir) e.path else parentOf(e.path)) },
                                )
                            }
                        }
                    } else {
                        Treemap(
                            entries,
                            onTap = { e -> if (e.isDir && s.node(e.path) != null) cur = e.path else menuFor = e },
                            onLong = { e -> menuFor = e },
                            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                        Text(
                            "Tap a folder to open it. Long-press for more.", fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                        )
                    }
                } else {
                    if (s.largest.isEmpty()) {
                        EmptyState(Ic.File, "No files found", modifier = Modifier.weight(1f))
                    } else {
                        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                            items(s.largest, key = { x: FileItem -> x.path }) { f: FileItem ->
                                val where = f.parent.removePrefix(root).ifEmpty { "/" }
                                FileRow(
                                    f,
                                    subtitle = formatSize(f.size) + "  ·  " + where,
                                    onClick = { onBrowse(f.parent) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val m = menuFor
    if (m != null) {
        val sNow = scan
        val canEnter = m.isDir && sNow?.node(m.path) != null
        AlertDialog(
            onDismissRequest = { menuFor = null },
            title = { Text(m.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                val what = when {
                    m.rest -> "Small files and folders in this folder"
                    m.isDir -> "Folder with ${m.count} files"
                    else -> m.kind.label
                }
                Text(formatSize(m.bytes) + "  ·  " + what)
            },
            confirmButton = {
                TextButton(onClick = {
                    menuFor = null
                    onBrowse(if (m.isDir || m.rest) m.path else parentOf(m.path))
                }) { Text("Open in browser") }
            },
            dismissButton = {
                Row {
                    if (canEnter) {
                        TextButton(onClick = { menuFor = null; cur = m.path }) { Text("Show inside") }
                    }
                    TextButton(onClick = { menuFor = null }) { Text("Close") }
                }
            },
        )
    }
}

@Composable
private fun UsageCard(volume: Volume?, scan: StorageScan, cur: String) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    val accent = LocalExtra.current.accent
    val total = volume?.total ?: 0L
    val used = volume?.used ?: scan.total
    val frac = if (total > 0) (used.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
    val kinds: List<Pair<FileKind, Long>> = remember(scan, cur) { scan.kindTotals(cur).take(6) }
    val here = scan.node(cur)
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        val stroke = size.minDimension * 0.12f
                        val tl = Offset(stroke / 2f, stroke / 2f)
                        val sz = Size(size.width - stroke, size.height - stroke)
                        drawArc(track, 0f, 360f, false, topLeft = tl, size = sz, style = Stroke(width = stroke))
                        if (frac > 0f) {
                            drawArc(accent, -90f, 360f * frac, false, topLeft = tl, size = sz, style = Stroke(width = stroke, cap = StrokeCap.Round))
                        }
                    }
                    Text(
                        if (total > 0) "${(frac * 100).roundToInt()}%" else "-",
                        fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(formatSize(used) + " used", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    if (volume != null && total > 0) {
                        Text(
                            formatSize(volume.free) + " free of " + formatSize(total), fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (here != null) {
                        Text(
                            "This folder: " + formatSize(here.bytes) + " in ${here.files} files", fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (kinds.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((k, b) in kinds) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(kindColor(k)))
                            Spacer(Modifier.width(6.dp))
                            Text(k.label + " " + formatSize(b), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Breadcrumb(root: String, cur: String, onGo: (String) -> Unit, onBrowse: () -> Unit) {
    val chain: List<String> = remember(root, cur) {
        val out = ArrayList<String>()
        var p = cur
        while (true) {
            out.add(0, p)
            if (p == root || p == "/" || !p.startsWith(root)) break
            p = parentOf(p)
        }
        out
    }
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            chain.forEachIndexed { i, p ->
                if (i > 0) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp),
                    )
                }
                val last = i == chain.lastIndex
                TextButton(onClick = { onGo(p) }, enabled = !last) {
                    Text(
                        if (i == 0) nameOf(p).ifEmpty { "/" } else nameOf(p), maxLines = 1, fontSize = 13.sp,
                        fontWeight = if (last) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (last) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        IconButton(onClick = onBrowse) { Icon(Ic.FolderOpen, contentDescription = "Open in browser") }
    }
}

@Composable
private fun MapRow(e: MapEntry, maxBytes: Long, onClick: () -> Unit, onBrowse: () -> Unit) {
    val c = kindColor(e.kind)
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onBrowse)
            .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileIconBox(if (e.isDir) FileKind.FOLDER else e.kind, 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    e.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp,
                    color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(formatSize(e.bytes), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onBackground)
            }
            Spacer(Modifier.height(5.dp))
            val f = (e.bytes.toFloat() / maxBytes.toFloat()).coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                if (f > 0f) Box(Modifier.fillMaxWidth(f).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(c))
            }
            if (e.isDir) {
                Spacer(Modifier.height(3.dp))
                Text("${e.count} files", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        IconButton(onClick = onBrowse) { Icon(Ic.FolderOpen, contentDescription = "Open in browser") }
    }
}

@Composable
private fun Treemap(entries: List<MapEntry>, onTap: (MapEntry) -> Unit, onLong: (MapEntry) -> Unit, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val gap = with(density) { 2.dp.toPx() }
    val pad = with(density) { 6.dp.toPx() }
    val minLabelW = with(density) { 44.dp.toPx() }
    val minLabelH = with(density) { 22.dp.toPx() }
    val minSizeH = with(density) { 40.dp.toPx() }
    val corner = with(density) { 6.dp.toPx() }
    var box: IntSize by remember { mutableStateOf(IntSize.Zero) }
    val tiles: List<TreeTile> = remember(entries, box) {
        if (box.width <= 0 || box.height <= 0) emptyList()
        else squarify(entries.map { it.bytes.toDouble() }, 0f, 0f, box.width.toFloat(), box.height.toFloat())
    }
    val nameStyle = TextStyle(color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    val sizeStyle = TextStyle(color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp)
    val restColor = MaterialTheme.colorScheme.outline
    Canvas(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .onSizeChanged { box = it }
            .pointerInput(tiles, entries) {
                detectTapGestures(
                    onTap = { o -> tiles.firstOrNull { it.contains(o.x, o.y) }?.let { onTap(entries[it.index]) } },
                    onLongPress = { o -> tiles.firstOrNull { it.contains(o.x, o.y) }?.let { onLong(entries[it.index]) } },
                )
            },
    ) {
        for (t in tiles) {
            val e = entries[t.index]
            val c = if (e.rest) restColor else kindColor(e.kind)
            val w = (t.w - gap).coerceAtLeast(0f)
            val h = (t.h - gap).coerceAtLeast(0f)
            if (w <= 0f || h <= 0f) continue
            drawRoundRect(
                color = if (e.isDir) c else c.copy(alpha = 0.75f),
                topLeft = Offset(t.x + gap / 2f, t.y + gap / 2f),
                size = Size(w, h),
                cornerRadius = CornerRadius(corner, corner),
            )
            if (w >= minLabelW && h >= minLabelH) {
                val maxW = (w - pad * 2).toInt().coerceAtLeast(1)
                val name = measurer.measure(
                    e.name, style = nameStyle, overflow = TextOverflow.Ellipsis, maxLines = 1,
                    constraints = Constraints(maxWidth = maxW),
                )
                drawText(name, topLeft = Offset(t.x + gap / 2f + pad, t.y + gap / 2f + pad / 2f))
                if (h >= minSizeH) {
                    val sz = measurer.measure(
                        formatSize(e.bytes), style = sizeStyle, overflow = TextOverflow.Ellipsis, maxLines = 1,
                        constraints = Constraints(maxWidth = maxW),
                    )
                    drawText(sz, topLeft = Offset(t.x + gap / 2f + pad, t.y + gap / 2f + pad / 2f + name.size.height))
                }
            }
        }
    }
}
