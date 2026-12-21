@file:OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

/** What the home screen shows, kept while the app runs so coming back to it is instant. */
object HomeData {
    var totals: MediaIndex.Totals? by mutableStateOf<MediaIndex.Totals?>(null)
        private set
    var fresh: List<MediaIndex.Fresh>? by mutableStateOf<List<MediaIndex.Fresh>?>(null)
        private set
    /** Recently opened files that still exist. */
    var open: List<FileItem> by mutableStateOf<List<FileItem>>(emptyList())
        private set
    /** Bytes the last clean-up scan said could go; -1 = never scanned. */
    var tidy: Long by mutableStateOf(-1L)
        private set
    /** The gauge fills once per app start, not on every visit. */
    val grow = Animatable(0f)
    private var at = 0L

    suspend fun load(ctx: Context, force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - at < 4000) return
        at = now
        val opened = Recents.opened.take(12).map { it.path }
        withContext(Dispatchers.IO) {
            val f = MediaIndex.justIn(ctx, 24)
            val o = opened.mapNotNull { p -> val x = File(p); if (x.isFile) Fs.toItem(x) else null }.take(3)
            val t = ctx.getSharedPreferences("tidy", Context.MODE_PRIVATE).getLong("bytes", -1L)
            withContext(Dispatchers.Main) { fresh = f; open = o; tidy = t }
            val all = MediaIndex.totals(ctx, Fs.primaryRoot())
            withContext(Dispatchers.Main) { totals = all }
        }
    }

    fun forget(path: String) {
        Recents.forget(path)
        open = open.filter { it.path != path }
    }

    fun saveTidy(ctx: Context, bytes: Long) {
        tidy = bytes
        ctx.getSharedPreferences("tidy", Context.MODE_PRIVATE).edit().putLong("bytes", bytes).apply()
    }
}

@Composable
fun HomeScreen(vm: ExplorerViewModel) {
    val look = LocalLook.current
    val ctx = LocalContext.current
    var visit: Int by remember { mutableStateOf(0) }
    LaunchedEffect(visit, vm.volumes) { HomeData.load(ctx.applicationContext, force = visit > 0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { visit++ }
    LaunchedEffect(HomeData.totals != null) { if (HomeData.totals != null && HomeData.grow.value < 1f) HomeData.grow.animateTo(1f, Motion.fill()) }
    var arrange: Boolean by remember { mutableStateOf(false) }

    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), state = rememberLazyListState(), contentPadding = PaddingValues(top = top + 6.dp, bottom = dockRoom())) {
        item(key = "top") {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Unicorn", style = look.screenTitle.copy(fontSize = look.heading.fontSize * 1.2f), modifier = Modifier.weight(1f))
                PadButton(Ic.Palette, "Theme Studio") { vm.go(Dest.Studio) }
                Spacer(Modifier.width(8.dp))
                PadButton(Ic.Settings, "Settings") { vm.go(Dest.Settings) }
            }
        }
        val note = vm.unfinished
        if (note != null) item(key = "note") { UnfinishedCard(vm, note) }
        val setup = vm.setupFound
        if (setup != null) item(key = "setup") { Box(Modifier.animateItem()) { SetupCard(vm, setup) } }

        for (v in vm.volumes) {
            item(key = "vol:" + v.path) {
                Box(Modifier.animateItem()) { if (v.removable) DriveRow(vm, v) else PhoneStorage(vm, v) }
            }
        }
        for (b in vm.badDrives) item(key = "bad:" + b.label) { Box(Modifier.animateItem()) { BadDriveRow(b) } }

        for (block in look.prefs.home) {
            when (block) {
                HomeBlock.JUST_IN -> item(key = "just") { JustIn(vm) }
                HomeBlock.CONTINUE -> if (HomeData.open.isNotEmpty()) item(key = "open") { Continue(vm) }
                HomeBlock.BROWSE -> item(key = "browse") { BrowseIndex(vm) }
                HomeBlock.PLACES -> item(key = "places") { Places(vm) }
                HomeBlock.TIDY -> item(key = "tidy") { TidyRow(vm) }
                HomeBlock.SMART -> if (Store.savedSearches.isNotEmpty() || Store.tags.isNotEmpty()) item(key = "smart") { SmartRow(vm) }
            }
        }
        item(key = "arrange") {
            Box(Modifier.fillMaxWidth().padding(top = 18.dp), contentAlignment = Alignment.Center) {
                Btn("Arrange this page", kind = BtnKind.QUIET, small = true, icon = Ic.Tune) { arrange = true }
            }
        }
    }
    StatusShade()
    }
    if (arrange) ArrangeSheet { arrange = false }
}

// ---------------------------------------------------------------- storage

@Composable
private fun PhoneStorage(vm: ExplorerViewModel, v: Volume) {
    val look = LocalLook.current
    val t = HomeData.totals
    val total = v.total.coerceAtLeast(1L)
    val videos = t?.bytes(FileKind.VIDEO) ?: 0L
    val photos = t?.bytes(FileKind.IMAGE) ?: 0L
    val files = t?.let { x -> FileKind.entries.filter { it != FileKind.VIDEO && it != FileKind.IMAGE }.sumOf { k -> x.bytes(k) } } ?: 0L
    val apps = (v.used - videos - photos - files).coerceAtLeast(0L)
    val cs = remember(look) { distinctColors(listOf(look.accent, look.kind(FileKind.VIDEO), look.kind(FileKind.IMAGE), look.kind(FileKind.ARCHIVE))) }
    val parts = if (t == null) listOf(HornPart(v.used.toFloat() / total, look.top)) else listOf(
        HornPart(apps.toFloat() / total, cs[0]), HornPart(videos.toFloat() / total, cs[1]), HornPart(photos.toFloat() / total, cs[2]), HornPart(files.toFloat() / total, cs[3]),
    )
    Column(Modifier.fillMaxWidth().press(shrink = 0.99f, label = "Browse internal storage") { vm.browsePath(v.path) }.padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 8.dp)) {
        Text(v.label, style = look.small)
        Row(verticalAlignment = Alignment.Bottom) {
            val s = formatSize(v.free)
            Text(s, style = look.hero, maxLines = 1)
            Spacer(Modifier.width(9.dp))
            Text("free of " + roundSize(v.total), style = look.subheading.copy(color = look.mute), modifier = Modifier.padding(bottom = 7.dp), maxLines = 1)
        }
        Spacer(Modifier.height(10.dp))
        HornGauge(parts, grow = HomeData.grow.value, height = 48.dp)
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (t != null) {
                Legend(cs[0], "Apps and system", apps)
                Legend(cs[1], "Videos", videos)
                Legend(cs[2], "Photos", photos)
                Legend(cs[3], "Other files", files)
            }
        }
        if (t != null) {
            val n = t.count(FileKind.IMAGE)
            val each = if (n > 50) (photos / n).coerceIn(400_000L, 12_000_000L) else 3_500_000L
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Room for about " + countLabel(roughly(v.free / each)) + " more photos", style = look.small, modifier = Modifier.weight(1f))
                Btn("Storage map", kind = BtnKind.QUIET, small = true) { vm.go(Dest.Analyzer(v.path)) }
            }
        }
    }
}

/** Turns colours that are too alike until each part of the gauge can be told from the others. */
internal fun distinctColors(colors: List<Color>): List<Color> {
    val out = ArrayList<Oklch>()
    for (c in colors) {
        var o = ColorMath.toOklch(argb(c))
        var turns = 0
        // Greys (Graphite, Paper) differ by lightness, not hue.
        while (turns < 8 && out.any { p -> if (o.c < 0.03 || p.c < 0.03) abs(p.l - o.l) < 0.09 && p.c < 0.03 && o.c < 0.03 else ColorMath.hueDistance(p.h, o.h) < 34.0 }) {
            o = if (o.c < 0.03) Oklch(if (o.l > 0.6) o.l - 0.12 else o.l + 0.12, o.c, o.h) else Oklch(o.l, o.c, (o.h + 38.0) % 360.0)
            turns++
        }
        out.add(o)
    }
    return out.map { Color(ColorMath.fromOklch(it.l, it.c, it.h)) }
}

/** 14,873 -> 15,000: an estimate should not look exact. */
private fun roughly(n: Long): Int {
    val v = n.coerceIn(0, 9_000_000).toInt()
    return when { v >= 10_000 -> (v + 500) / 1000 * 1000; v >= 1000 -> (v + 50) / 100 * 100; else -> v / 10 * 10 }
}

/** Phones are sold as 256 GB, Android reports 229.6 GB: show the size people know. */
internal fun roundSize(total: Long): String {
    val gb = total / 1e9
    for (n in intArrayOf(16, 32, 64, 128, 256, 512)) if (gb <= n * 1.01 && gb > n * 0.78) return "$n GB"
    if (gb > 800 && gb <= 1100) return "1 TB"
    return formatSize(total)
}

@Composable
private fun Legend(color: Color, label: String, bytes: Long) {
    val look = LocalLook.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(color))
        Spacer(Modifier.width(7.dp))
        Text(label, style = look.small)
        Spacer(Modifier.width(5.dp))
        Text(formatSize(bytes), style = look.figures.copy(color = look.ink))
    }
}

@Composable
private fun DriveRow(vm: ExplorerViewModel, v: Volume) {
    val look = LocalLook.current
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().press(look.panelShape, shrink = 0.985f) { vm.browsePath(v.path) }
            .background(look.panel).padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (v.usb) Ic.Usb else Ic.SdCard, contentDescription = null, tint = look.accent, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(v.label, style = look.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(formatSize(v.free) + " free of " + roundSize(v.total) + if (v.readOnly) ", read-only" else "", style = look.small)
            Spacer(Modifier.height(7.dp))
            HornGauge(listOf(HornPart(if (v.total > 0) v.used.toFloat() / v.total else 0f, look.accent)), Modifier.padding(end = 4.dp), ridges = 26, height = 17.dp, empty = look.top)
        }
        IconButton(onClick = { vm.eject(v) }) { Icon(Ic.Eject, contentDescription = "Eject " + v.label, tint = look.mute) }
    }
}

@Composable
private fun BadDriveRow(b: BadDrive) {
    val look = LocalLook.current
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(look.panelShape).background(look.panel).padding(16.dp),
    ) {
        Icon(Ic.Usb, contentDescription = null, tint = look.warn, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(b.label, style = look.label)
            Text(b.why, style = look.small)
        }
    }
}

@Composable
private fun UnfinishedCard(vm: ExplorerViewModel, n: CopyNote.Note) {
    val look = LocalLook.current
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(look.panelShape).background(look.panel).padding(16.dp)) {
        Text(if (n.move) "A move was cut short" else "A copy was cut short", style = look.subheading)
        val what = if (n.sources.size == 1) "“" + nameOf(n.sources[0]) + "”" else "${n.sources.size} items"
        Text("$what to ${nameOf(n.dest)}, ${whenLabel(n.startedAt).lowercase()}. Files that made it across won't be copied twice.", style = look.small)
        Spacer(Modifier.height(12.dp))
        Row {
            Btn("Carry on", small = true) { vm.resumeUnfinished() }
            Spacer(Modifier.width(6.dp))
            Btn("Leave it", kind = BtnKind.QUIET, small = true) { vm.forgetUnfinished() }
        }
    }
}

// ---------------------------------------------------------------- shelves

@Composable
private fun JustIn(vm: ExplorerViewModel) {
    val look = LocalLook.current
    val list = HomeData.fresh
    Column {
        SectionTitle("Just in", action = "See all", onAction = { vm.browse(Loc.Cat(Category.RECENT)) })
        if (list != null && list.isEmpty()) {
            Text("New photos, downloads and saved files show up here.", style = look.small, modifier = Modifier.padding(horizontal = 20.dp))
            return@Column
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (list == null) items(4) { Column { Box(Modifier.size(104.dp).clip(look.panelShape).background(look.panel)); Text(" ", style = look.small); Text(" ", style = look.tiny, modifier = Modifier.padding(top = 6.dp)) } }
            else items(list.distinctBy { it.item.path }, key = { f: MediaIndex.Fresh -> f.item.path }) { f: MediaIndex.Fresh ->
                Column(
                    Modifier.width(104.dp).animateItem().press(shrink = 0.95f, onLong = { vm.browsePath(f.item.parent); vm.reveal(vm.current, f.item.path) }) {
                        vm.open(f.item, list.map { it.item })
                    },
                ) {
                    val pic = Thumbs.supports(f.item) && f.item.kind != FileKind.APK
                    Box(Modifier.size(104.dp).clip(look.panelShape).background(look.panel), contentAlignment = Alignment.Center) { FileThumb(f.item, if (pic) 104.dp else 62.dp) }
                    Spacer(Modifier.height(6.dp))
                    Text(f.item.name, style = look.small.copy(color = look.ink), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    Text(f.app, style = look.tiny, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun Continue(vm: ExplorerViewModel) {
    Column {
        SectionTitle("Continue")
        for (f in HomeData.open) {
            val spot = Recents.spots[f.path]
            FileRow(
                f, onClick = { vm.open(f, listOf(f)) }, part = spot?.part ?: -1f,
                subtitle = when {
                    spot == null -> "In " + nameOf(f.parent)
                    f.kind == FileKind.VIDEO -> formatDuration(spot.at) + " of " + formatDuration(spot.of)
                    f.kind == FileKind.PDF -> "Page " + (spot.at + 1) + " of " + spot.of
                    else -> (spot.part * 100).toInt().toString() + "% read"
                },
                trailing = { IconButton(onClick = { HomeData.forget(f.path) }) { Icon(Ic.Close, contentDescription = "Remove from Continue", tint = LocalLook.current.mute, modifier = Modifier.size(18.dp)) } },
            )
        }
    }
}

private class IndexEntry(val label: String, val icon: ImageVector, val count: Int?, val go: () -> Unit)

@Composable
private fun BrowseIndex(vm: ExplorerViewModel) {
    val look = LocalLook.current
    val t = HomeData.totals
    fun n(vararg k: FileKind): Int? = t?.count(*k)
    val rows = listOf(
        IndexEntry("Images", Ic.Image, n(FileKind.IMAGE)) { vm.browse(Loc.Cat(Category.IMAGES)) },
        IndexEntry("Downloads", Ic.Download, null) { vm.browsePath(joinPath(Fs.primaryRoot(), "Download")) },
        IndexEntry("Videos", Ic.Video, n(FileKind.VIDEO)) { vm.browse(Loc.Cat(Category.VIDEOS)) },
        IndexEntry("Documents", Ic.Doc, n(FileKind.PDF, FileKind.DOC, FileKind.SHEET, FileKind.SLIDE)) { vm.browse(Loc.Cat(Category.DOCS)) },
        IndexEntry("Music", Ic.Music, n(FileKind.AUDIO)) { vm.browse(Loc.Cat(Category.AUDIO)) },
        IndexEntry("Archives", Ic.Archive, n(FileKind.ARCHIVE)) { vm.browse(Loc.Cat(Category.ARCHIVES)) },
        IndexEntry("App files", Ic.Android, n(FileKind.APK)) { vm.browse(Loc.Cat(Category.APKS)) },
        IndexEntry("Big files", Ic.Scale, null) { vm.browse(Loc.Cat(Category.LARGE)) },
    )
    Column {
        SectionTitle("Browse")
        Column(Modifier.padding(horizontal = 12.dp)) {
            for (pair in rows.chunked(2)) Row {
                for (e in pair) {
                    Row(
                        Modifier.weight(1f).heightIn(min = 52.dp).press(look.control, onClick = e.go).padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(e.icon, contentDescription = null, tint = look.ink, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(e.label, style = look.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (e.count != null) Text(countLabel(e.count), style = look.figures, maxLines = 1)
                        Spacer(Modifier.width(6.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Places(vm: ExplorerViewModel) {
    val look = LocalLook.current
    val root = Fs.primaryRoot()
    val favs = Store.bookmarks
    val usual = remember { listOf("Download", "DCIM/Camera", "Documents", "Pictures").map { joinPath(root, it) } }
    val exist: List<String> = remember(favs) { usual.filter { it !in favs && File(it).isDirectory } }
    val all = favs + exist
    Column {
        SectionTitle("Places")
        LazyRow(contentPadding = PaddingValues(horizontal = 14.dp)) {
            items(all, key = { p: String -> p }) { p: String ->
                Column(
                    Modifier.width(88.dp).animateItem().press(look.control, shrink = 0.95f, onLong = { if (p in favs) { Store.toggleBookmark(p); vm.say("Removed from Places") } }) { vm.browsePath(p) }.padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    FolderIcon(p, 66.dp)
                    Text(nameOf(p), style = look.small.copy(color = look.ink), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 4.dp))
                }
            }
            item(key = "add") {
                Column(
                    Modifier.width(88.dp).press(look.control, shrink = 0.95f) { vm.say("Open a folder, tap ⋮ and pick Add to Places") }.padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.size(66.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(46.dp).clip(look.control).ring(look.control), contentAlignment = Alignment.Center) { Icon(Ic.Add, contentDescription = null, tint = look.mute) }
                    }
                    Text("Add", style = look.small)
                }
            }
        }
    }
}

@Composable
private fun TidyRow(vm: ExplorerViewModel) {
    val look = LocalLook.current
    val b = HomeData.tidy
    Row(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 22.dp).fillMaxWidth().clip(look.panelShape).background(look.panel).padding(start = 16.dp, end = 10.dp, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Ic.Broom, contentDescription = null, tint = look.second, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(if (b > 0) formatSize(b) + " could go" else "Make some room", style = look.subheading)
            Text(if (b > 0) "Duplicates, junk and forgotten downloads" else "Find duplicates, junk and forgotten downloads", style = look.small)
        }
        Spacer(Modifier.width(8.dp))
        Btn("Tidy up", kind = BtnKind.SOFT, small = true) { vm.go(Dest.Cleaner) }
    }
}

@Composable
private fun SmartRow(vm: ExplorerViewModel) {
    Column {
        SectionTitle("Smart folders and tags")
        FlowRow(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (s in Store.savedSearches) {
                Chip(s.name, on = false, icon = Ic.Search, onLong = { Store.removeSavedSearch(s.name); vm.say("Removed “${s.name}”") }) { vm.browse(Loc.Smart(s)) }
            }
            val counts = Store.tags.values.groupingBy { it }.eachCount()
            for (i in TagColors.indices) {
                val n = counts[i] ?: continue
                val look = LocalLook.current
                Row(
                    Modifier.height(40.dp).press(look.chip) { vm.browse(Loc.Tagged(i)) }.ring(look.chip).padding(horizontal = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TagDot(i)
                    Spacer(Modifier.width(8.dp))
                    Text(TagNames[i], style = look.label)
                    Spacer(Modifier.width(7.dp))
                    Text("$n", style = look.figures)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- arrange

@Composable
private fun ArrangeSheet(onDismiss: () -> Unit) {
    val look = LocalLook.current
    val on = look.prefs.home
    USheet(onDismiss, "Arrange this page") {
        on.forEachIndexed { i, b ->
            SettingRow(b.label, b.hint, Ic.Drag) {
                Row {
                    IconButton(enabled = i > 0, onClick = { LookStore.update { it.copy(home = it.home.swapped(i, i - 1)) } }) { Icon(Ic.Up, contentDescription = "Move ${b.label} up", tint = if (i > 0) look.ink else look.line) }
                    IconButton(enabled = i < on.lastIndex, onClick = { LookStore.update { it.copy(home = it.home.swapped(i, i + 1)) } }) { Icon(Ic.Down, contentDescription = "Move ${b.label} down", tint = if (i < on.lastIndex) look.ink else look.line) }
                    IconButton(onClick = { LookStore.update { it.copy(home = it.home - b) } }) { Icon(Ic.Eye, contentDescription = "Hide ${b.label}", tint = look.accent) }
                }
            }
        }
        for (b in HomeBlock.entries.filter { it !in on }) {
            SettingRow(b.label, b.hint, Ic.Drag, onClick = { LookStore.update { it.copy(home = it.home + b) } }) { Icon(Ic.EyeOff, contentDescription = "Show ${b.label}", tint = look.mute, modifier = Modifier.padding(12.dp)) }
        }
    }
}

private fun <T> List<T>.swapped(a: Int, b: Int): List<T> {
    if (a !in indices || b !in indices) return this
    val m = toMutableList()
    val t = m[a]
    m[a] = m[b]
    m[b] = t
    return m
}
