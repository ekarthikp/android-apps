package com.karthik.unicorn

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/*
 * Everything Theme Studio can change, and where it is kept (SharedPreferences "look").
 * Compose state: a composable that reads LookStore.prefs recomposes when it changes. Write on the main thread.
 */

enum class IconStyle(val label: String) { PAPER("Paper"), TILE("Tiles"), LINE("Simple") }

enum class FontChoice(val label: String) { UNICORN("Unicorn"), ROUND("Rounded"), BOOK("Book"), MONO("Typewriter"), PHONE("Phone") }

enum class RowSize(val label: String) { COMPACT("Compact"), COSY("Cosy"), ROOMY("Roomy") }

enum class MotionLevel(val label: String) { LIVELY("Lively"), CALM("Calm"), OFF("Off") }

enum class SwipeAct(val label: String) {
    SHARE("Share"), DELETE("Delete"), COPY("Copy"), MOVE("Move"), RENAME("Rename"),
    STAR("Favourite"), TAG("Tag"), INFO("Details"), NONE("Nothing")
}

/** The parts of the home screen people can reorder and hide. */
enum class HomeBlock(val label: String, val hint: String) {
    JUST_IN("Just in", "The newest files on your phone, and which app saved them"),
    CONTINUE("Continue", "What you had open last"),
    BROWSE("Browse", "Images, videos, documents and so on"),
    PLACES("Places", "Your favourite folders"),
    TIDY("Tidy up", "How much space you could get back"),
    SMART("Smart folders and tags", "Saved searches and coloured tags"),
}

data class LookPrefs(
    /** A preset id, "phone" (the phone's own colours), or "mine:" + name. */
    val palette: String = "opal",
    val iconStyle: IconStyle = IconStyle.PAPER,
    /** true: every file type has its own colour. false: folders only. */
    val vivid: Boolean = true,
    /** Multiplies every corner radius: 0.2 sharp, 1 normal, 1.6 bubbly. */
    val corners: Float = 1f,
    val rows: RowSize = RowSize.COSY,
    val font: FontChoice = FontChoice.UNICORN,
    val textScale: Float = 1f,
    val motion: MotionLevel = MotionLevel.LIVELY,
    val haptics: Boolean = true,
    val glass: Boolean = true,
    val leftHand: Boolean = false,
    /** 0 soft, 1 normal, 2 high. */
    val contrast: Int = 1,
    val swipeRight: SwipeAct = SwipeAct.SHARE,
    val swipeLeft: SwipeAct = SwipeAct.DELETE,
    /** Terminal, hex, root access, app data and other expert tools. */
    val power: Boolean = false,
    val folderCounts: Boolean = true,
    /** Group headings (Today, Over 1 GB...) when sorting by date, size or type. */
    val headings: Boolean = true,
    /** Names under the pictures when a page holds nothing but photos and videos. */
    val photoNames: Boolean = false,
    /** PDF pages with light text on black. */
    val darkPages: Boolean = false,
    /** Books and documents: how big the letters are, in which font, and whether the screen stays on. */
    val readScale: Float = 1f,
    val readFont: FontChoice = FontChoice.BOOK,
    val readAwake: Boolean = true,
    /** Read copied files back and compare before a move deletes the original. */
    val verify: Boolean = true,
    val home: List<HomeBlock> = HomeBlock.entries.toList(),
)

class NamedPalette(val name: String, val seed: PaletteSeed)

/** A folder's own colour (0 = the theme's) and emoji ("" = none). */
data class FolderStyle(val color: Int = 0, val emoji: String = "") {
    val isEmpty: Boolean get() = color == 0 && emoji.isEmpty()
}

object LookStore {
    private const val SEP = "\u0001"
    private const val FOLDER_CAP = 500
    private var sp: SharedPreferences? = null

    var prefs by mutableStateOf(LookPrefs())
        private set
    var mine by mutableStateOf<List<NamedPalette>>(emptyList())
        private set
    var folders by mutableStateOf<Map<String, FolderStyle>>(emptyMap())
        private set
    /** While someone drags sliders in Theme Studio, their unsaved palette. */
    var draft by mutableStateOf<PaletteSeed?>(null)

    /** Bumped when the phone's own colours may have changed. */
    private var phoneSeed: PaletteSeed? = null

    fun init(ctx: Context) {
        if (sp != null) return
        val app = ctx.applicationContext
        val p = app.getSharedPreferences("look", Context.MODE_PRIVATE)
        // Someone who used Unicorn before 2.0 already knows the expert tools: do not hide them.
        val old = !p.contains("palette") && try {
            app.getSharedPreferences("unicorn", Context.MODE_PRIVATE).all.isNotEmpty()
        } catch (t: Throwable) { false }
        val d = LookPrefs()
        val swipesOff = old && !Store.settings.swipeActions
        prefs = LookPrefs(
            palette = p.getString("palette", d.palette) ?: d.palette,
            iconStyle = enumIn(p.getString("iconStyle", null), d.iconStyle),
            vivid = p.getBoolean("vivid", d.vivid),
            corners = p.getFloat("corners", d.corners).coerceIn(0.2f, 1.6f),
            rows = enumIn(p.getString("rows", null), d.rows),
            font = enumIn(p.getString("font", null), d.font),
            textScale = p.getFloat("textScale", d.textScale).coerceIn(0.85f, 1.3f),
            motion = enumIn(p.getString("motion", null), d.motion),
            haptics = p.getBoolean("haptics", d.haptics),
            glass = p.getBoolean("glass", d.glass),
            leftHand = p.getBoolean("leftHand", d.leftHand),
            contrast = p.getInt("contrast", d.contrast).coerceIn(0, 2),
            swipeRight = enumIn(p.getString("swipeRight", null), if (swipesOff) SwipeAct.NONE else d.swipeRight),
            swipeLeft = enumIn(p.getString("swipeLeft", null), if (swipesOff) SwipeAct.NONE else d.swipeLeft),
            power = p.getBoolean("power", old),
            folderCounts = p.getBoolean("folderCounts", d.folderCounts),
            headings = p.getBoolean("headings", d.headings),
            photoNames = p.getBoolean("photoNames", d.photoNames),
            darkPages = p.getBoolean("darkPages", d.darkPages),
            readScale = p.getFloat("readScale", d.readScale).coerceIn(0.7f, 2f),
            readFont = enumIn(p.getString("readFont", null), d.readFont),
            readAwake = p.getBoolean("readAwake", d.readAwake),
            verify = p.getBoolean("verify", d.verify),
            home = decodeHome(p.getString("home", null)),
        )
        mine = (p.getString("mine", "") ?: "").split("\n").mapNotNull { line ->
            val a = line.split(SEP)
            val seed = if (a.size == 2) PaletteSeed.parse(a[1]) else null
            if (seed == null || a[0].isBlank()) null else NamedPalette(a[0], seed)
        }
        folders = (p.getString("folders", "") ?: "").split("\n").mapNotNull { line ->
            val a = line.split(SEP)
            if (a.size != 3 || a[0].isEmpty()) null
            else a[0] to FolderStyle(a[1].toIntOrNull() ?: 0, a[2])
        }.toMap()
        sp = p
        phoneSeed = phoneColours(app)
        if (!p.contains("palette")) {
            if (!old) p.edit().putBoolean("newHere", true).apply()
            save(prefs)
        }
    }

    /** Someone who just installed Unicorn, until they answered (or there was nothing to ask) about a saved setup. */
    val newHere: Boolean get() = sp?.getBoolean("newHere", false) == true

    fun settledIn() { sp?.edit()?.putBoolean("newHere", false)?.apply() }

    /** The next init reads everything again: the stored values were replaced by a saved setup. */
    internal fun forget() { sp = null; draft = null }

    private inline fun <reified T : Enum<T>> enumIn(name: String?, def: T): T =
        try { if (name == null) def else enumValueOf<T>(name) } catch (e: Exception) { def }

    /** Unknown names are dropped; blocks added in a later version are shown at the end. "-" marks a hidden block. */
    private fun decodeHome(text: String?): List<HomeBlock> {
        if (text == null) return HomeBlock.entries.toList()
        val seen = HashSet<HomeBlock>()
        val out = ArrayList<HomeBlock>()
        for (raw in text.split(',')) {
            val hidden = raw.startsWith("-")
            val b = HomeBlock.entries.firstOrNull { it.name == raw.removePrefix("-") } ?: continue
            if (seen.add(b) && !hidden) out.add(b)
        }
        for (b in HomeBlock.entries) if (b !in seen) out.add(b)
        return out
    }

    fun update(change: (LookPrefs) -> LookPrefs) {
        prefs = change(prefs)
        save(prefs)
    }

    private fun save(v: LookPrefs) {
        val hidden = HomeBlock.entries.filter { it !in v.home }.map { "-" + it.name }
        sp?.edit()
            ?.putString("palette", v.palette)?.putString("iconStyle", v.iconStyle.name)?.putBoolean("vivid", v.vivid)
            ?.putFloat("corners", v.corners)?.putString("rows", v.rows.name)?.putString("font", v.font.name)
            ?.putFloat("textScale", v.textScale)?.putString("motion", v.motion.name)?.putBoolean("haptics", v.haptics)
            ?.putBoolean("glass", v.glass)?.putBoolean("leftHand", v.leftHand)?.putInt("contrast", v.contrast)
            ?.putString("swipeRight", v.swipeRight.name)?.putString("swipeLeft", v.swipeLeft.name)
            ?.putBoolean("power", v.power)?.putBoolean("folderCounts", v.folderCounts)
            ?.putBoolean("headings", v.headings)?.putBoolean("photoNames", v.photoNames)?.putBoolean("darkPages", v.darkPages)
            ?.putFloat("readScale", v.readScale)?.putString("readFont", v.readFont.name)?.putBoolean("readAwake", v.readAwake)?.putBoolean("verify", v.verify)
            ?.putString("home", (v.home.map { it.name } + hidden).joinToString(","))
            ?.apply()
    }

    /** The colours in use right now. */
    fun seed(): PaletteSeed = draft ?: seedOf(prefs.palette)

    fun seedOf(id: String): PaletteSeed {
        if (id.startsWith("mine:")) mine.firstOrNull { it.name == id.substring(5) }?.let { return it.seed }
        if (id == "phone") phoneSeed?.let { return it }
        return (presetById(id) ?: PalettePresets[0]).seed
    }

    fun nameOf(id: String): String = when {
        id.startsWith("mine:") -> id.substring(5)
        id == "phone" -> "Phone colours"
        else -> presetById(id)?.name ?: PalettePresets[0].name
    }

    val phoneAvailable: Boolean get() = phoneSeed != null

    /** Android 12+: the colours the phone picked from the wallpaper. */
    private fun phoneColours(ctx: Context): PaletteSeed? {
        if (Build.VERSION.SDK_INT < 31) return null
        return try {
            val r = ctx.resources
            fun c(id: Int): Int = r.getColor(id, null) or (0xff shl 24)
            PaletteSeed(
                accent = c(android.R.color.system_accent1_500), second = c(android.R.color.system_accent3_400),
                folder = c(android.R.color.system_accent1_300), tint = c(android.R.color.system_neutral2_500), tintAmount = 85,
            )
        } catch (t: Throwable) { null }
    }

    fun refreshPhone(ctx: Context) { phoneSeed = phoneColours(ctx.applicationContext) }

    /** Saves a palette under a name (replacing one with the same name) and switches to it. */
    fun saveMine(name: String, seed: PaletteSeed) {
        val n = name.replace(SEP, "").replace("\n", " ").trim().ifEmpty { "My palette" }.take(40)
        mine = mine.filter { it.name != n } + NamedPalette(n, seed)
        saveMineList()
        draft = null
        update { it.copy(palette = "mine:$n") }
    }

    fun deleteMine(name: String) {
        mine = mine.filter { it.name != name }
        saveMineList()
        if (prefs.palette == "mine:$name") update { it.copy(palette = "opal") }
    }

    private fun saveMineList() {
        sp?.edit()?.putString("mine", mine.joinToString("\n") { it.name + SEP + it.seed.code() })?.apply()
    }

    fun folder(path: String): FolderStyle? = folders[path]

    fun setFolder(path: String, style: FolderStyle) {
        if (path.isEmpty() || path.contains('\n') || path.contains(SEP)) return
        val m = LinkedHashMap(folders)
        m.remove(path)
        if (!style.isEmpty) m[path] = style.copy(emoji = style.emoji.replace(SEP, "").replace("\n", ""))
        while (m.size > FOLDER_CAP) m.remove(m.keys.firstOrNull() ?: break)
        folders = m
        saveFolders()
    }

    /** Call after a rename or move so the look follows the folder (and everything inside it). */
    fun pathChanged(old: String, new: String) {
        if (folders.keys.none { it == old || it.startsWith("$old/") }) return
        folders = folders.mapKeys { (k, _) -> if (k == old) new else if (k.startsWith("$old/")) new + k.substring(old.length) else k }
        saveFolders()
    }

    private fun saveFolders() {
        sp?.edit()?.putString("folders", folders.entries.joinToString("\n") { it.key + SEP + it.value.color + SEP + it.value.emoji })?.apply()
    }
}
