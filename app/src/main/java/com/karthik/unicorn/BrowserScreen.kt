@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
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

private fun browserPlural(n: Int, word: String = "item") = if (n == 1) "1 $word" else "$n ${word}s"

private fun browserVolumeOf(vm: ExplorerViewModel, path: String): Volume? =
    vm.volumes.filter { path == it.path || path.startsWith(it.path.trimEnd('/') + "/") }.maxByOrNull { it.path.length }

// ---------------------------------------------------------------- screen

@Composable
fun BrowserScreen(vm: ExplorerViewModel, openDrawer: () -> Unit) {
    var dialog: BrowserDialog? by remember { mutableStateOf<BrowserDialog?>(null) }
    val onDialog: (BrowserDialog) -> Unit = { d -> dialog = d }

    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val wantDual = wide && Store.settings.dualPane
    LaunchedEffect(wantDual, vm.panes.size) { if (wantDual) vm.ensureTwoPanes() }
    val dual = wantDual && vm.panes.size >= 2 && vm.leftTab != vm.rightTab &&
        vm.leftTab in vm.panes.indices && vm.rightTab in vm.panes.indices

    val pane = vm.current
    val clip = vm.clipboard
    val fabVisible = browserFabVisible(vm, pane)

    // Open search results are refreshed by the view model when an operation finishes (runOp / load).

    Scaffold(
        topBar = {
            Column {
                BrowserTopBar(vm, pane, openDrawer, onDialog)
                if (pane.searchOpen && pane.selection.isEmpty()) SearchChips(vm, pane, onDialog)
                TabStrip(vm, dual)
            }
        },
        bottomBar = {
            when {
                pane.selection.isNotEmpty() -> SelectActionsBar(vm, pane, onDialog)
                clip != null -> PasteBar(vm, clip)
            }
        },
        floatingActionButton = { if (fabVisible) NewItemFab(pane, onDialog) },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            if (dual) {
                val l = vm.leftTab
                val r = vm.rightTab
                val lp: Pane = vm.panes[l]
                val rp: Pane = vm.panes[r]
                Row(Modifier.fillMaxSize()) {
                    BrowserPaneBox(vm, lp, l, vm.activePane == l, true, onDialog, Modifier.weight(1f).fillMaxHeight())
                    VerticalDivider()
                    BrowserPaneBox(vm, rp, r, vm.activePane == r, true, onDialog, Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                BrowserPaneBox(vm, pane, vm.activePane, true, false, onDialog, Modifier.fillMaxSize())
            }
        }
    }

    BrowserDialogHost(vm, dialog) { d -> dialog = d }
}

// ---------------------------------------------------------------- top bars

@Composable
private fun BrowserTopBar(vm: ExplorerViewModel, pane: Pane, openDrawer: () -> Unit, onDialog: (BrowserDialog) -> Unit) {
    when {
        pane.selection.isNotEmpty() -> SelectTopBar(vm, pane)
        pane.searchOpen -> SearchTopBar(vm, pane)
        else -> NormalBar(vm, pane, openDrawer, onDialog)
    }
}

@Composable
private fun NormalBar(vm: ExplorerViewModel, pane: Pane, openDrawer: () -> Unit, onDialog: (BrowserDialog) -> Unit) {
    var menu: Boolean by remember { mutableStateOf(false) }
    val onBar = LocalExtra.current.onBar
    val listing = pane.listing
    val subtitle = if (listing == null) "Loading..." else {
        val count = browserPlural(pane.visible.size)
        val dir = pane.loc.dirPath
        val vol = if (dir != null) browserVolumeOf(vm, dir) else null
        if (vol != null) count + "  ·  " + formatSize(vol.free) + " free" else count
    }
    val dir = pane.loc.dirPath
    val grid = Store.gridFor(dir)
    TopAppBar(
        title = {
            Column {
                Text(browserLocTitle(vm, pane.loc), fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, fontSize = 12.sp, color = onBar.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        navigationIcon = { IconButton(onClick = openDrawer) { Icon(Icons.Default.Menu, contentDescription = "Menu") } },
        actions = {
            IconButton(onClick = { vm.openSearch(pane) }) { Icon(Icons.Default.Search, contentDescription = "Search") }
            IconButton(onClick = {
                // Inside a folder the choice is remembered for that folder; library views change the default.
                if (dir != null) Store.setFolderView(dir, (Store.folderView(dir) ?: FolderViewPref()).copy(grid = !grid))
                else Store.update { s -> s.copy(grid = !s.grid) }
            }) {
                Icon(if (grid) Ic.ListView else Ic.Grid, contentDescription = if (grid) "List view" else "Grid view")
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More options") }
                BrowserOverflow(vm, pane, menu, { menu = false }, onDialog)
            }
        },
        colors = barColors(),
    )
}

@Composable
private fun BrowserMenuItem(label: String, icon: ImageVector, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    DropdownMenuItem(
        text = { Text(label) },
        onClick = onClick,
        leadingIcon = { Icon(icon, contentDescription = null) },
        trailingIcon = trailing,
    )
}

@Composable
private fun BrowserOverflow(vm: ExplorerViewModel, pane: Pane, expanded: Boolean, onClose: () -> Unit, onDialog: (BrowserDialog) -> Unit) {
    val scope = rememberCoroutineScope()
    DropdownMenu(expanded = expanded, onDismissRequest = onClose) {
        val path = pane.loc.dirPath
        BrowserMenuItem("Sort...", Ic.Sort, { onClose(); onDialog(BrowserDialog.Sort) })
        BrowserMenuItem("Go to path", Icons.AutoMirrored.Filled.ArrowForward, { onClose(); onDialog(BrowserDialog.GoTo(pane, path ?: "")) })
        val showHidden = Store.settings.showHidden
        BrowserMenuItem(
            "Show hidden files", Ic.Eye,
            { onClose(); Store.update { s -> s.copy(showHidden = !s.showHidden) } },
            trailing = { Checkbox(checked = showHidden, onCheckedChange = null) },
        )
        BrowserMenuItem("New tab", Ic.Tab, { onClose(); vm.newTab(pane.loc) })
        BrowserMenuItem("Refresh", Icons.Default.Refresh, { onClose(); vm.reload(pane) })
        if (pane.visible.isNotEmpty()) {
            BrowserMenuItem("Select all", Ic.SelectAll, { onClose(); vm.selectAll(pane) })
        }
        if (path != null) {
            val fav = Store.isBookmarked(path)
            BrowserMenuItem(
                if (fav) "Remove from favourites" else "Add to favourites",
                if (fav) Icons.Default.Star else Icons.Default.FavoriteBorder,
                { onClose(); Store.toggleBookmark(path) },
            )
            BrowserMenuItem("Folder properties", Icons.Default.Info, {
                onClose()
                scope.launch {
                    val item = withContext(Dispatchers.IO) { try { Fs.itemOf(path) } catch (t: Throwable) { null } }
                    if (item == null) vm.say("Can't read this folder") else onDialog(BrowserDialog.Properties(listOf(item)))
                }
            })
            BrowserMenuItem("Storage map of this folder", Ic.Chart, { onClose(); vm.go(Dest.Analyzer(path)) })
            BrowserMenuItem("Organise this folder with Claude", Ic.Swap, { onClose(); vm.go(Dest.Claude(path)) })
            BrowserMenuItem("Terminal here", Ic.Terminal, { onClose(); vm.go(Dest.Terminal(path)) })
        }
        BrowserMenuItem("Go home", Icons.Default.Home, { onClose(); vm.home() })
    }
}

@Composable
private fun SelectTopBar(vm: ExplorerViewModel, pane: Pane) {
    val onBar = LocalExtra.current.onBar
    val sel = pane.selection
    val visible = pane.visible
    val summary = remember(sel, visible) {
        var bytes = 0L
        var folders = 0
        for (it in visible) {
            if (it.path !in sel) continue
            if (it.isDir) folders++ else bytes += it.size.coerceAtLeast(0)
        }
        formatSize(bytes) + if (folders > 0) "  ·  " + browserPlural(folders, "folder") else ""
    }
    TopAppBar(
        title = {
            Column {
                Text("${sel.size} selected", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(summary, fontSize = 12.sp, color = onBar.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        navigationIcon = { IconButton(onClick = { vm.clearSelection(pane) }) { Icon(Icons.Default.Close, contentDescription = "Clear selection") } },
        actions = {
            IconButton(onClick = { vm.selectAll(pane) }) { Icon(Ic.SelectAll, contentDescription = "Select all") }
            IconButton(onClick = { vm.invertSelection(pane) }) { Icon(Ic.Swap, contentDescription = "Invert selection") }
        },
        colors = barColors(),
    )
}

@Composable
private fun SearchTopBar(vm: ExplorerViewModel, pane: Pane) {
    var text: String by remember(pane.id) { mutableStateOf(pane.searchQuery ?: "") }
    val fr = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val onBar = LocalExtra.current.onBar
    val placeholder = when {
        pane.searchEverywhere -> "Search all storage"
        pane.loc is Loc.Dir -> "Search in " + browserLocTitle(vm, pane.loc)
        else -> "Filter " + browserLocTitle(vm, pane.loc)
    }
    // Only pop the keyboard for a fresh search: coming back from a viewer to existing results must not cover them.
    LaunchedEffect(pane.id) { if (pane.searchQuery.isNullOrEmpty()) try { fr.requestFocus() } catch (t: Throwable) { } }
    TopAppBar(
        title = {
            BasicTextField(
                value = text,
                onValueChange = { v: String -> text = v; vm.setQuery(pane, v) },
                singleLine = true,
                textStyle = TextStyle(color = onBar, fontSize = 18.sp),
                cursorBrush = SolidColor(onBar),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                modifier = Modifier.fillMaxWidth().focusRequester(fr),
                decorationBox = { inner: @Composable () -> Unit ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (text.isEmpty()) Text(placeholder, color = onBar.copy(alpha = 0.6f), fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        inner()
                    }
                },
            )
        },
        navigationIcon = { IconButton(onClick = { vm.closeSearch(pane) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close search") } },
        actions = {
            if (text.isNotEmpty()) {
                IconButton(onClick = { text = ""; vm.setQuery(pane, "") }) { Icon(Icons.Default.Clear, contentDescription = "Clear") }
            }
        },
        colors = barColors(),
    )
}

// ---------------------------------------------------------------- search chips

private val BrowserSizeChoices: List<Pair<String, Long>> = listOf(
    "Any size" to 0L, "Over 1 MB" to 1_048_576L, "Over 10 MB" to 10_485_760L,
    "Over 100 MB" to 104_857_600L, "Over 1 GB" to 1_073_741_824L,
)
private val BrowserDateChoices: List<Pair<String, Int>> = listOf(
    "Any time" to 0, "Today" to 1, "Last 7 days" to 7, "Last 30 days" to 30, "Last year" to 365,
)

@Composable
private fun BrowserChipArrow() {
    Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
}

@Composable
private fun SearchChips(vm: ExplorerViewModel, pane: Pane, onDialog: (BrowserDialog) -> Unit) {
    var typeOpen: Boolean by remember { mutableStateOf(false) }
    var sizeOpen: Boolean by remember { mutableStateOf(false) }
    var dateOpen: Boolean by remember { mutableStateOf(false) }
    val kind = pane.filterKind
    val minSize = pane.filterMinSize
    val days = pane.filterDays
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        Row(
            Modifier.fillMaxWidth().height(48.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = !pane.searchEverywhere,
                onClick = { vm.setSearchEverywhere(pane, false) },
                label = { Text(if (pane.loc is Loc.Dir) "This folder" else "This view") },
            )
            FilterChip(
                selected = pane.searchEverywhere,
                onClick = { vm.setSearchEverywhere(pane, true) },
                label = { Text("Everywhere") },
            )
            Box {
                FilterChip(
                    selected = kind != null,
                    onClick = { typeOpen = true },
                    label = { Text(kind?.label ?: "Any type") },
                    trailingIcon = { BrowserChipArrow() },
                )
                DropdownMenu(expanded = typeOpen, onDismissRequest = { typeOpen = false }) {
                    DropdownMenuItem(text = { Text("Any type") }, onClick = { typeOpen = false; vm.setFilters(pane, null, pane.filterMinSize, pane.filterDays) })
                    for (k in FileKind.entries) {
                        if (k == FileKind.OTHER) continue
                        DropdownMenuItem(text = { Text(k.label) }, onClick = { typeOpen = false; vm.setFilters(pane, k, pane.filterMinSize, pane.filterDays) })
                    }
                }
            }
            Box {
                FilterChip(
                    selected = minSize > 0,
                    onClick = { sizeOpen = true },
                    label = { Text(BrowserSizeChoices.firstOrNull { it.second == minSize }?.first ?: ("Over " + formatSize(minSize))) },
                    trailingIcon = { BrowserChipArrow() },
                )
                DropdownMenu(expanded = sizeOpen, onDismissRequest = { sizeOpen = false }) {
                    for ((label, v) in BrowserSizeChoices) {
                        DropdownMenuItem(text = { Text(label) }, onClick = { sizeOpen = false; vm.setFilters(pane, pane.filterKind, v, pane.filterDays) })
                    }
                }
            }
            Box {
                FilterChip(
                    selected = days > 0,
                    onClick = { dateOpen = true },
                    label = { Text(BrowserDateChoices.firstOrNull { it.second == days }?.first ?: "Last $days days") },
                    trailingIcon = { BrowserChipArrow() },
                )
                DropdownMenu(expanded = dateOpen, onDismissRequest = { dateOpen = false }) {
                    for ((label, d) in BrowserDateChoices) {
                        DropdownMenuItem(text = { Text(label) }, onClick = { dateOpen = false; vm.setFilters(pane, pane.filterKind, pane.filterMinSize, d) })
                    }
                }
            }
            AssistChip(
                onClick = { onDialog(BrowserDialog.SaveSearch(pane)) },
                label = { Text("Save search") },
                leadingIcon = { Icon(Ic.Save, contentDescription = null, modifier = Modifier.size(18.dp)) },
                enabled = pane.filtering,
            )
        }
        if (pane.searching) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        else Spacer(Modifier.height(2.dp))
    }
}

// ---------------------------------------------------------------- tabs

@Composable
private fun TabStrip(vm: ExplorerViewModel, dual: Boolean) {
    val minTabs = if (dual) 2 else 1
    if (vm.panes.size <= minTabs) return
    val accent = LocalExtra.current.accent
    val state = rememberLazyListState()
    val active = vm.activePane
    LaunchedEffect(active) {
        if (active in vm.panes.indices) try { state.animateScrollToItem(active) } catch (t: Throwable) { }
    }
    val canClose = vm.panes.size > minTabs
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) {
            LazyRow(
                state = state,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(vm.panes, key = { _: Int, p: Pane -> p.id }) { i: Int, p: Pane ->
                    val onScreen = dual && (i == vm.leftTab || i == vm.rightTab)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(
                            Modifier.clip(RoundedCornerShape(10.dp))
                                .background(if (i == active) accent.copy(alpha = 0.18f) else Color.Transparent)
                                .clickable { vm.selectTab(i) }
                                .padding(start = 12.dp, end = if (canClose) 4.dp else 12.dp)
                                .height(30.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                browserLocTitle(vm, p.loc), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                fontWeight = if (i == active) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.widthIn(max = 140.dp),
                            )
                            if (canClose) {
                                Box(
                                    Modifier.size(24.dp).clip(RoundedCornerShape(12.dp)).clickable { vm.closeTab(i) },
                                    contentAlignment = Alignment.Center,
                                ) { Icon(Icons.Default.Close, contentDescription = "Close tab", modifier = Modifier.size(16.dp)) }
                            }
                        }
                        Box(
                            Modifier.width(24.dp).height(2.dp).clip(RoundedCornerShape(1.dp))
                                .background(if (onScreen) accent else Color.Transparent),
                        )
                    }
                }
            }
            IconButton(onClick = { vm.newTab(vm.current.loc) }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Add, contentDescription = "New tab")
            }
        }
    }
}

// ---------------------------------------------------------------- pane box and breadcrumbs

@Composable
private fun BrowserPaneBox(
    vm: ExplorerViewModel,
    pane: Pane,
    index: Int,
    focused: Boolean,
    outlined: Boolean,
    onDialog: (BrowserDialog) -> Unit,
    modifier: Modifier,
) {
    val accent = LocalExtra.current.accent
    val m = if (outlined) {
        modifier
            .border(2.dp, if (focused) accent.copy(alpha = 0.8f) else Color.Transparent)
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
            Breadcrumbs(vm, pane, loc.path, onDialog)
        } else if (outlined) {
            Text(
                browserLocTitle(vm, loc), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = accent, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 16.dp, vertical = 11.dp),
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
        BrowserPaneContent(vm, pane, onDialog)
    }
}

@Composable
private fun Breadcrumbs(vm: ExplorerViewModel, pane: Pane, path: String, onDialog: (BrowserDialog) -> Unit) {
    val volumes = vm.volumes
    val crumbs = remember(volumes, path) { browserCrumbs(volumes, path) }
    val state = rememberLazyListState()
    val accent = LocalExtra.current.accent
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    LaunchedEffect(path, crumbs.size) {
        if (crumbs.isNotEmpty()) try { state.scrollToItem(crumbs.lastIndex) } catch (t: Throwable) { }
    }
    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        if (path != "/") {
            Box(
                Modifier.padding(start = 4.dp).size(36.dp).clip(CircleShape).clickable { vm.up(pane) },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Up", tint = muted, modifier = Modifier.size(22.dp)) }
        }
        LazyRow(
            state = state,
            modifier = Modifier.weight(1f).height(40.dp),
            contentPadding = PaddingValues(start = if (path != "/") 0.dp else 8.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            itemsIndexed(crumbs, key = { _: Int, c: Crumb -> c.path }) { i: Int, c: Crumb ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (i > 0) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = muted, modifier = Modifier.size(16.dp))
                    }
                    val last = i == crumbs.lastIndex
                    Text(
                        c.label, fontSize = 13.sp, maxLines = 1,
                        fontWeight = if (last) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (last) accent else muted,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp))
                            .clickable {
                                // The current folder opens "Go to path" with its full path, ready to edit or replace.
                                if (last) onDialog(BrowserDialog.GoTo(pane, path)) else if (c.path != path) vm.enterPath(pane, c.path)
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
}

// ---------------------------------------------------------------- bottom bars and FAB

@Composable
private fun BrowserBarAction(modifier: Modifier, label: String, icon: ImageVector, enabled: Boolean, onClick: () -> Unit) {
    Column(
        modifier.fillMaxHeight().clickable(enabled = enabled, onClick = onClick).padding(top = 8.dp)
            .alpha(if (enabled) 1f else 0.38f),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun SelectActionsBar(vm: ExplorerViewModel, pane: Pane, onDialog: (BrowserDialog) -> Unit) {
    val count = pane.selection.size
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 3.dp) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().height(64.dp)) {
            BrowserBarAction(Modifier.weight(1f), "Copy", Ic.Copy, true) { vm.copySelection(pane, cut = false) }
            BrowserBarAction(Modifier.weight(1f), "Cut", Ic.Cut, true) { vm.copySelection(pane, cut = true) }
            BrowserBarAction(Modifier.weight(1f), "Delete", Icons.Default.Delete, true) {
                val items = pane.selectedItems
                if (items.isNotEmpty()) onDialog(BrowserDialog.Delete(items))
            }
            BrowserBarAction(Modifier.weight(1f), "Rename", Icons.Default.Edit, count == 1) {
                val item = pane.selectedItems.singleOrNull()
                if (item != null) onDialog(BrowserDialog.Rename(item, browserSiblingNames(pane, item)))
            }
            BrowserBarAction(Modifier.weight(1f), "More", Icons.Default.MoreVert, true) {
                val items = pane.selectedItems
                if (items.isNotEmpty()) onDialog(BrowserDialog.More(pane, items))
            }
        }
    }
}

@Composable
private fun PasteBar(vm: ExplorerViewModel, clip: Clip) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 3.dp) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().height(56.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Ic.Paste, contentDescription = null, tint = LocalExtra.current.accent)
            Spacer(Modifier.width(12.dp))
            Text(
                browserPlural(clip.items.size) + if (clip.cut) " to move" else " to copy",
                fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { vm.clearClipboard() }) { Text("Cancel") }
            Spacer(Modifier.width(4.dp))
            Button(enabled = vm.current.loc is Loc.Dir, onClick = { vm.paste(vm.current) }) { Text("Paste here") }
        }
    }
}

@Composable
private fun NewItemFab(pane: Pane, onDialog: (BrowserDialog) -> Unit) {
    var open: Boolean by remember { mutableStateOf(false) }
    Box {
        FloatingActionButton(onClick = { open = true }, containerColor = LocalExtra.current.accent, contentColor = Color.White) {
            Icon(Icons.Default.Add, contentDescription = "New")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("New folder") },
                leadingIcon = { Icon(Ic.NewFolder, contentDescription = null) },
                onClick = { open = false; onDialog(BrowserDialog.NewFolder(pane)) },
            )
            DropdownMenuItem(
                text = { Text("New file") },
                leadingIcon = { Icon(Ic.File, contentDescription = null) },
                onClick = { open = false; onDialog(BrowserDialog.NewFile(pane)) },
            )
        }
    }
}
