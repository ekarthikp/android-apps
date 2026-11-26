@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** Live progress shared between the worker thread and the UI poller. */
private class ArcProgress {
    val done = AtomicLong(0)
    val name = AtomicReference("")
    val cancelled = AtomicBoolean(false)
}

private fun archiveError(t: Throwable): String {
    val m = t.message
    return when {
        t is IOException && !m.isNullOrBlank() && m.length <= 140 -> m
        t is OutOfMemoryError -> "Not enough memory to read this archive."
        else -> "Could not read this archive."
    }
}

/** Runs block; when it throws, removes dest again if it is still an empty folder. */
private fun cleanOnFail(dest: String, block: () -> Int): Int = try {
    block()
} catch (t: Throwable) {
    try {
        val d = File(dest)
        if (d.isDirectory && d.list()?.isEmpty() == true) d.delete()
    } catch (x: Throwable) { }
    throw t
}

private fun parentInArchive(p: String): String = p.substringBeforeLast('/', "")

/** Browse inside an archive without extracting. onOpenExtracted: a single entry was extracted to a temp file and should be opened. */
@Composable
fun ArchiveScreen(path: String, onBack: () -> Unit, onOpenExtracted: (String) -> Unit, onExtractedTo: (String) -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val archiveName = nameOf(path)

    var entries by remember(path) { mutableStateOf<List<ArchiveEntry>?>(null) }
    var loading by remember(path) { mutableStateOf(true) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var needsPassword by remember(path) { mutableStateOf(false) }
    var password by remember(path) { mutableStateOf<CharArray?>(null) }
    var cur by remember(path) { mutableStateOf("") }
    var pwRetry by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pwError by remember { mutableStateOf<String?>(null) }
    var op by remember { mutableStateOf<OpState?>(null) }
    var opProgress by remember { mutableStateOf<ArcProgress?>(null) }
    var menuFor by remember { mutableStateOf<ArchiveEntry?>(null) }

    fun askPassword(wrong: Boolean, retry: () -> Unit) {
        pwError = if (wrong) "Wrong password" else null
        pwRetry = retry
    }

    fun load() {
        loading = true
        error = null
        needsPassword = false
        val pw: CharArray? = password
        scope.launch {
            val res: Any = withContext(Dispatchers.IO) {
                try {
                    Archives.list(path, pw)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    t
                }
            }
            loading = false
            when (res) {
                is ArchivePasswordException -> {
                    needsPassword = true
                    askPassword(res.wrongPassword || pw != null) { load() }
                }
                is Throwable -> error = archiveError(res)
                is List<*> -> {
                    val list = res.filterIsInstance<ArchiveEntry>()
                    entries = list
                    if (cur.isNotEmpty() && list.none { it.isDir && it.path == cur }) cur = ""
                }
            }
        }
    }

    LaunchedEffect(path) { load() }

    /** Runs a blocking archive job with the progress dialog; handles password, cancel and errors. */
    fun runOp(title: String, total: Long, job: (OpCallbacks) -> String?, onCancelled: () -> Unit, onDone: (String) -> Unit, retry: () -> Unit) {
        val prog = ArcProgress()
        opProgress = prog
        op = OpState(title, "", 0, total)
        scope.launch {
            val poll = launch {
                while (isActive) {
                    delay(150)
                    op = OpState(title, prog.name.get(), prog.done.get(), total)
                }
            }
            val res: Any? = withContext(Dispatchers.IO) {
                val worker = this
                val cb = OpCallbacks(
                    isActive = { worker.isActive && !prog.cancelled.get() },
                    onProgress = { name, delta ->
                        prog.name.set(name)
                        prog.done.addAndGet(delta)
                    },
                )
                try {
                    job(cb)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    t
                }
            }
            poll.cancel()
            op = null
            opProgress = null
            when {
                prog.cancelled.get() -> onCancelled()
                res is ArchivePasswordException -> askPassword(res.wrongPassword || password != null, retry)
                res is Throwable -> toast(ctx, archiveError(res))
                res is String -> onDone(res)
                else -> toast(ctx, "Could not extract.")
            }
        }
    }

    /** A cancelled extraction removes the folder it created (it did not exist before). */
    fun removePartial(dest: String?) {
        toast(ctx, "Cancelled")
        if (dest == null) return
        scope.launch { withContext(Dispatchers.IO) { try { File(dest).deleteRecursively() } catch (t: Throwable) { } } }
    }

    /** Blocking: picks a free folder name next to the archive. */
    fun siblingFolder(): String? {
        val parent = File(path).absoluteFile.parent ?: return null
        val name = Fs.uniqueName(parent, Archives.baseName(archiveName))
        return joinPath(parent, name)
    }

    fun extractAll() {
        val list: List<ArchiveEntry> = entries ?: return
        val total = list.filter { !it.isDir && it.size > 0 }.sumOf { it.size }
        val pw: CharArray? = password
        val destRef = AtomicReference<String?>(null)
        runOp(
            "Extracting", total,
            job = { cb ->
                val dest = siblingFolder() ?: throw IOException("Cannot extract here.")
                destRef.set(dest)
                val n = cleanOnFail(dest) { Archives.extractAll(path, dest, pw, cb) }
                if (!cb.isActive()) null else if (n == 0 && list.any { !it.isDir }) throw IOException("Nothing could be extracted.") else dest
            },
            onCancelled = { removePartial(destRef.get()) },
            onDone = { onExtractedTo(it) },
            retry = { extractAll() },
        )
    }

    fun extractThis(e: ArchiveEntry) {
        val list: List<ArchiveEntry> = entries ?: return
        val total = if (e.isDir) list.filter { !it.isDir && it.size > 0 && it.path.startsWith(e.path + "/") }.sumOf { it.size } else e.size
        val pw: CharArray? = password
        val destRef = AtomicReference<String?>(null)
        runOp(
            "Extracting", total,
            job = { cb ->
                val dest = siblingFolder() ?: throw IOException("Cannot extract here.")
                destRef.set(dest)
                val n = cleanOnFail(dest) { Archives.extractSubtree(path, e.path, dest, pw, cb) }
                if (!cb.isActive()) null else if (n == 0 && !e.isDir) throw IOException("Could not extract " + e.name) else dest
            },
            onCancelled = { removePartial(destRef.get()) },
            onDone = { onExtractedTo(it) },
            retry = { extractThis(e) },
        )
    }

    fun peek(e: ArchiveEntry) {
        val dir = File(ctx.cacheDir, "archive_peek")
        val out = File(dir, e.name)
        val pw: CharArray? = password
        runOp(
            "Opening", e.size,
            job = { cb ->
                dir.mkdirs()
                if (Archives.extractEntry(path, e.path, out.absolutePath, pw, cb)) out.absolutePath
                else if (!cb.isActive()) null
                else throw IOException("Could not extract " + e.name)
            },
            onCancelled = { try { out.delete() } catch (t: Throwable) { } },
            onDone = { onOpenExtracted(it) },
            retry = { peek(e) },
        )
    }

    fun goUp() {
        if (cur.isNotEmpty()) cur = parentInArchive(cur) else onBack()
    }

    BackHandler { goUp() }

    val list: List<ArchiveEntry>? = entries
    val fileCount = list?.count { !it.isDir } ?: 0
    val totalSize = list?.filter { !it.isDir && it.size > 0 }?.sumOf { it.size } ?: 0L
    val subtitle = if (list == null) null else "${list.size} entries  ·  ${formatSize(totalSize)} unpacked"

    val childCounts: Map<String, Int> = remember(list) {
        val m = HashMap<String, Int>()
        list?.forEach { m[parentInArchive(it.path)] = (m[parentInArchive(it.path)] ?: 0) + 1 }
        m
    }
    val byPath: Map<String, ArchiveEntry> = remember(list) { list?.associateBy { it.path } ?: emptyMap() }
    val rows: List<FileItem> = remember(list, cur) {
        val items = (list ?: emptyList()).filter { parentInArchive(it.path) == cur }.map {
            // viaShell = true: the path is inside the archive, so no thumbnail is decoded for it.
            FileItem(path = it.path, name = it.name, isDir = it.isDir, size = it.size, modified = it.modified, viaShell = true)
        }
        sortItems(items, SortBy.NAME, true, true)
    }

    Scaffold(
        topBar = {
            UnicornTopBar(archiveName, { goUp() }, subtitle = subtitle, actions = {
                if (list != null && fileCount > 0) {
                    TextButton(onClick = { extractAll() }) {
                        Text("Extract all", color = LocalExtra.current.onBar, fontWeight = FontWeight.SemiBold)
                    }
                }
            })
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                error != null -> EmptyState(Icons.Default.Warning, "Could not open archive", error)
                needsPassword && list == null -> Column(
                    Modifier.fillMaxSize().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    Text("This archive is password protected.", color = MaterialTheme.colorScheme.onBackground)
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { askPassword(false) { load() } }) { Text("Enter password") }
                }
                list != null -> {
                    Breadcrumb(archiveName, cur) { cur = it }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    if (rows.isEmpty()) {
                        EmptyState(Ic.FolderOpen, "Empty folder")
                    } else {
                        LazyColumn(Modifier.fillMaxSize()) {
                            items(rows, key = { f: FileItem -> f.path }) { item: FileItem ->
                                val sub = if (item.isDir) {
                                    val n = childCounts[item.path] ?: 0
                                    if (n == 1) "1 item" else "$n items"
                                } else {
                                    val d = formatDate(item.modified)
                                    if (d.isEmpty()) formatSize(item.size) else formatSize(item.size) + "  ·  " + d
                                }
                                FileRow(
                                    item = item,
                                    subtitle = sub,
                                    onClick = {
                                        if (item.isDir) cur = item.path
                                        else byPath[item.path]?.let { peek(it) }
                                    },
                                    onLongClick = { menuFor = byPath[item.path] },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val menu: ArchiveEntry? = menuFor
    if (menu != null) {
        AlertDialog(
            onDismissRequest = { menuFor = null },
            title = { Text(menu.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    if (!menu.isDir) {
                        Text(
                            "Open",
                            modifier = Modifier.fillMaxWidth().clickable { menuFor = null; peek(menu) }.padding(vertical = 12.dp),
                            fontSize = 16.sp,
                        )
                    }
                    Text(
                        "Extract this",
                        modifier = Modifier.fillMaxWidth().clickable { menuFor = null; extractThis(menu) }.padding(vertical = 12.dp),
                        fontSize = 16.sp,
                    )
                    Text(
                        "Into a new folder named " + Archives.baseName(archiveName) + " next to the archive.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { menuFor = null }) { Text("Close") } },
        )
    }

    val retry: (() -> Unit)? = pwRetry
    if (retry != null) {
        PasswordDialog(
            title = "Password",
            message = "Enter the password for " + archiveName,
            error = pwError,
            onConfirm = { pw ->
                password = pw
                pwRetry = null
                retry()
            },
            onDismiss = { pwRetry = null },
        )
    }

    val o: OpState? = op
    if (o != null) {
        ProgressDialog(o, onCancel = { opProgress?.cancelled?.set(true) })
    }
}

/** "archive.zip  >  docs  >  2024" with each part tappable. */
@Composable
private fun Breadcrumb(archiveName: String, cur: String, onGo: (String) -> Unit) {
    val parts = if (cur.isEmpty()) emptyList() else cur.split('/')
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            archiveName, fontSize = 13.sp, maxLines = 1,
            color = if (parts.isEmpty()) LocalExtra.current.accent else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (parts.isEmpty()) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.clickable { onGo("") }.padding(4.dp),
        )
        parts.forEachIndexed { i, p ->
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val target = parts.subList(0, i + 1).joinToString("/")
            val last = i == parts.lastIndex
            Text(
                p, fontSize = 13.sp, maxLines = 1,
                color = if (last) LocalExtra.current.accent else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (last) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.clickable { onGo(target) }.padding(4.dp),
            )
        }
    }
}
