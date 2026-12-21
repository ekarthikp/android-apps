package com.karthik.unicorn

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.IconButton
import androidx.compose.ui.unit.em
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------- shared helpers

/** Duration and video size read with MediaMetadataRetriever. */
internal data class MediaInfo(val durationMs: Long, val width: Int, val height: Int)

/** Blocking. Null when the file is not readable media. */
internal fun readMediaInfo(path: String): MediaInfo? {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(path)
        val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        if (rot == 90 || rot == 270) MediaInfo(d, h, w) else MediaInfo(d, w, h)
    } catch (t: Throwable) {
        null
    } finally {
        try { r.release() } catch (t: Throwable) { }
    }
}

/** Blocking. Pixel size of an image file, or null. */
internal fun readImageSize(path: String): Pair<Int, Int>? = try {
    val o = BitmapFactory.Options()
    o.inJustDecodeBounds = true
    BitmapFactory.decodeFile(path, o)
    if (o.outWidth > 0 && o.outHeight > 0) {
        val rot = Thumbs.exifRotation(path)
        if (rot == 90 || rot == 270) o.outHeight to o.outWidth else o.outWidth to o.outHeight
    } else null
} catch (t: Throwable) { null }

/** Package name, version name and app label of an APK file. */
internal data class ApkInfo(val pkg: String, val version: String, val label: String)

/** Blocking. */
internal fun readApkInfo(ctx: Context, path: String): ApkInfo? = try {
    val pm = ctx.packageManager
    val pi = pm.getPackageArchiveInfo(path, 0)
    if (pi == null) null else {
        val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else {
            @Suppress("DEPRECATION")
            pi.versionCode.toLong()
        }
        val ai = pi.applicationInfo
        var label = ""
        if (ai != null) {
            ai.sourceDir = path
            ai.publicSourceDir = path
            label = try { ai.loadLabel(pm).toString() } catch (t: Throwable) { "" }
        }
        ApkInfo(pi.packageName ?: "", (pi.versionName ?: "?") + " ($code)", label)
    }
} catch (t: Throwable) { null }

internal fun copyText(ctx: Context, label: String, text: String) {
    try {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        toast(ctx, "Copied")
    } catch (t: Throwable) {
        toast(ctx, "Could not copy")
    }
}

private fun typeLabel(item: FileItem): String = when {
    item.isDir -> "Folder"
    item.ext.isEmpty() -> "File"
    else -> item.ext.uppercase(Locale.ROOT) + " " + when (item.kind) {
        FileKind.IMAGE -> "image"
        FileKind.VIDEO -> "video"
        FileKind.AUDIO -> "audio"
        FileKind.PDF -> "document"
        FileKind.DOC -> "document"
        FileKind.SHEET -> "spreadsheet"
        FileKind.SLIDE -> "presentation"
        FileKind.TEXT -> "text file"
        FileKind.CODE -> "source file"
        FileKind.WEB -> "web page"
        FileKind.APK -> "app package"
        FileKind.ARCHIVE -> "archive"
        FileKind.MODEL -> "AI model"
        else -> "file"
    }
}

/** A path as people say it: "Internal storage, Documents, House". */
internal fun placePath(path: String): String {
    val root = try { Fs.primaryRoot() } catch (t: Throwable) { "" }
    val p = if (root.isNotEmpty() && (path == root || path.startsWith("$root/"))) "Internal storage" + path.removePrefix(root) else path.removePrefix("/storage/")
    return p.trim('/').split('/').filter { it.isNotEmpty() }.joinToString("  ›  ").ifEmpty { "/" }
}

/** One fact about a file. With `onClick` it can be copied. */
@Composable
internal fun InfoLine(label: String, value: String, onClick: (() -> Unit)? = null) {
    val look = LocalLook.current
    val m = Modifier.fillMaxWidth().then(if (onClick != null) Modifier.press(shrink = 0.985f, onClick = onClick) else Modifier).padding(horizontal = 20.dp, vertical = 8.dp)
    Row(m) {
        Text(label, style = look.small.copy(lineHeight = look.body.lineHeight), modifier = Modifier.width(104.dp))
        Text(value, style = look.body.copy(fontSize = 15.sp), modifier = Modifier.weight(1f))
        if (onClick != null) Icon(Ic.Copy, contentDescription = "Copy", tint = look.mute, modifier = Modifier.padding(start = 10.dp).size(19.dp))
    }
}

private data class FileFlags(val readable: Boolean, val writable: Boolean)

/** Everything extra a single item can show; loaded in the background. */
private data class Extras(
    val flags: FileFlags? = null,
    val image: Pair<Int, Int>? = null,
    val media: MediaInfo? = null,
    val apk: ApkInfo? = null,
)

private fun loadExtras(ctx: Context, item: FileItem): Extras {
    val f = File(item.path)
    val flags = try { FileFlags(f.canRead(), f.canWrite()) } catch (t: Throwable) { null }
    if (item.isDir || item.viaShell) return Extras(flags)
    return when (item.kind) {
        FileKind.IMAGE -> Extras(flags, image = readImageSize(item.path))
        FileKind.VIDEO, FileKind.AUDIO -> Extras(flags, media = readMediaInfo(item.path))
        FileKind.APK -> Extras(flags, apk = readApkInfo(ctx, item.path))
        else -> Extras(flags)
    }
}

// ---------------------------------------------------------------- details

@Composable
fun PropertiesDialog(items: List<FileItem>, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val alive = remember { AtomicBoolean(true) }
    DisposableEffect(Unit) { onDispose { alive.set(false) } }
    USheet(onDismiss, if (items.size == 1) null else countLabel(items.size) + " items") {
        if (items.size == 1) SingleProperties(ctx, items[0], alive) else MultiProperties(items, alive)
    }
}

@Composable
private fun MultiProperties(items: List<FileItem>, alive: AtomicBoolean) {
    val total: Long? by produceState<Long?>(initialValue = null, items) {
        value = withContext(Dispatchers.IO) { try { Fs.totalSize(items) { alive.get() } } catch (t: Throwable) { -1L } }
    }
    val folders = items.count { it.isDir }
    val files = items.size - folders
    val t: Long? = total
    InfoLine("Size", if (t == null) "Adding it up…" else if (t < 0) "Couldn't be read" else formatSize(t))
    InfoLine("What", listOf(if (files > 0) countLabel(files) + (if (files == 1) " file" else " files") else "", if (folders > 0) countLabel(folders) + (if (folders == 1) " folder" else " folders") else "").filter { it.isNotEmpty() }.joinToString(" and "))
    val parents = items.map { it.parent }.distinct()
    InfoLine("Where", if (parents.size == 1) placePath(parents[0]) else countLabel(parents.size) + " different folders")
}

@Composable
private fun SingleProperties(ctx: Context, item: FileItem, alive: AtomicBoolean) {
    val look = LocalLook.current
    val stats by produceState<DirStats?>(initialValue = null, item.path) {
        if (item.isDir) value = withContext(Dispatchers.IO) { try { Fs.dirStats(item.path) { alive.get() } } catch (t: Throwable) { null } }
    }
    val extras by produceState(initialValue = Extras(), item.path) {
        value = withContext(Dispatchers.IO) { try { loadExtras(ctx, item) } catch (t: Throwable) { Extras() } }
    }
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        FileThumb(item, 64.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, style = look.subheading, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(typeLabel(item), style = look.small)
        }
    }
    if (item.isDir) {
        val s = stats
        InfoLine("Size", if (s == null) "Adding it up…" else formatSize(s.bytes))
        if (s != null) InfoLine("Inside", countLabel(s.files) + (if (s.files == 1) " file" else " files") + (if (s.folders > 0) " in " + countLabel(s.folders) + (if (s.folders == 1) " folder" else " folders") else ""))
    } else InfoLine("Size", formatSize(item.size) + if (item.size >= 1024) ", " + String.format(Locale.getDefault(), "%,d", item.size) + " bytes" else "")
    extras.image?.let { InfoLine("Picture", "${it.first} by ${it.second}") }
    extras.media?.let { m ->
        if (m.durationMs > 0) InfoLine("Length", formatDuration(m.durationMs))
        if (m.width > 0 && m.height > 0) InfoLine("Picture", "${m.width} by ${m.height}")
    }
    extras.apk?.let { a ->
        if (a.label.isNotEmpty()) InfoLine("App", a.label + ", version " + a.version)
        InfoLine("Package", a.pkg, onClick = { copyText(ctx, "Package", a.pkg) })
    }
    if (item.modified > 0) InfoLine("Changed", formatDate(item.modified))
    InfoLine("Where", placePath(item.parent))
    InfoLine("Path", item.path, onClick = { copyText(ctx, "Path", item.path) })
    val fl = extras.flags
    if (item.viaShell) InfoLine("Access", "Through Shizuku or root")
    else if (fl != null && !fl.readable) InfoLine("Access", "Android doesn't let Unicorn read this")
    else if (fl != null && !fl.writable) InfoLine("Access", "Can be read, but not changed")
    if (!item.isDir && !item.viaShell) {
        var open: Boolean by remember { mutableStateOf(false) }
        if (!open) SheetRow(Ic.Verified, "Check the file is intact", "Compares it with a checksum") { open = true }
        else Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) { ChecksumSection(ctx, item, alive) }
    }
}

@Composable
private fun ChecksumSection(ctx: Context, item: FileItem, alive: AtomicBoolean) {
    val look = LocalLook.current
    val scope = rememberCoroutineScope()
    var algo: String by remember { mutableStateOf("") }
    var result: String? by remember { mutableStateOf<String?>(null) }
    var running: Boolean by remember { mutableStateOf(false) }
    var error: String? by remember { mutableStateOf<String?>(null) }
    var expected: String by remember { mutableStateOf("") }
    val runFlag = remember { mutableStateOf(AtomicBoolean(true)) }

    fun work(a: String) {
        runFlag.value.set(false)
        val flag = AtomicBoolean(true)
        runFlag.value = flag
        algo = a
        result = null
        error = null
        running = true
        scope.launch {
            val r = withContext(Dispatchers.IO) { try { Fs.checksum(item.path, a) { flag.get() && alive.get() } } catch (t: Throwable) { null } }
            if (flag.get()) {
                running = false
                if (r == null) error = "The file couldn't be read" else result = r
            }
        }
    }

    Text("Is this file intact?", style = look.subheading)
    Text("Paste the checksum from the website you got it from. If they match, not one byte is different.", style = look.small)
    Spacer(Modifier.height(10.dp))
    Field(
        expected, { t: String ->
            expected = t
            // Its length says which kind it is, so nobody has to know.
            val kind = when (t.trim().replace(" ", "").length) { 32 -> "MD5"; 40 -> "SHA-1"; 64 -> "SHA-256"; else -> "" }
            if (kind.isNotEmpty() && kind != algo) work(kind)
        },
        "Paste a checksum", icon = Ic.Paste, ime = ImeAction.Done, tag = "checksum",
    )
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (a in listOf("MD5", "SHA-1", "SHA-256")) Chip(a, algo == a) { work(a) }
    }
    if (running) HornProgress(-1f, Modifier.padding(vertical = 14.dp), height = 16.dp)
    error?.let { Text(it, style = look.small.copy(color = look.danger), modifier = Modifier.padding(top = 10.dp)) }
    val r = result
    if (r != null) {
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            SelectionContainer(Modifier.weight(1f)) { Text(r, style = look.small.copy(fontFamily = Fonts.mono, color = look.ink)) }
            IconButton(onClick = { copyText(ctx, algo, r) }) { Icon(Ic.Copy, contentDescription = "Copy", tint = look.mute) }
        }
        val want = expected.trim().lowercase(Locale.ROOT).replace(" ", "")
        if (want.isNotEmpty()) {
            val ok = want == r
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                Icon(if (ok) Ic.CheckCircle else Ic.Warning, contentDescription = null, tint = if (ok) look.good else look.danger, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(9.dp))
                Text(if (ok) "They match. The file is intact." else "They don't match. Download the file again.", style = look.label.copy(color = if (ok) look.good else look.danger))
            }
        }
    }
}

// ---------------------------------------------------------------- rename many

private fun modeName(m: RenameMode): String = when (m) {
    RenameMode.PATTERN -> "Number them"
    RenameMode.REPLACE -> "Find and replace"
    RenameMode.AFFIX -> "Add text"
    RenameMode.CASE -> "Capitals"
}

/** Renames many files at once. The new names are shown as they will be, before anything happens. */
@Composable
fun BatchRenameDialog(items: List<FileItem>, onDismiss: () -> Unit, onApply: (List<Pair<FileItem, String>>) -> Unit) {
    val look = LocalLook.current
    var mode: RenameMode by remember { mutableStateOf(RenameMode.PATTERN) }
    // The folder's name with a number is what most people want for a set of photos.
    var base: String by remember { mutableStateOf(items.map { nameOf(it.parent) }.distinct().singleOrNull()?.takeIf { it.length < 40 } ?: "") }
    var numberFirst: Boolean by remember { mutableStateOf(false) }
    val digits = "{n" + (if (items.size > 999) ":4" else if (items.size > 99) ":3" else if (items.size > 9) ":2" else "") + "}"
    val pattern = if (base.contains("{n")) base else if (base.isBlank()) digits else if (numberFirst) digits + " " + base.trim() else base.trim() + " " + digits
    var startText: String by remember { mutableStateOf("1") }
    var find: String by remember { mutableStateOf("") }
    var replace: String by remember { mutableStateOf("") }
    var regex: Boolean by remember { mutableStateOf(false) }
    var ignoreCase: Boolean by remember { mutableStateOf(true) }
    var includeExt: Boolean by remember { mutableStateOf(false) }
    var caseStyle: CaseStyle by remember { mutableStateOf(CaseStyle.TITLE) }
    var prefix: String by remember { mutableStateOf("") }
    var suffix: String by remember { mutableStateOf("") }

    val sources = remember(items) { items.map { RenameSource(it.name, it.isDir, it.modified, it.parent, nameOf(it.parent)) } }
    val existing: Map<String, Collection<String>>? by produceState<Map<String, Collection<String>>?>(initialValue = null, items) {
        value = withContext(Dispatchers.IO) {
            val out = HashMap<String, Collection<String>>()
            for (dir in items.map { it.parent }.distinct()) {
                out[dir] = try {
                    val names = File(dir).list()
                    names?.toList() ?: Fs.list(dir).items.map { it.name }
                } catch (t: Throwable) { emptyList() }
            }
            out
        }
    }
    val rule = RenameRule(
        mode = mode, pattern = pattern, start = startText.trim().toIntOrNull() ?: 1, step = 1,
        find = find, replace = replace, regex = regex, ignoreCase = ignoreCase, includeExt = includeExt, case = caseStyle, prefix = prefix, suffix = suffix,
    )
    val ex = existing
    val rows = remember(rule, ex, sources) { RenamePlan.plan(sources, rule, ex ?: emptyMap()) }
    val problems = rows.count { it.problem != null }
    val changes = rows.count { it.changed && it.problem == null }

    USheet(onDismiss, "Rename ${countLabel(items.size)} items", scroll = false) {
        Column(Modifier.fillMaxHeight(0.92f).imePadding()) {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
                item(key = "how") {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (m in listOf(RenameMode.PATTERN, RenameMode.REPLACE, RenameMode.AFFIX, RenameMode.CASE)) Chip(modeName(m), mode == m) { mode = m }
                    }
                    Spacer(Modifier.height(12.dp))
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        when (mode) {
                            RenameMode.PATTERN -> {
                                Field(base, { base = it }, "New name", icon = Ic.Rename, ime = ImeAction.Done, tag = "pattern")
                                Segmented(listOf("Number after", "Number in front"), if (numberFirst) 1 else 0) { i: Int -> numberFirst = i == 1 }
                                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Put in", style = look.small)
                                    for ((t, l) in listOf("{name}" to "The old name", "{date}" to "The date")) Chip(l, base.contains(t)) { base = if (base.contains(t)) base.replace(t, "").replace("  ", " ").trim() else (base.trim() + " " + t).trim() }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Start counting at", style = look.name, modifier = Modifier.weight(1f))
                                    Field(startText, { t: String -> startText = t.filter { c -> c.isDigit() }.take(7) }, "1", Modifier.width(120.dp), icon = null, ime = ImeAction.Done, tag = "start")
                                }
                            }
                            RenameMode.REPLACE -> {
                                Field(find, { find = it }, "Find", ime = ImeAction.Next, tag = "find")
                                Field(replace, { replace = it }, "Replace with", icon = Ic.Swap, ime = ImeAction.Done, tag = "replace")
                                CheckRow("Capitals matter", !ignoreCase) { ignoreCase = !it }
                                CheckRow("Change the ending too", includeExt) { includeExt = it }
                                if (look.prefs.power) CheckRow("Regular expression", regex) { regex = it }
                            }
                            RenameMode.CASE -> Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (c in CaseStyle.entries) Chip(c.label, caseStyle == c) { caseStyle = c }
                            }
                            RenameMode.AFFIX -> {
                                Field(prefix, { prefix = it }, "In front of the name", icon = Ic.Add, ime = ImeAction.Next, tag = "prefix")
                                Field(suffix, { suffix = it }, "After the name", icon = Ic.Add, ime = ImeAction.Done, tag = "suffix")
                            }
                        }
                    }
                    Text(
                        if (ex == null) "Looking at the folder…" else if (problems > 0) (if (problems == 1) "1 name won't work" else "${countLabel(problems)} names won't work") else "How they will look",
                        style = look.subheading.copy(color = if (problems > 0) look.danger else look.ink), modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 4.dp),
                    )
                }
                items(rows.size, key = { i: Int -> i }) { i: Int ->
                    val row = rows[i]
                    val bad = row.problem
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        FileThumb(items[i], 38.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(row.newName, style = look.name.copy(color = if (bad != null) look.danger else if (row.changed) look.ink else look.mute), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                            Text(bad ?: if (row.changed) "was " + row.oldName else "stays the same", style = look.small.copy(color = if (bad != null) look.danger else look.mute), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        }
                    }
                }
            }
            Btn(
                if (changes == 0) "Nothing to rename" else "Rename " + countLabel(changes), Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                enabled = ex != null && problems == 0 && changes > 0,
            ) {
                val order = RenamePlan.applyOrder(sources, rows)
                onApply(order.map { items[it] to rows[it].newName })
            }
        }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val look = LocalLook.current
    Row(Modifier.fillMaxWidth().press(look.chip, shrink = 0.985f, role = Role.Checkbox) { onChange(!checked) }.heightIn(min = 48.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (checked) Ic.CheckCircle else Ic.Circle, contentDescription = if (checked) "On" else "Off", tint = if (checked) look.accent else look.mute, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, style = look.name)
    }
}

// ---------------------------------------------------------------- tags

@Composable
fun TagPickerDialog(paths: List<String>, onDismiss: () -> Unit) {
    val look = LocalLook.current
    val current = paths.map { Store.tags[it] }.distinct().singleOrNull()
    USheet(onDismiss, if (paths.size == 1) "Tag “${nameOf(paths[0])}”" else "Tag ${countLabel(paths.size)} items") {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            TagColors.forEachIndexed { i, c ->
                Column(
                    Modifier.weight(1f).press(look.chip, shrink = 0.9f, role = Role.Button) { for (p in paths) Store.setTag(p, i); onDismiss() }.padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(c), contentAlignment = Alignment.Center) {
                        if (current == i) Icon(Ic.Check, contentDescription = "Tagged now", tint = Color(ColorMath.inkOn(argb(c))), modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(TagNames.getOrElse(i) { "" }, style = look.tiny, maxLines = 1)
                }
            }
        }
        if (paths.any { Store.tags.containsKey(it) }) SheetRow(Ic.Close, "Take the tag off") { for (p in paths) Store.setTag(p, null); onDismiss() }
        Text("Find tagged files from Home, or type a colour in search.", style = look.small, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp))
    }
}

// ---------------------------------------------------------------- quick look

private sealed class Peek {
    object Loading : Peek()
    class Picture(val bmp: ImageBitmap, val w: Int, val h: Int) : Peek()
    class Textual(val text: String, val truncated: Boolean) : Peek()
    class Media(val info: MediaInfo?) : Peek()
    class Apk(val info: ApkInfo?) : Peek()
    class Folder(val stats: DirStats?) : Peek()
    object Details : Peek()
}

private val TEXT_PEEK = setOf(FileKind.TEXT, FileKind.CODE, FileKind.WEB)

@Composable
fun QuickLookSheet(item: FileItem, onDismiss: () -> Unit, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val alive = remember { AtomicBoolean(true) }
    DisposableEffect(Unit) { onDispose { alive.set(false) } }
    val isAlive: () -> Boolean = { alive.get() }
    val peek by produceState<Peek>(initialValue = Peek.Loading, item.path) {
        value = withContext(Dispatchers.IO) {
            try {
                when {
                    item.isDir -> Peek.Folder(folderStats(item.path, isAlive))
                    item.kind == FileKind.IMAGE -> {
                        val local = Fs.localCopyForViewing(ctx, item) ?: item.path
                        val bmp = Thumbs.decodeSampled(local, 1080)
                        val full = readImageSize(local)
                        if (bmp != null) Peek.Picture(bmp.asImageBitmap(), full?.first ?: bmp.width, full?.second ?: bmp.height) else Peek.Details
                    }
                    item.kind in TEXT_PEEK || (item.kind == FileKind.OTHER && item.size in 1..262144) -> {
                        val local = Fs.localCopyForViewing(ctx, item) ?: item.path
                        val raw = Fs.readText(local, 16 * 1024)
                        if (raw == null || (item.kind == FileKind.OTHER && raw.any { it == '\u0000' })) Peek.Details
                        else Peek.Textual(raw.take(4000), raw.length > 4000 || item.size > 16 * 1024)
                    }
                    item.kind == FileKind.VIDEO || item.kind == FileKind.AUDIO ->
                        Peek.Media(if (item.viaShell) null else readMediaInfo(item.path))
                    item.kind == FileKind.APK -> Peek.Apk(if (item.viaShell) null else readApkInfo(ctx, item.path))
                    else -> Peek.Details
                }
            } catch (t: Throwable) { Peek.Details }
        }
    }
    val look = LocalLook.current
    USheet(onDismiss) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            FileThumb(item, 46.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(item.name, style = look.subheading, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(if (item.isDir) whenLabel(item.modified) else formatSize(item.size) + ", " + whenLabel(item.modified), style = look.small)
            }
        }
        when (val p = peek) {
            Peek.Loading -> Box(Modifier.fillMaxWidth().height(170.dp).padding(horizontal = 70.dp), contentAlignment = Alignment.Center) { HornProgress(-1f) }
            is Peek.Picture -> {
                Image(
                    bitmap = p.bmp, contentDescription = item.name, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(max = 460.dp).clip(look.panelShape),
                )
                InfoLine("Picture", "${p.w} by ${p.h}")
            }
            is Peek.Textual -> {
                SelectionContainer(Modifier.padding(horizontal = 16.dp).clip(look.panelShape).background(look.raised)) {
                    Text(
                        if (p.text.isEmpty()) "Nothing in it yet" else p.text, style = look.small.copy(fontFamily = if (item.kind == FileKind.TEXT) look.textFont else Fonts.mono, color = look.ink, lineHeight = 1.45.em),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(16.dp),
                    )
                }
                if (p.truncated) Text("The first part of the file.", style = look.small, modifier = Modifier.padding(start = 20.dp, top = 8.dp))
            }
            is Peek.Media -> {
                Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) { FileThumb(item, 190.dp) }
                val m = p.info
                if (m != null && m.durationMs > 0) InfoLine("Length", formatDuration(m.durationMs))
                if (m != null && m.width > 0 && m.height > 0) InfoLine("Picture", "${m.width} by ${m.height}")
            }
            is Peek.Apk -> {
                val a = p.info
                if (a == null) InfoLine("App", "This package couldn't be read") else {
                    if (a.label.isNotEmpty()) InfoLine("App", a.label)
                    InfoLine("Version", a.version)
                    InfoLine("Package", a.pkg)
                }
            }
            is Peek.Folder -> {
                val s = p.stats
                InfoLine("Inside", if (s == null) "This folder couldn't be read" else countLabel(s.files) + (if (s.files == 1) " file" else " files") + (if (s.folders > 0) " in " + countLabel(s.folders) + (if (s.folders == 1) " folder" else " folders") else ""))
                if (s != null) InfoLine("Size", formatSize(s.bytes))
                InfoLine("Where", placePath(item.parent))
            }
            Peek.Details -> {
                InfoLine("Kind", typeLabel(item))
                InfoLine("Where", placePath(item.parent))
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Btn("Open", Modifier.weight(1f), onClick = onOpen)
            if (!item.isDir) Btn("Share", Modifier.weight(1f), kind = BtnKind.SOFT, icon = Ic.Share) { if (!Opener.share(ctx, listOf(item.path))) toast(ctx, "No app can share this") }
        }
    }
}

/** Blocking. */
private fun folderStats(path: String, isActive: () -> Boolean): DirStats? =
    try { Fs.dirStats(path, isActive) } catch (t: Throwable) { null }
