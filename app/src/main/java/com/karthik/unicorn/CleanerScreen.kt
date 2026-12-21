package com.karthik.unicorn

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*

/** The cleaner's finders. `grouped` results are sets of copies where one file is kept. */
private enum class CleanFinder(val title: String, val hint: String, val grouped: Boolean) {
    DUPLICATES("Exact copies", "The same file in more than one place", true),
    SIMILAR("Look-alike photos", "Burst shots and near copies", true),
    JUNK("Junk", "Leftover temporary files, logs and empty folders", false),
    OLD_DOWNLOADS("Forgotten downloads", "Not touched for 90 days", false),
    APKS("Used installers", "App files for apps you already have", false),
    LARGE("Big files", "Over 100 MB", false),
}

private fun finderIcon(f: CleanFinder): ImageVector = when (f) {
    CleanFinder.JUNK -> Ic.Broom
    CleanFinder.DUPLICATES -> Ic.Duplicate
    CleanFinder.SIMILAR -> Ic.Photos
    CleanFinder.LARGE -> Ic.Scale
    CleanFinder.OLD_DOWNLOADS -> Ic.Download
    CleanFinder.APKS -> Ic.Android
}

/**
 * Items picked by default: all but the oldest of each group for grouped finders, only temp/cache
 * junk (never .bak/.old/.log files or empty folders), nothing else.
 */
private fun defaultSelection(f: CleanFinder, groups: List<List<FileItem>>, emptyDirs: Set<String>): Set<String> = when {
    f.grouped -> allButKeptCopy(groups)
    f == CleanFinder.JUNK -> groups.flatten().filter { isPreselectedJunk(it, emptyDirs) }.map { it.path }.toSet()
    else -> emptySet()
}

/** "Select all": for grouped finders every copy except the kept (oldest) one in each group. */
private fun selectAllFor(f: CleanFinder, groups: List<List<FileItem>>): Set<String> =
    if (f.grouped) allButKeptCopy(groups) else groups.flatten().map { it.path }.toSet()

/** Finds junk, duplicates, similar photos, large files, old downloads and installed APKs, and deletes what the user picks. */
@Composable
fun CleanerScreen(onBack: () -> Unit, onBrowse: (String) -> Unit, onOpen: (FileItem) -> Unit, onSwipe: (String) -> Unit = {}) {
    val look = LocalLook.current
    val view = LocalView.current
    val ctx = LocalContext.current
    var party: Int by remember { mutableIntStateOf(0) }
    var told: String? by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var runId: Int by remember { mutableStateOf(0) }
    var root: String by remember { mutableStateOf("") }
    var emptyDirs: Set<String> by remember { mutableStateOf<Set<String>>(emptySet()) }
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
        emptyDirs = w.emptyDirs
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
            f == CleanFinder.SIMILAR && photoProgress.total > 0 -> "Looking at photo ${photoProgress.done} of ${photoProgress.total}"
            f == CleanFinder.DUPLICATES && results.containsKey(CleanFinder.JUNK) && dupProgress.total > 0 ->
                "Comparing ${dupProgress.done} of ${dupProgress.total}"
            !results.containsKey(CleanFinder.JUNK) -> "${countLabel(walkProgress.files.toInt())} files so far"
            else -> "Checking…"
        }
    }

    fun deleteSelected(f: CleanFinder) {
        val groups = results[f] ?: return
        val items = groups.flatten().filter { it.path in selected }.distinctBy { it.path }
        if (items.isEmpty()) return
        val total = items.sumOf { it.size }
        val stopFlag = AtomicBoolean(false)
        stopDelete = stopFlag
        val dirs = emptyDirs
        scope.launch {
            val gone = HashSet<String>()
            var freed = 0L
            var trashedBytes = 0L
            var trashedCount = 0
            var deletedCount = 0
            var skipped = 0
            var done = 0L
            var failures = 0
            op = OpState("Deleting", "", 0, total)
            for (item in items) {
                if (stopFlag.get()) break
                op = OpState("Deleting", item.name, done, total)
                val r = withContext(Dispatchers.IO) { Cleaner.removeItem(ctx, item, dirs) { !stopFlag.get() } }
                when (r) {
                    CleanOutcome.TRASHED -> { gone.add(item.path); trashedBytes += item.size; trashedCount++ }
                    CleanOutcome.DELETED -> { gone.add(item.path); freed += item.size; deletedCount++ }
                    CleanOutcome.SKIPPED -> skipped++
                    CleanOutcome.FAILED -> failures++
                }
                done += item.size
            }
            op = null
            results = results.mapValues { (k, v) -> pruneGroups(v, gone, k.grouped) }
            selected = selected - gone
            freedTotal += freed
            val parts = ArrayList<String>()
            if (trashedCount > 0) parts.add("${countLabel(trashedCount)} (${formatSize(trashedBytes)}) moved to the bin")
            if (deletedCount > 0) parts.add("${countLabel(deletedCount)} (${formatSize(freed)}) deleted for good")
            if (skipped > 0) parts.add("$skipped folders kept because something is in them now")
            if (failures > 0) parts.add("$failures could not be deleted")
            if (parts.isEmpty()) parts.add("Nothing was deleted")
            told = parts.joinToString(", ")
            if (trashedCount + deletedCount > 0) { party++; Buzz.ok(view) }
            HomeData.saveTidy(ctx.applicationContext, results.entries.sumOf { (k, v) -> if (k == CleanFinder.LARGE) 0L else reclaimable(v, k.grouped) })
        }
    }

    val running = results.size + failed.size < CleanFinder.entries.size
    // Big files are listed, but they are not waste: they do not count towards what could go.
    val upTo = results.entries.sumOf { (k, v) -> if (k == CleanFinder.LARGE) 0L else reclaimable(v, k.grouped) }
    LaunchedEffect(running, upTo) { if (!running) HomeData.saveTidy(ctx.applicationContext, upTo) }

    val current = open
    if (current == null) {
        Scaffold(
            containerColor = look.bg,
            topBar = { UnicornTopBar("Tidy up", onBack, actions = { IconButton(onClick = { told = null; runId++ }) { Icon(Ic.Refresh, contentDescription = "Look again") } }) },
        ) { pad ->
            Box(Modifier.fillMaxSize().padding(pad)) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
                    item(key = "summary") {
                        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 16.dp)) {
                            Text(if (running) "Found so far" else "Could go", style = look.small)
                            CountUp(upTo, look.hero) { v -> formatSize(v) }
                            Spacer(Modifier.height(10.dp))
                            HornProgress(if (running) (results.size + failed.size + 0.35f) / (CleanFinder.entries.size + 0.35f) else 1f, height = 26.dp)
                            val t = told
                            if (t != null) Text(t.replaceFirstChar { it.uppercase() }, style = look.label.copy(color = look.good), modifier = Modifier.padding(top = 12.dp))
                            else Text("Nothing is removed until you say so. Some files can be in more than one list.", style = look.small, modifier = Modifier.padding(top = 12.dp))
                        }
                    }
                    item(key = "lists") {
                        Group {
                            for (f in CleanFinder.entries) {
                                val groups = results[f]
                                FinderRow(f, groups, f in failed, if (groups == null && f !in failed) progressLine(f) else "") {
                                    if (groups != null && groups.any { it.isNotEmpty() }) {
                                        selected = defaultSelection(f, groups, emptyDirs)
                                        told = null
                                        open = f
                                    }
                                }
                            }
                        }
                    }
                    item(key = "swipe") {
                        SectionTitle("One by one")
                        Group { SettingRow("Swipe to tidy", "Keep or bin, one file at a time", Ic.Swipe, onClick = { onSwipe("photos") }) { Icon(Ic.ChevronRight, contentDescription = null, tint = look.mute) } }
                        Spacer(Modifier.navigationBarsPadding())
                    }
                }
                Celebrate(party)
            }
        }
    } else {
        val groups = results[current] ?: emptyList()
        val all: List<FileItem> = remember(groups) { groups.flatten() }
        val selItems = all.filter { it.path in selected }.distinctBy { it.path }
        val selBytes = selItems.sumOf { it.size }
        val every = selectAllFor(current, groups)
        Scaffold(
            containerColor = look.bg,
            topBar = {
                UnicornTopBar(current.title, { open = null }, subtitle = countLabel(selItems.size) + " of " + countLabel(all.size) + " picked", actions = {
                    val full = selected.size >= every.size && every.isNotEmpty()
                    IconButton(onClick = { selected = if (full) emptySet() else every }) { Icon(Ic.SelectAll, contentDescription = if (full) "Pick none" else "Pick all", tint = if (full) look.accent else look.ink) }
                })
            },
            bottomBar = {
                if (selItems.isNotEmpty()) Box(Modifier.fillMaxWidth().background(look.bg).navigationBarsPadding().padding(16.dp)) {
                    Btn((if (Store.settings.useTrash) "Move to the bin, " else "Delete for good, ") + formatSize(selBytes), Modifier.fillMaxWidth(), kind = if (Store.settings.useTrash) BtnKind.MAIN else BtnKind.DANGER, icon = Ic.Delete) { confirm = true }
                }
            },
        ) { pad ->
            if (all.isEmpty()) {
                EmptyState(Ic.CheckCircle, "All clean", null, Modifier.padding(pad), action = "Back to Tidy up") { open = null }
            } else {
                LazyColumn(Modifier.fillMaxSize().padding(pad)) {
                    if (current.grouped) {
                        groups.forEachIndexed { gi, g ->
                            val oldest = g.minByOrNull { it.modified }
                            item(key = "group|$gi|" + g.first().path) {
                                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 4.dp)) {
                                    Text(if (g.size == 2) "2 copies" else "${g.size} copies", style = look.subheading, modifier = Modifier.weight(1f))
                                    Text(formatSize(g.maxOf { it.size }) + " each", style = look.figures)
                                }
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
            val losing = if (current.grouped) groupsLosingEveryCopy(groups, selected) else 0
            ConfirmDialog(
                title = if (Store.settings.useTrash) "Move ${countLabel(selItems.size)} to the bin?" else "Delete ${countLabel(selItems.size)} for good?",
                text = (if (Store.settings.useTrash) "They stay there for ${Trash.KEEP_DAYS} days. The room comes back when the bin empties, or when you empty it yourself." else "The bin is off in Settings, so this can't be undone.") +
                    (if (losing > 0) "\n\nCareful: in $losing of these groups you picked every copy." else ""),
                confirmLabel = if (Store.settings.useTrash) "Move to the bin" else "Delete for good",
                destructive = !Store.settings.useTrash || losing > 0,
                onConfirm = { confirm = false; deleteSelected(current); open = null },
                onDismiss = { confirm = false },
            )
        }
    }

    val o = op
    if (o != null) ProgressDialog(o, onCancel = { stopDelete.set(true) })
}

@Composable
private fun FinderRow(f: CleanFinder, groups: List<List<FileItem>>?, failed: Boolean, progress: String, onClick: () -> Unit) {
    val look = LocalLook.current
    val count = groups?.sumOf { it.size } ?: 0
    val bytes = if (groups == null) 0L else reclaimable(groups, f.grouped)
    val line = when {
        failed -> "Couldn't check this"
        groups == null -> progress
        count == 0 -> "Nothing found"
        f.grouped -> f.hint
        else -> f.hint
    }
    Row(
        Modifier.fillMaxWidth().alpha(if (groups != null && count == 0) 0.55f else 1f).press(shrink = 0.985f, enabled = count > 0, onClick = onClick).heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(finderIcon(f), contentDescription = null, tint = look.accent, modifier = Modifier.size(25.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(f.title, style = look.name)
            Text(line, style = look.small.copy(color = if (failed) look.danger else look.mute), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (count > 0) {
            Column(horizontalAlignment = Alignment.End) {
                Text(formatSize(bytes), style = look.label)
                Text(countLabel(count) + if (count == 1) " item" else " items", style = look.figures)
            }
            Icon(Ic.ChevronRight, contentDescription = null, tint = look.mute, modifier = Modifier.padding(start = 6.dp).size(20.dp))
        }
    }
}

@Composable
private fun CleanRow(item: FileItem, root: String, isOriginal: Boolean, checked: Boolean, onCheck: (Boolean) -> Unit, onOpen: () -> Unit, onBrowse: () -> Unit) {
    val look = LocalLook.current
    val where = item.parent.removePrefix(root).trim('/').ifEmpty { "the top folder" }
    FileRow(
        item,
        subtitle = (if (isOriginal) "Oldest, in " else formatSize(item.size) + ", in ") + where,
        selected = checked,
        onClick = { onCheck(!checked) },
        onLongClick = onOpen,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onOpen) { Icon(Ic.Eye, contentDescription = "Look at it", tint = look.mute) }
                IconButton(onClick = onBrowse) { Icon(Ic.FolderOpen, contentDescription = "Show in its folder", tint = look.mute) }
                Checkbox(checked = checked, onCheckedChange = onCheck)
            }
        },
    )
}
