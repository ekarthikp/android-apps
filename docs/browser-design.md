# BrowserScreen design spec (brief I)

Implements `@Composable fun BrowserScreen(vm: ExplorerViewModel, openDrawer: () -> Unit)` against the
existing `ExplorerViewModel` **without changing it**. Everything below calls only public members that
exist today. House rules from `docs/ARCHITECTURE.md` apply (explicit imports, the three-annotation
`@file:OptIn` line, icons only from the core list or `Ic`, `MaterialTheme.colorScheme` colours,
`LocalExtra.current.accent` for emphasis, plain sentence-case strings).

AppRoot already owns: snackbar, `ProgressDialog`, conflict dialog, `confirmPrompt`, system back
(`vm.back()` unwinds selection, then search, then folder history, then the screen). **BrowserScreen
adds no `BackHandler`.** Dialogs, sheets and menus close themselves on back.

---

## 1. File split and every composable

All non-entry names are `internal` (cross-file) or `private` (same file). Everything internal starts
with `Browser` or another unique prefix so the redeclaration check cannot clash with other modules.
(`TagDot` in MainActivity.kt and the Tools.kt dialogs are public and may be reused.)

### BrowserScreen.kt (layout, bars, chrome)

| Composable / fn | Parameters | Job |
|---|---|---|
| `BrowserScreen` (public) | `vm, openDrawer` | Scaffold, dual-pane decision, owns the one dialog state |
| `private BrowserTopBar` | `vm, pane: Pane, openDrawer, onDialog: (BrowserDialog) -> Unit` | Picks one of the three bars below |
| `private NormalBar` | `vm, pane, openDrawer, onDialog` | Menu, title/subtitle, search, list/grid, overflow |
| `private SelectTopBar` | `vm, pane` | Close, "N selected", select all, invert |
| `private SearchTopBar` | `vm, pane` | Back arrow, BasicTextField, clear |
| `private BrowserOverflow` | `vm, pane, expanded: Boolean, onClose, onDialog` | The overflow `DropdownMenu` |
| `private SearchChips` | `vm, pane, onDialog` | Scope / type / size / date / save chips + 2 dp progress line |
| `private TabStrip` | `vm, dual: Boolean` | Slim tab row |
| `private BrowserPaneBox` | `vm, pane, index: Int, focused: Boolean, outlined: Boolean, onDialog, modifier` | Focus-on-touch wrapper + border, contains breadcrumb + `BrowserPaneContent` |
| `private Breadcrumbs` | `vm, pane, path: String` | Volume label + folders, LazyRow |
| `private SelectActionsBar` | `vm, pane, onDialog` | Bottom bar in selection mode |
| `private PasteBar` | `vm, clip: Clip` | Bottom bar when clipboard set |
| `private NewItemFab` | `pane, onDialog` | FAB + DropdownMenu (New folder / New file) |
| `internal fun browserLocTitle(vm, loc: Loc): String` | | Title that knows volume labels |
| `internal data class Crumb(val label: String, val path: String)` | | |
| `internal fun browserCrumbs(volumes: List<Volume>, path: String): List<Crumb>` | | Pure |

### BrowserList.kt (pane body, list, grid, rows)

| Composable / fn | Parameters | Job |
|---|---|---|
| `internal BrowserPaneContent` | `vm, pane, onDialog` | State machine (section 6) and the keyed list host (section 12) |
| `private BrowserListView` | `vm, pane, items: List<FileItem>, groups: List<RecentGroup>?, locKey: String, saveScroll: Boolean, onDialog` | LazyColumn |
| `private BrowserGridView` | same parameters | LazyVerticalGrid |
| `private BrowserRow` | `vm, pane, item, items, selected: Boolean, selecting: Boolean, swipe: Boolean, subtitle: String?, onDialog` | FileRow + thumb overlay + optional swipe |
| `private BrowserGridCell` | `vm, pane, item, items, selected, selecting, onDialog` | Grid tile |
| `private DateHeader` | `label: String` | Sticky/plain header |
| `private HiddenFooter` | `count: Int` | "N hidden items  Show" |
| `private RestrictedBanner` | `vm` | Android/data banner |
| `internal fun browserTap(vm, pane, item, items)` | | Shared tap rule |
| `internal fun browserLongPress(vm, pane, item, items, anchor)` | | Shared long-press rule |
| `internal class RecentGroup(val label: String, val items: List<FileItem>)` | | |
| `internal fun recentGroups(items: List<FileItem>, now: Long): List<RecentGroup>` | | Pure (java.util only); testable with ktrun |
| `internal fun browserSubtitle(item: FileItem, showParent: Boolean): String?` | | Row subtitle |

### BrowserDialogs.kt (all dialogs and the More sheet)

| Composable / fn | Parameters |
|---|---|
| `internal sealed class BrowserDialog` | see section 2 |
| `internal BrowserDialogHost` | `vm, dialog: BrowserDialog?, setDialog: (BrowserDialog?) -> Unit` |
| `private BrowserMoreSheet` | `vm, pane, items: List<FileItem>, setDialog` |
| `private BrowserDeleteDialog` | `vm, items, onDismiss` |
| `private BrowserCompressDialog` | `initialName: String, onConfirm: (String, CharArray?) -> Unit, onDismiss` |
| `private BrowserSortDialog` | `loc: Loc, onDismiss` |
| `internal fun validateFileName(name: String, taken: Set<String>): String?` | pure |

---

## 2. Remembered state: where it lives

**BrowserScreen** (one host for both panes, because both panes share one top bar and one bottom bar):

```kotlin
var dialog by remember { mutableStateOf<BrowserDialog?>(null) }
val onDialog: (BrowserDialog) -> Unit = { dialog = it }
```

```kotlin
internal sealed class BrowserDialog {
    class Delete(val items: List<FileItem>) : BrowserDialog()
    class Rename(val item: FileItem, val taken: Set<String>) : BrowserDialog()
    class NewFolder(val pane: Pane) : BrowserDialog()
    class NewFile(val pane: Pane) : BrowserDialog()
    class More(val pane: Pane, val items: List<FileItem>) : BrowserDialog()
    class Compress(val pane: Pane, val items: List<FileItem>) : BrowserDialog()
    class Properties(val items: List<FileItem>) : BrowserDialog()
    class Tag(val paths: List<String>) : BrowserDialog()
    class BatchRename(val items: List<FileItem>) : BrowserDialog()
    class QuickLook(val pane: Pane, val item: FileItem, val siblings: List<FileItem>) : BrowserDialog()
    class SaveSearch(val pane: Pane) : BrowserDialog()
    object Sort : BrowserDialog()
}
```

Every dialog that acts on a pane carries the `Pane` reference (Pane identity is stable), so in dual
mode the action lands on the pane the user was touching even if focus changes. Item lists are
**captured when the dialog opens** (`pane.selectedItems`), because most VM calls clear the selection.

Other remembered state:

| State | Where | Notes |
|---|---|---|
| overflow menu open | `NormalBar`: `var menu by remember { mutableStateOf(false) }` | |
| search text | `SearchTopBar`: `var text by remember(pane.id) { mutableStateOf(pane.searchQuery ?: "") }` | onValueChange: `text = it; vm.setQuery(pane, it)` |
| chip dropdowns open | `SearchChips`: three booleans | |
| FAB menu open | `NewItemFab` | |
| range-select anchor | `BrowserPaneContent`: `val anchor = remember(pane.id) { mutableStateOf<String?>(null) }` | last path toggled by tap/long-press |
| list/grid scroll state | inside the `key(...)` block of section 12 | never hoisted above the key |
| breadcrumb LazyListState | `Breadcrumbs` | |
| delete-dialog "permanently" checkbox, trashable count | `BrowserDeleteDialog` | |

---

## 3. Screen structure

```
Scaffold(
  topBar = { Column {
      BrowserTopBar(vm, vm.current, openDrawer, onDialog)          // 64 dp + status bar (TopAppBar insets)
      if (vm.current.searchOpen && selection empty) SearchChips(...) // 48 dp + 2 dp progress line
      TabStrip(vm, dual)                                             // 36 dp, only when shown
  } },
  bottomBar = { when {
      vm.current.selection.isNotEmpty() -> SelectActionsBar(...)    // 64 dp + navigationBarsPadding
      vm.clipboard != null              -> PasteBar(...)            // 56 dp + navigationBarsPadding
  } },
  floatingActionButton = { if (fabVisible) NewItemFab(vm.current, onDialog) },
) { pad ->
  Box(Modifier.fillMaxSize().padding(pad)) {
      if (dual) Row { BrowserPaneBox(left, weight 1) ; VerticalDivider() ; BrowserPaneBox(right, weight 1) }
      else BrowserPaneBox(vm.current, fillMaxSize, outlined = false)
  }
}
BrowserDialogHost(vm, dialog) { dialog = it }
```

- Keep Scaffold's default `contentWindowInsets`. With no bottom bar, `pad.bottom` already includes the
  nav-bar inset; with a bottom bar, the bar's own `navigationBarsPadding()` handles it. AppRoot
  consumes nav-bar insets when the music mini bar is showing; `navigationBarsPadding()` respects that
  consumption, so do not hard-code inset heights anywhere.
- Lazy list/grid `contentPadding = PaddingValues(bottom = if (fabVisible) 88.dp else 8.dp)` so the
  last row is never under the FAB.
- `fabVisible = pane.loc is Loc.Dir && pane.selection.isEmpty() && vm.clipboard == null && !pane.searchOpen && pane.listing?.restricted != true` (pane = `vm.current`).

### Dual-pane decision

```kotlin
val wide = LocalConfiguration.current.screenWidthDp >= 600   // androidx.compose.ui.platform.LocalConfiguration
val wantDual = wide && Store.settings.dualPane
LaunchedEffect(wantDual, vm.panes.size) { if (wantDual) vm.ensureTwoPanes() }
val dual = wantDual && vm.panes.size >= 2 && vm.leftTab != vm.rightTab &&
           vm.leftTab in vm.panes.indices && vm.rightTab in vm.panes.indices
```

Compute this at the top of BrowserScreen: the tab strip (in `topBar`) and the body both need `dual`.
No BoxWithConstraints (it would only be in scope for the body). `screenWidthDp` follows split-screen
window size, which is what we want.

Never call `vm.ensureTwoPanes()` from composition (it writes state); only from the LaunchedEffect.
Until it has run, render single-pane (that is what `dual` above guarantees).

### How two panes share one top bar

- Top bar, search chips, selection bar, paste bar and FAB all act on **`vm.current`** (the focused tab).
- Each `BrowserPaneBox` has its **own** breadcrumb row and list, so both locations are always visible.
- Focus by touch: `BrowserPaneBox` modifier

```kotlin
Modifier.pointerInput(index) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (vm.activePane != index) vm.selectTab(index)
    }
}
```

  It does not consume, so the same touch still scrolls, taps or long-presses inside the pane.
  (`index = vm.panes.indexOf(pane)`; imports: `androidx.compose.foundation.gestures.awaitEachGesture`,
  `awaitFirstDown`, `androidx.compose.ui.input.pointer.pointerInput`, `PointerEventPass`.)
- Outline: `Modifier.border(2.dp, if (focused) accent.copy(alpha = 0.8f) else Color.Transparent)` on
  both panes in dual mode (transparent border keeps both panes the same size, nothing jumps).
- A selection in the unfocused pane is kept and still drawn highlighted; its actions reappear when the
  pane is touched again.

---

## 4. Top bar (BrowserTopBar)

Chooses: `pane.selection.isNotEmpty()` -> `SelectTopBar`; else `pane.searchOpen` -> `SearchTopBar`;
else `NormalBar`. All three are `TopAppBar(..., colors = barColors())`.

### NormalBar
- navigationIcon: `IconButton(onClick = openDrawer) { Icon(Icons.Default.Menu, "Menu") }`.
- title: `Column { Text(browserLocTitle(vm, pane.loc), 19.sp SemiBold, 1 line); Text(subtitle, 12.sp, onBar alpha 0.75) }`
  - subtitle: `listing == null` -> "Loading..."; else `plural(pane.visible.size)` ("1 item" / "N items");
    for Dir append `"  ·  " + formatSize(free) + " free"` only if you already have the volume from
    `vm.volumes` (no IO). Keep it one line.
- actions, in order:
  1. `Icons.Default.Search` "Search" -> `vm.openSearch(pane)`
  2. list/grid toggle: icon `Ic.Grid` when currently list (content description "Grid view"), `Ic.ListView`
     when grid -> `Store.update { it.copy(grid = !it.grid) }`
  3. `Icons.Default.MoreVert` -> overflow. Wrap the IconButton and `BrowserOverflow` in one `Box` so the
     menu anchors to the button.

### browserLocTitle(vm, loc)
- `Loc.Dir`: path equals a `vm.volumes[i].path` -> that volume's `label`; `"/"` -> "Device root";
  else `loc.title`. (Trap: `nameOf("/storage/emulated/0")` is `"0"`.)
- others: `loc.title`.

### BrowserOverflow items (DropdownMenuItem with leadingIcon), in this order
| Label | Shown when | Action |
|---|---|---|
| Sort... | always | `onDialog(BrowserDialog.Sort)` |
| Show hidden files (trailing `Checkbox(checked, onCheckedChange = null)`) | always | `Store.update { it.copy(showHidden = !it.showHidden) }` |
| New tab | always | `vm.newTab(pane.loc)` (opens the same place; most useful for copying between tabs) |
| Refresh | always | `vm.reload(pane)` |
| Select all | `pane.visible.isNotEmpty()` | `vm.selectAll(pane)` |
| Add to favourites / Remove from favourites | Dir | `Store.toggleBookmark(path)` (label from `Store.isBookmarked(path)`) |
| Folder properties | Dir | `scope.launch { val it = withContext(Dispatchers.IO) { try { Fs.itemOf(path) } catch (t: Throwable) { null } }; if (it == null) vm.say("Can't read this folder") else onDialog(BrowserDialog.Properties(listOf(it))) }` |
| Storage map of this folder | Dir | `vm.go(Dest.Analyzer(path))` |
| Terminal here | Dir | `vm.go(Dest.Terminal(path))` |
| Go home | always | `vm.home()` |

Every item first closes the menu.

Icons: Sort `Ic.Sort`, hidden `Ic.Eye`, tab `Ic.Tab`, refresh `Icons.Default.Refresh`, select all
`Ic.SelectAll`, favourite `Icons.Default.Star` / `Icons.Default.FavoriteBorder`, properties
`Icons.Default.Info`, map `Ic.Chart`, terminal `Ic.Terminal`, home `Icons.Default.Home`.

### SelectTopBar
- navigationIcon: `Icons.Default.Close` "Clear selection" -> `vm.clearSelection(pane)`.
- title: "N selected"; subtitle: `formatSize(sum of size of non-folder selected items)` plus
  `"  ·  M folders"` when folders are selected (no recursive sizing here).
- actions: `Ic.SelectAll` "Select all" -> `vm.selectAll(pane)`; `Ic.Swap` "Invert selection" ->
  `vm.invertSelection(pane)`.

### SearchTopBar
- navigationIcon: `Icons.AutoMirrored.Filled.ArrowBack` "Close search" -> `vm.closeSearch(pane)`.
- title: `BasicTextField(value = text, onValueChange = { text = it; vm.setQuery(pane, it) }, singleLine = true,
  textStyle = TextStyle(color = LocalExtra.current.onBar, fontSize = 18.sp), cursorBrush = SolidColor(onBar),
  keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
  keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
  modifier = Modifier.fillMaxWidth().focusRequester(fr),
  decorationBox = { inner -> Box { if (text.isEmpty()) Text(placeholder, color = onBar.copy(alpha = 0.6f)); inner() } })`
  - placeholder: everywhere -> "Search all storage"; Dir -> "Search in " + title; else "Filter " + title.
  - `LaunchedEffect(pane.id) { try { fr.requestFocus() } catch (t: Throwable) { } }`
  - Use BasicTextField, not TextField: no colour-parameter guessing, fits a 64 dp bar.
- actions: when `text.isNotEmpty()`, `Icons.Default.Clear` "Clear" -> `text = ""; vm.setQuery(pane, "")`.

---

## 5. Search chips (SearchChips)

`Column { Row(Modifier.fillMaxWidth().height(48.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), spacedBy(8.dp), CenterVertically) { ... }; progress line }`
on `MaterialTheme.colorScheme.surface` background.

1. `FilterChip(selected = !pane.searchEverywhere, label = "This folder" (Dir) / "This view" (others))` -> `vm.setSearchEverywhere(pane, false)`
2. `FilterChip(selected = pane.searchEverywhere, label = "Everywhere")` -> `vm.setSearchEverywhere(pane, true)`
3. Type: `Box { FilterChip(selected = pane.filterKind != null, label = pane.filterKind?.label ?: "Any type", trailingIcon = ArrowDropDown 18 dp); DropdownMenu { "Any type" + FileKind.entries.filter { it != FileKind.OTHER } } }`
   -> `vm.setFilters(pane, kind, pane.filterMinSize, pane.filterDays)`
4. Size: labels/values `"Any size" 0`, `"Over 1 MB" 1_048_576L`, `"Over 10 MB" 10_485_760L`,
   `"Over 100 MB" 104_857_600L`, `"Over 1 GB" 1_073_741_824L` -> `vm.setFilters(pane, pane.filterKind, v, pane.filterDays)`
5. Date: `"Any time" 0`, `"Today" 1`, `"Last 7 days" 7`, `"Last 30 days" 30`, `"Last year" 365`
   -> `vm.setFilters(pane, pane.filterKind, pane.filterMinSize, d)`. ("Today" = last 24 h; that is what
   the VM's day filter does. Acceptable.)
6. `AssistChip(onClick = { onDialog(BrowserDialog.SaveSearch(pane)) }, label = { Text("Save search") }, leadingIcon = Ic.Save, enabled = pane.filtering)`

Progress: `if (pane.searching) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp)) else Spacer(Modifier.height(2.dp))`
(the indeterminate overload takes no `progress`; the spacer stops the list jumping).

SaveSearch dialog: `TextInputDialog(title = "Save search", label = "Name", initial = pane.searchQuery?.trim() ?: "", confirmLabel = "Save", validate = { if (it.contains('\n')) "One line only" else null }, onConfirm = { vm.saveSearch(pane, it); dismiss })`.

---

## 6. Tab strip (TabStrip)

- Shown when `vm.panes.size > (if (dual) 2 else 1)`.
- `Surface(color = surfaceContainer) { Row(height 36.dp) { LazyRow(weight 1) { itemsIndexed(vm.panes, key = { _, p -> p.id }) { i, p -> TabChip } }; IconButton("+" Icons.Default.Add, 36 dp) -> vm.newTab(vm.current.loc) } }`
- TabChip: `Row(Modifier.clip(RoundedCornerShape(10.dp)).background(if (i == vm.activePane) accent.copy(alpha = 0.18f) else Color.Transparent).clickable { vm.selectTab(i) }.padding(start = 12.dp, end = 4.dp).height(30.dp))`:
  `Text(browserLocTitle(vm, p.loc), 13.sp, maxLines 1, widthIn(max = 140.dp), ellipsis)` and a 24 dp close
  `Icons.Default.Close` (16 dp glyph) -> `vm.closeTab(i)`. In dual mode tabs on screen (`i == leftTab || i == rightTab`)
  get a 2 dp accent underline. Hide the close button when `vm.panes.size <= (if (dual) 2 else 1)`.
- Scroll the active tab into view: `LaunchedEffect(vm.activePane) { state.animateScrollToItem(vm.activePane) }`.

---

## 7. Breadcrumbs (per pane, Dir only)

`browserCrumbs(volumes, path)`:
- Root = the longest `v.path` in `volumes` with `path == v.path || path.startsWith(v.path + "/")`;
  first crumb `Crumb(v.label, v.path)`. No match -> first crumb `Crumb("Device root", "/")`.
- Then one crumb per remaining path segment, path built with `joinPath`.

UI: `LazyRow(state, Modifier.fillMaxWidth().height(40.dp), contentPadding = PaddingValues(horizontal = 8.dp), verticalAlignment = CenterVertically)`,
`itemsIndexed(crumbs, key = { _, c -> c.path })`: chevron `Icons.AutoMirrored.Filled.KeyboardArrowRight` (16 dp,
onSurfaceVariant) before every crumb but the first; crumb text 13.sp, last crumb SemiBold in `accent`,
others onSurfaceVariant, each `clip(RoundedCornerShape(8.dp)).clickable { if (c.path != path) vm.enterPath(pane, c.path) }.padding(horizontal = 8.dp, vertical = 6.dp)`.
Scroll to end: `LaunchedEffect(path) { if (crumbs.isNotEmpty()) state.scrollToItem(crumbs.lastIndex) }`
(LazyRow `scrollToItem` works before the first layout; a `ScrollState.maxValue` approach does not).
Below it a `HorizontalDivider(color = outlineVariant.copy(alpha = 0.5f))`.

---

## 8. Pane body state machine (BrowserPaneContent)

```
Column(fillMaxSize) {
  val listing = pane.listing
  if (listing != null && pane.loading) LinearProgressIndicator(fillMaxWidth().height(2.dp))   // refresh
  if (listing?.restricted == true) RestrictedBanner(vm)
  when {
    listing == null                                -> Box(fillMaxSize, Center) { CircularProgressIndicator() }
    listing.error != null && listing.items.isEmpty() && !pane.filtering
                                                   -> error block
    items.isEmpty() && pane.filtering              -> if (pane.searching) EmptyState(Icons.Default.Search, "Searching...")
                                                      else EmptyState(Icons.Default.Search, "No matches", "Try another word or remove a filter")
    items.isEmpty() && pane.hiddenCount > 0        -> EmptyState(Ic.EyeOff, "Only hidden items here") + HiddenFooter
    items.isEmpty()                                -> EmptyState by loc: Dir "This folder is empty" (Ic.FolderOpen);
                                                      Cat "Nothing here yet"; Tagged "No files with this tag"
                                                      (hint "Long-press a file, then More > Tag"); Smart "No matches"
    else                                           -> keyed list host (section 12)
  }
}
```

- `items = remember(pane.visible) { pane.visible.distinctBy { it.path } }` (duplicate keys crash a Lazy list;
  MediaStore and multi-root searches can return the same path twice).
- Error block: `EmptyState(Icons.Default.Warning, "Can't open this folder", listing.error)` followed by a
  centred `TextButton("Try again") { vm.reload(pane) }` (put both in a Column; EmptyState fills, so give
  it `Modifier.weight(1f)`).
- RestrictedBanner: Card (shape 16 dp, `surfaceContainerHigh`), padding 12 dp, Row: `Icons.Default.Lock`
  in accent, Column: "Android hides this folder" (SemiBold 14.sp) and "Android 11 and later keep app
  folders private from file managers. Unicorn can show them with Shizuku or root." (12.sp
  onSurfaceVariant), `TextButton("Set up access") { vm.go(Dest.Settings) }`. Sits above the list, outside it.
- HiddenFooter (last list item / full-span grid item, only when `!pane.filtering && pane.hiddenCount > 0`):
  centred Row: "N hidden items" (13.sp onSurfaceVariant) + `TextButton("Show") { Store.update { it.copy(showHidden = true) } }`.
  Use "1 hidden item" for one.

---

## 9. The list and the grid

### Common
- `val sel = pane.selection` read once per list; pass `selected = item.path in sel`, `selecting = sel.isNotEmpty()`.
- `showParent = pane.filtering || pane.loc !is Loc.Dir`.
- `browserSubtitle(item, showParent)`: `null` when `!showParent` (FileRow default); else
  `(if (item.isDir) "" else formatSize(item.size) + "  ·  ") + shortParent` where `shortParent` replaces a
  volume path prefix with nothing, e.g. `"Download/Telegram"`.
- `groups = if (!pane.filtering && pane.loc == Loc.Cat(Category.RECENT)) remember(items) { recentGroups(items, System.currentTimeMillis()) } else null`.

### Tap / long-press rules (`browserTap`, `browserLongPress`)
| Gesture | No selection | Selection active |
|---|---|---|
| Tap row / grid cell | folder: `vm.enterPath(pane, item.path)`; file: `vm.open(item, items)` | `vm.toggleSelect(pane, item.path)`; anchor = path |
| Long-press row / cell | haptic `LongPress`; `vm.toggleSelect(pane, item.path)`; anchor = path | range: for every item between anchor and this one (indexes in `items`) whose path is not selected, `vm.toggleSelect`; anchor = path. If no anchor or anchor not in `items`, plain toggle |
| Tap thumbnail (list mode) | `onDialog(QuickLook(pane, item, items))` | acts like row tap (overlay is not present) |
| Swipe right (list mode) | share (section 10) | disabled |
| Swipe left (list mode) | delete (section 10) | disabled |

Folders are always entered with `vm.enterPath(pane, ...)`, never `vm.open` (that uses `vm.current`, which
is wrong in dual mode, and pushes a different back entry).

QuickLook: `QuickLookSheet(item, onDismiss = close, onOpen = { close; browserTap-without-selection(vm, pane, item, siblings) })`.

### BrowserListView (LazyColumn)
```
LazyColumn(state, Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = ...)) {
  if (groups != null) for (g in groups) {
      stickyHeader(key = "h:" + g.label, contentType = "header") { DateHeader(g.label) }
      items(g.items, key = { it.path }, contentType = { "file" }) { BrowserRow(...) }
  } else items(items, key = { it.path }, contentType = { "file" }) { BrowserRow(...) }
  if (!pane.filtering && pane.hiddenCount > 0) item(key = "footer:hidden", contentType = "footer") { HiddenFooter(...) }
}
```
DateHeader: `Text(label, 13.sp SemiBold, color = accent, modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(horizontal = 16.dp, vertical = 8.dp))` (opaque background is required or rows show through the stuck header).

### BrowserRow
```
val row = @Composable {
  Box {
    FileRow(item, subtitle = subtitle, selected = selected,
            onClick = { browserTap(...) }, onLongClick = { browserLongPress(...) })
    if (!selecting) Box(Modifier.align(Alignment.CenterStart).padding(start = 14.dp).size(42.dp)
        .clip(RoundedCornerShape(11.dp))
        .combinedClickable(onClick = { onDialog(QuickLook(...)) }, onLongClick = { browserLongPress(...) }))
  }
}
if (swipe) BrowserSwipe(...) { row() } else row()
```
The transparent 42 dp overlay sits exactly on FileRow's thumbnail (FileRow pads 14 dp horizontally and
draws a 42 dp thumb). This keeps FileRow untouched and gives the icon its own tap target.

`swipe = Store.settings.swipeActions && !Store.settings.grid` (grid has no swipe). The swipe wrapper is
**always present when `swipe` is true**; selection mode disables it through the enable flags (not by
removing the wrapper, which would change the tree mid-gesture). See section 10.

### BrowserGridView (LazyVerticalGrid)
```
LazyVerticalGrid(columns = GridCells.Adaptive(minSize = 104.dp), state = gridState, modifier = fillMaxSize,
                 contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp, bottom = ...)) {
  if (groups != null) for (g in groups) {
     item(key = "h:" + g.label, span = { GridItemSpan(maxLineSpan) }, contentType = "header") { DateHeader(g.label) }
     items(g.items, key = { it.path }, contentType = { "file" }) { BrowserGridCell(...) }
  } else items(items, key = { it.path }, contentType = { "file" }) { BrowserGridCell(...) }
  footer: item(key = "footer:hidden", span = { GridItemSpan(maxLineSpan) }) { HiddenFooter(...) }
}
```
**Sticky headers and the grid coexist by not being sticky in the grid**: grid headers are plain full-span
items. Do not call `stickyHeader` on `LazyGridScope` (not confirmed to exist in Compose 1.9).

BrowserGridCell: `Column(Modifier.padding(4.dp).clip(RoundedCornerShape(14.dp)).background(if (selected) primary.copy(alpha = 0.16f) else Color.Transparent).combinedClickable(onClick, onLongClick).padding(6.dp), CenterHorizontally) {`
`Box { FileThumb(item, 84.dp); if (selected) check overlay (84 dp, primary 0.85, Icons.Default.Check); tag -> TagDot(tag, 10) aligned TopEnd }`,
`Spacer(6.dp)`, `Text(item.name, 12.sp, maxLines = 2, ellipsis, textAlign = Center, alpha 0.55 when hidden)`,
`Text(if (item.isDir) "" else formatSize(item.size), 11.sp, onSurfaceVariant)` (skip when empty) `}`.
Grid has no separate thumbnail target (the cell is the thumbnail); Quick look is in the More sheet.

---

## 10. Swipe actions (list mode, `BrowserSwipe`)

```kotlin
val state = rememberSwipeToDismissBoxState(
    confirmValueChange = { it != SwipeToDismissBoxValue.Settled },
    positionalThreshold = { total -> total * 0.4f },
)
LaunchedEffect(state.currentValue) {
    when (state.currentValue) {
        SwipeToDismissBoxValue.StartToEnd -> { vm.share(listOf(item), false); state.reset() }
        SwipeToDismissBoxValue.EndToStart -> { onSwipeDelete(item); state.reset() }
        SwipeToDismissBoxValue.Settled -> {}
    }
}
SwipeToDismissBox(
    state = state,
    backgroundContent = { SwipeBackground(state.dismissDirection) },
    enableDismissFromStartToEnd = !selecting && !item.isDir && !item.viaShell,
    enableDismissFromEndToStart = !selecting,
) { content() }
```
- `onSwipeDelete(item)`: `if (vm.trashableCount(listOf(item)) == 1) vm.delete(listOf(item), permanent = false)`
  (the VM's snackbar offers Undo) `else onDialog(BrowserDialog.Delete(listOf(item)))` (permanent delete
  always asks). `trashableCount` for one item is cheap enough to call on the main thread here.
- Act after settle (in the LaunchedEffect), not inside `confirmValueChange`: in M3 1.2/1.3
  `confirmValueChange` can fire while the finger is still dragging and more than once.
- Always `state.reset()` (suspend, snaps back). If the delete succeeds the reload removes the row anyway;
  if it fails or another op is running, the row comes back instead of leaving a blank gap.
- Threshold 40 % of the row width; the default (56 dp) deletes on a lazy flick.
- SwipeBackground: `Row(fillMaxSize.background(color).padding(horizontal = 24.dp), verticalAlignment = CenterVertically)`
  - StartToEnd: `primaryContainer`, `Icons.Default.Share` + "Share", aligned start.
  - EndToStart: `errorContainer`, "To bin" (or "Delete" when the bin is off) + `Icons.Default.Delete`, aligned end (`Arrangement.End`).
  - Settled: `Color.Transparent`, no content.
  FileRow's opaque `background` hides this when not swiping.
- Do **not** pass `gesturesEnabled` (not sure it exists in the M3 1.3 signature); the two enable flags
  are enough.

### Gesture rules (who wins)
1. Vertical drag: the LazyColumn (touch slop decides; SwipeToDismissBox is horizontal only).
2. Horizontal drag on a row: SwipeToDismissBox when swipe is enabled. The drawer cannot steal it:
   AppRoot turns drawer gestures off on the browser whenever `swipeActions` is on (menu button only).
3. With `swipeActions` off: no row swipe; the drawer can be dragged open.
4. Long-press: `combinedClickable` inside FileRow fires on hold without movement; once the finger moves
   past slop the swipe/scroll takes the gesture and the long-press is cancelled. Do not add another
   pointerInput on rows.
5. Thumbnail overlay: tap = Quick look, long-press = same as row long-press. It is not inside any extra
   draggable, so swipe still starts from it (the SwipeToDismissBox is its ancestor).
6. Dual-pane focus watcher uses `PointerEventPass.Initial` without consuming, so it never blocks any of the above.
7. Horizontal scrollers (breadcrumb, tabs, chips) live outside the swipeable list.

---

## 11. Bottom bars and FAB

### SelectActionsBar
`Surface(color = surfaceContainerHigh, tonalElevation = 3.dp) { Row(Modifier.fillMaxWidth().navigationBarsPadding().height(64.dp)) { 5 x BarAction(weight 1) } }`
BarAction = `Column(Modifier.weight(1f).fillMaxHeight().clickable(enabled).padding(top = 8.dp), CenterHorizontally) { Icon(24 dp); Text(label, 11.sp) }`, alpha 0.38 when disabled.

| Label | Icon | Enabled | Action |
|---|---|---|---|
| Copy | `Ic.Copy` | always | `vm.copySelection(pane, cut = false)` |
| Cut | `Ic.Cut` | always | `vm.copySelection(pane, cut = true)` |
| Delete | `Icons.Default.Delete` | always | `onDialog(Delete(pane.selectedItems))` |
| Rename | `Icons.Default.Edit` | exactly 1 selected | `onDialog(Rename(item, taken))` |
| More | `Icons.Default.MoreVert` | always | `onDialog(More(pane, pane.selectedItems))` |

`taken` = `pane.listing?.items` names (all, including hidden) minus nothing; the validator ignores the
item's own name. Rename dialog: `TextInputDialog(title = "Rename", initial = item.name, label = "Name", confirmLabel = "Rename", validate = { if (it == item.name) null else validateFileName(it, taken) }, onConfirm = { vm.rename(item, it) })`.

### PasteBar
`Surface(surfaceContainerHigh) { Row(navigationBarsPadding().height(56.dp).padding(horizontal = 16.dp), CenterVertically) { Icon(Ic.Paste, accent); Text(plural(clip.items.size) + if (clip.cut) " to move" else " to copy", weight 1); TextButton("Cancel") { vm.clearClipboard() }; Button(enabled = vm.current.loc is Loc.Dir, onClick = { vm.paste(vm.current) }) { Text("Paste here") } } }`
"1 item to copy", "3 items to move".

### NewItemFab
`Box { FloatingActionButton(onClick = { open = true }, containerColor = accent) { Icon(Icons.Default.Add, "New") }; DropdownMenu(open) { "New folder" (Ic.NewFolder) -> onDialog(NewFolder(pane)); "New file" (Ic.File) -> onDialog(NewFile(pane)) } }`
Dialogs: `TextInputDialog(title = "New folder", label = "Name", confirmLabel = "Create", validate = { validateFileName(it, taken(pane)) }, onConfirm = { vm.mkdir(pane, it) })`; same for file with `vm.newFile(pane, it)`.

`validateFileName(name, taken)` (operate on `name.trim()`; blank returns null because TextInputDialog already disables OK):
- contains `'/'` or `'\u0000'` -> "A name can't contain /"
- `"."` or `".."` -> "That name isn't allowed"
- UTF-8 byte length > 255 -> "That name is too long"
- `taken.any { it.equals(name, ignoreCase = true) }` -> "Something with this name is already here"
  (shared storage is case-insensitive).

---

## 12. Scroll position (the keyed list host)

Inside `BrowserPaneContent`, only in the `else` branch (listing has arrived and items are non-empty):

```kotlin
val locKey = pane.loc.key                      // capture NOW; pane.loc will already be new in onDispose
val grid = Store.settings.grid
val saving = !pane.filtering                   // search results never save/restore
key(pane.id, locKey, grid, saving) {
    val saved = if (saving) pane.scroll[locKey] else null
    if (grid) {
        val st = rememberLazyGridState(saved?.first ?: 0, saved?.second ?: 0)
        if (saving) DisposableEffect(Unit) { onDispose { vm.saveScroll(pane, locKey, st.firstVisibleItemIndex, st.firstVisibleItemScrollOffset) } }
        BrowserGridView(...state = st)
    } else {
        val st = rememberLazyListState(saved?.first ?: 0, saved?.second ?: 0)
        if (saving) DisposableEffect(Unit) { onDispose { vm.saveScroll(pane, locKey, st.firstVisibleItemIndex, st.firstVisibleItemScrollOffset) } }
        BrowserListView(...state = st)
    }
}
```

Why this works with the VM as written:
- `setLoc` sets `listing = null` in the same snapshot as the new `loc`, so the old list leaves
  composition (onDispose saves under the **old** captured key) and the spinner shows; the new list is
  composed only when its listing arrives, so `initialFirstVisibleItemIndex` is applied to real items.
- `vm.enter` removes the target's saved scroll (forward navigation starts at the top); `vm.back()` keeps
  it (going back restores). Breadcrumb taps use `enterPath`, so they start at the top. That is intended.
- Leaving the browser for a viewer disposes BrowserScreen (AppRoot's `key(d)`), which saves; on return
  `reloadAll(silent = true)` keeps `listing` non-null, so the list composes at once with the saved spot.
- Silent reloads replace `listing` but the key does not change, so the state survives and keyed items
  keep their place.
- Switching list/grid changes the key: the old state saves, the new one restores the same index (header
  items in Timeline make it approximate; acceptable, the state clamps out-of-range indexes).
- Restricted banner and refresh line are **outside** the lazy list so they never shift saved indexes.

---

## 13. More sheet (BrowserMoreSheet)

`ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true))`
content: `Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) { header "N selected" (SectionTitle style); rows...; Spacer(Modifier.navigationBarsPadding().height(8.dp)) }`.
Rows are `ListItem(headlineContent, leadingContent = Icon, modifier = clickable)` (ListItem exists in M3 1.3).
Each row first closes the sheet (`setDialog(null)` or `setDialog(next dialog)`), then acts.

Let `one = items.singleOrNull()`, `file = one?.takeIf { !it.isDir }`, `files = items.filter { !it.isDir }`,
`other = vm.otherPane(pane)?.takeIf { it.loc is Loc.Dir }`.

| Row | Shown when | Action |
|---|---|---|
| Quick look (`Icons.Default.Info`) | `one != null` | `QuickLook(pane, one, pane.visible)` |
| Share (`Icons.Default.Share`) | `files.isNotEmpty()` | `vm.share(items, false)` |
| Share without location | any `kind == IMAGE` | `vm.share(items, true)` |
| Compress to zip (`Ic.Archive`) | always | `Compress(pane, items)` |
| Extract here (`Ic.Archive`) | `file != null && Archives.isArchive(file.name)` | `vm.extract(file, false)` |
| Extract to a folder (`Ic.FolderOpen`) | same | `vm.extract(file, true)` |
| Properties (`Icons.Default.Info`) | always | `Properties(items)` |
| Tag (`Ic.Tag`) | always | `Tag(items.map { it.path })` |
| Add to favourites / Remove from favourites (`Icons.Default.Star`) | `one?.isDir == true` | `Store.toggleBookmark(one.path)` |
| Hide (`Ic.EyeOff`) | any not hidden | `vm.toggleHidden(items.filter { !it.isHidden })` |
| Unhide (`Ic.Eye`) | any hidden | `vm.toggleHidden(items.filter { it.isHidden })` |
| Open with (`Icons.AutoMirrored.Filled.ExitToApp`) | `file != null` | `vm.openAs(file, "with")` |
| Open as text (`Ic.Doc`) | `file != null` | `vm.openAs(file, "text")` |
| Open as hex (`Ic.Hex`) | `file != null` | `vm.openAs(file, "hex")` |
| Open as web page (`Ic.File`) | `file != null` | `vm.openAs(file, "web")` |
| Ask Gemma about this (`Ic.Sparkle`) | `file != null` | `vm.openAs(file, "ai")` |
| Batch rename (`Icons.Default.Edit`) | `items.size >= 2` | `BatchRename(items)` |
| Copy to "<other title>" (`Ic.Copy`) | `other != null` | `vm.sendToOtherPane(pane, move = false)` |
| Move to "<other title>" (`Ic.Cut`) | `other != null` | `vm.sendToOtherPane(pane, move = true)` |
| Move to vault (`Icons.Default.Lock`) | `files.isNotEmpty()` | `vm.moveToVault(items)` |
| Show in folder (`Ic.FolderOpen`) | `one != null && one.parent != pane.loc.dirPath` | `vm.enterPath(pane, one.parent)` |

Hide/Unhide are split so a mixed selection never flips visible files to hidden and hidden ones back.
`sendToOtherPane` reads `pane.selectedItems` at call time, so call it **before** anything clears the
selection (closing the sheet does not clear it).

Dialog host branches:
- `Compress` -> `BrowserCompressDialog(initialName = one?.let { splitName(it.name).first } ?: (pane.loc.title.ifBlank { "Archive" }), onConfirm = { n, pw -> vm.compress(pane, items, n, pw) })`.
  AlertDialog: OutlinedTextField "Name" (suffix text ".zip" shown via `suffix = { Text(".zip") }`), a
  Row `Checkbox` "Protect with a password", when checked an OutlinedTextField with
  `PasswordVisualTransformation()` and a hint "AES-256. Without the password the files can't be opened."
  Confirm enabled when name valid (`validateFileName(name, emptySet())` is null and not blank) and, if
  checked, password not empty. Pass `password.toCharArray()` or null.
- `Properties` -> `PropertiesDialog(items, onDismiss)`.
- `Tag` -> `TagPickerDialog(paths, onDismiss)`.
- `BatchRename` -> `BatchRenameDialog(items, onDismiss, onApply = { pairs -> dismiss; vm.batchRename(pairs) })`.
- `QuickLook` -> `QuickLookSheet(item, onDismiss, onOpen)`.

---

## 14. Delete confirmation (BrowserDeleteDialog)

```kotlin
val trashable by produceState<Int?>(null, items) { value = withContext(Dispatchers.IO) { vm.trashableCount(items) } }
var permanent by remember { mutableStateOf(false) }
```
`n = items.size`, `what = if (n == 1) "“" + items[0].name + "”" else "$n items"`,
folder note: `" and everything inside"` when any item is a folder.

| Case | Title | Text | Checkbox | Confirm |
|---|---|---|---|---|
| `trashable == null` | "Delete $what?" | "Checking..." | no | disabled |
| `t == n` | "Delete $what?" | "Moves $what to the recycle bin. You can restore from there for 30 days." | "Delete permanently" | "Delete" (error colour when checked: "Delete permanently") |
| `0 < t < n` | "Delete $n items?" | "$t go to the recycle bin for 30 days. ${n - t} can't go there and will be deleted permanently." | "Delete all permanently" | "Delete" |
| `t == 0` | "Delete $what permanently?" | "This can't be undone." + (if `!Store.settings.useTrash`: " The recycle bin is off in Settings." else " These are in a place the recycle bin can't reach.") | no | "Delete permanently" (error colour) |

Confirm: `vm.delete(items, permanent = permanent || trashable == 0); dismiss`. (`30` comes from `Trash.KEEP_DAYS`.)

---

## 15. Sort dialog (BrowserSortDialog)

AlertDialog, changes apply immediately through `Store.update`, single button "Done".
- "Sort by": one Row per `SortBy.entries` with `RadioButton(selected = s.sortBy == it, onClick = null)`, row
  `selectable(selected, onClick = { Store.update { st -> st.copy(sortBy = it) } })`.
- "Order": two radio rows, labels depend on `sortBy`: NAME "A to Z" / "Z to A"; SIZE "Smallest first" /
  "Largest first"; DATE "Oldest first" / "Newest first"; TYPE "A to Z" / "Z to A". -> `sortAsc = true/false`.
- Row with `Switch` "Folders first" -> `foldersFirst`.
- When `loc == Loc.Cat(Category.RECENT)` or `Loc.Cat(Category.LARGE)`: a 12.sp note "Timeline and Large
  files keep their own order." (the VM ignores sort there).

---

## 16. recentGroups (pure, BrowserList.kt)

Input is already newest first. Boundaries from `java.util.Calendar.getInstance()` at `now`:
`today0` = midnight today; `yesterday0 = today0 - 1 day`; `week0` = midnight of `firstDayOfWeek` of
this week; `month0` = midnight of day 1 of this month.
Label per item, checked in this order: `modified <= 0` -> "Unknown date"; `>= today0` "Today";
`>= yesterday0` "Yesterday"; `>= week0` "Earlier this week"; `>= month0` "Earlier this month"; else
month name: `SimpleDateFormat("LLLL", Locale.getDefault())` when the same year, `"LLLL yyyy"` otherwise,
first letter uppercased. Group consecutive items with the same label; if a label repeats
non-consecutively (clock-skewed files), merge into the first group so header keys stay unique.
Future-dated files (`> now`) count as "Today". Test with `tools/ktrun.sh` (it has no android imports).

---

## 17. Bar heights and insets (summary)

| Element | Height | Insets |
|---|---|---|
| TopAppBar (all three modes) | 64 dp | its own default `windowInsets` (status bar) |
| Search chips + progress | 48 + 2 dp | none |
| Tab strip | 36 dp | none |
| Breadcrumb (per pane) | 40 dp + 1 dp divider | none |
| Selection bar | 64 dp | `navigationBarsPadding()` on the Row inside the Surface |
| Paste bar | 56 dp | same |
| FAB | standard 56 dp | Scaffold places it above the bottom bar / nav bar |
| List bottom padding | 88 dp with FAB, else 8 dp | Scaffold `pad` already covers nav bar |
| More sheet | wraps | ends with `Spacer(Modifier.navigationBarsPadding())` |

The snackbar is drawn by AppRoot at 76 dp above the nav bar, which clears both bottom bars.

---

## 18. Traps (Compose 1.9 / Material 3 1.3 and this VM)

1. **stickyHeader**: in foundation 1.9 the no-index overload is `DeprecationLevel.HIDDEN`; the live
   one is `stickyHeader(key, contentType, content: LazyItemScope.(Int) -> Unit)`. Write
   `stickyHeader(key = ..., contentType = "header") { DateHeader(label) }` (implicit `it`) or `{ _ -> ... }`.
   The file-level `ExperimentalFoundationApi` opt-in covers it either way. No stickyHeader on grids.
2. **SwipeToDismissBox** (M3 1.3): `rememberSwipeToDismissBoxState(initialValue, confirmValueChange, positionalThreshold)`;
   `SwipeToDismissBox(state, backgroundContent, modifier, enableDismissFromStartToEnd, enableDismissFromEndToStart, content)`.
   Values are `SwipeToDismissBoxValue.StartToEnd / EndToStart / Settled`; `state.dismissDirection`,
   `state.currentValue`, `suspend state.reset()`. Act in `LaunchedEffect(state.currentValue)`, not in
   `confirmValueChange`. Do not use `gesturesEnabled` or the newer `onDismiss` parameter (M3 1.4).
3. **combinedClickable inside the swipe box** works; do not add `pointerInput` detectors on rows, and do
   not remove/add the SwipeToDismissBox wrapper when selection starts (use the enable flags).
4. **LazyListState restore**: `rememberLazyListState(initialFirstVisibleItemIndex, initialFirstVisibleItemScrollOffset)`
   reads its arguments only once. The list must be composed only after the listing for this loc is
   there, inside `key(pane.id, loc.key, grid, saving)`. Capture `locKey` in a local before the key;
   `pane.loc` is already the new one when `onDispose` runs.
5. **Duplicate keys crash** LazyColumn/LazyVerticalGrid: `distinctBy { it.path }` the items. Header keys
   are `"h:" + label`, the footer is `"footer:hidden"`; file paths start with `/`, so no clash.
6. `ensureTwoPanes()` writes state: call it from `LaunchedEffect`, never in composition. Guard
   `vm.panes[vm.leftTab]`/`[vm.rightTab]` with the `dual` condition (indexes can be briefly stale after
   `closeTab`).
7. Folder taps use `vm.enterPath(pane, ...)`, not `vm.open` (which targets `vm.current`).
8. `vm.copySelection`, `delete`, `rename`, `toggleHidden`, `compress`, `extract`, `moveToVault`,
   `batchRename` clear selections: capture `pane.selectedItems` into the dialog when it opens.
9. `trashableCount` touches `Trash.canTrash`; for a list in the delete dialog call it in `produceState`
   on `Dispatchers.IO`.
10. `LinearProgressIndicator()` (indeterminate) has no `progress`; the determinate one needs
    `progress = { f }` (lambda). `CircularProgressIndicator()` likewise.
11. `VerticalDivider`, `HorizontalDivider`, `ListItem`, `FilterChip`, `AssistChip`,
    `ModalBottomSheet(onDismissRequest, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true))`
    exist in M3 1.3. Do not pass `windowInsets` / `contentWindowInsets` to ModalBottomSheet (the name
    changed between versions); pad the content with `navigationBarsPadding()` instead.
12. Do not use `PullToRefreshBox` (only in 1.3.0+, API churned); Refresh is in the overflow.
13. `Modifier.weight` only inside Row/Column scope; `Modifier.align` only inside Box/Row/Column scope:
    the thumbnail overlay must be a direct child of a `Box`.
14. `FilterChip` needs `selected`, `onClick`, `label`; `trailingIcon` is a composable lambda.
    `DropdownMenu(expanded, onDismissRequest)` must sit in a `Box` with its anchor.
15. Haptics: `LocalHapticFeedback.current.performHapticFeedback(HapticFeedbackType.LongPress)`
    (`androidx.compose.ui.hapticfeedback.HapticFeedbackType`, `androidx.compose.ui.platform.LocalHapticFeedback`).
16. FocusRequester: request focus only from `LaunchedEffect`, wrapped in `try/catch`.
17. `Store.update` and `vm.*` from click handlers only (main thread). `Fs.itemOf` (folder properties)
    off the main thread.
18. `Icons.Default.Info`, `Edit`, `Delete`, `Share`, `Close`, `Clear`, `Add`, `MoreVert`, `Menu`, `Search`,
    `Refresh`, `Home`, `Star`, `FavoriteBorder`, `Lock`, `Warning`, `Check`, `ArrowDropDown` are in core;
    everything else from `Ic` (Grid, ListView, Sort, Eye, EyeOff, Tab, SelectAll, Swap, Copy, Cut, Paste,
    Archive, FolderOpen, NewFolder, File, Doc, Hex, Sparkle, Tag, Chart, Terminal, Save). Nothing else.
19. The check tool flags scope members as missing imports; add `// check:allow` lines only for genuine
    receiver members (e.g. `maxLineSpan` inside `GridItemSpan` lambdas, `animateItem` if used).
20. Back: no BackHandler here. If you add one for a menu you will break AppRoot's unwind order.
