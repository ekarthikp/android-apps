@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*

/** The cleaner's finders. `grouped` results are sets of copies where one file is kept. */
private enum class CleanFinder(val title: String, val hint: String, val grouped: Boolean) {
    JUNK("Junk files", "Temp and log files, empty folders, thumbnail caches", false),
    DUPLICATES("Duplicates", "Identical files in more than one place", true),
    SIMILAR("Similar photos", "Photos that look almost the same", true),
    LARGE("Large files", "Files over 100 MB", false),
    OLD_DOWNLOADS("Old downloads", "Downloads not touched for 90 days", false),
    APKS("Installed APKs", "Installers for apps you already have", false),
}

private fun finderIcon(f: CleanFinder): ImageVector = when (f) {
    CleanFinder.JUNK -> Ic.Broom
    CleanFinder.DUPLICATES -> Ic.Copy
    CleanFinder.SIMILAR -> Ic.Image
    CleanFinder.LARGE -> Ic.Storage
    CleanFinder.OLD_DOWNLOADS -> Ic.Download
    CleanFinder.APKS -> Ic.Android
}

/** Items picked by default: all but the oldest of each group for grouped finders, all junk, nothing else. */
private fun defaultSelection(f: CleanFinder, groups: List<List<FileItem>>): Set<String> = when {
    f.grouped -> groups.flatMap { g -> g.sortedBy { it.modified }.drop(1).map { it.path } }.toSet()
    f == CleanFinder.JUNK -> groups.flatten().map { it.path }.toSet()
    else -> emptySet()
}

/** Finds junk, duplicates, similar photos, large files, old downloads and installed APKs, and deletes what the user picks. */
@Composable
fun CleanerScreen(onBack: () -> Unit, onBrowse: (String) -> Unit, onOpen: (FileItem) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var runId: Int by remember { mutableStateOf(0) }
    var root: String by remember { mutableStateOf("") }
    var results: Map<CleanFinder, List<List<FileItem>>> by remember { mutableStateOf<Map<CleanFinder, List<List<FileItem>>>>(emptyMap()) }
    var failed: Set<CleanFinder> by remember { mutableStateOf<Set<CleanFinder>>(emptySet()) }
    var freedTotal: Long by remember { mutableStateOf(0L) }
    var open: CleanFinder? by remember { mutableStateOf<CleanFinder?>(null) }
    var selected: Set<String> by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirm: Boolean by remember { mutableStateOf(false) }
    var op: OpState? by remember { mutableStateOf<OpState?>(null) }
    var stopDelete: AtomicBoolean by remember { mutableStateOf(AtomicBoolean(false)) }
    var tick: Int by remember { mutableStateOf(0) }
    val walkProgress: ScanProgress = remember(runId) { ScanProgress() }
    val dupProgress: ScanProgress = remember(runId) { ScanProgress() }
    val photoProgress: ScanProgress = remember(runId) { ScanProgress() }

    LaunchedEffect(runId) {
        results = emptyMap()
        failed = emptySet()
        open = null
        val job = this
        val active = { job.isActive }
        launch {
            val r = withContext(Dispatchers.IO) {
                try { Cleaner.similarPhotos(ctx, active, photoProgress) } catch (t: Throwable) { null }
            }
            if (r != null) results = results + (CleanFinder.SIMILAR to r) else failed = failed + CleanFinder.SIMILAR
        }
        val base = withContext(Dispatchers.IO) {
            try {
                val r = Fs.primaryRoot()
                r to Cleaner.walk(r, active, walkProgress)
            } catch (t: Throwable) {
                null
            }
        }
        if (base == null) {
            failed = failed + listOf(CleanFinder.JUNK, CleanFinder.DUPLICATES, CleanFinder.LARGE, CleanFinder.OLD_DOWNLOADS, CleanFinder.APKS)
            return@LaunchedEffect
        }
        root = base.first
        val w = base.second
        results = results + mapOf(
            CleanFinder.JUNK to listOf(w.junk),
            CleanFinder.LARGE to listOf(w.large),
            CleanFinder.OLD_DOWNLOADS to listOf(Cleaner.oldDownloads(w)),
        )
        launch {
            val r = withContext(Dispatchers.IO) {
                try { Cleaner.installedApks(ctx, w, active) } catch (t: Throwable) { null }
            }
            if (r != null) results = results + (CleanFinder.APKS to listOf(r)) else failed = failed + CleanFinder.APKS
        }
        launch {
            val r = withContext(Dispatchers.IO) {
                try { Cleaner.duplicates(w, active, dupProgress) } catch (t: Throwable) { null }
            }
            if (r != null) results = results + (CleanFinder.DUPLICATES to r) else failed = failed + CleanFinder.DUPLICATES
        }
    }

    LaunchedEffect(runId) {
        while (true) {
            delay(300)
            if (results.size + failed.size < CleanFinder.entries.size) tick++
        }
    }

    BackHandler(enabled = open != null) { open = null }

    fun progressLine(f: CleanFinder): String {
        @Suppress("UNUSED_VARIABLE") val t = tick
        return when {
            f == CleanFinder.SIMILAR && photoProgress.total > 0 -> "Checking photo ${photoProgress.done} of ${photoProgress.total}"
            f == CleanFinder.DUPLICATES && results.containsKey(CleanFinder.JUNK) && dupProgress.total > 0 ->
                "Comparing file ${dupProgress.done} of ${dupProgress.total}"
            !results.containsKey(CleanFinder.JUNK) -> "Scanning: ${walkProgress.files} files"
            else -> "Checking"
        }
    }

    fun deleteSelected(f: CleanFinder) {
        val groups = results[f] ?: return
        val items = groups.flatten().filter { it.path in selected }.distinctBy { it.path }
        if (items.isEmpty()) return
        val total = items.sumOf { it.size }
        val stopFlag = AtomicBoolean(false)
        stopDelete = stopFlag
        scope.launch {
            val gone = HashSet<String>()
            var freed = 0L
            var done = 0L
            var failures = 0
            op = OpState("Deleting", "", 0, total)
            for (item in items) {
                if (stopFlag.get()) break
                op = OpState("Deleting", item.name, done, total)
                val ok = withContext(Dispatchers.IO) { Cleaner.remove(ctx, item) { !stopFlag.get() } }
                if (ok) {
                    gone.add(item.path)
                    freed += item.size
                } else {
                    failures++
                }
                done += item.size
            }
            op = null
            results = results.mapValues { (k, v) -> pruneGroups(v, gone, k.grouped) }
            selected = selected - gone
            freedTotal += freed
            val msg = buildString {
                append("Freed ").append(formatSize(freed))
                if (failures > 0) append(". $failures could not be deleted")
            }
            toast(ctx, msg)
        }
    }

    val current = open
    if (current == null) {
        Scaffold(topBar = {
            UnicornTopBar("Cleaner", onBack, subtitle = root.ifEmpty { null }, actions = {
                IconButton(onClick = { runId++ }) { Icon(Icons.Default.Refresh, contentDescription = "Scan again") }
            })
        }) { pad ->
            LazyColumn(
                Modifier.fillMaxSize().padding(pad),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "summary") {
                    val running = results.size + failed.size < CleanFinder.entries.size
                    val upTo = results.entries.sumOf { (k, v) -> reclaimable(v, k.grouped) }
                    SummaryCard(running, upTo, freedTotal)
                }
                items(CleanFinder.entries.toList(), key = { x: CleanFinder -> x.name }) { f: CleanFinder ->
                    val groups = results[f]
                    FinderCard(
                        f,
                        groups = groups,
                        failed = f in failed,
                        progress = if (groups == null && f !in failed) progressLine(f) else "",
                        onClick = {
                            if (groups != null && groups.any { it.isNotEmpty() }) {
                                selected = defaultSelection(f, groups)
                                open = f
                            }
                        },
                    )
                }
            }
        }
    } else {
        val groups = results[current] ?: emptyList()
        val all: List<FileItem> = remember(groups) { groups.flatten() }
        val selItems = all.filter { it.path in selected }.distinctBy { it.path }
        val selBytes = selItems.sumOf { it.size }
        Scaffold(
            topBar = {
                UnicornTopBar(current.title, { open = null }, subtitle = "${selItems.size} of ${all.size} selected", actions = {
                    IconButton(onClick = { selected = all.map { it.path }.toSet() }) {
                        Icon(Ic.SelectAll, contentDescription = "Select all")
                    }
                    IconButton(onClick = { selected = emptySet() }) {
                        Icon(Icons.Default.Clear, contentDescription = "Select none")
                    }
                })
            },
            bottomBar = {
                if (selItems.isNotEmpty()) {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                        Button(
                            onClick = { confirm = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Delete ${selItems.size} (${formatSize(selBytes)})")
                        }
                    }
                }
            },
        ) { pad ->
            if (all.isEmpty()) {
                EmptyState(finderIcon(current), "All clean", "Nothing left here.", Modifier.padding(pad))
            } else {
                LazyColumn(Modifier.fillMaxSize().padding(pad)) {
                    if (current.grouped) {
                        groups.forEachIndexed { gi, g ->
                            val oldest = g.minByOrNull { it.modified }
                            item(key = "group|$gi|" + g.first().path) {
                                val each = g.maxOf { it.size }
                                SectionTitle("Group ${gi + 1}  ·  ${g.size} files  ·  ${formatSize(each)} each")
                            }
                            items(g, key = { x: FileItem -> "item|" + x.path }) { f: FileItem ->
                                CleanRow(
                                    f, root, isOriginal = f == oldest, checked = f.path in selected,
                                    onCheck = { on -> selected = if (on) selected + f.path else selected - f.path },
                                    onOpen = { onOpen(f) }, onBrowse = { onBrowse(f.parent) },
                                )
                            }
                        }
                    } else {
                        items(all, key = { x: FileItem -> "item|" + x.path }) { f: FileItem ->
                            CleanRow(
                                f, root, isOriginal = false, checked = f.path in selected,
                                onCheck = { on -> selected = if (on) selected + f.path else selected - f.path },
                                onOpen = { onOpen(f) }, onBrowse = { onBrowse(f.parent) },
                            )
                        }
                    }
                }
            }
        }
        if (confirm) {
            val where = if (Store.settings.useTrash) {
                "They go to the Recycle bin and are kept there for ${Trash.KEEP_DAYS} days. Anything that cannot go to the Recycle bin is deleted permanently."
            } else {
                "They are deleted permanently. This cannot be undone."
            }
            ConfirmDialog(
                title = "Delete ${selItems.size} items?",
                text = "${formatSize(selBytes)} will be freed. $where",
                confirmLabel = "Delete",
                destructive = true,
                onConfirm = { confirm = false; deleteSelected(current) },
                onDismiss = { confirm = false },
            )
        }
    }

    val o = op
    if (o != null) {
        ProgressDialog(o, onCancel = { stopDelete.set(true) })
    }
}

@Composable
private fun SummaryCard(running: Boolean, upTo: Long, freed: Long) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            FileIconBox(FileKind.OTHER, 48.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (running) "Looking for space to free" else "Up to ${formatSize(upTo)} can be freed",
                    fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    if (running) "Found ${formatSize(upTo)} so far" else "Some files appear in more than one list.",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (freed > 0) {
                    Spacer(Modifier.height(4.dp))
                    Text("Freed ${formatSize(freed)} so far", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = LocalExtra.current.accent)
                }
            }
            if (running) CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
        }
    }
}

@Composable
private fun FinderCard(f: CleanFinder, groups: List<List<FileItem>>?, failed: Boolean, progress: String, onClick: () -> Unit) {
    val count = groups?.sumOf { it.size } ?: 0
    val bytes = if (groups == null) 0L else reclaimable(groups, f.grouped)
    Card(
        onClick = onClick,
        enabled = groups != null && count > 0,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            val tint = LocalExtra.current.accent
            Icon(finderIcon(f), contentDescription = null, tint = tint, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(f.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                val line = when {
                    failed -> "Could not check this"
                    groups == null -> progress
                    count == 0 -> "Nothing found"
                    f.grouped -> "${groups.size} groups  ·  ${count} files  ·  ${formatSize(bytes)} to free"
                    else -> "$count items  ·  ${formatSize(bytes)}"
                }
                Text(
                    line, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(f.hint, fontSize = 12.sp, maxLines = 2, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f))
            }
            Spacer(Modifier.width(8.dp))
            if (groups == null && !failed) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
            } else if (count > 0) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Open", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun CleanRow(
    item: FileItem,
    root: String,
    isOriginal: Boolean,
    checked: Boolean,
    onCheck: (Boolean) -> Unit,
    onOpen: () -> Unit,
    onBrowse: () -> Unit,
) {
    val where = item.parent.removePrefix(root).ifEmpty { "/" }
    val sub = buildString {
        if (isOriginal) append("Oldest copy  ·  ")
        append(formatSize(item.size))
        val d = formatDay(item.modified)
        if (d.isNotEmpty()) append("  ·  ").append(d)
        append("  ·  ").append(where)
    }
    FileRow(
        item,
        subtitle = sub,
        onClick = onOpen,
        onLongClick = { onCheck(!checked) },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBrowse) { Icon(Ic.FolderOpen, contentDescription = "Show in folder") }
                Checkbox(checked = checked, onCheckedChange = onCheck)
            }
        },
    )
}
