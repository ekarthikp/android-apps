package com.karthik.unicorn

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What a browser pane is showing. */
sealed class Loc {
    data class Dir(val path: String) : Loc()
    data class Cat(val cat: Category) : Loc()
    data class Tagged(val tag: Int) : Loc()
    data class Smart(val search: SavedSearch) : Loc()

    val key: String
        get() = when (this) {
            is Dir -> "d:$path"
            is Cat -> "c:" + cat.name
            is Tagged -> "t:$tag"
            is Smart -> "s:" + search.name
        }
    val title: String
        get() = when (this) {
            is Dir -> nameOf(path)
            is Cat -> cat.title
            is Tagged -> TagNames.getOrElse(tag) { "Tag" } + " tag"
            is Smart -> search.name
        }

    /** The folder path when this is a real folder, else null (library, tag and smart-folder views). */
    val dirPath: String? get() = (this as? Dir)?.path
}

/** Screens of the app. The last element of ExplorerViewModel.stack is what is showing. */
sealed class Dest {
    object Home : Dest()
    object Browser : Dest()
    object Apps : Dest()
    data class Analyzer(val path: String) : Dest()
    object Cleaner : Dest()
    object Trash : Dest()
    object Vault : Dest()
    object Settings : Dest()
    data class Terminal(val dir: String) : Dest()
    data class Ai(val file: String?) : Dest()
    object Music : Dest()
    data class Image(val paths: List<String>, val index: Int) : Dest()
    data class Text(val path: String, val readOnly: Boolean) : Dest()
    data class Hex(val path: String) : Dest()
    data class Pdf(val path: String) : Dest()
    data class Web(val path: String) : Dest()
    data class Office(val path: String) : Dest()
    data class Video(val path: String) : Dest()
    data class Archive(val path: String) : Dest()
    data class Bundle(val path: String) : Dest()
    data class Claude(val path: String) : Dest()
}

data class Clip(val items: List<FileItem>, val cut: Boolean)

/** A snackbar message, optionally with one action (usually Undo). */
class UiMessage(val text: String, val actionLabel: String? = null, val action: (() -> Unit)? = null)

/** Shown as a dialog: the user picks what to do about `count` name clashes; call `proceed` with the choice. */
class ConflictPrompt(val count: Int, val proceed: (Conflict) -> Unit, val cancel: () -> Unit)

/** A yes/no question raised by the view model. */
class ConfirmPrompt(val title: String, val text: String, val confirmLabel: String, val onConfirm: () -> Unit)

/** One browser tab. All fields are Compose state; change them only through ExplorerViewModel. */
class Pane(val id: Int, start: Loc) {
    var loc by mutableStateOf(start)
    var listing by mutableStateOf<Listing?>(null)
    var loading by mutableStateOf(false)
    var selection by mutableStateOf<Set<String>>(emptySet())

    /** null = search bar closed. */
    var searchQuery by mutableStateOf<String?>(null)
    var searchEverywhere by mutableStateOf(false)
    var filterKind by mutableStateOf<FileKind?>(null)
    var filterMinSize by mutableStateOf(0L)
    var filterDays by mutableStateOf(0)
    var searchResults by mutableStateOf<List<FileItem>>(emptyList())
    var searching by mutableStateOf(false)

    /** A path that was just revealed (go to path with a file): the list scrolls to it once, then clears it. */
    var reveal by mutableStateOf<String?>(null)

    val backStack = ArrayList<Loc>()

    /** Saved scroll position per Loc.key: first visible index and offset. */
    val scroll = HashMap<String, Pair<Int, Int>>()
    internal var loadJob: Job? = null
    internal var searchJob: Job? = null
    internal var searchToken = 0
    /** Selected (and revealed) when the next listing of this pane arrives and contains it. */
    internal var pendingSelect: String? = null

    val searchOpen: Boolean get() = searchQuery != null

    /** True when the list shows search results instead of the folder. */
    val filtering: Boolean
        get() = searchQuery != null && (!searchQuery.isNullOrBlank() || filterKind != null || filterMinSize > 0 || filterDays > 0)

    /** How many items the "show hidden files" switch is hiding in this folder. */
    val hiddenCount: Int
        get() = if (Store.settings.showHidden || loc !is Loc.Dir) 0 else (listing?.items?.count { it.isHidden } ?: 0)

    /** The items to draw: folder or search results, hidden files removed, filtered and sorted. */
    val visible: List<FileItem> by derivedStateOf {
        val s = Store.settings
        val useSearch = filtering
        var list: List<FileItem> = if (useSearch) searchResults else (listing?.items ?: emptyList())
        if (!s.showHidden && loc is Loc.Dir) list = list.filter { !it.isHidden }
        if (searchQuery != null) {
            val k = filterKind
            val min = filterMinSize
            val days = filterDays
            if (k != null) list = list.filter { it.kind == k }
            if (min > 0) list = list.filter { !it.isDir && it.size >= min }
            if (days > 0) {
                val since = System.currentTimeMillis() - days * 86_400_000L
                list = list.filter { it.modified >= since }
            }
        }
        val l = loc
        val keepOrder = !useSearch && l is Loc.Cat && (l.cat == Category.RECENT || l.cat == Category.LARGE)
        // A folder's own sort (set in the sort dialog with "Only this folder") wins over the app-wide one.
        val own = if (l is Loc.Dir) Store.folderView(l.path) else null
        if (keepOrder) list else sortItems(list, own?.sortBy ?: s.sortBy, own?.sortAsc ?: s.sortAsc, own?.foldersFirst ?: s.foldersFirst)
    }

    val selectedItems: List<FileItem> get() = visible.filter { it.path in selection }
}

/** Handed to an operation body running on a background thread. */
class OpCtx(val cb: OpCallbacks, val setTotal: (Long) -> Unit) {
    internal val afterOnMain = ArrayList<() -> Unit>()

    /** Runs on the main thread after the operation finishes (for Store writes and state changes). */
    fun onMain(action: () -> Unit) { afterOnMain.add(action) }
}

class ExplorerViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Context get() = getApplication()
    private val main = Handler(Looper.getMainLooper())
    private var nextPaneId = 1

    var hasAccess by mutableStateOf(false)
        private set
    var volumes by mutableStateOf<List<Volume>>(emptyList())
        private set
    var stack by mutableStateOf<List<Dest>>(listOf(Dest.Home))
        private set
    val dest: Dest get() = stack.last()

    /** Tabs. Never empty. */
    val panes = mutableStateListOf<Pane>()

    /** Index into `panes` of the tab that has focus. */
    var activePane by mutableStateOf(0)
        private set

    /** In two-pane layout: the tabs shown on the left and on the right. */
    var leftTab by mutableStateOf(0)
        private set
    var rightTab by mutableStateOf(1)
        private set

    var clipboard by mutableStateOf<Clip?>(null)
        private set
    var conflictPrompt by mutableStateOf<ConflictPrompt?>(null)
        private set
    var confirmPrompt by mutableStateOf<ConfirmPrompt?>(null)

    /** Progress of the running file operation, or null. */
    val op = MutableStateFlow<OpState?>(null)
    val messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 16)
    private var opJob: Job? = null
    private var started = false
    /** Per pane id: the visible list last seen and its paths, so pruning does not rebuild the set on every tap. */
    private val visiblePathSets = HashMap<Int, Pair<List<FileItem>, HashSet<String>>>()

    init {
        Store.init(app)
        Fs.ownPackage = app.packageName
        panes.add(Pane(0, Loc.Dir(Fs.primaryRoot())))
        try { Access.init(app) } catch (t: Throwable) { }
        try { Gemma.init(app) } catch (t: Throwable) { }
        // Selection that cannot lie: whenever a pane's visible items change (hidden files switched off,
        // filter changed, reload), drop selected paths that are no longer shown, so the bars and the
        // actions always count the same items.
        viewModelScope.launch {
            snapshotFlow { for (p in panes) { p.visible; p.selection; p.searching }; Any() }.collect { _ ->
                for (p in panes.toList()) pruneSelection(p)
            }
        }
    }

    private fun pruneSelection(p: Pane) {
        val sel = p.selection
        if (sel.isEmpty()) return
        // Results are still streaming in (or being refreshed): judge only the finished list.
        if (p.searching) return
        val vis = p.visible
        val cached = visiblePathSets[p.id]
        val set = if (cached != null && cached.first === vis) cached.second else {
            val fresh = vis.mapTo(HashSet(vis.size * 2)) { it.path }
            visiblePathSets[p.id] = vis to fresh
            fresh
        }
        if (sel.any { it !in set }) p.selection = sel.filterTo(HashSet()) { it in set }
    }

    val current: Pane get() = panes[activePane.coerceIn(0, panes.lastIndex)]

    fun say(text: String) { messages.tryEmit(UiMessage(text)) }

    // ---------------------------------------------------------------- lifecycle

    /** Called from Activity.onResume: re-checks the storage permission and refreshes what may have changed. */
    fun onResume() {
        val had = hasAccess
        hasAccess = try { Fs.hasStorageAccess(ctx) } catch (t: Throwable) { false }
        try { Access.refresh(ctx) } catch (t: Throwable) { }
        if (!hasAccess) return
        refreshVolumes()
        if (!had || !started) {
            started = true
            viewModelScope.launch(Dispatchers.IO) { try { Trash.purgeExpired(ctx) } catch (t: Throwable) { } }
            for (p in panes) load(p)
        } else if (dest is Dest.Browser) {
            reloadAll(silent = true)
        }
    }

    fun refreshVolumes() {
        viewModelScope.launch {
            val v = withContext(Dispatchers.IO) { try { Fs.volumes(ctx) } catch (t: Throwable) { emptyList() } }
            if (v.isNotEmpty()) volumes = v
        }
    }

    /** Elevated access changed (Shizuku permission granted, root tested): refresh and re-list. */
    fun accessChanged() {
        try { Access.refresh(ctx) } catch (t: Throwable) { }
        reloadAll(silent = true)
    }

    // ---------------------------------------------------------------- navigation between screens

    fun go(d: Dest) {
        if (d == dest) return
        stack = stack + d
    }

    fun home() { stack = listOf(Dest.Home) }

    private fun popScreen(): Boolean {
        if (stack.size <= 1) return false
        stack = stack.dropLast(1)
        if (dest is Dest.Browser) reloadAll(silent = true)
        if (dest is Dest.Home) refreshVolumes()
        return true
    }

    /** System back. Returns false when there is nothing left to go back to (the activity should finish). */
    fun back(): Boolean {
        if (dest is Dest.Browser) {
            val p = current
            if (p.selection.isNotEmpty()) { p.selection = emptySet(); return true }
            if (p.searchOpen) { closeSearch(p); return true }
            if (p.backStack.isNotEmpty()) {
                setLoc(p, p.backStack.removeAt(p.backStack.lastIndex))
                return true
            }
        }
        return popScreen()
    }

    /** Leaves the current screen regardless of its inner state (used by screens' own back arrows). */
    fun closeScreen() { popScreen() }

    // ---------------------------------------------------------------- panes and tabs

    /** Shows `loc` in the focused tab and brings the browser to the front. */
    fun browse(loc: Loc) {
        val p = current
        if (dest is Dest.Browser) {
            if (p.loc != loc) { p.backStack.add(p.loc); p.scroll.remove(loc.key); setLoc(p, loc) }
        } else {
            p.backStack.clear()
            p.scroll.remove(loc.key)
            setLoc(p, loc)
            go(Dest.Browser)
        }
    }

    fun browsePath(path: String) = browse(Loc.Dir(path))

    /** Opens a child folder (or any other location) inside pane `p`, remembering where we came from. */
    fun enter(p: Pane, loc: Loc) {
        if (p.loc == loc) return
        p.backStack.add(p.loc)
        p.scroll.remove(loc.key)
        setLoc(p, loc)
    }

    fun enterPath(p: Pane, path: String) = enter(p, Loc.Dir(path))

    /** Opens the folder that holds `path` in pane `p` and selects that file once it is listed (go to path). */
    fun reveal(p: Pane, path: String) {
        val target = Loc.Dir(parentOf(path))
        if (p.loc == target && p.listing != null) {
            if (p.searchOpen) closeSearch(p)
            if (p.listing?.items?.any { it.path == path } == true) selectRevealed(p, path)
            else { p.pendingSelect = path; load(p, silent = true) }
            return
        }
        enter(p, target)
        p.pendingSelect = path
    }

    private fun selectRevealed(p: Pane, path: String) {
        p.selection = setOf(path)
        p.reveal = path
        if (nameOf(path).startsWith(".") && !Store.settings.showHidden) say("That file is hidden. Turn on Show hidden files to see it.")
    }

    /** The list has scrolled to the revealed item. */
    fun revealDone(p: Pane) { p.reveal = null }

    /** Goes to the parent folder. Returns false at the top. */
    fun up(p: Pane): Boolean {
        val path = p.loc.dirPath ?: return false
        if (path == "/") return false
        enter(p, Loc.Dir(parentOf(path)))
        return true
    }

    private fun setLoc(p: Pane, loc: Loc) {
        p.loc = loc
        p.listing = null
        p.selection = emptySet()
        p.searchJob?.cancel()
        p.searchQuery = null
        p.searchResults = emptyList()
        p.searching = false
        p.filterKind = null
        p.filterMinSize = 0
        p.filterDays = 0
        p.reveal = null
        p.pendingSelect = null
        load(p)
    }

    fun reload(p: Pane, silent: Boolean = false) = load(p, silent)

    fun reloadAll(silent: Boolean = true) {
        for (p in panes) if (p.listing != null || !silent) load(p, silent)
    }

    private fun load(p: Pane, silent: Boolean = false) {
        if (!hasAccess) return
        val loc = p.loc
        p.loadJob?.cancel()
        p.loadJob = viewModelScope.launch {
            if (!silent || p.listing == null) p.loading = true
            val res = withContext(Dispatchers.IO) { loadLoc(loc) }
            if (p.loc == loc) {
                p.listing = res
                p.loading = false
                val still = res.items.mapTo(HashSet()) { it.path }
                if (p.selection.isNotEmpty() && !p.filtering) p.selection = p.selection.filterTo(HashSet()) { it in still }
                val ps = p.pendingSelect
                if (ps != null) {
                    p.pendingSelect = null
                    if (ps in still) selectRevealed(p, ps)
                }
                // Filtering a library, tag or smart view searches this listing: refresh those results too.
                if (p.filtering && !p.searchEverywhere && loc !is Loc.Dir) runSearch(p, keep = true)
            }
        }
    }

    private fun loadLoc(loc: Loc): Listing = try {
        when (loc) {
            is Loc.Dir -> Fs.list(loc.path)
            is Loc.Cat -> Listing("", MediaIndex.query(ctx, loc.cat))
            is Loc.Tagged -> Listing("", Store.tags.filter { it.value == loc.tag }.keys.mapNotNull { Fs.itemOf(it) })
            is Loc.Smart -> Listing("", runSmart(loc.search))
        }
    } catch (t: Throwable) {
        Listing(loc.dirPath ?: "", emptyList(), error = t.message ?: "Could not open this")
    }

    private fun runSmart(s: SavedSearch): List<FileItem> {
        val out = ArrayList<FileItem>()
        val root = if (s.root.isEmpty()) Fs.primaryRoot() else s.root
        Fs.search(root, s.query, Store.settings.showHidden, { true }) { out.addAll(it) }
        val kind = FileKind.entries.firstOrNull { it.name == s.kind }
        val since = if (s.days > 0) System.currentTimeMillis() - s.days * 86_400_000L else 0L
        return out.filter { (kind == null || it.kind == kind) && (s.minSize <= 0 || (!it.isDir && it.size >= s.minSize)) && it.modified >= since }
    }

    fun newTab(loc: Loc? = null) {
        val p = Pane(nextPaneId++, loc ?: Loc.Dir(Fs.primaryRoot()))
        panes.add(p)
        selectTab(panes.lastIndex)
        load(p)
    }

    fun closeTab(index: Int) {
        if (panes.size <= 1 || index !in panes.indices) return
        panes[index].loadJob?.cancel()
        panes[index].searchJob?.cancel()
        visiblePathSets.remove(panes[index].id)
        panes.removeAt(index)
        fun fix(i: Int) = (if (i > index) i - 1 else i).coerceIn(0, panes.lastIndex)
        activePane = fix(activePane)
        leftTab = fix(leftTab)
        rightTab = fix(rightTab)
        if (leftTab == rightTab && panes.size > 1) rightTab = if (leftTab == 0) 1 else 0
    }

    /** Focuses a tab. In two-pane layout the tab replaces whichever side currently has focus. */
    fun selectTab(index: Int) {
        if (index !in panes.indices) return
        if (index == leftTab || index == rightTab) { activePane = index; return }
        if (activePane == rightTab) rightTab = index else leftTab = index
        activePane = index
        if (panes[index].listing == null) load(panes[index])
    }

    /** Two-pane layout needs two tabs: makes sure a second one exists and both sides point at valid tabs. */
    fun ensureTwoPanes() {
        if (panes.size < 2) {
            val p = Pane(nextPaneId++, Loc.Dir(Fs.primaryRoot()))
            panes.add(p)
            load(p)
        }
        leftTab = leftTab.coerceIn(0, panes.lastIndex)
        rightTab = rightTab.coerceIn(0, panes.lastIndex)
        // Keep the tab the user is on: it takes the left side if it is on neither.
        if (activePane in panes.indices && activePane != leftTab && activePane != rightTab) leftTab = activePane
        if (leftTab == rightTab) rightTab = if (leftTab == 0) 1 else 0
        if (activePane != leftTab && activePane != rightTab) activePane = leftTab
    }

    /** The pane on the other side in two-pane layout (or the next tab), or null with a single tab. */
    fun otherPane(p: Pane): Pane? {
        if (panes.size < 2) return null
        val i = panes.indexOf(p)
        val o = when (i) {
            leftTab -> rightTab
            rightTab -> leftTab
            else -> (i + 1) % panes.size
        }
        return panes.getOrNull(o)?.takeIf { it !== p }
    }

    fun saveScroll(p: Pane, key: String, index: Int, offset: Int) { p.scroll[key] = index to offset }

    // ---------------------------------------------------------------- selection

    fun toggleSelect(p: Pane, path: String) {
        p.selection = if (path in p.selection) p.selection - path else p.selection + path
    }

    fun selectAll(p: Pane) { p.selection = p.visible.mapTo(HashSet()) { it.path } }

    fun invertSelection(p: Pane) { p.selection = p.visible.map { it.path }.filterTo(HashSet()) { it !in p.selection } }

    fun clearSelection(p: Pane) { p.selection = emptySet() }

    /** Adds many items to the selection in one step (range select). */
    fun addToSelection(p: Pane, paths: Collection<String>) { p.selection = p.selection + paths }

    // ---------------------------------------------------------------- search

    fun openSearch(p: Pane) { if (p.searchQuery == null) p.searchQuery = "" }

    fun closeSearch(p: Pane) {
        p.searchJob?.cancel()
        p.searchToken++
        p.searchQuery = null
        p.searchResults = emptyList()
        p.searching = false
        p.filterKind = null
        p.filterMinSize = 0
        p.filterDays = 0
        p.searchEverywhere = false
    }

    fun setQuery(p: Pane, q: String) { p.searchQuery = q; runSearch(p) }

    fun setSearchEverywhere(p: Pane, on: Boolean) { p.searchEverywhere = on; runSearch(p) }

    fun setFilters(p: Pane, kind: FileKind?, minSize: Long, days: Int) {
        p.filterKind = kind
        p.filterMinSize = minSize
        p.filterDays = days
        if (p.searchQuery == null) p.searchQuery = ""
        runSearch(p)
    }

    /**
     * keep = true refreshes open results in place (after an operation or a reload): the old results stay
     * on screen until the new ones are complete, so the list keeps its scroll position.
     */
    private fun runSearch(p: Pane, keep: Boolean = false) {
        p.searchJob?.cancel()
        val token = ++p.searchToken
        if (!keep) p.searchResults = emptyList()
        if (!p.filtering) { p.searchResults = emptyList(); p.searching = false; return }
        val q = p.searchQuery?.trim() ?: ""
        val loc = p.loc
        val everywhere = p.searchEverywhere
        val hidden = Store.settings.showHidden
        val base = p.listing?.items ?: emptyList()
        val roots = volumes.map { it.path }
        p.searching = true
        val collected = ArrayList<FileItem>()
        p.searchJob = viewModelScope.launch {
            if (!keep) delay(250)
            withContext(Dispatchers.IO) {
                val scope = this
                val append: (List<FileItem>) -> Unit = if (keep) {
                    { batch -> synchronized(collected) { collected.addAll(batch) } }
                } else {
                    { batch -> main.post { if (p.searchToken == token) p.searchResults = p.searchResults + batch } }
                }
                try {
                    when {
                        everywhere && q.isNotEmpty() -> append(MediaIndex.searchByName(ctx, q))
                        everywhere -> for (r in roots) Fs.search(r, "", hidden, { scope.isActive }, append)
                        loc is Loc.Dir -> Fs.search(loc.path, q, hidden, { scope.isActive }, append)
                        else -> append(base.filter { it.name.contains(q, ignoreCase = true) })
                    }
                } catch (t: Throwable) { }
            }
            if (keep && p.searchToken == token) p.searchResults = synchronized(collected) { collected.toList() }
            main.post { if (p.searchToken == token) p.searching = false }
        }
    }

    /** Saves the pane's current search and filters as a smart folder. */
    fun saveSearch(p: Pane, name: String) {
        val root = if (p.searchEverywhere) "" else (p.loc.dirPath ?: "")
        Store.addSavedSearch(SavedSearch(name, p.searchQuery?.trim() ?: "", root, p.filterKind?.name ?: "", p.filterMinSize, p.filterDays))
        say("Saved as a smart folder on the home screen")
    }

    // ---------------------------------------------------------------- operations

    val opRunning: Boolean get() = opJob?.isActive == true

    fun cancelOp() { opJob?.cancel() }

    private fun runOp(title: String, body: (OpCtx) -> UiMessage?) {
        if (opRunning) { say("Another operation is still running"); return }
        opJob = viewModelScope.launch {
            op.value = OpState(title)
            // A foreground service keeps the process alive and shows progress if the user leaves the app.
            try {
                OpBus.onCancel = { cancelOp() }
                OpBus.state.value = OpState(title)
                OpBus.begin(ctx)
                NotifyAsk.request()
            } catch (t: Throwable) { }
            var result: UiMessage? = null
            var octx: OpCtx? = null
            try {
                result = withContext(Dispatchers.IO) {
                    val scope = this
                    var done = 0L
                    var total = 0L
                    var last = 0L
                    val cb = OpCallbacks(
                        isActive = { scope.isActive },
                        onProgress = { name, delta ->
                            done += delta
                            val now = SystemClock.uptimeMillis()
                            if (now - last > 80) {
                                last = now
                                val st = OpState(title, name, done, total)
                                op.value = st
                                OpBus.state.value = st
                            }
                        },
                    )
                    val c = OpCtx(cb) { total = it }
                    octx = c
                    body(c)
                }
            } catch (c: CancellationException) {
                result = UiMessage("Cancelled")
            } catch (t: Throwable) {
                result = UiMessage(t.message ?: "Something went wrong")
            }
            op.value = null
            try { OpBus.state.value = null; OpBus.end(ctx) } catch (t: Throwable) { }
            val after = octx?.afterOnMain ?: emptyList()
            val msg = result
            main.post {
                for (a in after) try { a() } catch (t: Throwable) { }
                reloadAll(silent = true)
                // Open search results may list files the operation deleted, renamed or added: refresh them in
                // place. (Library/tag/smart filters refresh when their listing reloads, see load.)
                for (p in panes) if (p.filtering && (p.searchEverywhere || p.loc is Loc.Dir)) runSearch(p, keep = true)
                refreshVolumes()
                if (msg != null) messages.tryEmit(msg)
            }
        }
    }

    private fun plural(n: Int, word: String = "item") = if (n == 1) "1 $word" else "$n ${word}s"

    fun copySelection(p: Pane, cut: Boolean) {
        val items = p.selectedItems
        if (items.isEmpty()) return
        clipboard = Clip(items, cut)
        p.selection = emptySet()
        say(plural(items.size) + (if (cut) " ready to move" else " copied") + ". Open a folder and paste.")
    }

    fun clearClipboard() { clipboard = null }

    fun paste(p: Pane) {
        val clip = clipboard ?: return
        val dest = p.loc.dirPath
        if (dest == null) { say("Open a folder to paste into"); return }
        transfer(clip.items, dest, clip.cut, null) { if (clip.cut) clipboard = null }
    }

    /** Copies or moves the pane's selection straight into the other pane's folder. */
    fun sendToOtherPane(p: Pane, move: Boolean) {
        val dest = otherPane(p)?.loc?.dirPath
        if (dest == null) { say("Open a folder in the other tab first"); return }
        val items = p.selectedItems
        if (items.isEmpty()) return
        p.selection = emptySet()
        transfer(items, dest, move, null) { }
    }

    /** conflict = null: check for name clashes first and ask the user when there are any. */
    fun transfer(items: List<FileItem>, dest: String, move: Boolean, conflict: Conflict?, done: () -> Unit) {
        if (items.isEmpty()) return
        if (conflict == null) {
            viewModelScope.launch {
                val n = withContext(Dispatchers.IO) {
                    try { items.count { it.parent != dest && Fs.exists(joinPath(dest, it.name)) } } catch (t: Throwable) { 0 }
                }
                if (n > 0) {
                    conflictPrompt = ConflictPrompt(
                        n,
                        proceed = { c -> conflictPrompt = null; transfer(items, dest, move, c, done) },
                        cancel = { conflictPrompt = null },
                    )
                } else {
                    transfer(items, dest, move, Conflict.KEEP_BOTH, done)
                }
            }
            return
        }
        runOp(if (move) "Moving" else "Copying") { o ->
            o.setTotal(Fs.totalSize(items, o.cb.isActive))
            var ok = 0
            var skipped = 0
            var fail = 0
            val made = ArrayList<Pair<FileItem, String>>()
            for (it in items) {
                if (!o.cb.isActive()) break
                val rule = if (it.parent == dest) Conflict.KEEP_BOTH else conflict
                val r = try {
                    if (move) Fs.move(it, dest, rule, o.cb) else Fs.copy(it, dest, rule, o.cb)
                } catch (t: Throwable) { null }
                when {
                    r == null -> fail++
                    r.isEmpty() -> skipped++
                    else -> { ok++; if (r != it.path) made.add(it to r) }
                }
            }
            o.onMain {
                if (move) for ((src, np) in made) Store.pathChanged(src.path, np)
                done()
            }
            val text = buildString {
                append(if (move) "Moved " else "Copied ")
                append(plural(ok))
                if (skipped > 0) append(", skipped $skipped")
                if (fail > 0) append(", $fail failed")
            }
            if (made.isEmpty()) UiMessage(text) else UiMessage(text, "Undo") { undoTransfer(made, move) }
        }
    }

    private fun undoTransfer(made: List<Pair<FileItem, String>>, wasMove: Boolean) {
        runOp("Undoing") { o ->
            var n = 0
            for ((src, np) in made) {
                if (!o.cb.isActive()) break
                val now = Fs.itemOf(np) ?: continue
                if (wasMove) {
                    val back = Fs.move(now, src.parent, Conflict.KEEP_BOTH, o.cb)
                    if (!back.isNullOrEmpty()) { n++; o.onMain { Store.pathChanged(np, back) } }
                } else if (Fs.delete(now, o.cb)) n++
            }
            UiMessage(if (wasMove) "Put back " + plural(n) else "Removed " + plural(n, "copy").replace("copys", "copies"))
        }
    }

    /** How many of these would go to the recycle bin (the rest can only be deleted permanently). */
    fun trashableCount(items: List<FileItem>): Int =
        if (!Store.settings.useTrash) 0 else items.count { !it.viaShell && try { Trash.canTrash(ctx, it.path) } catch (t: Throwable) { false } }

    fun delete(items: List<FileItem>, permanent: Boolean) {
        if (items.isEmpty()) return
        for (p in panes) p.selection = emptySet()
        val useTrash = !permanent && Store.settings.useTrash
        runOp("Deleting") { o ->
            var gone = 0
            var fail = 0
            val trashed = ArrayList<TrashEntry>()
            for (it in items) {
                if (!o.cb.isActive()) break
                o.cb.onProgress(it.name, 0)
                val e = if (useTrash && !it.viaShell && Trash.canTrash(ctx, it.path)) Trash.moveToTrash(ctx, it.path) else null
                when {
                    e != null -> trashed.add(e)
                    Fs.delete(it, o.cb) -> gone++
                    else -> fail++
                }
            }
            o.onMain { for (it in items) if (Store.tags.containsKey(it.path) && trashed.none { e -> e.originalPath == it.path }) Store.setTag(it.path, null) }
            val text = buildString {
                if (trashed.isNotEmpty()) append("Moved " + plural(trashed.size) + " to the recycle bin")
                if (gone > 0) { if (isNotEmpty()) append(", "); append("deleted " + plural(gone)) }
                if (fail > 0) { if (isNotEmpty()) append(", "); append("$fail could not be deleted") }
                if (isEmpty()) append("Nothing deleted")
            }.replaceFirstChar { it.uppercase() }
            if (trashed.isEmpty()) UiMessage(text) else UiMessage(text, "Undo") { restoreTrashed(trashed) }
        }
    }

    private fun restoreTrashed(entries: List<TrashEntry>) {
        runOp("Restoring") { o ->
            var n = 0
            for (e in entries) {
                if (!o.cb.isActive()) break
                if (Trash.restore(ctx, e) != null) n++
            }
            UiMessage("Restored " + plural(n))
        }
    }

    fun rename(item: FileItem, newName: String) {
        if (newName == item.name) return
        for (p in panes) p.selection = emptySet()
        runOp("Renaming") { o ->
            val np = Fs.rename(item, newName)
            if (np == null) UiMessage("Couldn't rename. That name may already be taken.") else {
                o.onMain { Store.pathChanged(item.path, np) }
                val now = item.copy(path = np, name = newName)
                UiMessage("Renamed to $newName", "Undo") { rename(now, item.name) }
            }
        }
    }

    /** Applies a batch rename: pairs of item and its new name. */
    fun batchRename(pairs: List<Pair<FileItem, String>>) {
        if (pairs.isEmpty()) return
        for (p in panes) p.selection = emptySet()
        runOp("Renaming") { o ->
            var ok = 0
            var fail = 0
            for ((it, name) in pairs) {
                if (!o.cb.isActive()) break
                o.cb.onProgress(it.name, 0)
                val np = Fs.rename(it, name)
                if (np == null) fail++ else { ok++; o.onMain { Store.pathChanged(it.path, np) } }
            }
            UiMessage("Renamed " + plural(ok) + if (fail > 0) ", $fail failed" else "")
        }
    }

    fun mkdir(p: Pane, name: String) {
        val dir = p.loc.dirPath ?: return
        runOp("Creating folder") {
            if (Fs.mkdir(dir, name) == null) UiMessage("Couldn't create the folder") else null
        }
    }

    fun newFile(p: Pane, name: String) {
        val dir = p.loc.dirPath ?: return
        runOp("Creating file") {
            if (Fs.createFile(dir, name) == null) UiMessage("Couldn't create the file") else null
        }
    }

    /** Adds or removes a leading dot, which is how Android hides files. */
    fun toggleHidden(items: List<FileItem>) {
        if (items.isEmpty()) return
        for (p in panes) p.selection = emptySet()
        runOp("Changing visibility") { o ->
            var ok = 0
            for (it in items) {
                val newName = if (it.isHidden) it.name.trimStart('.') else "." + it.name
                if (newName.isEmpty() || newName == it.name) continue
                val np = Fs.rename(it, newName)
                if (np != null) { ok++; o.onMain { Store.pathChanged(it.path, np) } }
            }
            val hint = if (!Store.settings.showHidden && items.any { !it.isHidden }) ". Turn on Show hidden files to see them." else ""
            UiMessage("Changed " + plural(ok) + hint)
        }
    }

    fun compress(p: Pane, items: List<FileItem>, zipName: String, password: CharArray?) {
        if (items.isEmpty()) return
        if (items.any { it.viaShell }) { say("Copy these out of the protected folder first, then compress"); return }
        val dir = p.loc.dirPath ?: items.first().parent
        p.selection = emptySet()
        runOp("Compressing") { o ->
            val base = if (zipName.endsWith(".zip", ignoreCase = true)) zipName else "$zipName.zip"
            val target = joinPath(dir, Fs.uniqueName(dir, base))
            o.setTotal(Fs.totalSize(items, o.cb.isActive))
            if (Archives.createZip(items.map { it.path }, target, password, o.cb)) UiMessage("Created " + nameOf(target))
            else UiMessage("Couldn't create the archive")
        }
    }

    fun extract(item: FileItem, intoOwnFolder: Boolean) {
        if (item.viaShell) { say("Copy this out of the protected folder first"); return }
        for (p in panes) p.selection = emptySet()
        runOp("Extracting") { o ->
            val parent = item.parent
            val dest = if (intoOwnFolder) joinPath(parent, Fs.uniqueName(parent, splitName(item.name).first.removeSuffix(".tar"))) else parent
            try {
                val n = Archives.extractAll(item.path, dest, null, o.cb)
                UiMessage("Extracted " + plural(n, "file"))
            } catch (e: ArchivePasswordException) {
                UiMessage("This archive needs a password", "Open") { go(Dest.Archive(item.path)) }
            } catch (t: Throwable) {
                UiMessage(t.message ?: "Couldn't extract this archive")
            }
        }
    }

    fun moveToVault(items: List<FileItem>) {
        if (items.isEmpty()) return
        if (!Vault.isSetUp(ctx) || !Vault.isUnlocked) {
            messages.tryEmit(UiMessage("Unlock the vault first, then try again", "Open vault") { go(Dest.Vault) })
            return
        }
        if (items.any { it.viaShell }) { say("Copy these out of the protected folder first"); return }
        for (p in panes) p.selection = emptySet()
        runOp("Moving to vault") { o ->
            o.setTotal(Fs.totalSize(items, o.cb.isActive))
            val n = Vault.importFiles(ctx, items.map { it.path }, true, o.cb)
            UiMessage("Locked " + plural(n, "file") + " in the vault")
        }
    }

    fun share(items: List<FileItem>, stripLocation: Boolean) {
        val files = items.filter { !it.isDir && !it.viaShell }
        if (files.isEmpty()) { say("Pick one or more files to share (folders can be compressed first)"); return }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { Opener.share(ctx, files.map { it.path }, stripLocation) }
            if (!ok) say("No app can share this")
        }
    }

    // ---------------------------------------------------------------- opening files

    /** Opens a file with the right built-in viewer. `siblings` are the items shown around it (for next/previous). */
    fun open(item: FileItem, siblings: List<FileItem>) {
        if (item.isDir) { browsePath(item.path); return }
        viewModelScope.launch {
            // The editor reads and saves protected files itself, so it gets the real path, not a copy.
            if (item.kind == FileKind.TEXT || item.kind == FileKind.CODE) { go(Dest.Text(item.path, isScratch(item.path))); return@launch }
            val path = withContext(Dispatchers.IO) { try { Fs.localCopyForViewing(ctx, item) } catch (t: Throwable) { null } }
            if (path == null) { say("Can't read this file"); return@launch }
            val ro = item.viaShell || isScratch(path)
            when (item.kind) {
                FileKind.IMAGE -> if (item.ext == "svg") go(Dest.Web(path)) else {
                    val imgs = siblings.filter { it.kind == FileKind.IMAGE && it.ext != "svg" && !it.viaShell }.map { it.path }
                    val i = imgs.indexOf(item.path)
                    if (i >= 0) go(Dest.Image(imgs, i)) else go(Dest.Image(listOf(path), 0))
                }
                FileKind.VIDEO -> go(Dest.Video(path))
                FileKind.AUDIO -> {
                    val songs = siblings.filter { it.kind == FileKind.AUDIO && !it.viaShell }.map { it.path }
                    val i = songs.indexOf(item.path)
                    try {
                        if (i >= 0) MusicPlayer.play(ctx, songs, i) else MusicPlayer.play(ctx, listOf(path), 0)
                        go(Dest.Music)
                    } catch (t: Throwable) { external(path) }
                }
                FileKind.PDF -> go(Dest.Pdf(path))
                FileKind.DOC, FileKind.SHEET, FileKind.SLIDE ->
                    if (item.ext in setOf("docx", "odt", "pptx", "xlsx", "csv", "tsv")) go(Dest.Office(path)) else external(path)
                FileKind.TEXT, FileKind.CODE -> go(Dest.Text(path, ro))
                FileKind.WEB -> go(Dest.Web(path))
                FileKind.ARCHIVE -> go(Dest.Archive(path))
                FileKind.APK -> if (item.ext == "apk") external(path, "application/vnd.android.package-archive") else go(Dest.Bundle(path))
                FileKind.MODEL -> if (Gemma.isModelFile(item.name)) {
                    confirmPrompt = ConfirmPrompt(
                        "Use as the AI model?",
                        item.name + " (" + formatSize(item.size) + ") will be loaded by Gemma on this phone. Nothing is uploaded.",
                        "Use this model",
                    ) { Gemma.setModel(ctx, path); go(Dest.Ai(null)) }
                } else external(path)
                FileKind.FOLDER -> browsePath(item.path)
                FileKind.OTHER -> external(path)
            }
        }
    }

    /** True for our own scratch copies (decrypted vault files, extracted archive entries, shell copies): edits to them would be lost. */
    private fun isScratch(path: String): Boolean {
        val a = try { ctx.cacheDir.absolutePath } catch (t: Throwable) { null }
        val b = try { ctx.externalCacheDir?.absolutePath } catch (t: Throwable) { null }
        return (a != null && path.startsWith(a)) || (b != null && path.startsWith(b))
    }

    @Volatile private var vaultHold = false

    /** Called from Activity.onStop: true once after a vault file was handed to another app, so it is not wiped mid-read. */
    fun consumeVaultHold(): Boolean { val h = vaultHold; vaultHold = false; return h }

    private fun external(path: String, mime: String? = null) {
        if (path.contains("/vault_tmp/")) vaultHold = true
        if (!Opener.openExternal(ctx, path, mime)) {
            vaultHold = false
            messages.tryEmit(UiMessage("No app can open this file", "Open as text") { go(Dest.Text(path, isScratch(path))) })
        }
    }

    /** Opens a path handed back by another screen (an extracted archive entry, a decrypted vault file). */
    fun openPath(path: String) {
        viewModelScope.launch {
            val item = withContext(Dispatchers.IO) { try { Fs.itemOf(path) } catch (t: Throwable) { null } }
            if (item == null) say("That file is gone") else open(item, listOf(item))
        }
    }

    /** "Open as": force a particular viewer. mode is one of text, hex, web, with (system chooser), ai. */
    fun openAs(item: FileItem, mode: String) {
        viewModelScope.launch {
            if (mode == "text") { go(Dest.Text(item.path, isScratch(item.path))); return@launch }
            val path = withContext(Dispatchers.IO) { try { Fs.localCopyForViewing(ctx, item) } catch (t: Throwable) { null } }
            if (path == null) { say("Can't read this file"); return@launch }
            when (mode) {
                "text" -> go(Dest.Text(path, item.viaShell || isScratch(path)))
                "hex" -> go(Dest.Hex(path))
                "web" -> go(Dest.Web(path))
                "ai" -> go(Dest.Ai(path))
                else -> {
                    if (path.contains("/vault_tmp/")) vaultHold = true
                    if (!Opener.openWith(ctx, path)) { vaultHold = false; say("No app can open this file") }
                }
            }
        }
    }
}
