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
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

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

/** What this place's own view is saved under: a folder's path, or a name for Images, Music and the like. */
internal val Loc.viewKey: String? get() = when (this) {
    is Loc.Dir -> path
    is Loc.Cat -> "cat:" + cat.name
    else -> null
}

/** Photos are found by eye and by date, so they start as a wall of pictures, newest first. */
private val PhotoWall = FolderViewPref(grid = true, sortBy = SortBy.DATE, sortAsc = false)
private val NewestFirst = FolderViewPref(sortBy = SortBy.DATE, sortAsc = false)

/** How this place is shown: what was chosen for it, or what suits it. Null: the same as everywhere. */
internal fun viewOf(loc: Loc): FolderViewPref? {
    val own = loc.viewKey?.let { Store.folderView(it) }
    if (own != null) return own
    return when ((loc as? Loc.Cat)?.cat) {
        Category.IMAGES, Category.VIDEOS -> PhotoWall
        Category.DOCS, Category.APKS, Category.ARCHIVES -> NewestFirst
        else -> null
    }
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
    data class Text(val path: String, val readOnly: Boolean, val edit: Boolean = false) : Dest()
    data class Hex(val path: String) : Dest()
    data class Pdf(val path: String) : Dest()
    data class Web(val path: String) : Dest()
    data class Office(val path: String) : Dest()
    data class Video(val path: String) : Dest()
    data class Archive(val path: String) : Dest()
    data class Bundle(val path: String) : Dest()
    data class Claude(val path: String) : Dest()
    object Tools : Dest()
    object Studio : Dest()
    object History : Dest()
    data class Swipe(val pile: String) : Dest()
    object Licences : Dest()

    /** Screens with the dock at the bottom. */
    val root: Boolean get() = this is Home || this is Browser || this is Tools
}

/** Files picked up and waiting to be dropped somewhere. `cut` only says which button is ready first. */
data class Clip(val items: List<FileItem>, val cut: Boolean)

/** A short message above the dock, optionally with one action (usually Undo). */
class UiMessage(val text: String, val actionLabel: String? = null, val bad: Boolean = false, val action: (() -> Unit)? = null)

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

    /** Look inside documents too, not only at names. */
    var insideFiles by mutableStateOf(false)
    /** For results found inside a file: the line that matched. */
    var snippets: Map<String, String> by mutableStateOf<Map<String, String>>(emptyMap())
    /** What the search box understood ("Videos", "Over 500 MB"). */
    var understood by mutableStateOf<List<String>>(emptyList())

    /** One-tap filter inside a folder: show only this kind of file. */
    var quickKind by mutableStateOf<FileKind?>(null)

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
        val quick = quickKind
        if (quick != null && !useSearch) list = list.filter { it.kind == quick }
        val l = loc
        // Search results come best match first; the timeline and the big files have their own order.
        val keepOrder = useSearch || (l is Loc.Cat && (l.cat == Category.RECENT || l.cat == Category.LARGE))
        // A place's own sort wins over the app-wide one.
        val own = viewOf(l)
        if (keepOrder) list else sortItems(list, own?.sortBy ?: s.sortBy, own?.sortAsc ?: s.sortAsc, own?.foldersFirst ?: s.foldersFirst)
    }

    val selectedItems: List<FileItem> get() = visible.filter { it.path in selection }
}

/** Handed to an operation body running on a background thread. */
class OpCtx(val cb: OpCallbacks, val setTotal: (Long) -> Unit) {
    internal val afterOnMain = ArrayList<() -> Unit>()

    /** Offered next to the list of failures. */
    var retry: (() -> Unit)? = null

    /** Runs on the main thread after the operation finishes (for Store writes and state changes). */
    fun onMain(action: () -> Unit) { afterOnMain.add(action) }
}

private const val SEARCH_CAP = 5000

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

    /** Jobs waiting, running or just finished with something to say. Big ones (copies, zips) run one after another. */
    val ops: SnapshotStateList<Op> get() = Jobs.ops
    val messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 16)

    /** Drives that are plugged in but cannot be opened. */
    var badDrives by mutableStateOf<List<BadDrive>>(emptyList())
        private set
    private var drivesSeen: Map<String, String>? = null

    /** A copy that never finished because the app was killed. */
    var unfinished by mutableStateOf<CopyNote.Note?>(null)
        private set
    /** A setup file that was tapped or picked, waiting for a yes. */
    var setupAsked: SetupFile? by mutableStateOf<SetupFile?>(null)
    /** One found on the phone right after installing, offered on the home screen. */
    var setupFound: SetupFile? by mutableStateOf<SetupFile?>(null)
        private set
    private var stopWatching: () -> Unit = {}
    private var started = false
    /** Per pane id: the visible list last seen and its paths, so pruning does not rebuild the set on every tap. */
    private val visiblePathSets = HashMap<Int, Pair<List<FileItem>, HashSet<String>>>()

    init {
        Store.init(app)
        Fs.ownPackage = app.packageName
        panes.add(Pane(0, Loc.Dir(Fs.primaryRoot())))
        try { Access.init(app) } catch (t: Throwable) { }
        try { Gemma.init(app) } catch (t: Throwable) { }
        Jobs.window = this
        stopWatching = Drives.watch(app) { refreshVolumes(tell = true) }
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

    private var later: (() -> Unit)? = null

    /** Runs now, or as soon as the user has allowed access to files. */
    fun whenReady(action: () -> Unit) { if (started) action() else later = action }

    /** True when back has somewhere to go inside the app. */
    val canGoBack: Boolean get() = stack.size > 1

    /** True when back would leave the screen, not just clear a selection or go up a folder. */
    val backLeaves: Boolean
        get() {
            if (dest !is Dest.Browser) return true
            val p = current
            return p.selection.isEmpty() && !p.searchOpen && p.quickKind == null && p.backStack.isEmpty()
        }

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
            viewModelScope.launch {
                val n = withContext(Dispatchers.IO) { CopyNote.read(ctx) }
                if (n != null && ops.none { it.big && it.active }) unfinished = n
            }
            if (LookStore.newHere) offerSetup()
            Jobs.missed?.let { showProblems = it; Jobs.missed = null }
            for (p in panes) load(p)
            later?.let { it(); later = null }
        } else if (dest is Dest.Browser) {
            reloadAll(silent = true)
        }
    }

    // ---------------------------------------------------------------- a saved setup

    /** Right after installing: a setup file that is already on the phone is offered on the home screen. */
    fun offerSetup() {
        viewModelScope.launch {
            val s: SetupFile? = withContext(Dispatchers.IO) { Setup.find() }
            if (s == null) LookStore.settledIn() else setupFound = s
        }
    }

    fun askSetup(path: String) {
        viewModelScope.launch {
            val s: SetupFile? = withContext(Dispatchers.IO) { Setup.open(path) }
            if (s == null) messages.tryEmit(UiMessage("This setup file is damaged, or from a newer Unicorn", bad = true)) else setupAsked = s
        }
    }

    fun lookForSetup() {
        viewModelScope.launch {
            val s: SetupFile? = withContext(Dispatchers.IO) { Setup.find() }
            if (s == null) say("No setup file here yet. Put one in Download, then try again") else setupAsked = s
        }
    }

    fun useSetup(s: SetupFile) {
        val before: SetupContent? = Setup.now(ctx)
        startFresh()
        Setup.apply(ctx, s.content, exact = false)
        reloadAll()
        messages.tryEmit(UiMessage("Your setup is back", if (before != null) "Undo" else null) { if (before != null) { Setup.apply(ctx, before, exact = true); reloadAll() } })
    }

    fun startFresh() {
        setupAsked = null
        setupFound = null
        LookStore.settledIn()
    }

    /** The window is closed for good. Jobs go on without it (see Jobs). */
    override fun onCleared() {
        stopWatching()
        if (Jobs.window === this) Jobs.window = null
    }

    /** tell = say it when a drive appeared or went away since the last look. */
    fun refreshVolumes(tell: Boolean = false) {
        viewModelScope.launch {
            val (v, bad) = withContext(Dispatchers.IO) {
                val a = try { Fs.volumes(ctx) } catch (t: Throwable) { emptyList() }
                a to (try { Drives.unreadable(ctx) } catch (t: Throwable) { emptyList() })
            }
            val newBad = bad.filter { b -> badDrives.none { it.label == b.label } }
            badDrives = bad
            if (v.isEmpty()) return@launch
            volumes = v
            val now = v.filter { it.path != Fs.primaryRoot() }.associate { it.path to it.label }
            val before = drivesSeen
            drivesSeen = now
            if (before == null) return@launch
            for ((path, label) in before) if (path !in now) driveGone(path, label)
            val fresh = v.firstOrNull { it.path in now && it.path !in before }
            if (fresh != null && tell) {
                messages.tryEmit(
                    UiMessage(fresh.label + " connected, " + formatSize(fresh.free) + " free" + if (fresh.readOnly) " (read-only)" else "", "Open") { browsePath(fresh.path) },
                )
            } else if (newBad.isNotEmpty() && tell && hasAccess) {
                messages.tryEmit(UiMessage(newBad[0].label + " connected, but Android can't open it", "Why?", bad = true) { home() })
            }
        }
    }

    /** Nobody should be left looking at a folder on a drive that is no longer there. */
    private fun driveGone(root: String, label: String) {
        fun on(path: String?) = path != null && (path == root || path.startsWith("$root/"))
        for (p in panes) {
            p.backStack.removeAll { on(it.dirPath) }
            if (on(p.loc.dirPath)) setLoc(p, Loc.Dir(Fs.primaryRoot()))
        }
        val c = clipboard
        if (c != null && c.items.any { on(it.path) }) clipboard = null
        say("$label removed")
    }

    /** Unmounts a drive, or opens Android's storage settings where only the user can do it. */
    fun eject(v: Volume) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { try { Drives.eject(v.path) } catch (t: Throwable) { false } }
            if (ok) { say(v.label + " can be unplugged now"); refreshVolumes() }
            else if (!Drives.openSettings(ctx)) say("Open Android's storage settings to eject it")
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

    /** The three places in the dock. Going to one of them forgets the way back through the others. */
    fun dock(d: Dest) {
        if (d == dest) {
            if (d is Dest.Browser) {
                // Tapping Files again goes to the top of the current drive.
                val p = current
                if (p.searchOpen) closeSearch(p)
                val dir = p.loc.dirPath
                val root = volumes.map { it.path }.filter { dir != null && (dir == it || dir.startsWith("$it/")) }.maxByOrNull { it.length } ?: Fs.primaryRoot()
                if (dir != root) enterPath(p, root)
            }
            return
        }
        stack = if (d is Dest.Home) listOf(Dest.Home) else listOf(Dest.Home, d)
        if (d is Dest.Browser) reloadAll(silent = true)
        if (d is Dest.Home) refreshVolumes()
    }

    /** System back. Returns false when there is nothing left to go back to (the activity should finish). */
    fun back(): Boolean {
        if (dest is Dest.Browser) {
            val p = current
            if (p.selection.isNotEmpty()) { p.selection = emptySet(); return true }
            if (p.searchOpen) { closeSearch(p); return true }
            if (p.quickKind != null) { p.quickKind = null; return true }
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
        p.quickKind = null
        p.insideFiles = false
        p.snippets = emptyMap()
        p.understood = emptyList()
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
        val out = LinkedHashMap<String, FileItem>()
        val q = SmartQuery.parse(s.query)
        val kind = FileKind.entries.firstOrNull { it.name == s.kind }
        val since = if (s.days > 0) System.currentTimeMillis() - s.days * 86_400_000L else 0L
        fun fits(i: FileItem) = q.matches(i) && (kind == null || i.kind == kind) && (s.minSize <= 0 || (!i.isDir && i.size >= s.minSize)) && i.modified >= since
        val roots = if (s.root.isEmpty()) volumes.map { it.path }.ifEmpty { listOf(Fs.primaryRoot()) } else listOf(s.root)
        for (r in roots) Fs.find(r, q.anchor, Store.settings.showHidden, { true }, ::fits) { b -> for (i in b) out[i.path] = i }
        return q.rank(out.values.toList())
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
        p.insideFiles = false
        p.snippets = emptyMap()
        p.understood = emptyList()
    }

    /** From the dock or the home screen: search the whole phone, or the folder that is open. */
    fun startSearch() {
        val p = current
        val everywhere = dest !is Dest.Browser || p.loc !is Loc.Dir
        if (dest !is Dest.Browser) browse(Loc.Dir(Fs.primaryRoot()))
        openSearch(current)
        if (everywhere) setSearchEverywhere(current, true)
    }

    fun setInsideFiles(p: Pane, on: Boolean) { p.insideFiles = on; runSearch(p) }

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
     * Answers from Android's media index first (at once), then walks the folders for what the index does not know:
     * hidden files, new files, other drives. keep = true refreshes open results in place (after an operation or a
     * reload): the old results stay on screen until the new ones are complete, so the list keeps its place.
     */
    private fun runSearch(p: Pane, keep: Boolean = false) {
        p.searchJob?.cancel()
        val token = ++p.searchToken
        if (!p.filtering) {
            p.searchResults = emptyList()
            p.snippets = emptyMap()
            p.understood = emptyList()
            p.searching = false
            return
        }
        val text = p.searchQuery?.trim() ?: ""
        val q = SmartQuery.parse(text)
        p.understood = q.understood
        val loc = p.loc
        val everywhere = p.searchEverywhere
        val hidden = Store.settings.showHidden
        val inside = p.insideFiles && q.words.isNotEmpty()
        val base = p.listing?.items ?: emptyList()
        val roots = if (everywhere) volumes.map { it.path }.ifEmpty { listOf(Fs.primaryRoot()) } else listOfNotNull(loc.dirPath)
        p.searching = true
        p.searchJob = viewModelScope.launch {
            if (!keep) delay(160)
            val found = LinkedHashMap<String, FileItem>()
            val lines = HashMap<String, String>()
            fun show(done: Boolean) {
                if (keep && !done) return
                val list = synchronized(found) { q.rank(found.values.toList()) }
                val notes = synchronized(found) { HashMap(lines) }
                main.post { if (p.searchToken == token) { p.searchResults = list; p.snippets = notes; if (done) p.searching = false } }
            }
            withContext(Dispatchers.IO) {
                val scope = this
                fun take(items: List<FileItem>) = synchronized(found) { for (i in items) if (found.size < SEARCH_CAP) found.putIfAbsent(i.path, i) }
                try {
                    if (!everywhere && loc !is Loc.Dir) {
                        take(base.filter { q.matches(it) })
                    } else {
                        take(MediaIndex.find(ctx, q, if (everywhere) null else loc.dirPath, hidden) { scope.isActive })
                        if (scope.isActive) show(false)
                        var last = SystemClock.uptimeMillis()
                        for (r in roots) {
                            if (!scope.isActive) break
                            Fs.find(r, q.anchor, hidden, { scope.isActive }, { q.matches(it) }) { b ->
                                take(b)
                                val now = SystemClock.uptimeMillis()
                                if (now - last > 350) { last = now; show(false) }
                            }
                        }
                    }
                    if (inside && scope.isActive) {
                        show(false)
                        val docs = if (everywhere || loc is Loc.Dir) MediaIndex.documents(ctx, if (everywhere) null else loc.dirPath) else base
                        for (d in docs) {
                            if (!scope.isActive || found.size >= SEARCH_CAP) break
                            if (d.size > 12L * 1024 * 1024 || !FileText.canExtract(d.name) || !q.matchesMeta(d)) continue
                            val line = InsideSearch.lineIn(d.path, q.words) ?: continue
                            synchronized(found) { found[d.path] = d; lines[d.path] = line }
                            show(false)
                        }
                    }
                } catch (t: Throwable) { }
            }
            if (p.searchToken == token) show(true)
        }
    }

    /** Saves the pane's current search and filters as a smart folder. */
    fun saveSearch(p: Pane, name: String) {
        val root = if (p.searchEverywhere) "" else (p.loc.dirPath ?: "")
        Store.addSavedSearch(SavedSearch(name, p.searchQuery?.trim() ?: "", root, p.filterKind?.name ?: "", p.filterMinSize, p.filterDays))
        say("Saved. It's on the home screen now")
    }

    // ---------------------------------------------------------------- jobs

    val running: Op? get() = ops.firstOrNull { it.phase == OpPhase.RUNNING || it.phase == OpPhase.PAUSED } ?: ops.firstOrNull { it.phase == OpPhase.WAITING }

    fun cancelOp(op: Op) {
        op.stop.set(true)
        op.hold.set(false)
        if (op.phase == OpPhase.WAITING) ops.remove(op)
    }

    fun togglePause(op: Op) {
        val on = !op.hold.get()
        op.hold.set(on)
        if (op.phase == OpPhase.RUNNING && on) op.phase = OpPhase.PAUSED else if (op.phase == OpPhase.PAUSED && !on) op.phase = OpPhase.RUNNING
    }

    /** Removes a finished job from the list. */
    fun dismissOp(op: Op) { if (!op.active) ops.remove(op) }

    /**
     * Runs a job on a background thread. Big jobs queue up behind each other and show in the dock; quick ones
     * (rename, bin, new folder) run at once in their own lane, so nothing waits for a long copy.
     */
    private fun runOp(title: String, big: Boolean = false, verify: Boolean = false, skipSame: Boolean = false, fixName: ((String) -> String)? = null, body: (OpCtx) -> UiMessage?) {
        val op = Jobs.add(title, big)
        Jobs.scope.launch {
            (if (big) Jobs.bigLane else Jobs.quickLane).withLock {
                if (op.stop.get()) { ops.remove(op); return@withLock }
                op.phase = if (op.hold.get()) OpPhase.PAUSED else OpPhase.RUNNING
                val startedAt = SystemClock.uptimeMillis()
                if (big) try {
                    // A foreground service keeps the process alive and shows progress when the user leaves the app.
                    OpBus.onCancel = { cancelOp(op) }
                    OpBus.state.value = OpState(title)
                    OpBus.begin(ctx)
                } catch (t: Throwable) { }
                var result: UiMessage? = null
                var octx: OpCtx? = null
                val problems = ArrayList<OpProblem>()
                try {
                    result = withContext(Dispatchers.IO) {
                        val scope = this
                        var done = 0L
                        var total = 0L
                        var last = 0L
                        var asked = false
                        val meter = SpeedMeter()
                        val cb = OpCallbacks(
                            isActive = { scope.isActive && !op.stop.get() },
                            onProgress = { name, delta ->
                                while (op.hold.get() && scope.isActive && !op.stop.get()) Thread.sleep(60)
                                done += delta
                                val speed = meter.add(delta)
                                val now = SystemClock.uptimeMillis()
                                if (now - last > 80) {
                                    last = now
                                    val d = done
                                    val t = total
                                    main.post { op.item = name; op.done = d; op.total = t; op.perSecond = speed }
                                    if (big) {
                                        OpBus.state.value = OpState(title, name, d, t)
                                        // Ask to show notifications only for a job long enough to need one.
                                        if (!asked && now - startedAt > 4000) { asked = true; NotifyAsk.request() }
                                    }
                                }
                            },
                            skipSame = skipSame, verify = verify, fixName = fixName,
                            onProblem = { path, why ->
                                synchronized(problems) { if (problems.size < 500) problems.add(OpProblem(path, why)) }
                                // Every other file would fail the same way: stop here instead of trying them all.
                                if (why == Fs.FULL || why == Fs.GONE) op.stop.set(true)
                            },
                        )
                        val c = OpCtx(cb) { total = it }
                        octx = c
                        body(c)
                    }
                } catch (c: CancellationException) {
                    result = UiMessage("Stopped")
                } catch (t: Throwable) {
                    result = UiMessage(t.message ?: "Something went wrong", bad = true)
                }
                if (big) try { OpBus.state.value = null; OpBus.end(ctx) } catch (t: Throwable) { }
                for (a in octx?.afterOnMain ?: emptyList()) try { a() } catch (t: Throwable) { }
                val fatal = problems.firstOrNull { it.reason == Fs.FULL || it.reason == Fs.GONE }
                op.problems = problems
                op.retry = octx?.retry
                op.result = result?.text ?: ""
                op.done = op.total
                op.phase = if (problems.isNotEmpty()) OpPhase.FAILED else if (op.stop.get()) OpPhase.STOPPED else OpPhase.DONE
                // Jobs with failures stay in the list until they have been looked at.
                if (problems.isEmpty()) ops.remove(op)
                val said = result
                val text = if (problems.isEmpty()) said?.text ?: "" else if (fatal != null) fatal.reason + ". " + (said?.text ?: "") else said?.text ?: "Some files failed"
                val window = Jobs.window
                if (window != null) window.jobEnded(op, text, said) else if (problems.isNotEmpty()) Jobs.missed = op
                if (big && !Jobs.visible && (!op.stop.get() || fatal != null) && SystemClock.uptimeMillis() - startedAt > 3000) JobDone.tell(ctx, text.ifEmpty { op.title }, problems.isNotEmpty() || said?.bad == true)
            }
        }
    }

    /** A job is over, started here or in a window that has been closed since. */
    private fun jobEnded(op: Op, text: String, said: UiMessage?) {
        reloadAll(silent = true)
        for (p in panes) if (p.filtering && (p.searchEverywhere || p.loc is Loc.Dir)) runSearch(p, keep = true)
        refreshVolumes()
        if (op.problems.isNotEmpty()) messages.tryEmit(UiMessage(text, "See which", bad = true) { showProblems = op })
        else if (said != null) messages.tryEmit(said)
    }

    /** The finished job whose failures are being shown. */
    var showProblems by mutableStateOf<Op?>(null)

    private fun plural(n: Int, word: String = "item") = if (n == 1) "1 $word" else "${countLabel(n)} ${word}s"

    /** "“report.pdf”" for one item, "12 items" for more. */
    private fun naming(names: List<String>): String = if (names.size == 1) "“" + names[0] + "”" else plural(names.size)

    private fun placeName(dir: String): String = volumes.firstOrNull { it.path == dir }?.label ?: nameOf(dir)

    // ---------------------------------------------------------------- picking up and dropping

    fun copySelection(p: Pane, cut: Boolean) {
        val items = p.selectedItems
        if (items.isEmpty()) return
        clipboard = Clip(items, cut)
        p.selection = emptySet()
    }

    /** Adds the selection to what is already picked up, so files from several folders can be dropped together. */
    fun addSelection(p: Pane) {
        val items = p.selectedItems
        if (items.isEmpty()) return
        val c = clipboard
        clipboard = if (c == null) Clip(items, false) else c.copy(items = (c.items + items).distinctBy { it.path })
        p.selection = emptySet()
    }

    /** Picks up items directly (a swipe), adding to what is already held. */
    fun pickUp(items: List<FileItem>, cut: Boolean) {
        val c = clipboard
        clipboard = Clip(((c?.items ?: emptyList()) + items).distinctBy { it.path }, cut)
    }

    fun clearClipboard() { clipboard = null }

    fun paste(p: Pane, cut: Boolean? = null) {
        val clip = clipboard ?: return
        val dest = p.loc.dirPath
        if (dest == null) { say("Open a folder first"); return }
        clipboard = null
        transfer(clip.items, dest, cut ?: clip.cut, null) { }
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

    /** Copy to... / Move to...: straight into a folder picked from a list. */
    fun sendTo(items: List<FileItem>, dest: String, move: Boolean) {
        for (p in panes) p.selection = emptySet()
        transfer(items, dest, move, null) { }
    }

    /**
     * Checks first, then copies or moves. conflict = null: look for name clashes and ask the user when there are any.
     * What can go wrong is found before anything is touched: no room, files too big for the drive, a folder into itself.
     */
    fun transfer(items: List<FileItem>, dest: String, move: Boolean, conflict: Conflict?, skipSame: Boolean = false, done: () -> Unit) {
        if (items.isEmpty()) return
        if (conflict == null) {
            viewModelScope.launch {
                val n = withContext(Dispatchers.IO) {
                    try { items.count { it.parent != dest && Fs.exists(joinPath(dest, it.name)) } } catch (t: Throwable) { 0 }
                }
                if (n > 0) {
                    conflictPrompt = ConflictPrompt(
                        n,
                        proceed = { c -> conflictPrompt = null; transfer(items, dest, move, c, skipSame, done) },
                        cancel = { conflictPrompt = null; if (clipboard == null) clipboard = Clip(items, move) },
                    )
                } else {
                    transfer(items, dest, move, Conflict.KEEP_BOTH, skipSame, done)
                }
            }
            return
        }
        Recents.target(dest)
        viewModelScope.launch {
            val limits = withContext(Dispatchers.IO) { try { Fs.limitsOf(ctx, dest) } catch (t: Throwable) { null } }
            val roots = withContext(Dispatchers.IO) { items.map { Fs.volumeRootOf(ctx, it.path) }.distinct() to Fs.volumeRootOf(ctx, dest) }
            val sameDrive = roots.first.size == 1 && roots.first[0] != null && roots.first[0] == roots.second
            val verify = LookStore.prefs.verify && move && !sameDrive
            var renamed = 0
            val fix: ((String) -> String)? = if (limits == null || limits.badChars.isEmpty()) null else { n -> val f = limits.fix(n); if (f != n) renamed++; f }
            runOp((if (move) "Moving " else "Copying ") + naming(items.map { it.name }), big = true, verify = verify, skipSame = skipSame, fixName = fix) { o ->
                items.firstOrNull { it.isDir && (dest == it.path || dest.startsWith(it.path + "/")) }?.let {
                    return@runOp UiMessage("A folder can't go inside itself (${it.name})", bad = true)
                }
                val need = Fs.totalSize(items, o.cb.isActive)
                o.setTotal(need)
                if (!(move && sameDrive)) {
                    val free = Fs.freeSpace(dest)
                    if (free in 0 until need && !skipSame) {
                        return@runOp UiMessage("Not enough room in ${placeName(dest)}: this needs ${formatSize(need)} and ${formatSize(free)} is free", "Free up space", bad = true) { go(Dest.Cleaner) }
                    }
                    if (limits != null && limits.maxFile != Long.MAX_VALUE) {
                        val big = Fs.biggerThan(items, limits.maxFile, o.cb.isActive)
                        if (big.isNotEmpty()) {
                            return@runOp UiMessage(
                                "“${nameOf(big[0])}”" + (if (big.size > 1) " and ${big.size - 1} more" else "") + " can't go there: ${limits.type} drives can't hold files over 4 GB", bad = true,
                            )
                        }
                    }
                }
                if (need > 32L * 1024 * 1024 && !(move && sameDrive)) CopyNote.write(ctx, items.map { it.path }, dest, move)
                var ok = 0
                var skipped = 0
                val failed = ArrayList<FileItem>()
                val made = ArrayList<Pair<FileItem, String>>()
                for (it in items) {
                    if (!o.cb.isActive()) break
                    val rule = if (it.parent == dest) Conflict.KEEP_BOTH else conflict
                    val r = try {
                        if (move) Fs.move(it, dest, rule, o.cb) else Fs.copy(it, dest, rule, o.cb)
                    } catch (t: Throwable) { null }
                    when {
                        r == null -> if (o.cb.isActive()) failed.add(it)
                        r.isEmpty() -> skipped++
                        else -> { ok++; if (r != it.path) made.add(it to r) }
                    }
                }
                CopyNote.clear(ctx)
                val stopped = !o.cb.isActive()
                MediaSync.scan(ctx, made.map { it.second } + (if (move) made.map { it.first.path } else emptyList()), wait = false)
                if (failed.isNotEmpty()) o.retry = { (Jobs.window ?: this@ExplorerViewModel).transfer(failed.mapNotNull { Fs.itemOf(it.path) }, dest, move, Conflict.REPLACE, true) { } }
                o.onMain {
                    if (move) for ((src, np) in made) Store.pathChanged(src.path, np)
                    done()
                }
                val text = buildString {
                    append(if (move) "Moved " else "Copied ")
                    append(if (made.size == 1 && ok == 1) naming(listOf(made[0].first.name)) else plural(ok))
                    append(" to ").append(placeName(dest))
                    if (skipped > 0) append(", skipped $skipped")
                    if (failed.isNotEmpty()) append(", ${failed.size} failed" + if (move) ". Their originals are untouched" else "")
                    if (stopped) append(", then stopped")
                    if (renamed > 0) append(". $renamed names had characters this drive can't store, so they were changed to _")
                }
                if (made.isEmpty()) UiMessage(text, bad = failed.isNotEmpty()) else {
                    val act = HistoryLog.add(ctx, if (move) ActKind.MOVE else ActKind.COPY, (if (move) "Moved " else "Copied ") + naming(made.map { it.first.name }), "to " + placeName(dest), made.map { it.first.path to it.second })
                    UiMessage(text, "Undo") { undo(act) }
                }
            }
        }
    }

    // ---------------------------------------------------------------- a copy that was cut short

    fun resumeUnfinished() {
        val n = unfinished ?: return
        unfinished = null
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) { n.sources.mapNotNull { try { Fs.itemOf(it) } catch (t: Throwable) { null } } }
            if (items.isEmpty()) { dropNote(n); say("Those files are no longer there"); return@launch }
            transfer(items, n.dest, n.move, Conflict.REPLACE, skipSame = true) { }
        }
    }

    fun forgetUnfinished() {
        val n = unfinished ?: return
        unfinished = null
        dropNote(n)
    }

    private fun dropNote(n: CopyNote.Note) {
        viewModelScope.launch(Dispatchers.IO) {
            CopyNote.clear(ctx)
            Fs.sweepParts(n.dest, n.sources.map { nameOf(it) })
        }
    }

    // ---------------------------------------------------------------- undo

    /** Puts back what `act` did. Works from the message right after, or days later from History. */
    fun undo(act: Act) {
        runOp("Undoing") { o ->
            val now = HistoryLog.find(ctx, act.id)
            if (now == null || !now.canUndo) return@runOp UiMessage("This can't be undone any more", bad = true)
            var n = 0
            var gone = 0
            for ((was, at) in act.pairs.asReversed()) {
                if (!o.cb.isActive()) break
                val ok = try {
                    when (act.kind) {
                        ActKind.BIN -> Trash.entry(ctx, at)?.let { e -> Trash.restore(ctx, e) != null } ?: false
                        ActKind.MOVE, ActKind.RENAME, ActKind.HIDE -> {
                            val item = Fs.itemOf(at)
                            if (item == null) false else {
                                var back: String? = if (item.parent == parentOf(was)) item.path else Fs.move(item, parentOf(was), Conflict.KEEP_BOTH, o.cb)
                                if (!back.isNullOrEmpty() && nameOf(back) != nameOf(was)) {
                                    val moved = Fs.itemOf(back)
                                    if (moved != null) back = Fs.rename(moved, nameOf(was)) ?: back
                                }
                                val end = back
                                if (!end.isNullOrEmpty()) { o.onMain { Store.pathChanged(at, end) }; true } else false
                            }
                        }
                        // What was made goes to the recycle bin, never straight to nothing.
                        ActKind.COPY, ActKind.CREATE, ActKind.ZIP, ActKind.UNZIP -> {
                            val item = Fs.itemOf(at)
                            if (item == null) false else (Trash.canTrash(ctx, at) && Trash.moveToTrash(ctx, at) != null) || (item.viaShell && Fs.delete(item, o.cb))
                        }
                        else -> false
                    }
                } catch (t: Throwable) { false }
                if (ok) n++ else gone++
            }
            if (n > 0) HistoryLog.setUndone(ctx, act.id)
            when {
                n == 0 -> UiMessage("Those files have moved or gone since then", bad = true)
                gone > 0 -> UiMessage("Undone for ${plural(n)}. $gone had moved or gone since then")
                else -> UiMessage(if (act.kind == ActKind.BIN) "Back where it was" else "Undone")
            }
        }
    }

    /** How many of these would go to the recycle bin (the rest can only be deleted permanently). */
    fun trashableCount(items: List<FileItem>): Int =
        if (!Store.settings.useTrash) 0 else items.count { !it.viaShell && try { Trash.canTrash(ctx, it.path) } catch (t: Throwable) { false } }

    /** To the recycle bin at once when that works for all of them (it can be undone); otherwise `ask` is called. */
    fun binOrAsk(items: List<FileItem>, ask: () -> Unit) {
        viewModelScope.launch {
            val n = withContext(Dispatchers.IO) { trashableCount(items) }
            if (n == items.size) delete(items, permanent = false) else ask()
        }
    }

    /** The bin button in the photo viewer. A photo that can't go to the bin (bin off, or a drive without one) asks first. */
    fun binFromViewer(path: String, gone: () -> Unit) {
        viewModelScope.launch {
            val i = withContext(Dispatchers.IO) { Fs.itemOf(path) } ?: return@launch
            if (withContext(Dispatchers.IO) { trashableCount(listOf(i)) } == 1) { delete(listOf(i), permanent = false); gone() }
            else confirmPrompt = ConfirmPrompt("Delete for good?", "“${i.name}” can't be brought back after this.", "Delete") { delete(listOf(i), permanent = true); gone() }
        }
    }

    fun delete(items: List<FileItem>, permanent: Boolean) {
        if (items.isEmpty()) return
        for (p in panes) p.selection = emptySet()
        val useTrash = !permanent && Store.settings.useTrash
        // Off the screen straight away: the bin is a rename, and undo brings it back.
        if (useTrash) {
            val gone = items.mapTo(HashSet()) { it.path }
            for (p in panes) {
                val l = p.listing
                if (l != null && l.items.any { it.path in gone }) p.listing = l.copy(items = l.items.filter { it.path !in gone })
                if (p.searchResults.any { it.path in gone }) p.searchResults = p.searchResults.filter { it.path !in gone }
            }
        }
        runOp("Deleting " + naming(items.map { it.name }), big = !useTrash) { o ->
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
                    else -> { fail++; o.cb.onProblem(it.path, "It could not be deleted") }
                }
            }
            o.onMain { for (it in items) if (Store.tags.containsKey(it.path) && trashed.none { e -> e.originalPath == it.path }) Store.setTag(it.path, null) }
            val text = buildString {
                if (trashed.isNotEmpty()) append(naming(trashed.map { nameOf(it.originalPath) }) + " to the bin")
                if (gone > 0) { if (isNotEmpty()) append(", "); append("deleted " + plural(gone)) }
                if (fail > 0) { if (isNotEmpty()) append(", "); append("$fail could not be deleted") }
                if (isEmpty()) append("Nothing deleted")
            }.replaceFirstChar { it.uppercase() }
            if (gone > 0) HistoryLog.add(ctx, ActKind.DELETE, "Deleted " + plural(gone) + " for good", "", emptyList())
            if (trashed.isEmpty()) UiMessage(text) else {
                val act = HistoryLog.add(ctx, ActKind.BIN, "Moved " + naming(trashed.map { nameOf(it.originalPath) }) + " to the bin", "from " + placeName(items[0].parent), trashed.map { it.originalPath to it.trashPath })
                UiMessage(text, "Undo") { undo(act) }
            }
        }
    }

    fun rename(item: FileItem, newName: String) {
        if (newName == item.name) return
        for (p in panes) p.selection = emptySet()
        runOp("Renaming") { o ->
            val np = Fs.rename(item, newName)
            if (np == null) UiMessage("Couldn't rename it. That name may already be taken", bad = true) else {
                o.onMain { Store.pathChanged(item.path, np) }
                val act = HistoryLog.add(ctx, ActKind.RENAME, "Renamed “${item.name}”", "to “$newName”", listOf(item.path to np))
                MediaSync.scan(ctx, listOf(item.path, np), wait = false)
                UiMessage("Renamed to $newName", "Undo") { undo(act) }
            }
        }
    }

    /** Applies a batch rename: pairs of item and its new name. */
    fun batchRename(pairs: List<Pair<FileItem, String>>) {
        if (pairs.isEmpty()) return
        for (p in panes) p.selection = emptySet()
        runOp("Renaming " + plural(pairs.size)) { o ->
            val made = ArrayList<Pair<String, String>>()
            var fail = 0
            for ((it, name) in pairs) {
                if (!o.cb.isActive()) break
                o.cb.onProgress(it.name, 0)
                val np = Fs.rename(it, name)
                if (np == null) { fail++; o.cb.onProblem(it.path, "“$name” may already be taken") } else { made.add(it.path to np); o.onMain { Store.pathChanged(it.path, np) } }
            }
            val text = "Renamed " + plural(made.size) + if (fail > 0) ", $fail failed" else ""
            if (made.isEmpty()) UiMessage(text) else {
                val act = HistoryLog.add(ctx, ActKind.RENAME, "Renamed " + plural(made.size), "in " + placeName(pairs[0].first.parent), made)
                UiMessage(text, "Undo") { undo(act) }
            }
        }
    }

    fun mkdir(p: Pane, name: String) {
        val dir = p.loc.dirPath ?: return
        runOp("Creating folder") { o ->
            val np = Fs.mkdir(dir, name)
            if (np == null) UiMessage("Couldn't create the folder here", bad = true) else {
                HistoryLog.add(ctx, ActKind.CREATE, "Made the folder “$name”", "in " + placeName(dir), listOf(np to np))
                o.onMain { p.reveal = np }
                null
            }
        }
    }

    /** Makes a text file and opens it ready to type in. */
    fun newFile(p: Pane, name: String) {
        val dir = p.loc.dirPath ?: return
        runOp("Creating file") { o ->
            val np = Fs.createFile(dir, name)
            if (np == null) UiMessage("Couldn't create the file here", bad = true) else {
                HistoryLog.add(ctx, ActKind.CREATE, "Made “$name”", "in " + placeName(dir), listOf(np to np))
                val k = kindOfName(name)
                if (k == FileKind.TEXT || k == FileKind.CODE || k == FileKind.WEB || k == FileKind.OTHER) o.onMain { go(Dest.Text(np, false, edit = true)) }
                null
            }
        }
    }

    /** Adds or removes a leading dot, which is how Android hides files. */
    fun toggleHidden(items: List<FileItem>) {
        if (items.isEmpty()) return
        for (p in panes) p.selection = emptySet()
        runOp("Changing visibility") { o ->
            val made = ArrayList<Pair<String, String>>()
            for (it in items) {
                val newName = if (it.isHidden) it.name.trimStart('.') else "." + it.name
                if (newName.isEmpty() || newName == it.name) continue
                val np = Fs.rename(it, newName)
                if (np != null) { made.add(it.path to np); o.onMain { Store.pathChanged(it.path, np) } }
            }
            val hiding = items.any { !it.isHidden }
            val hint = if (!Store.settings.showHidden && hiding) ". Turn on Hidden files to see them" else ""
            val text = (if (hiding) "Hid " else "Showing ") + plural(made.size) + hint
            if (made.isEmpty()) UiMessage(text) else {
                val act = HistoryLog.add(ctx, ActKind.HIDE, (if (hiding) "Hid " else "Unhid ") + plural(made.size), "in " + placeName(items[0].parent), made)
                UiMessage(text, "Undo") { undo(act) }
            }
        }
    }

    fun compress(p: Pane, items: List<FileItem>, zipName: String, password: CharArray?) {
        if (items.isEmpty()) return
        if (items.any { it.viaShell }) { say("Copy these out of the protected folder first, then compress"); return }
        val dir = p.loc.dirPath ?: items.first().parent
        p.selection = emptySet()
        runOp("Zipping " + naming(items.map { it.name }), big = true) { o ->
            val base = if (zipName.endsWith(".zip", ignoreCase = true)) zipName else "$zipName.zip"
            val target = joinPath(dir, Fs.uniqueName(dir, base))
            val need = Fs.totalSize(items, o.cb.isActive)
            o.setTotal(need)
            if (Archives.createZip(items.map { it.path }, target, password, o.cb)) {
                val size = Fs.itemOf(target)?.size ?: 0L
                val act = HistoryLog.add(ctx, ActKind.ZIP, "Made “${nameOf(target)}”", "from " + plural(items.size), listOf(target to target))
                val saved = if (need > 0 && size in 1 until need) ", ${(100 - size * 100 / need)}% smaller" else ""
                UiMessage("Made ${nameOf(target)}, ${formatSize(size)}$saved", "Undo") { undo(act) }
            } else UiMessage(if (o.cb.isActive()) "Couldn't make the zip. There may not be enough room" else "Stopped", bad = o.cb.isActive())
        }
    }

    fun extract(item: FileItem, intoOwnFolder: Boolean, to: String? = null) {
        if (item.viaShell) { say("Copy this out of the protected folder first"); return }
        for (p in panes) p.selection = emptySet()
        runOp("Extracting “${item.name}”", big = true) { o ->
            val parent = to ?: item.parent
            val before = if (intoOwnFolder) emptySet() else File(parent).list()?.toHashSet() ?: emptySet()
            val dest = if (intoOwnFolder) joinPath(parent, Fs.uniqueName(parent, splitName(item.name).first.removeSuffix(".tar"))) else parent
            try {
                val n = Archives.extractAll(item.path, dest, null, o.cb)
                val made = if (intoOwnFolder) listOf(dest) else (File(parent).list() ?: emptyArray()).filter { it !in before }.map { joinPath(parent, it) }
                val act = HistoryLog.add(ctx, ActKind.UNZIP, "Extracted “${item.name}”", "to " + placeName(dest), made.map { it to it })
                UiMessage("Extracted " + plural(n, "file"), if (intoOwnFolder) "Open" else "Undo") { if (intoOwnFolder) browsePath(dest) else undo(act) }
            } catch (e: ArchivePasswordException) {
                UiMessage("This archive needs a password", "Open") { go(Dest.Archive(item.path)) }
            } catch (t: Throwable) {
                UiMessage(t.message ?: "Couldn't extract this archive", bad = true)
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
        runOp("Locking away " + naming(items.map { it.name }), big = true) { o ->
            o.setTotal(Fs.totalSize(items, o.cb.isActive))
            val n = Vault.importFiles(ctx, items.map { it.path }, true, o.cb)
            HistoryLog.add(ctx, ActKind.VAULT, "Moved " + plural(n, "file") + " into the vault", "", emptyList())
            UiMessage("Locked " + plural(n, "file") + " in the vault")
        }
    }

    fun share(items: List<FileItem>, stripLocation: Boolean) {
        val files = items.filter { !it.isDir && !it.viaShell }
        if (files.isEmpty()) { say("Folders can't be shared as they are. Zip them first"); return }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { Opener.share(ctx, files.map { it.path }, stripLocation) }
            if (!ok) say("No app can share this")
        }
    }

    // ---------------------------------------------------------------- opening files

    /** Opens a file with the right built-in viewer. `siblings` are the items shown around it (for next/previous). */
    fun open(item: FileItem, siblings: List<FileItem>) {
        if (item.isDir) { browsePath(item.path); return }
        if (item.ext == SetupText.EXT && !item.viaShell) { askSetup(item.path); return }
        // Never list files opened from the vault or from inside an archive.
        if (!isScratch(item.path)) Recents.open(item.path)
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
                    if (item.ext in setOf("docx", "odt", "rtf", "epub", "pptx", "xlsx", "csv", "tsv")) go(Dest.Office(path)) else external(path)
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
