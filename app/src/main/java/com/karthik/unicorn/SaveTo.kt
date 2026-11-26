@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.IntentCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Share-sheet target ("Save to Unicorn"): saves files (or text) shared from any other app into a
 * folder the user picks.
 */
class SaveToActivity : ComponentActivity() {
    private var storageOk by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        try { CrashLog.install(this) } catch (t: Throwable) { }
        super.onCreate(savedInstanceState)
        Store.init(this)
        Fs.ownPackage = this.packageName
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        storageOk = Fs.hasStorageAccess(this)
        val sources = saveToSources(this.intent)
        setContent {
            UnicornTheme(Store.settings.theme, Store.settings.accent) {
                SaveToScreen(
                    sources = sources,
                    hasAccess = storageOk,
                    onClose = { this.finish() },
                    onOpenApp = { openMainApp() },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        storageOk = Fs.hasStorageAccess(this)
    }

    private fun openMainApp() {
        try {
            val i = Intent(this, MainActivity::class.java)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            this.startActivity(i)
        } catch (t: Throwable) {
            toast(this, "Could not open Unicorn.")
        }
    }
}

/** One thing that was shared: a content Uri, or plain text (with an optional subject). */
class SaveToSource(val uri: Uri?, val text: String?, val subject: String?, val mime: String?)

/** A shared item with its resolved file name. size < 0 means unknown. */
class SaveToItem(val uri: Uri?, val text: String?, val name: String, val size: Long)

private class SaveToResult(val saved: Int, val failed: Int, val cancelled: Boolean, val reason: String?)

/** Reads what was shared from the intent. Never throws. Main thread is fine (no IO). */
fun saveToSources(intent: Intent?): List<SaveToSource> {
    if (intent == null) return emptyList()
    val out = ArrayList<SaveToSource>()
    val type: String? = try { intent.type } catch (t: Throwable) { null }
    val mime = if (type == null || type.contains('*')) null else type
    try {
        val action = intent.action
        if (action == Intent.ACTION_SEND_MULTIPLE) {
            val list: ArrayList<Uri>? = try {
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            } catch (t: Throwable) { null }
            if (list != null) for (u in list) out.add(SaveToSource(u, null, null, mime))
        }
        if (out.isEmpty()) {
            val one: Uri? = try {
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            } catch (t: Throwable) { null }
            if (one != null) out.add(SaveToSource(one, null, null, mime))
        }
        if (out.isEmpty()) {
            val one: Uri? = try { intent.data } catch (t: Throwable) { null }
            if (one != null && (one.scheme == ContentResolver.SCHEME_CONTENT || one.scheme == ContentResolver.SCHEME_FILE)) {
                out.add(SaveToSource(one, null, null, mime))
            }
        }
        if (out.isEmpty()) {
            val text: CharSequence? = try { intent.getCharSequenceExtra(Intent.EXTRA_TEXT) } catch (t: Throwable) { null }
            val subject: String? = try { intent.getStringExtra(Intent.EXTRA_SUBJECT) } catch (t: Throwable) { null }
            if (text != null && text.isNotEmpty()) out.add(SaveToSource(null, text.toString(), subject, "text/plain"))
        }
    } catch (t: Throwable) { }
    return out
}

/** Removes '/' and control characters; never returns an empty, "." or ".." name. */
fun saveToCleanName(raw: String): String {
    val sb = StringBuilder()
    for (c in raw) {
        if (c == '/' || c.code < 32 || c.code == 127) continue
        sb.append(c)
    }
    var s = sb.toString().trim()
    if (s.isEmpty() || s == "." || s == "..") s = "Shared file"
    // Keep the name well under the 255-byte file name limit (room for " (12)").
    if (s.toByteArray(Charsets.UTF_8).size > 200) {
        val (base0, ext0) = splitName(s)
        val ext = if (ext0.length > 20) "" else ext0
        var base = base0
        while (base.length > 1 && (base + ext).toByteArray(Charsets.UTF_8).size > 200) base = base.dropLast(1)
        s = base + ext
    }
    return s
}

/** Blocking: finds the display name and size of each shared item. */
private fun saveToResolve(ctx: Context, sources: List<SaveToSource>): List<SaveToItem> {
    val cr = ctx.contentResolver
    val out = ArrayList<SaveToItem>()
    for (src in sources) {
        try {
            val text = src.text
            val uri = src.uri
            if (text != null) {
                val stamp = SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(Date())
                val subj = src.subject?.trim()
                var name = saveToCleanName(if (subj.isNullOrEmpty()) "Shared text $stamp" else subj)
                if (!name.lowercase(Locale.ROOT).endsWith(".txt")) name = saveToCleanName("$name.txt")
                out.add(SaveToItem(null, text, name, text.toByteArray(Charsets.UTF_8).size.toLong()))
            } else if (uri != null) {
                var name: String? = null
                var size = -1L
                try {
                    val c = cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                    if (c != null) {
                        try {
                            if (c.moveToFirst()) {
                                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
                                val si = c.getColumnIndex(OpenableColumns.SIZE)
                                if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                            }
                        } finally {
                            try { c.close() } catch (t: Throwable) { }
                        }
                    }
                } catch (t: Throwable) { }
                if (uri.scheme == ContentResolver.SCHEME_FILE) {
                    val p = uri.path
                    if (p != null) {
                        val f = File(p)
                        if (name.isNullOrBlank()) name = f.name
                        if (size < 0) size = try { if (f.isFile) f.length() else -1L } catch (t: Throwable) { -1L }
                    }
                }
                if (name.isNullOrBlank()) {
                    name = (uri.lastPathSegment ?: "").substringAfterLast('/')
                }
                var clean = saveToCleanName(name ?: "")
                if (extOf(clean).isEmpty()) {
                    val resolved: String? = try { cr.getType(uri) } catch (t: Throwable) { null }
                    val type: String? = resolved ?: src.mime
                    val ext: String? = if (type == null) null else try {
                        MimeTypeMap.getSingleton().getExtensionFromMimeType(type)
                    } catch (t: Throwable) { null }
                    if (!ext.isNullOrEmpty()) clean = saveToCleanName("$clean.$ext")
                }
                out.add(SaveToItem(uri, null, clean, size))
            }
        } catch (t: Throwable) { }
    }
    return out
}

private fun saveToReason(t: Throwable): String = when (t) {
    is SecurityException -> "The sending app no longer allows access to this file."
    is FileNotFoundException -> "The shared file is no longer available, or this folder cannot be written."
    else -> "Could not save the file: " + (t.message ?: t.javaClass.simpleName)
}

/** Blocking: copies every item into dir through a ".part" file, then renames to a free name. */
private fun saveToCopyAll(
    ctx: Context,
    items: List<SaveToItem>,
    dir: String,
    cancelled: AtomicBoolean,
    progress: MutableStateFlow<OpState?>,
): SaveToResult {
    val cr = ctx.contentResolver
    val known = items.all { it.size >= 0 }
    val total = if (known) items.sumOf { it.size } else 0L
    var done = 0L
    var saved = 0
    var failed = 0
    var reason: String? = null
    val folder = File(dir)
    if (!folder.isDirectory) {
        return SaveToResult(0, items.size, false, "This folder no longer exists.")
    }
    val buf = ByteArray(128 * 1024)
    for ((index, item) in items.withIndex()) {
        if (cancelled.get()) break
        val label = if (items.size > 1) "${item.name}  (${index + 1} of ${items.size})" else item.name
        progress.value = OpState("Saving", if (known) label else label + "  ·  " + formatSize(done), done, total)
        val part = File(folder, ".saveto-" + System.nanoTime() + ".part")
        var ok = false
        var input: InputStream? = null
        var output: FileOutputStream? = null
        try {
            val text = item.text
            val uri = item.uri
            input = if (text != null) text.toByteArray(Charsets.UTF_8).inputStream()
            else if (uri != null) cr.openInputStream(uri)
            else null
            if (input == null) throw FileNotFoundException("No data")
            output = FileOutputStream(part)
            var lastShown = 0L
            while (true) {
                if (cancelled.get()) break
                val n = input.read(buf)
                if (n < 0) break
                if (n == 0) continue
                output.write(buf, 0, n)
                done += n
                val now = System.currentTimeMillis()
                if (now - lastShown > 120) {
                    lastShown = now
                    progress.value = OpState("Saving", if (known) label else label + "  ·  " + formatSize(done), done, total)
                }
            }
            try { output.fd.sync() } catch (t: Throwable) { }
            output.close()
            output = null
            if (!cancelled.get()) {
                val finalName = Fs.uniqueName(dir, item.name)
                val target = File(folder, finalName)
                if (!target.exists() && part.renameTo(target)) {
                    ok = true
                } else {
                    reason = "Could not write to this folder."
                }
            }
        } catch (t: Throwable) {
            reason = saveToReason(t)
        } finally {
            try { input?.close() } catch (t: Throwable) { }
            try { output?.close() } catch (t: Throwable) { }
            if (!ok) try { part.delete() } catch (t: Throwable) { }
        }
        if (ok) saved++ else if (!cancelled.get()) failed++
    }
    progress.value = null
    return SaveToResult(saved, failed, cancelled.get(), reason)
}

/** Blocking: the folder to start in. */
private fun saveToStartDir(ctx: Context): String {
    try {
        val last = ctx.getSharedPreferences("saveto", Context.MODE_PRIVATE).getString("last", null)
        if (!last.isNullOrEmpty() && File(last).isDirectory) return last
    } catch (t: Throwable) { }
    val root = Fs.primaryRoot()
    val dl = joinPath(root, "Download")
    return try { if (File(dl).isDirectory) dl else root } catch (t: Throwable) { root }
}

private fun saveToRemember(ctx: Context, dir: String) {
    try {
        ctx.getSharedPreferences("saveto", Context.MODE_PRIVATE).edit().putString("last", dir).apply()
    } catch (t: Throwable) { }
}

@Composable
fun SaveToScreen(sources: List<SaveToSource>, hasAccess: Boolean, onClose: () -> Unit, onOpenApp: () -> Unit) {
    if (sources.isEmpty()) {
        Scaffold(topBar = { UnicornTopBar("Save to", onClose) }) { pad ->
            SaveToMessage(
                modifier = Modifier.padding(pad),
                title = "Nothing to save",
                hint = "The app that shared this did not send a file or any text.",
                buttonLabel = "Close",
                onButton = onClose,
            )
        }
        return
    }
    if (!hasAccess) {
        Scaffold(topBar = { UnicornTopBar("Save to", onClose) }) { pad ->
            SaveToMessage(
                modifier = Modifier.padding(pad),
                title = "File access needed",
                hint = "Unicorn needs permission to manage files before it can save here. Open the app, allow access, then share again.",
                buttonLabel = "Open Unicorn",
                onButton = onOpenApp,
            )
        }
        return
    }
    SaveToPicker(sources, onClose)
}

@Composable
private fun SaveToMessage(modifier: Modifier, title: String, hint: String, buttonLabel: String, onButton: () -> Unit) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Ic.Save, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), modifier = Modifier.size(64.dp))
        Spacer(Modifier.height(14.dp))
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(hint, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        Button(onClick = onButton) { Text(buttonLabel) }
    }
}

@Composable
private fun SaveToPicker(sources: List<SaveToSource>, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val showHidden = Store.settings.showHidden
    // A reply from Claude with an organising plan in it: offer to open it in Unicorn.
    val sharedPlan: String? by produceState<String?>(initialValue = null, sources) {
        value = withContext(Dispatchers.Default) {
            val t = sources.firstOrNull { it.text != null }?.text
            if (t != null && ClaudePlan.looksLikePlan(t)) t else null
        }
    }

    val items: List<SaveToItem>? by produceState<List<SaveToItem>?>(initialValue = null, sources) {
        value = withContext(Dispatchers.IO) { try { saveToResolve(ctx, sources) } catch (t: Throwable) { emptyList() } }
    }
    var dir: String? by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (dir == null) dir = withContext(Dispatchers.IO) { saveToStartDir(ctx) }
    }
    var reload: Int by remember { mutableIntStateOf(0) }
    var error: String? by remember { mutableStateOf<String?>(null) }
    var busy: Boolean by remember { mutableStateOf(false) }
    var showNewFolder: Boolean by remember { mutableStateOf(false) }
    var showVolumes: Boolean by remember { mutableStateOf(false) }
    val cancelFlag = remember { AtomicBoolean(false) }
    val progressFlow = remember { MutableStateFlow<OpState?>(null) }
    val progress: OpState? by progressFlow.collectAsState()

    val volumes: List<Volume> by produceState<List<Volume>>(initialValue = emptyList()) {
        value = withContext(Dispatchers.IO) { Fs.volumes(ctx) }
    }
    val lastUsed: String? by produceState<String?>(initialValue = null) {
        value = withContext(Dispatchers.IO) {
            try {
                val p = ctx.getSharedPreferences("saveto", Context.MODE_PRIVATE).getString("last", null)
                if (!p.isNullOrEmpty() && File(p).isDirectory) p else null
            } catch (t: Throwable) { null }
        }
    }
    val bookmarks = Store.bookmarks
    val favFolders: List<String> by produceState<List<String>>(initialValue = emptyList(), bookmarks) {
        value = withContext(Dispatchers.IO) {
            bookmarks.filter { b -> try { File(b).isDirectory } catch (t: Throwable) { false } }
        }
    }

    val current = dir
    val listing: Listing? by produceState<Listing?>(initialValue = null, current, reload, showHidden) {
        value = null
        if (current != null) {
            value = withContext(Dispatchers.IO) {
                val l = Fs.list(current)
                val folders = l.items.filter { it.isDir && (showHidden || !it.isHidden) }
                    .sortedWith(Comparator { a, b -> naturalCompare(a.name, b.name) })
                l.copy(items = folders)
            }
        }
    }

    val volumeRoot: String? = if (current == null) null else (volumes.map { it.path }
        .sortedByDescending { it.length }
        .firstOrNull { current == it || current.startsWith("$it/") })

    BackHandler(enabled = !busy) {
        val d = dir
        if (d == null || d == volumeRoot || d == "/" || (volumeRoot == null && d == Fs.primaryRoot())) onClose()
        else dir = parentOf(d)
    }

    fun startSave() {
        val list = items ?: return
        val target = dir ?: return
        if (list.isEmpty() || busy) return
        busy = true
        error = null
        cancelFlag.set(false)
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                try { saveToCopyAll(ctx, list, target, cancelFlag, progressFlow) }
                catch (t: Throwable) { SaveToResult(0, list.size, false, saveToReason(t)) }
            }
            progressFlow.value = null
            busy = false
            val folderName = nameOf(target)
            if (r.saved > 0) {
                saveToRemember(ctx, target)
                val msg = when {
                    r.cancelled -> "Saved ${r.saved}, then cancelled"
                    r.failed > 0 -> "Saved ${r.saved}, ${r.failed} failed"
                    r.saved == 1 -> "Saved 1 file to $folderName"
                    else -> "Saved ${r.saved} files to $folderName"
                }
                toast(ctx, msg)
                onClose()
            } else if (r.cancelled) {
                error = "Cancelled. Nothing was saved."
            } else {
                error = r.reason ?: "Nothing could be saved."
                reload++
            }
        }
    }

    Scaffold(
        topBar = {
            UnicornTopBar("Save to", onClose, subtitle = current?.let { nameOf(it) }) {
                if (volumes.size > 1) {
                    Box {
                        IconButton(onClick = { showVolumes = true }) { Icon(Ic.SdCard, contentDescription = "Switch storage") }
                        DropdownMenu(expanded = showVolumes, onDismissRequest = { showVolumes = false }) {
                            for (v in volumes) {
                                DropdownMenuItem(
                                    text = { Text(v.label + "  ·  " + formatSize(v.free) + " free") },
                                    leadingIcon = { Icon(if (v.removable) Ic.SdCard else Ic.Storage, contentDescription = null) },
                                    onClick = { showVolumes = false; dir = v.path },
                                )
                            }
                        }
                    }
                }
                IconButton(onClick = { if (current != null) showNewFolder = true }) {
                    Icon(Ic.NewFolder, contentDescription = "New folder")
                }
            }
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    val err = error
                    if (err != null) {
                        Text(err, fontSize = 13.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 8.dp))
                    }
                    val list = items
                    Button(
                        onClick = { startSave() },
                        enabled = !busy && current != null && list != null && list.isNotEmpty(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) {
                        Icon(Ic.Save, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Save here", fontWeight = FontWeight.SemiBold)
                        if (current != null) {
                            Text(
                                "  ·  " + nameOf(current), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                    }
                }
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            SaveToHeader(items)
            val planText = sharedPlan
            if (planText != null) {
                Button(
                    onClick = {
                        PlanInbox.pending.value = planText
                        try {
                            val i = Intent(ctx, MainActivity::class.java)
                            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            ctx.startActivity(i)
                            onClose()
                        } catch (t: Throwable) {
                            toast(ctx, "Could not open Unicorn.")
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).height(52.dp),
                ) {
                    Text("Open this plan in Unicorn", fontWeight = FontWeight.SemiBold)
                }
                Text(
                    "Or save it as a text file below.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 18.dp),
                )
            }
            SaveToChips(
                current = current,
                lastUsed = lastUsed,
                favourites = favFolders,
                onPick = { p -> dir = p },
            )
            if (current != null) {
                SaveToBreadcrumb(current, volumeRoot, volumes, onPick = { p -> dir = p })
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val l = listing
                when {
                    current == null || l == null -> {
                        CircularProgressIndicator(Modifier.align(Alignment.Center))
                    }
                    l.error != null && l.items.isEmpty() -> {
                        EmptyState(Ic.Folder, "Cannot open this folder", l.error)
                    }
                    l.items.isEmpty() -> {
                        EmptyState(Ic.FolderOpen, "No folders here", "Save here, or make a new folder.")
                    }
                    else -> {
                        LazyColumn(Modifier.fillMaxSize()) {
                            items(l.items, key = { f: FileItem -> f.path }) { f: FileItem ->
                                FileRow(
                                    item = f,
                                    onClick = { dir = f.path },
                                    trailing = {
                                        Icon(
                                            Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewFolder && current != null) {
        TextInputDialog(
            title = "New folder",
            label = "Folder name",
            confirmLabel = "Create",
            validate = { s ->
                val t = s.trim()
                when {
                    t.contains('/') -> "A name cannot contain /"
                    t == "." || t == ".." -> "Not a valid name"
                    else -> null
                }
            },
            onConfirm = { name ->
                showNewFolder = false
                scope.launch {
                    val made = withContext(Dispatchers.IO) { try { Fs.mkdir(current, name) } catch (t: Throwable) { null } }
                    if (made != null) dir = made
                    else toast(ctx, "Could not create the folder. The name may be taken.")
                }
            },
            onDismiss = { showNewFolder = false },
        )
    }

    val p = progress
    if (busy && p != null) {
        ProgressDialog(p, onCancel = { cancelFlag.set(true) })
    }
}

@Composable
private fun SaveToHeader(items: List<SaveToItem>?) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val first = items?.firstOrNull()
            FileIconBox(if (first == null) FileKind.OTHER else kindOfName(first.name), 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                if (items == null) {
                    Text("Reading shared items...", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (items.isEmpty()) {
                    Text("The shared items could not be read.", fontSize = 14.sp, color = MaterialTheme.colorScheme.error)
                } else {
                    for (si in items.take(3)) {
                        Text(si.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                    }
                    val more = items.size - 3
                    val knownSizes = items.filter { it.size >= 0 }
                    val sizeText = if (knownSizes.isEmpty()) "" else {
                        val s = formatSize(knownSizes.sumOf { it.size })
                        if (knownSizes.size < items.size) "at least $s" else s
                    }
                    val parts = ArrayList<String>()
                    if (more > 0) parts.add("+ $more more")
                    parts.add(if (items.size == 1) "1 item" else "${items.size} items")
                    if (sizeText.isNotEmpty()) parts.add(sizeText)
                    Text(parts.joinToString("  ·  "), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun SaveToChips(current: String?, lastUsed: String?, favourites: List<String>, onPick: (String) -> Unit) {
    val root = Fs.primaryRoot()
    val entries = ArrayList<Pair<String, String>>()
    if (lastUsed != null) entries.add("Last used: " + nameOf(lastUsed) to lastUsed)
    entries.add("Download" to joinPath(root, "Download"))
    entries.add("Documents" to joinPath(root, "Documents"))
    entries.add("Pictures" to joinPath(root, "Pictures"))
    for (f in favourites) {
        if (entries.none { it.second == f }) entries.add(nameOf(f) to f)
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for ((label, path) in entries) {
            val fav = path in favourites
            FilterChip(
                selected = current == path,
                onClick = { onPick(path) },
                label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = {
                    Icon(
                        if (fav) Icons.Default.Star else Ic.Folder, contentDescription = null,
                        tint = LocalExtra.current.accent, modifier = Modifier.size(18.dp),
                    )
                },
            )
        }
    }
}

@Composable
private fun SaveToBreadcrumb(current: String, volumeRoot: String?, volumes: List<Volume>, onPick: (String) -> Unit) {
    val root = volumeRoot ?: "/"
    val crumbs = ArrayList<Pair<String, String>>()
    val rootLabel = volumes.firstOrNull { it.path == root }?.label ?: (if (root == "/") "Root" else nameOf(root))
    crumbs.add(rootLabel to root)
    if (current != root) {
        val rest = current.removePrefix(root).trim('/')
        var acc = root
        for (seg in rest.split('/')) {
            if (seg.isEmpty()) continue
            acc = joinPath(acc, seg)
            crumbs.add(seg to acc)
        }
    }
    val scroll = rememberScrollState()
    LaunchedEffect(current, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for ((i, c) in crumbs.withIndex()) {
            if (i > 0) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp),
                )
            }
            val last = i == crumbs.lastIndex
            Text(
                c.first,
                fontSize = 14.sp,
                fontWeight = if (last) FontWeight.SemiBold else FontWeight.Normal,
                color = if (last) LocalExtra.current.accent else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.clickable { onPick(c.second) }.padding(horizontal = 6.dp, vertical = 8.dp),
            )
        }
    }
}
