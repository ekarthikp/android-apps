package com.karthik.unicorn

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class ThemeMode(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark"), AMOLED("Black") }

enum class AccessMode(val label: String) { NONE("Off"), SHIZUKU("Shizuku"), ROOT("Root") }

data class AppSettings(
    val showHidden: Boolean = false,
    val grid: Boolean = false,
    val sortBy: SortBy = SortBy.NAME,
    val sortAsc: Boolean = true,
    val foldersFirst: Boolean = true,
    val theme: ThemeMode = ThemeMode.DARK,
    val accent: Int = 0,
    val useTrash: Boolean = true,
    val thumbs: Boolean = true,
    val swipeActions: Boolean = true,
    val dualPane: Boolean = true,
    /** false (default): plain grey icons with one accent. true: a colour per file type. */
    val colorful: Boolean = false,
    /** Use the Shizuku helper process for protected folders (much faster). Off = the old shell commands only. */
    val fastHelper: Boolean = true,
    val access: AccessMode = AccessMode.NONE,
    val aiModelPath: String = "",
    val aiUseGpu: Boolean = false,
    /** Grid thumbnail size: 0 small, 1 medium (default), 2 large. */
    val gridSize: Int = 1,
)

/**
 * A folder's own view settings. A null field means "use the app-wide setting".
 * Stored as a 4-character code: view (l/g), sort (n/s/d/t), order (a/z), folders first (f/m); '-' = not set.
 */
data class FolderViewPref(
    val grid: Boolean? = null,
    val sortBy: SortBy? = null,
    val sortAsc: Boolean? = null,
    val foldersFirst: Boolean? = null,
) {
    val isEmpty: Boolean get() = grid == null && sortBy == null && sortAsc == null && foldersFirst == null
    val hasSort: Boolean get() = sortBy != null || sortAsc != null || foldersFirst != null

    fun encode(): String = buildString {
        append(when (grid) { true -> 'g'; false -> 'l'; null -> '-' })
        append(when (sortBy) { SortBy.NAME -> 'n'; SortBy.SIZE -> 's'; SortBy.DATE -> 'd'; SortBy.TYPE -> 't'; null -> '-' })
        append(when (sortAsc) { true -> 'a'; false -> 'z'; null -> '-' })
        append(when (foldersFirst) { true -> 'f'; false -> 'm'; null -> '-' })
    }

    companion object {
        fun decode(code: String): FolderViewPref? {
            if (code.length < 4) return null
            val v = FolderViewPref(
                grid = when (code[0]) { 'g' -> true; 'l' -> false; else -> null },
                sortBy = when (code[1]) { 'n' -> SortBy.NAME; 's' -> SortBy.SIZE; 'd' -> SortBy.DATE; 't' -> SortBy.TYPE; else -> null },
                sortAsc = when (code[2]) { 'a' -> true; 'z' -> false; else -> null },
                foldersFirst = when (code[3]) { 'f' -> true; 'm' -> false; else -> null },
            )
            return if (v.isEmpty) null else v
        }
    }
}

/** A saved search that shows up as a smart folder. kind is a FileKind name or "" for any. */
data class SavedSearch(
    val name: String,
    val query: String,
    val root: String,
    val kind: String = "",
    val minSize: Long = 0,
    val days: Int = 0,
)

/**
 * App-wide settings and small user data, kept in SharedPreferences.
 * All fields are Compose state, so composables that read them recompose on change.
 * Read from any thread; write (update / toggle / set...) from the main thread only.
 */
object Store {
    private const val SEP = "\u0001"
    private lateinit var sp: SharedPreferences
    private var ready = false

    var settings by mutableStateOf(AppSettings())
        private set
    var bookmarks by mutableStateOf<List<String>>(emptyList())
        private set
    /** path -> tag colour index (see TagColors in Theme.kt) */
    var tags: Map<String, Int> by mutableStateOf<Map<String, Int>>(emptyMap())
        private set
    var savedSearches by mutableStateOf<List<SavedSearch>>(emptyList())
        private set
    /** folder path -> FolderViewPref code, oldest first. At most FOLDER_VIEW_CAP entries. */
    var folderViews by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    private const val FOLDER_VIEW_CAP = 300

    fun init(ctx: Context) {
        if (ready) return
        sp = ctx.applicationContext.getSharedPreferences("unicorn", Context.MODE_PRIVATE)
        settings = AppSettings(
            showHidden = sp.getBoolean("showHidden", false),
            grid = sp.getBoolean("grid", false),
            sortBy = enumOr(sp.getString("sortBy", null), SortBy.NAME),
            sortAsc = sp.getBoolean("sortAsc", true),
            foldersFirst = sp.getBoolean("foldersFirst", true),
            theme = enumOr(sp.getString("theme", null), ThemeMode.DARK),
            accent = sp.getInt("accent", 0),
            useTrash = sp.getBoolean("useTrash", true),
            thumbs = sp.getBoolean("thumbs", true),
            swipeActions = sp.getBoolean("swipeActions", true),
            dualPane = sp.getBoolean("dualPane", true),
            colorful = sp.getBoolean("colorful", false),
            fastHelper = sp.getBoolean("fastHelper", true),
            access = enumOr(sp.getString("access", null), AccessMode.NONE),
            aiModelPath = sp.getString("aiModelPath", "") ?: "",
            aiUseGpu = sp.getBoolean("aiUseGpu", false),
            gridSize = sp.getInt("gridSize", 1).coerceIn(0, 2),
        )
        bookmarks = (sp.getString("bookmarks", "") ?: "").split("\n").filter { it.isNotBlank() }
        tags = (sp.getString("tags", "") ?: "").split("\n").mapNotNull { line ->
            val p = line.split(SEP)
            val idx = p.getOrNull(1)?.toIntOrNull()
            if (p.size == 2 && idx != null) p[0] to idx else null
        }.toMap()
        savedSearches = (sp.getString("searches", "") ?: "").split("\n").mapNotNull { line ->
            val p = line.split(SEP)
            if (p.size == 6) SavedSearch(p[0], p[1], p[2], p[3], p[4].toLongOrNull() ?: 0, p[5].toIntOrNull() ?: 0) else null
        }
        val views = LinkedHashMap<String, String>()
        for (line in (sp.getString("folderViews", "") ?: "").split("\n")) {
            val p = line.split(SEP)
            if (p.size == 2 && p[0].isNotEmpty() && FolderViewPref.decode(p[1]) != null) views[p[0]] = p[1]
        }
        folderViews = views
        ready = true
        LookStore.init(ctx)
        Recents.init(ctx)
        Motion.init(ctx)
    }

    private inline fun <reified T : Enum<T>> enumOr(name: String?, def: T): T =
        try { if (name == null) def else enumValueOf<T>(name) } catch (e: Exception) { def }

    fun update(change: (AppSettings) -> AppSettings) {
        val s = change(settings)
        settings = s
        if (!ready) return
        sp.edit()
            .putBoolean("showHidden", s.showHidden).putBoolean("grid", s.grid)
            .putString("sortBy", s.sortBy.name).putBoolean("sortAsc", s.sortAsc)
            .putBoolean("foldersFirst", s.foldersFirst).putString("theme", s.theme.name)
            .putInt("accent", s.accent).putBoolean("useTrash", s.useTrash)
            .putBoolean("thumbs", s.thumbs).putBoolean("swipeActions", s.swipeActions)
            .putBoolean("dualPane", s.dualPane).putBoolean("colorful", s.colorful).putBoolean("fastHelper", s.fastHelper).putString("access", s.access.name)
            .putString("aiModelPath", s.aiModelPath).putBoolean("aiUseGpu", s.aiUseGpu)
            .putInt("gridSize", s.gridSize)
            .apply()
    }

    fun isBookmarked(path: String): Boolean = path in bookmarks

    fun toggleBookmark(path: String) {
        bookmarks = if (path in bookmarks) bookmarks - path else bookmarks + path
        if (ready) sp.edit().putString("bookmarks", bookmarks.joinToString("\n")).apply()
    }

    /** index = null removes the tag. */
    fun setTag(path: String, index: Int?) {
        tags = if (index == null) tags - path else tags + (path to index)
        saveTags()
    }

    /** Call after a rename or move so the tag and bookmark follow the file. */
    fun pathChanged(oldPath: String, newPath: String) {
        LookStore.pathChanged(oldPath, newPath)
        Recents.pathChanged(oldPath, newPath)
        val t = tags[oldPath]
        if (t != null) { tags = tags - oldPath + (newPath to t); saveTags() }
        if (oldPath in bookmarks) {
            bookmarks = bookmarks.map { if (it == oldPath) newPath else it }
            if (ready) sp.edit().putString("bookmarks", bookmarks.joinToString("\n")).apply()
        }
    }

    private fun saveTags() {
        if (ready) sp.edit().putString("tags", tags.entries.joinToString("\n") { it.key + SEP + it.value }).apply()
    }

    fun addSavedSearch(s: SavedSearch) {
        savedSearches = savedSearches.filter { it.name != s.name } + s
        saveSearches()
    }

    fun removeSavedSearch(name: String) {
        savedSearches = savedSearches.filter { it.name != name }
        saveSearches()
    }

    private fun saveSearches() {
        if (!ready) return
        val text = savedSearches.joinToString("\n") {
            listOf(it.name, it.query, it.root, it.kind, it.minSize.toString(), it.days.toString()).joinToString(SEP)
        }
        sp.edit().putString("searches", text).apply()
    }

    /** The folder's own view settings, or null when it follows the app-wide ones. */
    fun folderView(path: String): FolderViewPref? {
        val code: String = folderViews[path] ?: return null
        return FolderViewPref.decode(code)
    }

    /** Sets (or with null / an empty value, removes) a folder's own view settings. Newest entries are kept. */
    fun setFolderView(path: String, v: FolderViewPref?) {
        if (path.isEmpty() || path.contains('\n') || path.contains(SEP)) return
        val m = LinkedHashMap(folderViews)
        m.remove(path)
        if (v != null && !v.isEmpty) m[path] = v.encode()
        while (m.size > FOLDER_VIEW_CAP) {
            val oldest = m.keys.firstOrNull() ?: break
            m.remove(oldest)
        }
        folderViews = m
        if (ready) sp.edit().putString("folderViews", m.entries.joinToString("\n") { it.key + SEP + it.value }).apply()
    }

    /** Grid or list for a folder (null path = not a folder): the folder's own choice, else the app-wide one. */
    fun gridFor(path: String?): Boolean = (if (path == null) null else folderView(path)?.grid) ?: settings.grid
}
