@file:OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------- pure helpers

internal data class Crumb(val label: String, val path: String)

/** Breadcrumbs for a folder: the storage volume (or "Device root") followed by each folder below it. */
internal fun browserCrumbs(volumes: List<Volume>, path: String): List<Crumb> {
    val root = volumes.filter { path == it.path || path.startsWith(it.path.trimEnd('/') + "/") }.maxByOrNull { it.path.length }
    val out = ArrayList<Crumb>()
    var base: String
    if (root != null) {
        out.add(Crumb(root.label, root.path)); base = root.path
    } else {
        out.add(Crumb("Device root", "/")); base = "/"
    }
    val rest = path.removePrefix(base).trim('/')
    if (rest.isNotEmpty()) {
        for (seg in rest.split('/')) {
            if (seg.isEmpty()) continue
            base = joinPath(base, seg)
            out.add(Crumb(seg, base))
        }
    }
    return out
}

/** Title for a location that knows storage volume labels ("Internal storage", not "0"). */
internal fun browserLocTitle(vm: ExplorerViewModel, loc: Loc): String {
    if (loc is Loc.Dir) {
        val v = vm.volumes.firstOrNull { it.path == loc.path }
        if (v != null) return v.label
        if (loc.path == "/") return "Device root"
    }
    return loc.title
}

internal fun browserVolumeOf(vm: ExplorerViewModel, path: String): Volume? =
    vm.volumes.filter { path == it.path || path.startsWith(it.path.trimEnd('/') + "/") }.maxByOrNull { it.path.length }

/** What the browser shares with the dock: the open dialog, the + menu, and what to do with a selection. */
class BrowserDesk(vm: ExplorerViewModel) {
    var dialog: BrowserDialog? by mutableStateOf<BrowserDialog?>(null)
    var adding: Boolean by mutableStateOf(false)
    val actions = SelectActions(
        onDelete = {
            val items = vm.current.selectedItems
            if (items.isNotEmpty()) vm.binOrAsk(items) { dialog = BrowserDialog.Delete(items) }
        },
        onMore = {
            val p = vm.current
            val items = p.selectedItems
            if (items.isNotEmpty()) dialog = BrowserDialog.More(p, items)
        },
        onCopy = { vm.copySelection(vm.current, cut = false) },
        onMove = { vm.copySelection(vm.current, cut = true) },
        onShare = { vm.share(vm.current.selectedItems, false) },
        onClear = { vm.clearSelection(vm.current) },
    )
}

// ---------------------------------------------------------------- screen

@Composable
fun BrowserScreen(vm: ExplorerViewModel, desk: BrowserDesk) {
    val look = LocalLook.current
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val wantDual = wide && Store.settings.dualPane
    LaunchedEffect(wantDual, vm.panes.size) { if (wantDual) vm.ensureTwoPanes() }
    val dual = wantDual && vm.panes.size >= 2 && vm.leftTab != vm.rightTab &&
        vm.leftTab in vm.panes.indices && vm.rightTab in vm.panes.indices
    val pane = vm.current

    BackHandler(enabled = desk.adding) { desk.adding = false }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 6.dp)) {
                when {
                    pane.selection.isNotEmpty() -> SelectHeader(vm, pane)
                    pane.searchOpen -> SearchHeader(vm, pane, desk)
                    else -> FolderHeader(vm, pane, desk)
                }
                TabStrip(vm, dual)
            }
            if (dual) {
                val l = vm.leftTab
                val r = vm.rightTab
                val lp: Pane = vm.panes[l]
                val rp: Pane = vm.panes[r]
                Row(Modifier.fillMaxSize()) {
                    PaneBox(vm, lp, l, vm.activePane == l, true, desk, Modifier.weight(1f).fillMaxHeight())
                    VerticalDivider(color = look.line)
                    PaneBox(vm, rp, r, vm.activePane == r, true, desk, Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                PaneBox(vm, pane, vm.activePane, true, false, desk, Modifier.fillMaxSize())
            }
        }

        Dimmer(desk.adding) { desk.adding = false }
        AnimatedVisibility(
            browserFabVisible(vm, pane),
            enter = fadeIn(Motion.enter()) + scaleIn(Motion.enter(), 0.86f), exit = fadeOut(Motion.quick()),
            modifier = Modifier.align(if (look.prefs.leftHand) Alignment.BottomStart else Alignment.BottomEnd).padding(start = 18.dp, end = 18.dp, bottom = dockRoom() + 2.dp),
        ) {
            val choices = remember(pane) {
                listOf(
                    NewChoice("Folder", Ic.NewFolder) { desk.dialog = BrowserDialog.NewFolder(pane) },
                    NewChoice("Text file", Ic.NoteAdd) { desk.dialog = BrowserDialog.NewFile(pane) },
                )
            }
            NewButton(choices, desk.adding, { desk.adding = it })
        }
    }

    BrowserDialogHost(vm, desk.dialog) { d -> desk.dialog = d }
}

// ---------------------------------------------------------------- headers

@Composable
private fun FolderHeader(vm: ExplorerViewModel, pane: Pane, desk: BrowserDesk) {
    val look = LocalLook.current
    var menu: Boolean by remember { mutableStateOf(false) }
    val dir = pane.loc.dirPath
    Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                browserLocTitle(vm, pane.loc), style = look.screenTitle, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                modifier = Modifier.weight(1f, fill = false).semantics { heading() },
            )
            if (pane.listing != null && pane.visible.isNotEmpty()) {
                Spacer(Modifier.width(9.dp))
                Text(countLabel(pane.visible.size), style = look.figures, modifier = Modifier.padding(top = 7.dp))
            }
        }
        IconButton(onClick = { desk.dialog = BrowserDialog.Sort }) { Icon(Ic.Tune, contentDescription = "Sort and view", tint = look.ink) }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Ic.MoreVert, contentDescription = "More", tint = look.ink) }
            FolderMenu(vm, pane, dir, menu, { menu = false }, desk)
        }
    }
}

@Composable
private fun MenuItem(label: String, icon: ImageVector, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val look = LocalLook.current
    DropdownMenuItem(
        text = { Text(label, style = look.name) }, onClick = onClick,
        leadingIcon = { Icon(icon, contentDescription = null, tint = look.mute) }, trailingIcon = trailing,
    )
}

@Composable
private fun FolderMenu(vm: ExplorerViewModel, pane: Pane, path: String?, open: Boolean, onClose: () -> Unit, desk: BrowserDesk) {
    val look = LocalLook.current
    val scope = rememberCoroutineScope()
    DropdownMenu(expanded = open, onDismissRequest = onClose) {
        if (pane.visible.isNotEmpty()) MenuItem("Select all", Ic.SelectAll) { onClose(); vm.selectAll(pane) }
        MenuItem("New tab", Ic.Tab) { onClose(); vm.newTab(pane.loc) }
        val hidden = Store.settings.showHidden
        MenuItem("Hidden files", if (hidden) Ic.Eye else Ic.EyeOff, trailing = { if (hidden) Icon(Ic.Check, contentDescription = "on", tint = look.accent) }) {
            onClose()
            Store.update { s -> s.copy(showHidden = !s.showHidden) }
        }
        if (path != null) {
            HorizontalDivider(color = look.line)
            val fav = Store.isBookmarked(path)
            MenuItem(if (fav) "Remove from Places" else "Add to Places", if (fav) Ic.StarFill else Ic.Star) {
                onClose()
                Store.toggleBookmark(path)
                vm.say(if (fav) "Removed from Places" else "Added to Places on the home screen")
            }
            if (vm.volumes.none { it.path == path }) MenuItem("Folder colour and emoji", Ic.Palette) { onClose(); desk.dialog = BrowserDialog.Style(path) }
            MenuItem("Storage map", Ic.Chart) { onClose(); vm.go(Dest.Analyzer(path)) }
            MenuItem("Details", Ic.Info) {
                onClose()
                scope.launch {
                    val item = withContext(Dispatchers.IO) { try { Fs.itemOf(path) } catch (t: Throwable) { null } }
                    if (item == null) vm.say("Can't read this folder") else desk.dialog = BrowserDialog.Properties(listOf(item))
                }
            }
            HorizontalDivider(color = look.line)
            MenuItem("Organise with an AI chat", Ic.Wand) { onClose(); vm.go(Dest.Claude(path)) }
        }
        MenuItem("Go to path", Ic.GoTo) { onClose(); desk.dialog = BrowserDialog.GoTo(pane, path ?: "") }
        if (path != null && look.prefs.power) MenuItem("Terminal here", Ic.Terminal) { onClose(); vm.go(Dest.Terminal(path)) }
    }
}

@Composable
private fun SelectHeader(vm: ExplorerViewModel, pane: Pane) {
    val look = LocalLook.current
    val sel = pane.selection
    val visible = pane.visible
    val summary = remember(sel, visible) {
        var bytes = 0L
        var folders = 0
        for (it in visible) {
            if (it.path !in sel) continue
            if (it.isDir) folders++ else bytes += it.size.coerceAtLeast(0)
        }
        when {
            folders == 0 -> formatSize(bytes)
            bytes == 0L -> if (folders == 1) "1 folder" else "$folders folders"
            else -> formatSize(bytes) + (if (folders == 1) " and 1 folder" else " and $folders folders")
        }
    }
    val all = sel.size >= visible.size
    Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(countLabel(sel.size) + " selected", style = look.screenTitle, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(9.dp))
            Text(summary, style = look.figures, maxLines = 1, modifier = Modifier.padding(top = 7.dp))
        }
        IconButton(onClick = { vm.invertSelection(pane) }) { Icon(Ic.Swap, contentDescription = "Swap selected and unselected", tint = look.ink) }
        IconButton(onClick = { if (all) vm.clearSelection(pane) else vm.selectAll(pane) }) {
            Icon(Ic.SelectAll, contentDescription = if (all) "Select none" else "Select all", tint = if (all) look.accent else look.ink)
        }
    }
}

// ---------------------------------------------------------------- search

private val SizeChoices: List<Pair<String, Long>> = listOf(
    "Any size" to 0L, "Over 1 MB" to 1_048_576L, "Over 10 MB" to 10_485_760L,
    "Over 100 MB" to 104_857_600L, "Over 1 GB" to 1_073_741_824L,
)
private val DateChoices: List<Pair<String, Int>> = listOf(
    "Any time" to 0, "Today" to 1, "Last 7 days" to 7, "Last 30 days" to 30, "Last year" to 365,
)

@Composable
private fun SearchHeader(vm: ExplorerViewModel, pane: Pane, desk: BrowserDesk) {
    val look = LocalLook.current
    var text: String by remember(pane.id) { mutableStateOf(pane.searchQuery ?: "") }
    // A recent search or an example was tapped: show it in the box too.
    LaunchedEffect(pane.searchQuery) { val q = pane.searchQuery; if (q != null && q != text) text = q }
    val fr = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    val hint = when {
        pane.searchEverywhere -> "Search everything"
        pane.loc is Loc.Dir -> "Search in " + browserLocTitle(vm, pane.loc)
        else -> "Search these files"
    }
    // Only pop the keyboard for a fresh search: coming back from a viewer to existing results must not cover them.
    LaunchedEffect(pane.id) { if (pane.searchQuery.isNullOrEmpty()) { delay(40); try { fr.requestFocus() } catch (t: Throwable) { } } }
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { vm.closeSearch(pane) }) { Icon(Ic.Back, contentDescription = "Close search", tint = look.ink) }
        Field(
            text, { v: String -> text = v; vm.setQuery(pane, v) }, hint, Modifier.weight(1f), focus = fr, tag = "search",
            onIme = { Recents.search(text); focus.clearFocus() },
        )
    }
    SearchChips(vm, pane, desk)
    if (pane.understood.isNotEmpty()) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Ic.Sparkle, contentDescription = null, tint = look.accent, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(7.dp))
            Text("Looking for " + pane.understood.joinToString(", ") { u -> if (u.length > 1 && u[1].isUpperCase()) u else u.replaceFirstChar { it.lowercase() } }, style = look.small, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    Box(Modifier.fillMaxWidth().height(12.dp).padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
        if (pane.searching) HornProgress(-1f, height = 6.dp)
    }
}

@Composable
private fun ChoiceChip(text: String, on: Boolean, icon: ImageVector?, items: List<Pair<String, () -> Unit>>) {
    var open: Boolean by remember { mutableStateOf(false) }
    val look = LocalLook.current
    Box {
        Chip(text, on, icon = icon) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for ((label, act) in items) DropdownMenuItem(text = { Text(label, style = look.name) }, onClick = { open = false; act() })
        }
    }
}

@Composable
private fun SearchChips(vm: ExplorerViewModel, pane: Pane, desk: BrowserDesk) {
    val kind = pane.filterKind
    val minSize = pane.filterMinSize
    val days = pane.filterDays
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Chip("Everywhere", pane.searchEverywhere, icon = Ic.Everywhere) { vm.setSearchEverywhere(pane, !pane.searchEverywhere) }
        Chip("Inside files", pane.insideFiles, icon = Ic.InsideFile) { vm.setInsideFiles(pane, !pane.insideFiles) }
        ChoiceChip(
            kind?.label ?: "Type", kind != null, Ic.File,
            listOf<Pair<String, () -> Unit>>("Any type" to { vm.setFilters(pane, null, pane.filterMinSize, pane.filterDays) }) +
                FileKind.entries.filter { it != FileKind.OTHER }.map { k -> k.label to { vm.setFilters(pane, k, pane.filterMinSize, pane.filterDays) } },
        )
        ChoiceChip(
            if (minSize <= 0) "Size" else SizeChoices.firstOrNull { it.second == minSize }?.first ?: ("Over " + formatSize(minSize)), minSize > 0, Ic.Scale,
            SizeChoices.map { (l, v) -> l to { vm.setFilters(pane, pane.filterKind, v, pane.filterDays) } },
        )
        ChoiceChip(
            if (days <= 0) "Date" else DateChoices.firstOrNull { it.second == days }?.first ?: "Last $days days", days > 0, Ic.Calendar,
            DateChoices.map { (l, v) -> l to { vm.setFilters(pane, pane.filterKind, pane.filterMinSize, v) } },
        )
        if (pane.filtering) Chip("Keep this search", false, icon = Ic.Bookmark) { desk.dialog = BrowserDialog.SaveSearch(pane) }
    }
}

/** What to show before anything is typed: what you searched for lately, and what the box can understand. */
@Composable
internal fun SearchStart(vm: ExplorerViewModel, pane: Pane) {
    val look = LocalLook.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = dockRoom())) {
        val recent = Recents.searches
        if (recent.isNotEmpty()) {
            SectionTitle("Recent", action = "Clear", onAction = { Recents.clearSearches() })
            for (q in recent.take(6)) SettingRow(q, null, Ic.History, onClick = { vm.setQuery(pane, q) })
        }
        SectionTitle("Ask in your own words")
        FlowRow(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (q in listOf("photos from last week", "videos over 500 mb", "pdf this month", "apk", "screenshots yesterday", "big files older than a year")) {
                Chip(q, false) { vm.setQuery(pane, q) }
            }
        }
        Text(
            "Type part of a name, a kind of file, a size or a date, in any order. Turn on Inside files to search the words in documents, notes and code.",
            style = look.small, modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
        )
    }
}

// ---------------------------------------------------------------- tabs

@Composable
private fun TabStrip(vm: ExplorerViewModel, dual: Boolean) {
    val minTabs = if (dual) 2 else 1
    if (vm.panes.size <= minTabs) return
    val look = LocalLook.current
    val state = rememberLazyListState()
    val active = vm.activePane
    LaunchedEffect(active) {
        if (active in vm.panes.indices) try { state.animateScrollToItem(active) } catch (t: Throwable) { }
    }
    Row(Modifier.fillMaxWidth().height(50.dp), verticalAlignment = Alignment.CenterVertically) {
        LazyRow(
            state = state, modifier = Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            itemsIndexed(vm.panes, key = { _: Int, p: Pane -> p.id }) { i: Int, p: Pane ->
                val on = i == active || (dual && (i == vm.leftTab || i == vm.rightTab))
                Row(
                    Modifier.animateItem().height(40.dp).press(look.chip, role = Role.Tab) { vm.selectTab(i) }
                        .background(if (i == active) look.accentSoft else look.panel).padding(start = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        browserLocTitle(vm, p.loc), style = look.label.copy(color = if (i == active) look.onAccentSoft else if (on) look.ink else look.mute),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 150.dp),
                    )
                    Box(Modifier.size(40.dp).press(look.chip, role = Role.Button) { vm.closeTab(i) }, contentAlignment = Alignment.Center) {
                        Icon(Ic.Close, contentDescription = "Close tab", tint = if (i == active) look.onAccentSoft else look.mute, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
        IconButton(onClick = { vm.newTab(vm.current.loc) }) { Icon(Ic.Add, contentDescription = "New tab", tint = look.mute) }
        Spacer(Modifier.width(8.dp))
    }
}

// ---------------------------------------------------------------- pane box and breadcrumbs

@Composable
private fun PaneBox(vm: ExplorerViewModel, pane: Pane, index: Int, focused: Boolean, outlined: Boolean, desk: BrowserDesk, modifier: Modifier) {
    val look = LocalLook.current
    val m = if (outlined) {
        modifier
            .border(2.dp, if (focused) look.accent.copy(alpha = 0.7f) else Color.Transparent)
            .padding(2.dp)
            .pointerInput(index) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (vm.activePane != index) vm.selectTab(index)
                }
            }
    } else modifier
    Column(m) {
        val loc = pane.loc
        if (loc is Loc.Dir) {
            if (!pane.searchOpen || outlined) Crumbs(vm, pane, loc.path, outlined, desk)
        } else if (outlined) {
            Text(browserLocTitle(vm, loc), style = look.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp))
        }
        BrowserPaneContent(vm, pane, desk)
    }
}

/** The way back up: which drive, then every folder above this one. The drive button opens Places. */
@Composable
private fun Crumbs(vm: ExplorerViewModel, pane: Pane, path: String, full: Boolean, desk: BrowserDesk) {
    val look = LocalLook.current
    val volumes = vm.volumes
    val all = remember(volumes, path) { browserCrumbs(volumes, path) }
    // The title names this folder, except while it counts what is selected.
    val shown = if (full || pane.selection.isNotEmpty()) all else all.dropLast(1)
    val vol = browserVolumeOf(vm, path)
    val state = rememberLazyListState()
    LaunchedEffect(path, shown.size) { if (shown.isNotEmpty()) try { state.scrollToItem(shown.lastIndex) } catch (t: Throwable) { } }
    Row(Modifier.fillMaxWidth().height(44.dp).padding(bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.padding(start = 12.dp).height(40.dp).press(look.chip, label = "Drives and places", role = Role.Button) { desk.dialog = BrowserDialog.Places(pane) }.padding(start = 8.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (vol == null || !vol.removable) Ic.Phone else if (vol.usb) Ic.Usb else Ic.SdCard, contentDescription = "Drives and places", tint = look.accent, modifier = Modifier.size(20.dp))
            Icon(Ic.DropDown, contentDescription = null, tint = look.mute, modifier = Modifier.size(20.dp))
        }
        if (shown.isEmpty()) {
            if (vol != null) Text(formatSize(vol.free) + " free of " + roundSize(vol.total) + if (vol.readOnly) ", read-only" else "", style = look.small, maxLines = 1, modifier = Modifier.padding(start = 6.dp))
        } else {
            LazyRow(state = state, modifier = Modifier.weight(1f).height(44.dp), contentPadding = PaddingValues(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                itemsIndexed(shown, key = { _: Int, c: Crumb -> c.path }) { i: Int, c: Crumb ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (i > 0) Icon(Ic.ChevronRight, contentDescription = null, tint = look.mute.copy(alpha = 0.6f), modifier = Modifier.size(16.dp))
                        val last = i == shown.lastIndex
                        Box(
                            Modifier.height(40.dp).press(look.chip, role = Role.Button) { if (c.path != path) vm.enterPath(pane, c.path) }.padding(horizontal = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(c.label, style = look.small.copy(color = if (last) look.ink else look.mute), maxLines = 1) }
                    }
                }
            }
        }
    }
}
