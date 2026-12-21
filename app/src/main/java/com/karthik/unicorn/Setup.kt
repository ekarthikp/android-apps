package com.karthik.unicorn

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.IOException

/** A setup file, with what is worth saying about it. */
class SetupFile internal constructor(val path: String, internal val content: SetupContent) {
    val saved: Long get() = content.saved
    val from: String get() = content.from

    private fun text(part: String, key: String): String = (content.parts[part]?.get(key) as? String).orEmpty()
    private fun count(part: String, key: String): Int = text(part, key).split('\n').count { it.isNotBlank() }

    /** "12 tags, 4 places and 2 palettes of your own" */
    val holds: String by lazy {
        fun some(n: Int, one: String, more: String): String? = if (n == 0) null else if (n == 1) "1 $one" else "$n $more"
        val list: List<String> = listOfNotNull(
            some(count("unicorn", "tags"), "tag", "tags"),
            some(count("unicorn", "bookmarks"), "place", "places"),
            some(count("look", "mine"), "palette of your own", "palettes of your own"),
            some(count("look", "folders"), "folder with its own look", "folders with their own look"),
            some(count("unicorn", "searches"), "saved search", "saved searches"),
        )
        if (list.isEmpty()) "colours and settings"
        else if (list.size == 1) list[0]
        else list.dropLast(1).joinToString(", ") + " and " + list.last()
    }

    val colours: PaletteSeed? by lazy {
        val id = text("look", "palette")
        if (id.startsWith("mine:")) text("look", "mine").split('\n').firstOrNull { it.startsWith(id.substring(5) + "\u0001") }?.let { PaletteSeed.parse(it) }
        else presetById(id)?.seed
    }
}

/** Writes, finds and applies setup files. */
object Setup {
    const val FILE = "Unicorn setup." + SetupText.EXT
    private const val MAX = 4L * 1024 * 1024

    private fun prefs(ctx: Context, part: String) = ctx.applicationContext.getSharedPreferences(part, Context.MODE_PRIVATE)

    private fun phoneName(ctx: Context): String {
        val given: String? = try { Settings.Global.getString(ctx.contentResolver, "device_name") } catch (t: Throwable) { null }
        return if (!given.isNullOrBlank()) given else Build.MANUFACTURER.replaceFirstChar { it.uppercase() } + " " + Build.MODEL
    }

    private fun text(ctx: Context): String =
        SetupText.write(SetupText.KEYS.keys.associateWith { part -> prefs(ctx, part).all }, System.currentTimeMillis(), phoneName(ctx))

    /** How things are now, to be able to go back to it. */
    internal fun now(ctx: Context): SetupContent? = try { SetupText.read(text(ctx)) } catch (t: Throwable) { null }

    /** Blocking. The path of the file, or null when it couldn't be written. */
    fun save(ctx: Context): String? = try {
        val dir = File(joinPath(Fs.primaryRoot(), "UnicornExplorer"))
        dir.mkdirs()
        val f = File(dir, FILE)
        val fresh = File(dir, "$FILE.new")
        fresh.writeText(text(ctx))
        if (!fresh.renameTo(f)) {
            f.delete()
            if (!fresh.renameTo(f)) { fresh.delete(); throw IOException("rename") }
        }
        f.absolutePath
    } catch (t: Throwable) { null }

    /** Blocking. null when it is something else, or damaged. */
    fun open(path: String): SetupFile? = try {
        val f = File(path)
        if (!f.isFile || f.length() > MAX) null else SetupText.read(f.readText())?.let { SetupFile(f.absolutePath, it) }
    } catch (t: Throwable) { null }

    /** Blocking. The newest one in the folders where such a file ends up: saved here, sent by Quick Share or a chat, copied by hand. */
    fun find(): SetupFile? {
        val root = Fs.primaryRoot()
        return listOf("UnicornExplorer", "Download", "Download/Quick Share", "Documents", "")
            .flatMap { d -> (try { File(joinPath(root, d)).listFiles() } catch (t: Throwable) { null })?.toList().orEmpty() }
            .filter { it.name.endsWith("." + SetupText.EXT, ignoreCase = true) }
            .take(40).mapNotNull { open(it.absolutePath) }.maxByOrNull { it.saved }
    }

    /** Main thread. Puts the values in and shows them at once. exact: settings the file doesn't mention go back to how they came. */
    internal fun apply(ctx: Context, c: SetupContent, exact: Boolean) {
        for ((part, allowed) in SetupText.KEYS) {
            val values = c.parts[part]
            if (values == null && !exact) continue
            val e = prefs(ctx, part).edit()
            if (exact) for (k in allowed.keys) e.remove(k)
            for ((k, v) in values.orEmpty()) when (v) {
                is Boolean -> e.putBoolean(k, v)
                is Int -> e.putInt(k, v)
                is Float -> e.putFloat(k, v)
                is String -> e.putString(k, v)
            }
            e.apply()
        }
        Store.reload(ctx)
        TextEditorPrefs.reload(ctx)
    }
}

@Composable
private fun SetupLine(s: SetupFile) {
    val look = LocalLook.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        val c = s.colours
        if (c != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (x in listOf(c.accent, c.second, c.folder)) Box(Modifier.size(18.dp).clip(CircleShape).background(Color(x)))
            }
            Spacer(Modifier.width(14.dp))
        }
        Text(
            listOf(if (s.saved > 0) "Saved " + formatDay(s.saved) else "", if (s.from.isNotBlank()) "on " + s.from else "").filter { it.isNotEmpty() }.joinToString(" ").replaceFirstChar { it.uppercase() },
            style = look.small, modifier = Modifier.weight(1f),
        )
    }
}

/** Asked when a setup file is tapped or picked. */
@Composable
fun SetupSheet(vm: ExplorerViewModel, s: SetupFile) {
    val look = LocalLook.current
    USheet({ vm.setupAsked = null }, "Bring this setup back?") {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            SetupLine(s)
            Spacer(Modifier.height(14.dp))
            Text("It holds " + s.holds + ".", style = look.body)
            Spacer(Modifier.height(6.dp))
            Text("It takes the place of how Unicorn is set up now. Your files aren't touched, and you can undo it.", style = look.small)
            Spacer(Modifier.height(18.dp))
            Btn("Bring it back", Modifier.fillMaxWidth()) { vm.useSetup(s) }
            Spacer(Modifier.height(8.dp))
            Btn("Not now", Modifier.fillMaxWidth(), kind = BtnKind.QUIET) { vm.setupAsked = null }
        }
    }
}

/** After saving: where it is, and what to do with it. */
@Composable
fun SetupSavedSheet(path: String, onShare: () -> Unit, onShow: () -> Unit, onDismiss: () -> Unit) {
    val look = LocalLook.current
    USheet(onDismiss, "Your setup is saved") {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Text("It's in " + nameOf(parentOf(path)) + " as “" + nameOf(path) + "”. On another phone, put it in Download before you open Unicorn there for the first time: it will offer to bring everything back.", style = look.body)
            Spacer(Modifier.height(10.dp))
            Text("Files in the vault are not in it. Take them out of the vault first if you're leaving this phone or removing Unicorn.", style = look.small)
            Spacer(Modifier.height(18.dp))
            Btn("Send it", Modifier.fillMaxWidth(), icon = Ic.Share, onClick = onShare)
            Spacer(Modifier.height(8.dp))
            Btn("Show the file", Modifier.fillMaxWidth(), kind = BtnKind.QUIET, onClick = onShow)
        }
    }
}

/** On the home screen of a fresh install, when a setup file is already on the phone. */
@Composable
fun SetupCard(vm: ExplorerViewModel, s: SetupFile) {
    val look = LocalLook.current
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(look.panelShape).background(look.panel).padding(16.dp)) {
        Text("Used Unicorn before?", style = look.subheading)
        Spacer(Modifier.height(4.dp))
        Text("There's a saved setup on this phone, with " + remember(s) { s.holds } + ".", style = look.small.copy(color = look.ink))
        Spacer(Modifier.height(10.dp))
        SetupLine(s)
        Spacer(Modifier.height(14.dp))
        Row {
            Btn("Bring it back", small = true) { vm.useSetup(s) }
            Spacer(Modifier.width(6.dp))
            Btn("Start fresh", kind = BtnKind.QUIET, small = true) { vm.startFresh() }
        }
    }
}
