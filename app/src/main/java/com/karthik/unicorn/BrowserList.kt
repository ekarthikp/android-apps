@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

// check:allow maxLineSpan awaitPointerEvent

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

// ---------------------------------------------------------------- pure helpers

internal class RecentGroup(val label: String, val items: List<FileItem>)

/** Groups a newest-first list into Today / Yesterday / Earlier this week / Earlier this month / month names. */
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

/** Row subtitle for search results and library views (shows where the file lives). null keeps FileRow's default. */
internal fun browserSubtitle(item: FileItem, showParent: Boolean, roots: List<String> = emptyList()): String? {
    if (!showParent) return null
    val where = browserShortParent(item.parent, roots).ifEmpty { "Top level" }
    return (if (item.isDir) "" else formatSize(item.size) + "  ·  ") + where
}

/** Opens a file or enters a folder in `pane` (never through vm.current, which is wrong in dual mode). */
internal fun browserOpenItem(vm: ExplorerViewModel, pane: Pane, item: FileItem, items: List<FileItem>) {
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

/** Grid column width and thumbnail size for AppSettings.gridSize 0 (small), 1 (medium), 2 (large). */
private val BrowserGridColumns: List<Dp> = listOf(80.dp, 104.dp, 150.dp)
private val BrowserGridThumbs: List<Dp> = listOf(60.dp, 84.dp, 128.dp)

/** Lists longer than this get the fast scroller. */
private const val BrowserFastScrollMin = 60

internal fun browserFabVisible(vm: ExplorerViewModel, pane: Pane): Boolean =
    pane.loc is Loc.Dir && pane.selection.isEmpty() && vm.clipboard == null && !pane.searchOpen && pane.listing?.restricted != true

// ---------------------------------------------------------------- pane body

@Composable
internal fun BrowserPaneContent(vm: ExplorerViewModel, pane: Pane, onDialog: (BrowserDialog) -> Unit) {
    val anchor = remember(pane.id) { mutableStateOf<String?>(null) }
    val listing = pane.listing
    val visible = pane.visible
    val items: List<FileItem> = remember(visible) { visible.distinctBy { it.path } }
    val filtering = pane.filtering
    val hidden = pane.hiddenCount
    val loc = pane.loc
    Column(Modifier.fillMaxSize()) {
        if (listing != null && pane.loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        if (listing?.restricted == true) BrowserRestrictedBanner(vm)
        when {
            listing == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            listing.error != null && listing.items.isEmpty() && !filtering -> {
                EmptyState(Icons.Default.Warning, "Can't open this folder", listing.error, modifier = Modifier.weight(1f))
                Box(Modifier.fillMaxWidth().padding(bottom = 24.dp), contentAlignment = Alignment.Center) {
                    TextButton(onClick = { vm.reload(pane) }) { Text("Try again") }
                }
            }
            items.isEmpty() && filtering -> {
                if (pane.searching) EmptyState(Icons.Default.Search, "Searching...")
                else EmptyState(Icons.Default.Search, "No matches", "Try another word or remove a filter")
            }
            items.isEmpty() && hidden > 0 -> {
                EmptyState(Ic.EyeOff, "Only hidden items here", modifier = Modifier.weight(1f))
                BrowserHiddenFooter(hidden)
                Spacer(Modifier.height(24.dp))
            }
            items.isEmpty() -> when (loc) {
                is Loc.Dir -> EmptyState(Ic.FolderOpen, "This folder is empty")
                is Loc.Cat -> EmptyState(browserCatIcon(loc.cat), "Nothing here yet")
                is Loc.Tagged -> EmptyState(Ic.Tag, "No files with this tag", "Long-press a file, then More > Tag")
                is Loc.Smart -> EmptyState(Icons.Default.Search, "No matches")
            }
            else -> {
                val locKey = loc.key
                val grid = Store.gridFor(loc.dirPath)
                val saving = !filtering
                val groups: List<RecentGroup>? =
                    if (!filtering && loc == Loc.Cat(Category.RECENT)) remember(items) { recentGroups(items, System.currentTimeMillis()) } else null
                val bottom = if (browserFabVisible(vm, vm.current)) 88.dp else 8.dp
                val footer = if (!filtering && hidden > 0) hidden else 0
                // Lazy index -> item (null for date headers), for the fast scroller bubble and for reveal.
                val flat: List<FileItem?> = remember(items, groups) {
                    if (groups == null) items else {
                        val out = ArrayList<FileItem?>(items.size + groups.size)
                        for (g in groups) { out.add(null); out.addAll(g.items) }
                        out
                    }
                }
                val s = Store.settings
                val own: FolderViewPref? = if (loc is Loc.Dir) Store.folderView(loc.path) else null
                val labelBy: SortBy = when {
                    !filtering && loc == Loc.Cat(Category.RECENT) -> SortBy.DATE
                    !filtering && loc == Loc.Cat(Category.LARGE) -> SortBy.SIZE
                    else -> own?.sortBy ?: s.sortBy
                }
                val months = remember { SimpleDateFormat("MMM yyyy", Locale.getDefault()) }
                val labelAt: (Int) -> String = remember(flat, labelBy) {
                    { i: Int -> browserLabelAt(flat, i, labelBy, months) }
                }
                val fast = items.size > BrowserFastScrollMin
                val reveal = pane.reveal
                key(pane.id, locKey, grid, saving) {
                    val saved = if (saving) pane.scroll[locKey] else null
                    if (grid) {
                        val st = rememberLazyGridState(saved?.first ?: 0, saved?.second ?: 0)
                        if (saving) DisposableEffect(Unit) {
                            onDispose { vm.saveScroll(pane, locKey, st.firstVisibleItemIndex, st.firstVisibleItemScrollOffset) }
                        }
                        // Keep the saved spot current: a list/grid switch reads it while composing the new
                        // state, before the old one's onDispose has run.
                        if (saving) LaunchedEffect(st) {
                            val positions: Flow<Pair<Int, Int>> = snapshotFlow { st.firstVisibleItemIndex to st.firstVisibleItemScrollOffset }
                            positions.collect { pos: Pair<Int, Int> -> vm.saveScroll(pane, locKey, pos.first, pos.second) }
                        }
                        LaunchedEffect(reveal) {
                            if (reveal != null) {
                                val i = flat.indexOfFirst { f: FileItem? -> f?.path == reveal }
                                if (i >= 0) try { st.scrollToItem(i) } catch (t: Throwable) { }
                                vm.revealDone(pane)
                            }
                        }
                        Box(Modifier.fillMaxSize()) {
                            BrowserGridView(vm, pane, items, groups, st, bottom, footer, anchor, s.gridSize.coerceIn(0, 2))
                            if (fast) BrowserFastScroller(null, st, labelAt, bottom)
                        }
                    } else {
                        val st = rememberLazyListState(saved?.first ?: 0, saved?.second ?: 0)
                        if (saving) DisposableEffect(Unit) {
                            onDispose { vm.saveScroll(pane, locKey, st.firstVisibleItemIndex, st.firstVisibleItemScrollOffset) }
                        }
                        if (saving) LaunchedEffect(st) {
                            val positions: Flow<Pair<Int, Int>> = snapshotFlow { st.firstVisibleItemIndex to st.firstVisibleItemScrollOffset }
                            positions.collect { pos: Pair<Int, Int> -> vm.saveScroll(pane, locKey, pos.first, pos.second) }
                        }
                        LaunchedEffect(reveal) {
                            if (reveal != null) {
                                val i = flat.indexOfFirst { f: FileItem? -> f?.path == reveal }
                                // Leave two rows above it so it is not hidden under the top edge.
                                if (i >= 0) try { st.scrollToItem((i - 2).coerceAtLeast(0)) } catch (t: Throwable) { }
                                vm.revealDone(pane)
                            }
                        }
                        Box(Modifier.fillMaxSize()) {
                            BrowserListView(vm, pane, items, groups, st, bottom, footer, anchor, onDialog)
                            if (fast) BrowserFastScroller(st, null, labelAt, bottom)
                        }
                    }
                }
            }
        }
    }
}

private fun browserCatIcon(cat: Category) = when (cat) {
    Category.IMAGES -> Ic.Image
    Category.VIDEOS -> Ic.Video
    Category.AUDIO -> Ic.Music
    Category.DOCS -> Ic.Doc
    Category.APKS -> Ic.Android
    Category.ARCHIVES -> Ic.Archive
    Category.RECENT -> Ic.History
    Category.LARGE -> Ic.Storage
}

@Composable
private fun BrowserListView(
    vm: ExplorerViewModel,
    pane: Pane,
    items: List<FileItem>,
    groups: List<RecentGroup>?,
    state: LazyListState,
    bottom: Dp,
    hiddenFooter: Int,
    anchor: MutableState<String?>,
    onDialog: (BrowserDialog) -> Unit,
) {
    val sel = pane.selection
    val selecting = sel.isNotEmpty()
    val showParent = pane.filtering || pane.loc !is Loc.Dir
    val roots = if (showParent) vm.volumes.map { it.path } else emptyList()
    // This view only shows in list mode (the folder's own choice or the default), so swipe follows the setting alone.
    val swipe = Store.settings.swipeActions
    LazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottom)) {
        if (groups != null) {
            for (g in groups) {
                stickyHeader(key = "h:" + g.label, contentType = "header") { _ -> BrowserDateHeader(g.label) }
                items(g.items, key = { f: FileItem -> f.path }, contentType = { _: FileItem -> "file" }) { item: FileItem ->
                    BrowserRow(vm, pane, item, items, item.path in sel, selecting, swipe, browserSubtitle(item, showParent, roots), anchor, onDialog)
                }
            }
        } else {
            items(items, key = { f: FileItem -> f.path }, contentType = { _: FileItem -> "file" }) { item: FileItem ->
                BrowserRow(vm, pane, item, items, item.path in sel, selecting, swipe, browserSubtitle(item, showParent, roots), anchor, onDialog)
            }
        }
        if (hiddenFooter > 0) {
            item(key = "footer:hidden", contentType = "footer") { BrowserHiddenFooter(hiddenFooter) }
        }
    }
}

@Composable
private fun BrowserGridView(
    vm: ExplorerViewModel,
    pane: Pane,
    items: List<FileItem>,
    groups: List<RecentGroup>?,
    state: LazyGridState,
    bottom: Dp,
    hiddenFooter: Int,
    anchor: MutableState<String?>,
    size: Int,
) {
    val sel = pane.selection
    val selecting = sel.isNotEmpty()
    val thumb = BrowserGridThumbs[size]
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = BrowserGridColumns[size]),
        state = state,
        modifier = Modifier.fillMaxSize().browserPinchToResize(),
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp, bottom = bottom),
    ) {
        if (groups != null) {
            for (g in groups) {
                item(key = "h:" + g.label, span = { GridItemSpan(maxLineSpan) }, contentType = "header") { BrowserDateHeader(g.label) }
                items(g.items, key = { f: FileItem -> f.path }, contentType = { _: FileItem -> "file" }) { item: FileItem ->
                    BrowserGridCell(vm, pane, item, items, item.path in sel, selecting, anchor, thumb)
                }
            }
        } else {
            items(items, key = { f: FileItem -> f.path }, contentType = { _: FileItem -> "file" }) { item: FileItem ->
                BrowserGridCell(vm, pane, item, items, item.path in sel, selecting, anchor, thumb)
            }
        }
        if (hiddenFooter > 0) {
            item(key = "footer:hidden", span = { GridItemSpan(maxLineSpan) }, contentType = "footer") { BrowserHiddenFooter(hiddenFooter) }
        }
    }
}

@Composable
private fun BrowserRow(
    vm: ExplorerViewModel,
    pane: Pane,
    item: FileItem,
    items: List<FileItem>,
    selected: Boolean,
    selecting: Boolean,
    swipe: Boolean,
    subtitle: String?,
    anchor: MutableState<String?>,
    onDialog: (BrowserDialog) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val onClick: () -> Unit = { browserTap(vm, pane, item, items, anchor) }
    val onLong: () -> Unit = {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        browserLongPress(vm, pane, item, items, anchor)
    }
    val row: @Composable () -> Unit = {
        Box {
            FileRow(item, subtitle = subtitle, selected = selected, onClick = onClick, onLongClick = onLong)
            if (!selecting) {
                Box(
                    Modifier.align(Alignment.CenterStart).padding(start = 14.dp).size(42.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .combinedClickable(onClick = { onDialog(BrowserDialog.QuickLook(pane, item, items)) }, onLongClick = onLong),
                )
            }
        }
    }
    if (swipe) BrowserSwipe(vm, item, selecting, onDialog, row) else row()
}

@Composable
private fun BrowserSwipe(
    vm: ExplorerViewModel,
    item: FileItem,
    selecting: Boolean,
    onDialog: (BrowserDialog) -> Unit,
    content: @Composable () -> Unit,
) {
    val state = rememberSwipeToDismissBoxState(positionalThreshold = { total: Float -> total * 0.4f })
    LaunchedEffect(state.currentValue) {
        when (state.currentValue) {
            SwipeToDismissBoxValue.StartToEnd -> {
                vm.share(listOf(item), false)
                state.reset()
            }
            SwipeToDismissBoxValue.EndToStart -> {
                val one = listOf(item)
                if (vm.trashableCount(one) == 1) vm.delete(one, permanent = false) else onDialog(BrowserDialog.Delete(one))
                state.reset()
            }
            SwipeToDismissBoxValue.Settled -> {}
        }
    }
    SwipeToDismissBox(
        state = state,
        backgroundContent = { BrowserSwipeBackground(state.dismissDirection) },
        enableDismissFromStartToEnd = !selecting && !item.isDir && !item.viaShell,
        enableDismissFromEndToStart = !selecting,
    ) { content() }
}

@Composable
private fun BrowserSwipeBackground(direction: SwipeToDismissBoxValue) {
    val cs = MaterialTheme.colorScheme
    when (direction) {
        SwipeToDismissBoxValue.StartToEnd -> Row(
            Modifier.fillMaxSize().background(cs.primaryContainer).padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Share, contentDescription = null, tint = cs.onPrimaryContainer)
            Spacer(Modifier.width(10.dp))
            Text("Share", color = cs.onPrimaryContainer, fontWeight = FontWeight.SemiBold)
        }
        SwipeToDismissBoxValue.EndToStart -> Row(
            Modifier.fillMaxSize().background(cs.errorContainer).padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (Store.settings.useTrash) "To bin" else "Delete", color = cs.onErrorContainer, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(10.dp))
            Icon(Icons.Default.Delete, contentDescription = null, tint = cs.onErrorContainer)
        }
        SwipeToDismissBoxValue.Settled -> Box(Modifier.fillMaxSize().background(Color.Transparent))
    }
}

@Composable
private fun BrowserGridCell(
    vm: ExplorerViewModel,
    pane: Pane,
    item: FileItem,
    items: List<FileItem>,
    selected: Boolean,
    selecting: Boolean,
    anchor: MutableState<String?>,
    thumb: Dp,
) {
    val haptic = LocalHapticFeedback.current
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.padding(4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) cs.primary.copy(alpha = 0.16f) else Color.Transparent)
            .combinedClickable(
                onClick = { browserTap(vm, pane, item, items, anchor) },
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    browserLongPress(vm, pane, item, items, anchor)
                },
            )
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            FileThumb(item, thumb)
            if (selected) {
                Box(
                    Modifier.size(thumb).clip(RoundedCornerShape(thumb * 0.2f)).background(cs.primary.copy(alpha = 0.85f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Default.Check, contentDescription = "Selected", tint = cs.onPrimary) }
            }
            val tag: Int? = Store.tags[item.path]
            if (tag != null) {
                Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) { TagDot(tag, 10) }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            item.name, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            color = cs.onBackground.copy(alpha = if (item.isHidden) 0.55f else 1f),
            modifier = Modifier.fillMaxWidth(),
        )
        if (!item.isDir) {
            Text(formatSize(item.size), fontSize = 11.sp, color = cs.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun BrowserDateHeader(label: String) {
    Text(
        label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = LocalExtra.current.accent,
        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun BrowserHiddenFooter(count: Int) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (count == 1) "1 hidden item" else "$count hidden items", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(4.dp))
        TextButton(onClick = { Store.update { s -> s.copy(showHidden = true) } }) { Text("Show") }
    }
}

@Composable
private fun BrowserRestrictedBanner(vm: ExplorerViewModel) {
    val accent = LocalExtra.current.accent
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Lock, contentDescription = null, tint = accent)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Android hides this folder", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Android 11 and later keep app folders private from file managers. Unicorn can show them with Shizuku or root.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = { vm.go(Dest.Settings) }) { Text("Set up access") }
        }
    }
}

// ---------------------------------------------------------------- pinch to resize the grid

/**
 * Two-finger pinch steps AppSettings.gridSize (out = bigger thumbnails, in = smaller). Watches the Initial
 * pass and consumes only while two or more fingers are down, so one-finger scrolling, taps and long-presses
 * in the grid are untouched.
 */
private fun Modifier.browserPinchToResize(): Modifier = this.pointerInput(Unit) {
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
                    Store.update { st -> st.copy(gridSize = (st.gridSize + step).coerceIn(0, 2)) }
                }
                for (c in ev.changes) if (c.positionChanged()) c.consume()
            }
        }
    }
}

// ---------------------------------------------------------------- fast scroller

/** Bubble text for lazy index `i`: the item there, or the next item after a header. */
private fun browserLabelAt(flat: List<FileItem?>, i: Int, by: SortBy, months: SimpleDateFormat): String {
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

/**
 * A draggable thumb on the right edge that shows while the list scrolls (and for a moment after).
 * Dragging jumps by index (scrollToItem), so it stays smooth on thousands of items; the thumb position is
 * read in the layout phase, so scrolling does not recompose anything here. Only the thumb itself takes
 * touches, and only while it is shown, so row swipes and normal scrolling are never intercepted.
 * Exactly one of listState / gridState is non-null.
 */
@Composable
private fun BrowserFastScroller(listState: LazyListState?, gridState: LazyGridState?, labelAt: (Int) -> String, bottom: Dp) {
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
    val alpha: Float by animateFloatAsState(if (shown) 1f else 0f, label = "fastScroller")
    if (alpha <= 0.01f) return

    var trackPx: Int by remember { mutableIntStateOf(0) }
    var dragFrac: Float by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val thumbPx = with(density) { BrowserThumbHeight.roundToPx() }
    val bubbleGapPx = with(density) { 8.dp.roundToPx() }
    val travel = (trackPx - thumbPx).coerceAtLeast(1)
    val accent = LocalExtra.current.accent
    val idle = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    val label: String by remember(labelAt) {
        derivedStateOf { labelAt(if (target.intValue >= 0) target.intValue else first().toInt()) }
    }
    val draggableState = rememberDraggableState { delta: Float ->
        dragFrac = (dragFrac + delta / travel).coerceIn(0f, 1f)
        val max = (total() - onScreen()).coerceAtLeast(0)
        val i = (dragFrac * max).roundToInt()
        if (i != target.intValue) target.intValue = i
    }

    Box(
        Modifier.fillMaxSize().padding(top = 4.dp, bottom = bottom).alpha(alpha)
            .onSizeChanged { sz -> trackPx = sz.height },
    ) {
        Box(
            Modifier.align(Alignment.TopEnd)
                .offset { IntOffset(0, ((if (dragging) dragFrac else fraction()) * travel).roundToInt()) }
                .size(width = 40.dp, height = BrowserThumbHeight)
                .draggable(
                    state = draggableState,
                    orientation = Orientation.Vertical,
                    enabled = shown,
                    startDragImmediately = true,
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
                Modifier.padding(end = 3.dp).width(if (dragging) 8.dp else 5.dp).height(44.dp)
                    .clip(RoundedCornerShape(4.dp)).background(if (dragging) accent else idle),
            )
        }
        if (dragging) {
            Box(
                Modifier.align(Alignment.TopEnd)
                    .offset { IntOffset(-(thumbPx + bubbleGapPx), (dragFrac * travel).roundToInt()) }
                    .clip(RoundedCornerShape(14.dp))
                    .background(accent)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

private val BrowserThumbHeight: Dp = 52.dp
