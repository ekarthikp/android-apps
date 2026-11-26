@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

@Composable
private fun InfoLine(label: String, value: String, onClick: (() -> Unit)? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 5.dp),
    ) {
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(96.dp))
        Text(
            value, fontSize = 13.sp, modifier = Modifier.weight(1f),
            color = if (onClick != null) LocalExtra.current.accent else MaterialTheme.colorScheme.onSurface,
        )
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

// ---------------------------------------------------------------- properties

@Composable
fun PropertiesDialog(items: List<FileItem>, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val alive = remember { AtomicBoolean(true) }
    DisposableEffect(Unit) { onDispose { alive.set(false) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (items.size == 1) items[0].name else "${items.size} items", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (items.size == 1) SingleProperties(ctx, items[0], alive) else MultiProperties(items, alive)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun MultiProperties(items: List<FileItem>, alive: AtomicBoolean) {
    val total by produceState<Long?>(initialValue = null, items) {
        value = withContext(Dispatchers.IO) {
            try { Fs.totalSize(items) { alive.get() } } catch (t: Throwable) { -1L }
        }
    }
    val folders = items.count { it.isDir }
    val files = items.size - folders
    InfoLine("Items", "$files files, $folders folders")
    val t = total
    InfoLine("Total size", if (t == null) "Calculating..." else formatSize(t))
    val parents = items.map { it.parent }.distinct()
    if (parents.size == 1) InfoLine("Location", parents[0])
}

@Composable
private fun SingleProperties(ctx: Context, item: FileItem, alive: AtomicBoolean) {
    val stats by produceState<DirStats?>(initialValue = null, item.path) {
        if (item.isDir) value = withContext(Dispatchers.IO) {
            try { Fs.dirStats(item.path) { alive.get() } } catch (t: Throwable) { null }
        }
    }
    val extras by produceState(initialValue = Extras(), item.path) {
        value = withContext(Dispatchers.IO) { try { loadExtras(ctx, item) } catch (t: Throwable) { Extras() } }
    }
    InfoLine("Path", item.path, onClick = { copyText(ctx, "Path", item.path) })
    InfoLine("Type", typeLabel(item))
    if (item.isDir) {
        val s = stats
        InfoLine("Size", if (s == null) "Calculating..." else formatSize(s.bytes))
        InfoLine("Contains", if (s == null) "Calculating..." else "${s.files} files, ${s.folders} folders")
    } else {
        InfoLine("Size", formatSize(item.size) + if (item.size >= 1024) "  (${String.format(Locale.US, "%,d", item.size)} bytes)" else "")
    }
    if (item.modified > 0) InfoLine("Modified", formatDate(item.modified))
    val fl = extras.flags
    if (fl != null && !item.viaShell) {
        InfoLine("Readable", if (fl.readable) "Yes" else "No")
        InfoLine("Writable", if (fl.writable) "Yes" else "No")
    }
    InfoLine("Hidden", if (item.isHidden) "Yes" else "No")
    if (item.viaShell) InfoLine("Access", "Through the elevated shell")
    extras.image?.let { InfoLine("Dimensions", "${it.first} x ${it.second} px") }
    extras.media?.let { m ->
        if (m.durationMs > 0) InfoLine("Duration", formatDuration(m.durationMs))
        if (m.width > 0 && m.height > 0) InfoLine("Resolution", "${m.width} x ${m.height}")
    }
    extras.apk?.let { a ->
        if (a.label.isNotEmpty()) InfoLine("App", a.label)
        InfoLine("Package", a.pkg, onClick = { copyText(ctx, "Package", a.pkg) })
        InfoLine("Version", a.version)
    }
    if (!item.isDir && !item.viaShell) {
        Spacer(Modifier.height(10.dp))
        HorizontalDivider()
        Spacer(Modifier.height(10.dp))
        ChecksumSection(ctx, item, alive)
    }
}

@Composable
private fun ChecksumSection(ctx: Context, item: FileItem, alive: AtomicBoolean) {
    val scope = rememberCoroutineScope()
    var algo by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var expected by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    val runFlag = remember { mutableStateOf(AtomicBoolean(true)) }

    Text("Checksum", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    Text(
        "Compare with the hash published by the source to make sure the file is not corrupted.",
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (a in listOf("MD5", "SHA-1", "SHA-256")) {
            FilterChip(
                selected = algo == a,
                onClick = {
                    job?.cancel()
                    runFlag.value.set(false)
                    val flag = AtomicBoolean(true)
                    runFlag.value = flag
                    algo = a
                    result = null
                    error = null
                    running = true
                    job = scope.launch {
                        val r = withContext(Dispatchers.IO) {
                            try { Fs.checksum(item.path, a) { flag.get() && alive.get() } } catch (t: Throwable) { null }
                        }
                        if (flag.get()) {
                            running = false
                            if (r == null) error = "Could not read the file" else result = r
                        }
                    }
                },
                label = { Text(a) },
            )
        }
    }
    if (running) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text("Computing $algo...", fontSize = 13.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = {
                runFlag.value.set(false)
                job?.cancel()
                running = false
                algo = ""
            }) { Text("Cancel") }
        }
    }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)) }
    val r = result
    if (r != null) {
        Spacer(Modifier.height(8.dp))
        SelectionContainer {
            Text(r, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
        TextButton(onClick = { copyText(ctx, algo, r) }) {
            Icon(Ic.Copy, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Copy")
        }
    }
    OutlinedTextField(
        value = expected, onValueChange = { expected = it },
        label = { Text("Expected hash (paste here)") }, singleLine = true,
        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        modifier = Modifier.fillMaxWidth(),
    )
    val want = expected.trim().lowercase(Locale.ROOT).replace(" ", "")
    if (want.isNotEmpty()) {
        val guess = when (want.length) { 32 -> "MD5"; 40 -> "SHA-1"; 64 -> "SHA-256"; else -> "" }
        when {
            r != null -> {
                val ok = want == r
                Text(
                    if (ok) "Match: the file is intact" else "No match" + if (guess.isNotEmpty() && guess != algo) " (that looks like a $guess hash)" else "",
                    color = if (ok) LocalExtra.current.accent else MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp),
                )
            }
            !running && guess.isNotEmpty() -> Text(
                "Tap $guess above to compare.", fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

// ---------------------------------------------------------------- batch rename

@Composable
fun BatchRenameDialog(items: List<FileItem>, onDismiss: () -> Unit, onApply: (List<Pair<FileItem, String>>) -> Unit) {
    var mode by remember { mutableStateOf(RenameMode.PATTERN) }
    var pattern by remember { mutableStateOf("{name}") }
    var startText by remember { mutableStateOf("1") }
    var stepText by remember { mutableStateOf("1") }
    var find by remember { mutableStateOf("") }
    var replace by remember { mutableStateOf("") }
    var regex by remember { mutableStateOf(false) }
    var ignoreCase by remember { mutableStateOf(false) }
    var includeExt by remember { mutableStateOf(false) }
    var caseStyle by remember { mutableStateOf(CaseStyle.TITLE) }
    var prefix by remember { mutableStateOf("") }
    var suffix by remember { mutableStateOf("") }

    val sources = remember(items) {
        items.map { RenameSource(it.name, it.isDir, it.modified, it.parent, nameOf(it.parent)) }
    }
    val existing by produceState<Map<String, Collection<String>>?>(initialValue = null, items) {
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
        mode = mode, pattern = pattern,
        start = startText.trim().toIntOrNull() ?: 1, step = stepText.trim().toIntOrNull() ?: 1,
        find = find, replace = replace, regex = regex, ignoreCase = ignoreCase, includeExt = includeExt,
        case = caseStyle, prefix = prefix, suffix = suffix,
    )
    val ex = existing
    val rows = remember(rule, ex, sources) { RenamePlan.plan(sources, rule, ex ?: emptyMap()) }
    val problems = rows.count { it.problem != null }
    val changes = rows.count { it.changed && it.problem == null }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename ${items.size} items") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (m in RenameMode.entries) {
                        FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m.label) })
                    }
                }
                Spacer(Modifier.height(8.dp))
                when (mode) {
                    RenameMode.PATTERN -> {
                        OutlinedTextField(
                            value = pattern, onValueChange = { pattern = it }, singleLine = true,
                            label = { Text("Pattern") }, modifier = Modifier.fillMaxWidth(),
                        )
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (tok in listOf("{name}", "{n}", "{n:3}", "{date}", "{parent}", "{ext}")) {
                                TextButton(onClick = { pattern += tok }) { Text(tok, fontSize = 12.sp) }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = startText, onValueChange = { startText = it.filter { c -> c.isDigit() || c == '-' }.take(9) },
                                label = { Text("Start") }, singleLine = true, modifier = Modifier.weight(1f),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            )
                            OutlinedTextField(
                                value = stepText, onValueChange = { stepText = it.filter { c -> c.isDigit() || c == '-' }.take(9) },
                                label = { Text("Step") }, singleLine = true, modifier = Modifier.weight(1f),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            )
                        }
                        Text(
                            "The extension is kept unless the pattern has {ext} or ends with one, like .jpg. {n:3} counts 001, 002...",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    RenameMode.REPLACE -> {
                        OutlinedTextField(
                            value = find, onValueChange = { find = it }, singleLine = true,
                            label = { Text("Find") }, modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = replace, onValueChange = { replace = it }, singleLine = true,
                            label = { Text("Replace with") }, modifier = Modifier.fillMaxWidth(),
                        )
                        CheckRow("Regular expression (use \$1 for groups)", regex) { regex = it }
                        CheckRow("Ignore case", ignoreCase) { ignoreCase = it }
                        CheckRow("Include the extension", includeExt) { includeExt = it }
                    }
                    RenameMode.CASE -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (c in CaseStyle.entries) {
                                FilterChip(selected = caseStyle == c, onClick = { caseStyle = c }, label = { Text(c.label) })
                            }
                        }
                        Text("Applies to the name, not the extension.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    RenameMode.AFFIX -> {
                        OutlinedTextField(
                            value = prefix, onValueChange = { prefix = it }, singleLine = true,
                            label = { Text("Prefix") }, modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = suffix, onValueChange = { suffix = it }, singleLine = true,
                            label = { Text("Suffix (before the extension)") }, modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    when {
                        ex == null -> "Checking the folder..."
                        problems > 0 -> "$problems problem(s) to fix"
                        else -> "$changes of ${rows.size} will change"
                    },
                    fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
                    color = if (problems > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(6.dp))
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    Column(Modifier.padding(10.dp)) {
                        val shown = rows.take(200)
                        for (row in shown) {
                            val bad = row.problem != null
                            Text(
                                row.oldName + "  ->  " + row.newName, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                color = when {
                                    bad -> MaterialTheme.colorScheme.error
                                    row.changed -> MaterialTheme.colorScheme.onSurface
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                            if (bad) Text(row.problem ?: "", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.height(4.dp))
                        }
                        if (rows.size > shown.size) {
                            Text("and ${rows.size - shown.size} more", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = ex != null && problems == 0 && changes > 0,
                onClick = {
                    val order = RenamePlan.applyOrder(sources, rows)
                    onApply(order.map { items[it] to rows[it].newName })
                },
            ) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, fontSize = 14.sp)
    }
}

// ---------------------------------------------------------------- tags

@Composable
fun TagPickerDialog(paths: List<String>, onDismiss: () -> Unit) {
    val current = paths.map { Store.tags[it] }.distinct().singleOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (paths.size == 1) "Tag" else "Tag ${paths.size} items") },
        text = {
            Column {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TagColors.forEachIndexed { i, c ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(c)
                                    .clickable {
                                        for (p in paths) Store.setTag(p, i)
                                        onDismiss()
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (current == i) Icon(Icons.Default.Check, contentDescription = "Current", tint = MaterialTheme.colorScheme.surface)
                            }
                            Text(TagNames.getOrElse(i) { "" }, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                for (p in paths) Store.setTag(p, null)
                onDismiss()
            }) { Text("No tag") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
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
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FileIconBox(item.kind, 36.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val sub = if (item.isDir) formatDate(item.modified) else formatSize(item.size) + "  ·  " + formatDate(item.modified)
                    Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(14.dp))
            when (val p = peek) {
                Peek.Loading -> Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                is Peek.Picture -> {
                    Image(
                        bitmap = p.bmp, contentDescription = item.name, contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp).clip(RoundedCornerShape(12.dp)),
                    )
                    Text("${p.w} x ${p.h} px", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                }
                is Peek.Textual -> {
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    ) {
                        SelectionContainer {
                            Text(
                                if (p.text.isEmpty()) "(empty file)" else p.text,
                                fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp,
                                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(12.dp),
                            )
                        }
                    }
                    if (p.truncated) Text("Showing the beginning of the file.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                }
                is Peek.Media -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FileThumb(item, 120.dp)
                        Spacer(Modifier.width(16.dp))
                        Column {
                            val m = p.info
                            if (m == null) Text("No media details", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            else {
                                if (m.durationMs > 0) InfoLine("Duration", formatDuration(m.durationMs))
                                if (m.width > 0 && m.height > 0) InfoLine("Resolution", "${m.width} x ${m.height}")
                            }
                        }
                    }
                }
                is Peek.Apk -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FileThumb(item, 72.dp)
                        Spacer(Modifier.width(16.dp))
                        Column {
                            val a = p.info
                            if (a == null) Text("Could not read this package", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            else {
                                if (a.label.isNotEmpty()) Text(a.label, fontWeight = FontWeight.SemiBold)
                                InfoLine("Package", a.pkg)
                                InfoLine("Version", a.version)
                            }
                        }
                    }
                }
                is Peek.Folder -> {
                    val s = p.stats
                    InfoLine("Contains", if (s == null) "Could not read this folder" else "${s.files} files, ${s.folders} folders")
                    if (s != null) InfoLine("Size", formatSize(s.bytes))
                    InfoLine("Location", item.parent)
                }
                Peek.Details -> {
                    InfoLine("Type", typeLabel(item))
                    if (!item.isDir) InfoLine("Size", formatSize(item.size))
                    if (item.modified > 0) InfoLine("Modified", formatDate(item.modified))
                    InfoLine("Location", item.parent)
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = onOpen, modifier = Modifier.weight(1f)) { Text("Open") }
                if (!item.isDir) {
                    OutlinedButton(
                        onClick = { if (!Opener.share(ctx, listOf(item.path))) toast(ctx, "Could not share this file") },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Share")
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** Blocking. */
private fun folderStats(path: String, isActive: () -> Boolean): DirStats? =
    try { Fs.dirStats(path, isActive) } catch (t: Throwable) { null }
