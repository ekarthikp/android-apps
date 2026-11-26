@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

// check:allow maxLineSpan

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.Flow
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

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
                val grid = Store.settings.grid
                val saving = !filtering
                val groups: List<RecentGroup>? =
                    if (!filtering && loc == Loc.Cat(Category.RECENT)) remember(items) { recentGroups(items, System.currentTimeMillis()) } else null
                val bottom = if (browserFabVisible(vm, vm.current)) 88.dp else 8.dp
                val footer = if (!filtering && hidden > 0) hidden else 0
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
                        BrowserGridView(vm, pane, items, groups, st, bottom, footer, anchor)
                    } else {
                        val st = rememberLazyListState(saved?.first ?: 0, saved?.second ?: 0)
                        if (saving) DisposableEffect(Unit) {
                            onDispose { vm.saveScroll(pane, locKey, st.firstVisibleItemIndex, st.firstVisibleItemScrollOffset) }
                        }
                        if (saving) LaunchedEffect(st) {
                            val positions: Flow<Pair<Int, Int>> = snapshotFlow { st.firstVisibleItemIndex to st.firstVisibleItemScrollOffset }
                            positions.collect { pos: Pair<Int, Int> -> vm.saveScroll(pane, locKey, pos.first, pos.second) }
                        }
                        BrowserListView(vm, pane, items, groups, st, bottom, footer, anchor, onDialog)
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
    val s = Store.settings
    val swipe = s.swipeActions && !s.grid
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
) {
    val sel = pane.selection
    val selecting = sel.isNotEmpty()
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 104.dp),
        state = state,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp, bottom = bottom),
    ) {
        if (groups != null) {
            for (g in groups) {
                item(key = "h:" + g.label, span = { GridItemSpan(maxLineSpan) }, contentType = "header") { BrowserDateHeader(g.label) }
                items(g.items, key = { f: FileItem -> f.path }, contentType = { _: FileItem -> "file" }) { item: FileItem ->
                    BrowserGridCell(vm, pane, item, items, item.path in sel, selecting, anchor)
                }
            }
        } else {
            items(items, key = { f: FileItem -> f.path }, contentType = { _: FileItem -> "file" }) { item: FileItem ->
                BrowserGridCell(vm, pane, item, items, item.path in sel, selecting, anchor)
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
            FileThumb(item, 84.dp)
            if (selected) {
                Box(
                    Modifier.size(84.dp).clip(RoundedCornerShape(17.dp)).background(cs.primary.copy(alpha = 0.85f)),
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
