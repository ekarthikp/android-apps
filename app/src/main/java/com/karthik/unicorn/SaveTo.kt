package com.karthik.unicorn

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
        themeBars(true)
        storageOk = Fs.hasStorageAccess(this)
        val sources = saveToSources(this.intent)
        setContent {
            ThemedActivity(this) {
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
        progress.value = OpState("Saving", if (known) label else label + ", " + formatSize(done), done, total)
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
                    progress.value = OpState("Saving", if (known) label else label + ", " + formatSize(done), done, total)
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
    val look = LocalLook.current
    if (sources.isEmpty() || !hasAccess) {
        Column(Modifier.fillMaxSize().background(look.bg).navigationBarsPadding()) {
            UnicornTopBar("Save to Unicorn", onClose)
            if (sources.isEmpty()) EmptyState(Ic.Inbox, "Nothing arrived", "The other app didn't send a file or any text.", action = "Close", onAction = onClose)
            else EmptyState(Ic.Folder, "Unicorn can't save files yet", "Open the app once and allow access to your files. Then share this again.", action = "Open Unicorn", onAction = onOpenApp)
        }
        return
    }
    SaveToPicker(sources, onClose)
}

@Composable
private fun SaveToPicker(sources: List<SaveToSource>, onClose: () -> Unit) {
    val look = LocalLook.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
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
    var name: String? by remember { mutableStateOf<String?>(null) }
    var dir: String? by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        Recents.init(ctx)
        if (dir == null) dir = withContext(Dispatchers.IO) { saveToStartDir(ctx) }
    }
    var reload: Int by remember { mutableIntStateOf(0) }
    var error: String? by remember { mutableStateOf<String?>(null) }
    var busy: Boolean by remember { mutableStateOf(false) }
    var showNewFolder: Boolean by remember { mutableStateOf(false) }
    var renaming: Boolean by remember { mutableStateOf(false) }
    val cancelFlag = remember { AtomicBoolean(false) }
    val progressFlow = remember { MutableStateFlow<OpState?>(null) }
    val progress: OpState? by progressFlow.collectAsState()
    val volumes: List<Volume> by produceState<List<Volume>>(initialValue = emptyList()) {
        value = withContext(Dispatchers.IO) { Fs.volumes(ctx) }
    }
    val current = dir
    val volumeRoot: String? = if (current == null) null else volumes.map { it.path }.sortedByDescending { it.length }.firstOrNull { current == it || current.startsWith("$it/") }

    BackHandler(enabled = !busy) {
        val d = dir
        if (d == null || d == volumeRoot || d == "/" || (volumeRoot == null && d == Fs.primaryRoot())) onClose() else dir = parentOf(d)
    }

    fun startSave() {
        val found = items ?: return
        val target = dir ?: return
        if (found.isEmpty() || busy) return
        val list = name?.let { n -> if (found.size == 1) listOf(SaveToItem(found[0].uri, found[0].text, saveToCleanName(n), found[0].size)) else null } ?: found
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
            val place = placeLabel(target, volumes)
            if (r.saved > 0) {
                saveToRemember(ctx, target)
                Recents.target(target)
                toast(ctx, when {
                    r.cancelled -> "Stopped after ${r.saved}"
                    r.failed > 0 -> "Saved ${r.saved}, but ${r.failed} didn't arrive"
                    r.saved == 1 -> "Saved to $place"
                    else -> "Saved ${r.saved} files to $place"
                })
                onClose()
            } else if (r.cancelled) {
                error = "Stopped. Nothing was saved."
            } else {
                error = r.reason ?: "Nothing could be saved."
                reload++
            }
        }
    }

    Column(Modifier.fillMaxSize().background(look.bg)) {
        UnicornTopBar("Save to Unicorn", onClose)
        SaveToHeader(items, name) { renaming = true }
        val planText = sharedPlan
        if (planText != null) Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Btn("Open this plan in Unicorn", Modifier.fillMaxWidth(), icon = Ic.Sparkle) {
                PlanInbox.pending.value = planText
                try {
                    val i = Intent(ctx, MainActivity::class.java)
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    ctx.startActivity(i)
                    onClose()
                } catch (t: Throwable) {
                    toast(ctx, "Couldn't open Unicorn")
                }
            }
            Text("Or keep it as a text file:", style = look.small, modifier = Modifier.padding(start = 4.dp, top = 8.dp))
        }
        if (current == null) Spacer(Modifier.weight(1f)) else FolderBrowse(current, { dir = it }, volumes, Modifier.weight(1f), reload)
        Column(Modifier.fillMaxWidth().background(look.panel).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
            val err = error
            if (err != null) Text(err, style = look.small.copy(color = look.danger), modifier = Modifier.padding(bottom = 10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PadButton(Ic.NewFolder, "New folder", size = 54.dp, enabled = current != null) { if (current != null) showNewFolder = true }
                Btn(
                    if (current == null) "Save" else "Save in " + placeLabel(current, volumes), Modifier.weight(1f).height(54.dp),
                    enabled = !busy && current != null && !items.isNullOrEmpty(),
                ) { startSave() }
            }
        }
    }

    if (showNewFolder && current != null) TextInputDialog(
        title = "New folder in " + placeLabel(current, volumes), label = "Name", confirmLabel = "Create", validate = { t: String -> validateFileName(t, emptySet()) },
        onConfirm = { n: String ->
            showNewFolder = false
            scope.launch {
                val made = withContext(Dispatchers.IO) { try { Fs.mkdir(current, n) } catch (t: Throwable) { null } }
                if (made != null) dir = made else toast(ctx, "Couldn't create the folder here")
            }
        },
        onDismiss = { showNewFolder = false },
    )
    val one = items?.singleOrNull()
    if (renaming && one != null) TextInputDialog(
        title = "Save as", initial = name ?: one.name, label = "Name", confirmLabel = "OK", nameOnly = true, validate = { t: String -> validateFileName(t, emptySet()) },
        onConfirm = { n: String -> renaming = false; name = if (extOf(n).isEmpty() && extOf(one.name).isNotEmpty()) n + "." + extOf(one.name) else n }, onDismiss = { renaming = false },
    )
    val p = progress
    if (busy && p != null) ProgressDialog(p, onCancel = { cancelFlag.set(true) })
}

/** What is being saved. A single file can be given another name first. */
@Composable
private fun SaveToHeader(items: List<SaveToItem>?, name: String?, onRename: () -> Unit) {
    val look = LocalLook.current
    val first = items?.firstOrNull()
    val one = items != null && items.size == 1
    val base = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
    Row(
        (if (one) base.press(look.panelShape, shrink = 0.985f, onClick = onRename) else base.clip(look.panelShape)).background(look.panel).heightIn(min = 68.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val shown = name ?: first?.name ?: ""
        FileIconBox(if (first == null) FileKind.OTHER else kindOfName(shown), 44.dp, ext = extOf(shown))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            if (items == null) Text("Reading what was shared…", style = look.small)
            else if (first == null) Text("What was shared couldn't be read.", style = look.name.copy(color = look.danger))
            else {
                Text(if (one) shown else first.name + ", " + items[1].name + (if (items.size > 2) "…" else ""), style = look.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                val known = items.filter { it.size >= 0 }
                val size = if (known.isEmpty()) "" else (if (known.size < items.size) "at least " else "") + formatSize(known.sumOf { it.size })
                Text(listOf(if (one) "" else countLabel(items.size) + " files", size).filter { it.isNotEmpty() }.joinToString(", "), style = look.small)
            }
        }
        if (one) Icon(Ic.Rename, contentDescription = "Change the name", tint = look.mute, modifier = Modifier.size(22.dp))
    }
}
