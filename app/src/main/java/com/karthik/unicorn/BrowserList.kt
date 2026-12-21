@file:OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

// check:allow maxLineSpan awaitPointerEvent maxWidth viewConfiguration withTimeoutOrNull ColumnScope append addStyle translationX

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

// ---------------------------------------------------------------- pure helpers

internal class RecentGroup(val label: String, val items: List<FileItem>)

/** Groups a date-ordered list into Today / Yesterday / Earlier this week / Earlier this month / month names. */
internal fun recentGroups(items: List<FileItem>, now: Long): List<RecentGroup> {
    val cal = Calendar.getInstance()
    cal.timeInMillis = now
    cal.set(Calendar.HOUR_OF_DAY, 0)
    cal.set(Calendar.MINUTE, 0)
    cal.set(Calendar.SECOND, 0)
    cal.set(Calendar.MILLISECOND, 0)
    val today0 = cal.timeInMillis
    val thisYear = cal.get(Calendar.YEAR)
    val y = cal.clone() as Calendar
    y.add(Calendar.DAY_OF_MONTH, -1)
    val yesterday0 = y.timeInMillis
    val w = cal.clone() as Calendar
    var guard = 0
    while (w.get(Calendar.DAY_OF_WEEK) != w.firstDayOfWeek && guard < 7) { w.add(Calendar.DAY_OF_MONTH, -1); guard++ }
    val week0 = w.timeInMillis
    val m = cal.clone() as Calendar
    m.set(Calendar.DAY_OF_MONTH, 1)
    val month0 = m.timeInMillis

    val sameYear = SimpleDateFormat("LLLL", Locale.getDefault())
    val otherYear = SimpleDateFormat("LLLL yyyy", Locale.getDefault())
    val probe = Calendar.getInstance()
    val monthCache = HashMap<Int, String>()

    val groups = LinkedHashMap<String, ArrayList<FileItem>>()
    for (it in items) {
        val t = it.modified
        val label = when {
            t <= 0 -> "Unknown date"
            t >= today0 -> "Today"
            t >= yesterday0 -> "Yesterday"
            t >= week0 -> "Earlier this week"
            t >= month0 -> "Earlier this month"
            else -> {
                probe.timeInMillis = t
                val yr = probe.get(Calendar.YEAR)
                val code = yr * 12 + probe.get(Calendar.MONTH)
                monthCache.getOrPut(code) {
                    val raw = if (yr == thisYear) sameYear.format(probe.time) else otherYear.format(probe.time)
                    raw.replaceFirstChar { c -> c.titlecase(Locale.getDefault()) }
                }
            }
        }
        groups.getOrPut(label) { ArrayList() }.add(it)
    }
    return groups.map { (k, v) -> RecentGroup(k, v) }
}

/** On a wall of photos a heading over a single picture is a hole in the wall, so the small groups of this month become one. */
internal fun wallGroups(g: List<RecentGroup>): List<RecentGroup> {
    val near = setOf("Today", "Yesterday", "Earlier this week", "Earlier this month")
    val head = g.takeWhile { it.label in near }
    if (head.size < 2 || head.all { it.items.size >= 6 }) return g
    val label = when (head.last().label) { "Earlier this month" -> "This month"; "Earlier this week" -> "This week"; else -> "Today and yesterday" }
    return listOf(RecentGroup(label, head.flatMap { it.items })) + g.drop(head.size)
}

/** Headings for a sorted folder: by month, by size, by type. Null when headings would not help. */
internal fun listSections(items: List<FileItem>, by: SortBy, now: Long): List<RecentGroup>? {
    if (by == SortBy.NAME || items.size < 12) return null
    val dirs = items.takeWhile { it.isDir }
    val rest = items.drop(dirs.size)
    val out = ArrayList<RecentGroup>()
    if (dirs.isNotEmpty()) out.add(RecentGroup("Folders", dirs))
    when (by) {
        SortBy.DATE -> out.addAll(recentGroups(rest, now))
        else -> {
            val m = LinkedHashMap<String, ArrayList<FileItem>>()
            for (i in rest) m.getOrPut(if (by == SortBy.SIZE) (if (i.isDir) "Folders" else browserSizeBucket(i.size)) else i.kind.label) { ArrayList() }.add(i)
            for ((k, v) in m) out.add(RecentGroup(k, v))
        }
    }
    // Labels are list keys: the same one twice (folders mixed in with files) would crash the list. And headings only
    // go between the rows: where they would have to move one, there are none.
    if (out.size < 2 || out.distinctBy { it.label }.size != out.size) return null
    var i = 0
    for (g in out) for (f in g.items) if (items[i++] !== f) return null
    return out
}

/** Removes the longest matching storage root from a folder path: "/storage/emulated/0/Download/X" -> "Download/X". */
internal fun browserShortParent(parent: String, roots: List<String>): String {
    var best = ""
    for (r in roots) {
        if ((parent == r || parent.startsWith(r.trimEnd('/') + "/")) && r.length > best.length) best = r
    }
    if (best.isEmpty()) return parent
    val rest = parent.removePrefix(best).trim('/')
    return rest
}

/** Line under the name in search results and library views: where the file lives. null keeps the row's default. */
internal fun browserSubtitle(item: FileItem, showParent: Boolean, roots: List<String> = emptyList()): String? {
    if (!showParent) return null
    return "In " + browserShortParent(item.parent, roots).ifEmpty { "the top folder" }
}

/** Opens a file or enters a folder in `pane` (never through vm.current, which is wrong in dual mode). */
internal fun browserOpenItem(vm: ExplorerViewModel, pane: Pane, item: FileItem, items: List<FileItem>) {
    val q = pane.searchQuery
    if (!q.isNullOrBlank()) Recents.search(q)
    if (item.isDir) vm.enterPath(pane, item.path) else vm.open(item, items)
}

/** Tap: open when nothing is selected, otherwise toggle the item and make it the range anchor. */
internal fun browserTap(vm: ExplorerViewModel, pane: Pane, item: FileItem, items: List<FileItem>, anchor: MutableState<String?>? = null) {
    if (pane.selection.isEmpty()) {
        browserOpenItem(vm, pane, item, items)
    } else {
        vm.toggleSelect(pane, item.path)
        anchor?.value = item.path
    }
}

/** Long-press: start selecting, or (while selecting) select the whole range from the anchor to this item. */
internal fun browserLongPress(vm: ExplorerViewModel, pane: Pane, item: FileItem, items: List<FileItem>, anchor: MutableState<String?>?) {
    val sel = pane.selection
    val a = anchor?.value
    if (sel.isEmpty() || a == null) {
        vm.toggleSelect(pane, item.path)
        anchor?.value = item.path
        return
    }
    val from = items.indexOfFirst { it.path == a }
    val to = items.indexOfFirst { it.path == item.path }
    if (from < 0 || to < 0) {
        vm.toggleSelect(pane, item.path)
    } else {
        val lo = minOf(from, to)
        val hi = maxOf(from, to)
        vm.addToSelection(pane, items.subList(lo, hi + 1).map { it.path })
    }
    anchor?.value = item.path
}

/** Fast-scroller bubble text for an item: first letter (name), month (date), size bucket (size) or type. */
internal fun browserScrollLabel(item: FileItem, by: SortBy, months: SimpleDateFormat): String = when (by) {
    SortBy.NAME -> {
        val c = item.name.trimStart('.').firstOrNull()
        if (c != null && c.isLetter()) c.uppercaseChar().toString() else "#"
    }
    SortBy.DATE -> if (item.modified <= 0) "No date" else months.format(Date(item.modified))
    SortBy.SIZE -> if (item.isDir) "Folders" else browserSizeBucket(item.size)
    SortBy.TYPE -> if (item.isDir) "Folders" else item.ext.uppercase(Locale.ROOT).ifEmpty { "Other" }
}

internal fun browserSizeBucket(size: Long): String = when {
    size < 1_048_576L -> "Under 1 MB"
    size < 10_485_760L -> "1 to 10 MB"
    size < 104_857_600L -> "10 to 100 MB"
    size < 1_073_741_824L -> "100 MB to 1 GB"
    else -> "Over 1 GB"
}

/** The parts of `text` that match the searched words, in bold accent colour. */
internal fun markWords(text: String, words: List<String>, style: SpanStyle): AnnotatedString {
    if (words.isEmpty()) return AnnotatedString(text)
    val low = text.lowercase(Locale.ROOT)
    // Lower-casing can change the length for a few letters; then positions would be wrong.
    if (low.length != text.length) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        for (w in words) {
            if (w.isEmpty()) continue
            var i = low.indexOf(w)
            var guard = 0
            while (i >= 0 && guard < 20) { addStyle(style, i, i + w.length); i = low.indexOf(w, i + w.length); guard++ }
        }
    }
}

/** Smallest grid cell for AppSettings.gridSize 0 (small), 1 (medium), 2 (large). */
private val GridCell: List<Dp> = listOf(82.dp, 106.dp, 158.dp)

/** Lists longer than this get the fast scroller. */
private const val FastScrollMin = 60

internal fun browserFabVisible(vm: ExplorerViewModel, pane: Pane): Boolean =
    pane.loc is Loc.Dir && pane.selection.isEmpty() && vm.clipboard == null && !pane.searchOpen && pane.listing?.restricted != true

/** How many things are in a folder, counted in the background and remembered. */
object FolderCounts {
    private val map = object : LinkedHashMap<String, Int>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean = size > 3000
    }

    private fun key(i: FileItem, hidden: Boolean) = i.path + "|" + i.modified + (if (hidden) "|h" else "")

    fun ready(i: FileItem, hidden: Boolean): Int? = synchronized(map) { map[key(i, hidden)] }

    /** Blocking. -1 when the folder can't be read. */
    fun load(i: FileItem, hidden: Boolean): Int {
        ready(i, hidden)?.let { return it }
        val n = try {
            val names = if (i.viaShell) null else File(i.path).list()
            if (names == null) -1 else if (hidden) names.size else names.count { !it.startsWith(".") }
        } catch (t: Throwable) { -1 }
        synchronized(map) { map[key(i, hidden)] = n }
        return n
    }
}

// ---------------------------------------------------------------- pane body

@Composable
internal fun BrowserPaneContent(vm: ExplorerViewModel, pane: Pane, desk: BrowserDesk) {
    val look = LocalLook.current
    val anchor = remember(pane.id) { mutableStateOf<String?>(null) }
    val listing = pane.listing
    val visible = pane.visible
    val items: List<FileItem> = remember(visible) { visible.distinctBy { it.path } }
    val filtering = pane.filtering
    val hidden = pane.hiddenCount
    val loc = pane.loc
    if (pane.searchOpen && !filtering) {
        SearchStart(vm, pane)
        return
    }
    Column(Modifier.fillMaxSize()) {
        if (listing?.restricted == true) RestrictedBanner(vm)
        when {
            listing == null -> LoadingRows()
            listing.error != null && listing.items.isEmpty() && !filtering ->
                EmptyState(Ic.Warning, "Can't open this folder", listing.error, Modifier.weight(1f), action = "Try again") { vm.reload(pane) }
            items.isEmpty() && filtering -> {
                if (pane.searching) EmptyState(Ic.Search, "Searching…")
                else if (!pane.searchEverywhere) EmptyState(Ic.Search, "Nothing found here", null, action = "Search everywhere") { vm.setSearchEverywhere(pane, true) }
                else if (!pane.insideFiles) EmptyState(Ic.Search, "No file has that in its name", null, action = "Look inside files") { vm.setInsideFiles(pane, true) }
                else EmptyState(Ic.Search, "Nothing found", "Try fewer words, or remove a filter")
            }
            items.isEmpty() && pane.quickKind != null -> EmptyState(kindIcon(pane.quickKind ?: FileKind.OTHER), "None in this folder", null, action = "Show everything") { pane.quickKind = null }
            items.isEmpty() && hidden > 0 -> EmptyState(Ic.EyeOff, "Only hidden files here", null, action = "Show them") { Store.update { s -> s.copy(showHidden = true) } }
            items.isEmpty() -> when (loc) {
                is Loc.Dir -> if (listing.restricted) Spacer(Modifier) else EmptyState(Ic.FolderOpen, "This folder is empty", null, action = "Add something") { desk.adding = true }
                is Loc.Cat -> EmptyState(catIcon(loc.cat), "Nothing here yet", catHint(loc.cat))
                is Loc.Tagged -> EmptyState(Ic.Tag, "No files with this tag", "Hold a file, tap More, then Tag")
                is Loc.Smart -> EmptyState(Ic.Search, "Nothing matches right now", "This list fills itself when a file fits")
            }
            else -> {
                val locKey = loc.key
                val s = Store.settings
                val own: FolderViewPref? = viewOf(loc)
                val grid = (own?.grid ?: s.grid) && !(filtering && pane.snippets.isNotEmpty())
                val saving = !filtering
                // Nothing but photos and videos: a wall of pictures, without a name under each.
                val wall = grid && !filtering && !look.prefs.photoNames && s.thumbs && remember(items) { items.all { !it.isDir && (it.kind == FileKind.IMAGE || it.kind == FileKind.VIDEO) } }
                val by: SortBy = when {
                    !filtering && loc == Loc.Cat(Category.RECENT) -> SortBy.DATE
                    !filtering && loc == Loc.Cat(Category.LARGE) -> SortBy.SIZE
                    else -> own?.sortBy ?: s.sortBy
                }
                val timeline = !filtering && loc == Loc.Cat(Category.RECENT)
                val groups: List<RecentGroup>? = when {
                    filtering -> null
                    timeline -> remember(items) { recentGroups(items, System.currentTimeMillis()) }
                    look.prefs.headings -> remember(items, by, wall) { listSections(items, by, System.currentTimeMillis())?.let { if (wall && by == SortBy.DATE) wallGroups(it) else it } }
                    else -> null
                }
                val kinds: List<Pair<FileKind, Int>> = if (loc is Loc.Dir && !filtering) remember(listing, s.showHidden) { kindCounts(listing.items, s.showHidden) } else emptyList()
                val lead = if (kinds.size >= 2) 1 else 0
                val bottom = dockRoom() + if (browserFabVisible(vm, vm.current)) 66.dp else 0.dp
                val footer = if (!filtering && hidden > 0) hidden else 0
                // Lazy index -> item (null for headings and chips), for the fast scroller bubble and for reveal.
                val flat: List<FileItem?> = remember(items, groups, lead) {
                    val out = ArrayList<FileItem?>(items.size + 8)
                    if (lead == 1) out.add(null)
                    if (groups == null) out.addAll(items) else for (g in groups) { out.add(null); out.addAll(g.items) }
                    out
                }
                val months = remember { SimpleDateFormat("MMM yyyy", Locale.getDefault()) }
                val labelAt: (Int) -> String = remember(flat, by) { { i: Int -> labelNear(flat, i, by, months) } }
                val fast = items.size > FastScrollMin
                val reveal = pane.reveal
                key(pane.id, locKey, grid, saving) {
                    val saved = if (saving) pane.scroll[locKey] else null
                    if (grid) {
                        val st = rememberLazyGridState(saved?.first ?: 0, saved?.second ?: 0)
                        if (saving) KeepPlace({ st.firstVisibleItemIndex to st.firstVisibleItemScrollOffset }) { a, b -> vm.saveScroll(pane, locKey, a, b) }
                        LaunchedEffect(reveal) {
                            if (reveal != null) {
                                val i = flat.indexOfFirst { f: FileItem? -> f?.path == reveal }
                                if (i >= 0) try { st.scrollToItem(i) } catch (t: Throwable) { }
                                delay(1400)
                                vm.revealDone(pane)
                            }
                        }
                        Box(Modifier.fillMaxSize()) {
                            GridBody(vm, pane, items, groups, kinds, st, bottom, footer, anchor, s.gridSize.coerceIn(0, 2), wall)
                            if (fast) FastScroller(null, st, labelAt, bottom)
                        }
                    } else {
                        val st = rememberLazyListState(saved?.first ?: 0, saved?.second ?: 0)
                        if (saving) KeepPlace({ st.firstVisibleItemIndex to st.firstVisibleItemScrollOffset }) { a, b -> vm.saveScroll(pane, locKey, a, b) }
                        LaunchedEffect(reveal) {
                            if (reveal != null) {
                                val i = flat.indexOfFirst { f: FileItem? -> f?.path == reveal }
                                // Leave two rows above it so it is not hidden under the top edge.
                                if (i >= 0) try { st.scrollToItem((i - 2).coerceAtLeast(0)) } catch (t: Throwable) { }
                                delay(1400)
                                vm.revealDone(pane)
                            }
                        }
                        Box(Modifier.fillMaxSize()) {
                            ListBody(vm, pane, items, groups, kinds, st, bottom, footer, anchor, by == SortBy.SIZE, desk)
                            if (fast) FastScroller(st, null, labelAt, bottom)
                        }
                    }
                }
            }
        }
    }
}

/** Remembers where the list was, both while scrolling and when it leaves the screen. */
@Composable
private fun KeepPlace(read: () -> Pair<Int, Int>, save: (Int, Int) -> Unit) {
    DisposableEffect(Unit) { onDispose { val p = read(); save(p.first, p.second) } }
    // A list/grid switch reads the saved place while composing the new list, before the old one's onDispose has run.
    LaunchedEffect(Unit) {
        val places: Flow<Pair<Int, Int>> = snapshotFlow { read() }
        places.collect { p: Pair<Int, Int> -> save(p.first, p.second) }
    }
}

/** Quiet placeholder rows; shown only when a folder takes long enough to notice. */
@Composable
private fun LoadingRows() {
    val look = LocalLook.current
    var show: Boolean by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(140); show = true }
    if (!show) return
    Column(Modifier.fillMaxSize().padding(top = 6.dp)) {
        for (i in 0 until 9) Row(Modifier.fillMaxWidth().height(look.rowHeight).padding(horizontal = 18.dp).alpha(1f - i * 0.1f), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(look.rowIcon).clip(look.chip).background(look.panel))
            Spacer(Modifier.width(14.dp))
            Box(Modifier.width((210 - (i * 37) % 90).dp).height(14.dp).clip(CircleShape).background(look.panel))
        }
    }
}

private fun kindCounts(all: List<FileItem>, hidden: Boolean): List<Pair<FileKind, Int>> {
    val files = all.filter { !it.isDir && (hidden || !it.isHidden) }
    if (files.size < 8) return emptyList()
    return files.groupingBy { it.kind }.eachCount().filter { it.key != FileKind.OTHER }.toList().sortedByDescending { it.second }.take(6)
}

private fun catIcon(cat: Category) = when (cat) {
    Category.IMAGES -> Ic.Image
    Category.VIDEOS -> Ic.Video
    Category.AUDIO -> Ic.Music
    Category.DOCS -> Ic.Doc
    Category.APKS -> Ic.Android
    Category.ARCHIVES -> Ic.Archive
    Category.RECENT -> Ic.History
    Category.LARGE -> Ic.Scale
}

private fun catHint(cat: Category): String? = when (cat) {
    Category.LARGE -> "Files over 50 MB show up here"
    Category.ARCHIVES -> "Zip, rar and 7z files show up here"
    Category.APKS -> "Downloaded app files show up here"
    else -> null
}

@Composable
private fun KindChips(pane: Pane, kinds: List<Pair<FileKind, Int>>, inset: Dp = 16.dp) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = inset, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((k, n) in kinds) {
            val on = pane.quickKind == k
            Chip(k.label, on, trailing = countLabel(n)) { pane.quickKind = if (on) null else k }
        }
    }
}

// ---------------------------------------------------------------- hold and drag to select many

private class DragPick {
    var active: Boolean by mutableStateOf(false)
    var speed: Float by mutableFloatStateOf(0f)
    var at: Offset = Offset.Zero
    var from = -1
    var to = -1
    var base: Set<String> = emptySet()
}

/**
 * Holding a row selects it (the row does that itself). If the finger then moves without lifting, everything it passes
 * is selected too, and the list scrolls when the finger reaches its top or bottom edge. Works on the Initial pass, so
 * ordinary scrolling, taps and swipes never notice it.
 */
private fun Modifier.dragSelect(pick: DragPick, vm: ExplorerViewModel, pane: Pane, items: List<FileItem>, hit: (Offset) -> String?, scroll: suspend (Float) -> Unit): Modifier = composed {
    val view = LocalView.current
    val index: Map<String, Int> = remember(items) { val m = HashMap<String, Int>(items.size * 2); items.forEachIndexed { i, f -> m[f.path] = i }; m }
    val list = rememberUpdatedState(items)
    val places = rememberUpdatedState(index)
    val under = rememberUpdatedState(hit)
    val move = rememberUpdatedState(scroll)
    val edge = with(LocalDensity.current) { 72.dp.toPx() }
    fun update() {
        val i = under.value(pick.at)?.let { places.value[it] } ?: return
        if (i == pick.to) return
        pick.to = i
        Buzz.tick(view)
        val lo = minOf(pick.from, i)
        val hi = maxOf(pick.from, i)
        if (hi < list.value.size) pane.selection = pick.base + list.value.subList(lo, hi + 1).map { it.path }
    }
    LaunchedEffect(pick.active) {
        while (pick.active) {
            withFrameNanos { }
            if (pick.speed != 0f) { move.value(pick.speed); update() }
        }
    }
    pointerInput(pane.id) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val slop = viewConfiguration.touchSlop
            val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis + 40L) {
                var r = false
                while (!r) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    val c = e.changes.firstOrNull { it.id == down.id }
                    r = c == null || !c.pressed || e.changes.size > 1 || (c.position - down.position).getDistance() > slop
                }
                true
            }
            if (ended != null) return@awaitEachGesture
            val first = under.value(down.position)?.let { places.value[it] } ?: return@awaitEachGesture
            val path = list.value.getOrNull(first)?.path ?: return@awaitEachGesture
            if (path !in pane.selection) return@awaitEachGesture
            pick.from = first
            pick.to = first
            pick.base = pane.selection
            pick.at = down.position
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                if (!c.pressed) break
                if (c.positionChanged()) {
                    if (!pick.active && (c.position - down.position).getDistance() > slop) pick.active = true
                    if (pick.active) {
                        pick.at = c.position
                        val y = c.position.y
                        pick.speed = when {
                            y < edge -> -((edge - y) / edge).coerceIn(0f, 1.6f) * 22f
                            y > size.height - edge * 2.2f -> ((y - (size.height - edge * 2.2f)) / edge).coerceIn(0f, 1.6f) * 22f
                            else -> 0f
                        }
                        update()
                    }
                    c.consume()
                }
            }
            pick.active = false
            pick.speed = 0f
        }
    }
}

// ---------------------------------------------------------------- list

@Composable
private fun ListBody(
    vm: ExplorerViewModel, pane: Pane, items: List<FileItem>, groups: List<RecentGroup>?, kinds: List<Pair<FileKind, Int>>, state: LazyListState,
    bottom: Dp, hiddenFooter: Int, anchor: MutableState<String?>, bars: Boolean, desk: BrowserDesk,
) {
    val look = LocalLook.current
    val sel = pane.selection
    val selecting = sel.isNotEmpty()
    val showParent = pane.filtering || pane.loc !is Loc.Dir
    val roots = if (showParent) vm.volumes.map { it.path } else emptyList()
    val biggest = if (bars) remember(items) { items.maxOfOrNull { if (it.isDir) 0L else it.size } ?: 0L } else 0L
    val query = pane.searchQuery
    val words: List<String> = remember(query, pane.filtering) { if (pane.filtering && !query.isNullOrBlank()) SmartQuery.parse(query).words else emptyList() }
    val pick = remember { DragPick() }
    val hit: (Offset) -> String? = { p ->
        val y = p.y + state.layoutInfo.viewportStartOffset
        state.layoutInfo.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size }?.key as? String
    }
    LazyColumn(
        state = state, modifier = Modifier.fillMaxSize().dragSelect(pick, vm, pane, items, hit) { d -> state.scrollBy(d) },
        contentPadding = PaddingValues(bottom = bottom),
    ) {
        if (kinds.size >= 2) item(key = "kinds", contentType = "kinds") { KindChips(pane, kinds) }
        if (groups != null) {
            for (g in groups) {
                stickyHeader(key = "h:" + g.label, contentType = "header") { _ -> GroupHeading(g.label, g.items.size, look.bg) }
                items(g.items, key = { f: FileItem -> f.path }, contentType = { _: FileItem -> "file" }) { item: FileItem ->
                    BrowserRow(vm, pane, item, items, item.path in sel, selecting, browserSubtitle(item, showParent, roots), words, biggest, anchor, desk, Modifier.animateItem())
                }
            }
        } else {
            items(items, key = { f: FileItem -> f.path }, contentType = { _: FileItem -> "file" }) { item: FileItem ->
                BrowserRow(vm, pane, item, items, item.path in sel, selecting, browserSubtitle(item, showParent, roots), words, biggest, anchor, desk, Modifier.animateItem())
            }
        }
        if (hiddenFooter > 0) item(key = "footer:hidden", contentType = "footer") { HiddenFooter(hiddenFooter) }
    }
}

@Composable
private fun GroupHeading(label: String, count: Int, bg: Color, inset: Dp = 20.dp) {
    val look = LocalLook.current
    Row(Modifier.fillMaxWidth().background(bg).padding(start = inset, end = inset - 2.dp, top = 12.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = look.subheading, modifier = Modifier.weight(1f))
        Text(countLabel(count), style = look.figures)
    }
}

@Composable
private fun BrowserRow(
    vm: ExplorerViewModel, pane: Pane, item: FileItem, items: List<FileItem>, selected: Boolean, selecting: Boolean, subtitle: String?,
    words: List<String>, biggest: Long, anchor: MutableState<String?>, desk: BrowserDesk, modifier: Modifier,
) {
    val look = LocalLook.current
    val view = LocalView.current
    val src = remember { MutableInteractionSource() }
    val down: Boolean by src.collectIsPressedAsState()
    val open: Float by animateFloatAsState(if (down && item.isDir && !selecting) 1f else 0f, Motion.move(), label = "flap")
    val shrink: Float by animateFloatAsState(if (down && Motion.on) 0.985f else 1f, Motion.quick(), label = "row")
    val lit = pane.reveal == item.path
    val onLong: () -> Unit = { Buzz.pick(view); browserLongPress(vm, pane, item, items, anchor) }
    val prefs = look.prefs
    SwipeRow(
        right = if (selecting) SwipeAct.NONE else swipeFor(prefs.swipeRight, item), left = if (selecting) SwipeAct.NONE else swipeFor(prefs.swipeLeft, item),
        modifier = modifier, onAct = { a -> runSwipe(vm, pane, item, a, desk) },
    ) {
        Row(
            Modifier.fillMaxWidth().scale(shrink)
                .combinedClickable(interactionSource = src, indication = LocalIndication.current, onLongClick = onLong, onClick = { browserTap(vm, pane, item, items, anchor) })
                .background(if (selected) look.accentSoft else if (lit) look.accentSoft.copy(alpha = 0.6f) else look.bg)
                .semantics { this.selected = selected }
                .heightIn(min = look.rowHeight).padding(end = 18.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = if (selected) "Unselect" else "Select") {
                    Buzz.tick(view)
                    vm.toggleSelect(pane, item.path)
                    anchor.value = item.path
                }.padding(start = 18.dp, end = 14.dp),
                contentAlignment = Alignment.Center,
            ) { PickableThumb(item, look.rowIcon, selected, open) }
            Column(Modifier.weight(1f)) {
                val mark = SpanStyle(color = look.accent, fontWeight = FontWeight.Bold)
                val name: AnnotatedString = if (words.isEmpty()) AnnotatedString(item.name) else remember(item.name, words, look) { markWords(item.name, words, mark) }
                Text(name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = look.name, modifier = Modifier.alpha(if (item.isHidden) 0.6f else 1f))
                val sub = subtitle ?: whenLabel(item.modified)
                if (sub.isNotEmpty()) Text(sub, maxLines = 1, overflow = if (subtitle != null) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis, style = look.small)
                val line = pane.snippets[item.path]
                if (line != null) Text(markWords(line, words, mark), maxLines = 2, overflow = TextOverflow.Ellipsis, style = look.small.copy(color = look.ink), modifier = Modifier.padding(top = 3.dp))
                if (biggest > 0 && !item.isDir) {
                    val part = (item.size.toFloat() / biggest).coerceIn(0.012f, 1f)
                    Box(Modifier.padding(top = 5.dp).fillMaxWidth(part).height(4.dp).clip(CircleShape).background(look.kind(item.kind)))
                }
            }
            val tag = Store.tags[item.path]
            if (tag != null) { Spacer(Modifier.width(8.dp)); TagDot(tag, 10) }
            Spacer(Modifier.width(10.dp))
            if (!item.isDir) Text(formatSize(item.size), style = look.figures, maxLines = 1)
            else if (prefs.folderCounts) {
                val hidden = Store.settings.showHidden
                val n: Int? by produceState<Int?>(FolderCounts.ready(item, hidden), item.path, item.modified, hidden) {
                    value = withContext(Dispatchers.IO) { FolderCounts.load(item, hidden) }
                }
                val c = n
                if (c != null && c >= 0) Text(if (c == 0) "Empty" else countLabel(c), style = look.figures, maxLines = 1)
            }
        }
    }
}

/** The file's picture, with a tick over it when it is selected. */
@Composable
private fun PickableThumb(item: FileItem, size: Dp, selected: Boolean, open: Float, wall: Boolean = false) {
    val look = LocalLook.current
    val on: Float by animateFloatAsState(if (selected) 1f else 0f, Motion.quick(), label = "tick")
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        FileThumb(item, size, Modifier.scale(1f - 0.18f * on), open, wall)
        if (on > 0.01f) {
            Box(
                Modifier.align(Alignment.BottomEnd).size((size.value * 0.46f).coerceIn(20f, 34f).dp).scale(0.6f + 0.4f * on).alpha(on).clip(CircleShape).background(look.accent).ring(CircleShape, look.accentSoft),
                contentAlignment = Alignment.Center,
            ) { Icon(Ic.Check, contentDescription = "Selected", tint = look.onAccent, modifier = Modifier.size((size.value * 0.32f).coerceIn(14f, 24f).dp)) }
        }
    }
}

// ---------------------------------------------------------------- swipes

private fun swipeFor(a: SwipeAct, item: FileItem): SwipeAct = when (a) {
    SwipeAct.SHARE -> if (item.isDir || item.viaShell) SwipeAct.NONE else a
    SwipeAct.STAR -> if (item.isDir) a else SwipeAct.NONE
    else -> a
}

private fun runSwipe(vm: ExplorerViewModel, pane: Pane, item: FileItem, a: SwipeAct, desk: BrowserDesk) {
    val one = listOf(item)
    when (a) {
        SwipeAct.SHARE -> vm.share(one, false)
        SwipeAct.DELETE -> vm.binOrAsk(one) { desk.dialog = BrowserDialog.Delete(one) }
        SwipeAct.COPY -> vm.pickUp(one, cut = false)
        SwipeAct.MOVE -> vm.pickUp(one, cut = true)
        SwipeAct.RENAME -> desk.dialog = BrowserDialog.Rename(item, browserSiblingNames(pane, item))
        SwipeAct.STAR -> { val was = Store.isBookmarked(item.path); Store.toggleBookmark(item.path); vm.say(if (was) "Removed from Places" else "Added to Places on the home screen") }
        SwipeAct.TAG -> desk.dialog = BrowserDialog.Tag(listOf(item.path))
        SwipeAct.INFO -> desk.dialog = BrowserDialog.QuickLook(pane, item, listOf(item))
        SwipeAct.NONE -> {}
    }
}

internal fun swipeIcon(a: SwipeAct): ImageVector = when (a) {
    SwipeAct.SHARE -> Ic.Share
    SwipeAct.DELETE -> Ic.Delete
    SwipeAct.COPY -> Ic.Copy
    SwipeAct.MOVE -> Ic.Move
    SwipeAct.RENAME -> Ic.Rename
    SwipeAct.STAR -> Ic.StarFill
    SwipeAct.TAG -> Ic.Tag
    SwipeAct.INFO -> Ic.Info
    SwipeAct.NONE -> Ic.Swipe
}

/**
 * Slides a row sideways to show what letting go will do. Past the line the phone ticks and the picture lights up;
 * before it, letting go does nothing. The row resists beyond the line, so it never flies off by accident.
 */
@Composable
internal fun SwipeRow(right: SwipeAct, left: SwipeAct, modifier: Modifier = Modifier, onAct: (SwipeAct) -> Unit, content: @Composable () -> Unit) {
    if (right == SwipeAct.NONE && left == SwipeAct.NONE) {
        Box(modifier) { content() }
        return
    }
    val look = LocalLook.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val line = with(LocalDensity.current) { 86.dp.toPx() }
    val x: Animatable<Float, AnimationVector1D> = remember { Animatable(0f) }
    var raw: Float by remember { mutableFloatStateOf(0f) }
    var armed: Boolean by remember { mutableStateOf(false) }
    val act = if (raw >= 0f) right else left
    val drag = rememberDraggableState { d: Float ->
        var n = raw + d
        if (right == SwipeAct.NONE) n = n.coerceAtMost(0f)
        if (left == SwipeAct.NONE) n = n.coerceAtLeast(0f)
        raw = n
        val over = abs(n) > line
        if (over != armed) { armed = over; if (over) Buzz.edge(view) else Buzz.tick(view) }
        val shown = if (abs(n) <= line) n else sign(n) * (line + (abs(n) - line) * 0.35f)
        scope.launch { x.snapTo(shown) }
    }
    Box(
        modifier.draggable(
            state = drag, orientation = Orientation.Horizontal,
            onDragStopped = { _ ->
                val a = act
                val go = armed
                armed = false
                if (go) onAct(a)
                scope.launch { x.animateTo(0f, Motion.move()); raw = 0f }
            },
        ),
    ) {
        if (raw != 0f) {
            val bad = act == SwipeAct.DELETE
            val bg = if (armed) (if (bad) look.danger else look.accent) else if (bad) look.dangerSoft else look.accentSoft
            val fg = if (armed) (if (bad) look.onDanger else look.onAccent) else if (bad) look.onDangerSoft else look.onAccentSoft
            val grow: Float by animateFloatAsState(if (armed) 1.18f else 1f, Motion.quick(), label = "swipe")
            Row(
                Modifier.matchParentSize().background(bg).padding(horizontal = 26.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (raw > 0) Arrangement.Start else Arrangement.End,
            ) {
                if (raw < 0) { Text(if (bad && Store.settings.useTrash) "Bin" else act.label, style = look.label.copy(color = fg)); Spacer(Modifier.width(10.dp)) }
                Icon(swipeIcon(act), contentDescription = null, tint = fg, modifier = Modifier.size(24.dp).scale(grow))
                if (raw > 0) { Spacer(Modifier.width(10.dp)); Text(if (bad && Store.settings.useTrash) "Bin" else act.label, style = look.label.copy(color = fg)) }
            }
        }
        val spoken = listOf(right, left).filter { it != SwipeAct.NONE }.distinct()
        Box(
            Modifier.graphicsLayer { translationX = x.value }.semantics {
                customActions = spoken.map { a -> CustomAccessibilityAction(a.label) { onAct(a); true } }
            },
        ) { content() }
    }
}

// ---------------------------------------------------------------- grid

@Composable
private fun GridBody(
    vm: ExplorerViewModel, pane: Pane, items: List<FileItem>, groups: List<RecentGroup>?, kinds: List<Pair<FileKind, Int>>, state: LazyGridState,
    bottom: Dp, hiddenFooter: Int, anchor: MutableState<String?>, size: Int, wall: Boolean,
) {
    val look = LocalLook.current
    val sel = pane.selection
    val selecting = sel.isNotEmpty()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val side = 12.dp
        val room = maxWidth - side * 2
        val columns = (room / GridCell[size]).toInt().coerceAtLeast(2)
        val cell = room / columns
        val sidePx = with(LocalDensity.current) { side.toPx() }
        val pick = remember { DragPick() }
        val hit: (Offset) -> String? = { p ->
            val y = p.y + state.layoutInfo.viewportStartOffset
            val x = p.x - sidePx
            state.layoutInfo.visibleItemsInfo.firstOrNull { y >= it.offset.y && y < it.offset.y + it.size.height && x >= it.offset.x && x < it.offset.x + it.size.width }?.key as? String
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns), state = state,
            modifier = Modifier.fillMaxSize().pinchToResize().dragSelect(pick, vm, pane, items, hit) { d -> state.scrollBy(d) },
            contentPadding = PaddingValues(start = side, end = side, top = 4.dp, bottom = bottom),
        ) {
            if (kinds.size >= 2) item(key = "kinds", span = { GridItemSpan(maxLineSpan) }, contentType = "kinds") { KindChips(pane, kinds, inset = 4.dp) }
            if (groups != null) {
                for (g in groups) {
                    item(key = "h:" + g.label, span = { GridItemSpan(maxLineSpan) }, contentType = "header") { GroupHeading(g.label, g.items.size, look.bg, inset = 8.dp) }
                    items(g.items, key = { f: FileItem -> f.path }, contentType = { _: FileItem -> if (wall) "photo" else "file" }) { item: FileItem ->
                        if (wall) WallTile(vm, pane, item, items, item.path in sel, anchor, cell, Modifier.animateItem())
                        else GridTile(vm, pane, item, items, item.path in sel, selecting, anchor, cell, Modifier.animateItem())
                    }
                }
            } else {
                items(items, key = { f: FileItem -> f.path }, contentType = { _: FileItem -> if (wall) "photo" else "file" }) { item: FileItem ->
                    if (wall) WallTile(vm, pane, item, items, item.path in sel, anchor, cell, Modifier.animateItem())
                    else GridTile(vm, pane, item, items, item.path in sel, selecting, anchor, cell, Modifier.animateItem())
                }
            }
            if (hiddenFooter > 0) item(key = "footer:hidden", span = { GridItemSpan(maxLineSpan) }, contentType = "footer") { HiddenFooter(hiddenFooter) }
        }
    }
}

@Composable
private fun GridTile(
    vm: ExplorerViewModel, pane: Pane, item: FileItem, items: List<FileItem>, selected: Boolean, selecting: Boolean,
    anchor: MutableState<String?>, cell: Dp, modifier: Modifier,
) {
    val look = LocalLook.current
    val view = LocalView.current
    val src = remember { MutableInteractionSource() }
    val down: Boolean by src.collectIsPressedAsState()
    val open: Float by animateFloatAsState(if (down && item.isDir && !selecting) 1f else 0f, Motion.move(), label = "flap")
    val shrink: Float by animateFloatAsState(if (down && Motion.on) 0.95f else 1f, Motion.quick(), label = "tile")
    val picture = !item.isDir && Thumbs.supports(item) && item.kind != FileKind.APK && Store.settings.thumbs
    val inner = cell - 12.dp
    Column(
        modifier.padding(3.dp).scale(shrink).clip(look.control)
            .combinedClickable(
                interactionSource = src, indication = LocalIndication.current,
                onLongClick = { Buzz.pick(view); browserLongPress(vm, pane, item, items, anchor) }, onClick = { browserTap(vm, pane, item, items, anchor) },
            )
            .background(if (selected || pane.reveal == item.path) look.accentSoft else Color.Transparent).semantics { this.selected = selected }.padding(3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(inner), contentAlignment = Alignment.Center) {
            PickableThumb(item, if (picture) inner else (inner * 0.74f).coerceAtMost(96.dp), selected, open)
            val tag: Int? = Store.tags[item.path]
            if (tag != null) Box(Modifier.align(Alignment.TopEnd).padding(5.dp)) { TagDot(tag, 11) }
        }
        Text(
            item.name, style = look.small.copy(color = look.ink), maxLines = 1, overflow = TextOverflow.MiddleEllipsis, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().alpha(if (item.isHidden) 0.55f else 1f).padding(horizontal = 2.dp),
        )
        if (!item.isDir) Text(formatSize(item.size), style = look.tiny, maxLines = 1)
    }
}

/** A photo or video on its own, with only a sliver between it and the next. */
@Composable
private fun WallTile(
    vm: ExplorerViewModel, pane: Pane, item: FileItem, items: List<FileItem>, selected: Boolean, anchor: MutableState<String?>, cell: Dp, modifier: Modifier,
) {
    val look = LocalLook.current
    val view = LocalView.current
    val src = remember { MutableInteractionSource() }
    val down: Boolean by src.collectIsPressedAsState()
    val shrink: Float by animateFloatAsState(if (down && Motion.on) 0.94f else 1f, Motion.quick(), label = "photo")
    Box(
        modifier.size(cell).padding(1.5.dp).scale(shrink)
            .combinedClickable(
                interactionSource = src, indication = null,
                onLongClick = { Buzz.pick(view); browserLongPress(vm, pane, item, items, anchor) }, onClick = { browserTap(vm, pane, item, items, anchor) },
            )
            .semantics { this.selected = selected; this.contentDescription = item.name },
        contentAlignment = Alignment.Center,
    ) {
        PickableThumb(item, cell - 3.dp, selected, 0f, wall = true)
        val tag: Int? = Store.tags[item.path]
        if (tag != null) Box(Modifier.align(Alignment.TopEnd).padding(7.dp).clip(CircleShape).background(look.bg).padding(2.dp)) { TagDot(tag, 10) }
    }
}

@Composable
private fun HiddenFooter(count: Int) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Btn(if (count == 1) "Show 1 hidden item" else "Show ${countLabel(count)} hidden items", kind = BtnKind.QUIET, small = true) { Store.update { s -> s.copy(showHidden = true) } }
    }
}

@Composable
private fun RestrictedBanner(vm: ExplorerViewModel) {
    val look = LocalLook.current
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(look.panelShape).background(look.panel).padding(16.dp)) {
        Text("Android hides this folder", style = look.subheading)
        Text("Since Android 11, apps' own folders are closed to file managers. Unicorn can open them through Shizuku or root.", style = look.small)
        Spacer(Modifier.height(12.dp))
        Btn("Set up access", kind = BtnKind.SOFT, small = true) { vm.go(Dest.Settings) }
    }
}

// ---------------------------------------------------------------- pinch to resize the grid

/**
 * Two-finger pinch steps AppSettings.gridSize (out = bigger pictures, in = smaller). Watches the Initial pass and
 * consumes only while two or more fingers are down, so one-finger scrolling, taps and long-presses are untouched.
 */
private fun Modifier.pinchToResize(): Modifier = composed {
    val view = LocalView.current
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var scale = 1f
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                var down = 0
                for (c in ev.changes) if (c.pressed) down++
                if (down == 0) break
                if (down >= 2) {
                    scale *= ev.calculateZoom()
                    val step = if (scale > 1.3f) 1 else if (scale < 0.77f) -1 else 0
                    if (step != 0) {
                        scale = 1f
                        val was = Store.settings.gridSize
                        Store.update { st -> st.copy(gridSize = (st.gridSize + step).coerceIn(0, 2)) }
                        if (Store.settings.gridSize != was) Buzz.edge(view)
                    }
                    for (c in ev.changes) if (c.positionChanged()) c.consume()
                }
            }
        }
    }
}

// ---------------------------------------------------------------- fast scroller

/** Bubble text for lazy index `i`: the item there, or the next item after a heading. */
private fun labelNear(flat: List<FileItem?>, i: Int, by: SortBy, months: SimpleDateFormat): String {
    if (flat.isEmpty()) return ""
    var k = i.coerceIn(0, flat.lastIndex)
    var item = flat[k]
    while (item == null && k < flat.lastIndex) { k++; item = flat[k] }
    if (item == null) {
        k = i.coerceIn(0, flat.lastIndex)
        while (item == null && k > 0) { k--; item = flat[k] }
    }
    return if (item == null) "" else browserScrollLabel(item, by, months)
}

private val ThumbHeight: Dp = 56.dp

/**
 * A draggable grip on the right edge that shows while the list scrolls (and for a moment after). Dragging jumps by
 * index, so it stays smooth on thousands of items; the grip's position is read in the layout phase, so scrolling does
 * not recompose anything here. Only the grip takes touches, and only while it shows. Exactly one state is non-null.
 */
@Composable
internal fun FastScroller(listState: LazyListState?, gridState: LazyGridState?, labelAt: (Int) -> String, bottom: Dp) {
    val look = LocalLook.current
    val view = LocalView.current
    fun first(): Float {
        if (listState != null) {
            val info = listState.layoutInfo.visibleItemsInfo.firstOrNull()
            val sz = info?.size ?: 0
            val off = if (sz > 0) listState.firstVisibleItemScrollOffset.toFloat() / sz else 0f
            return listState.firstVisibleItemIndex + off
        }
        return (gridState?.firstVisibleItemIndex ?: 0).toFloat()
    }
    fun total(): Int = listState?.layoutInfo?.totalItemsCount ?: gridState?.layoutInfo?.totalItemsCount ?: 0
    fun onScreen(): Int = listState?.layoutInfo?.visibleItemsInfo?.size ?: gridState?.layoutInfo?.visibleItemsInfo?.size ?: 0
    fun fraction(): Float {
        val max = (total() - onScreen()).coerceAtLeast(1)
        return (first() / max).coerceIn(0f, 1f)
    }

    val scrolling = listState?.isScrollInProgress ?: gridState?.isScrollInProgress ?: false
    var dragging: Boolean by remember { mutableStateOf(false) }
    var shown: Boolean by remember { mutableStateOf(false) }
    LaunchedEffect(scrolling, dragging) {
        if (scrolling || dragging) shown = true else { delay(1500); shown = false }
    }
    // The index to jump to while dragging; one collector does the scrolling, so drag events allocate nothing.
    val target = remember { mutableIntStateOf(-1) }
    LaunchedEffect(listState, gridState) {
        val targets: Flow<Int> = snapshotFlow { target.intValue }
        targets.collect { i: Int ->
            if (i >= 0) try {
                if (listState != null) listState.scrollToItem(i) else gridState?.scrollToItem(i)
            } catch (t: Throwable) { }
        }
    }
    val alpha: Float by animateFloatAsState(if (shown) 1f else 0f, Motion.quick(), label = "fastScroller")
    if (alpha <= 0.01f) return

    var trackPx: Int by remember { mutableIntStateOf(0) }
    var dragFrac: Float by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val thumbPx = with(density) { ThumbHeight.roundToPx() }
    val gapPx = with(density) { 8.dp.roundToPx() }
    val travel = (trackPx - thumbPx).coerceAtLeast(1)
    val label: String by remember(labelAt) {
        derivedStateOf { labelAt(if (target.intValue >= 0) target.intValue else first().toInt()) }
    }
    LaunchedEffect(label, dragging) { if (dragging) Buzz.tick(view) }
    val draggableState = rememberDraggableState { delta: Float ->
        dragFrac = (dragFrac + delta / travel).coerceIn(0f, 1f)
        val max = (total() - onScreen()).coerceAtLeast(0)
        val i = (dragFrac * max).roundToInt()
        if (i != target.intValue) target.intValue = i
    }

    Box(Modifier.fillMaxSize().padding(top = 4.dp, bottom = bottom).alpha(alpha).onSizeChanged { sz -> trackPx = sz.height }) {
        Box(
            Modifier.align(Alignment.TopEnd)
                .offset { IntOffset(0, ((if (dragging) dragFrac else fraction()) * travel).roundToInt()) }
                .size(width = 44.dp, height = ThumbHeight)
                .draggable(
                    state = draggableState, orientation = Orientation.Vertical, enabled = shown, startDragImmediately = true,
                    onDragStarted = { _ -> dragFrac = fraction(); target.intValue = -1; dragging = true },
                    onDragStopped = { _ ->
                        // The collector may not have seen the last target before release: land on it here.
                        val last = target.intValue
                        if (last >= 0) try {
                            if (listState != null) listState.scrollToItem(last) else gridState?.scrollToItem(last)
                        } catch (t: Exception) { }
                        dragging = false
                        target.intValue = -1
                    },
                ),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Box(
                Modifier.padding(end = 4.dp).width(if (dragging) 9.dp else 6.dp).height(46.dp).clip(CircleShape)
                    .background(if (dragging) look.accent else look.mute.copy(alpha = 0.55f)),
            )
        }
        if (dragging && label.isNotEmpty()) {
            Box(
                Modifier.align(Alignment.TopEnd).offset { IntOffset(-(thumbPx + gapPx), (dragFrac * travel).roundToInt()) }
                    .clip(RoundedCornerShape(look.r(18))).background(look.accent).padding(horizontal = 18.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, style = look.heading.copy(color = look.onAccent), maxLines = 1) }
        }
    }
}
