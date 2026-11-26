@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A checked action plus what the real files say about it right now. */
private data class ClaudeRow(val a: CheckedAction, val tickable: Boolean, val note: String?)

private val ClaudeGroups: List<PlanOp> = listOf(PlanOp.MKDIR, PlanOp.MOVE, PlanOp.RENAME, PlanOp.TAG, PlanOp.TRASH)

private fun claudeCount(n: Int): String = String.format(Locale.US, "%,d", n)

/** Runs a long plan step with the file-operation service on, so leaving the app does not cut it short. */
private suspend fun <T> claudeWithService(
    ctx: android.content.Context,
    title: String,
    cancel: AtomicBoolean,
    block: suspend ((OpState) -> Unit) -> T,
): T {
    try {
        OpBus.onCancel = { cancel.set(true) }
        OpBus.state.value = OpState(title)
        OpBus.begin(ctx)
    } catch (t: Throwable) { }
    try {
        return block { s -> OpBus.state.value = s }
    } finally {
        try { OpBus.state.value = null; OpBus.end(ctx) } catch (t: Throwable) { }
    }
}

@Composable
private fun ClaudeCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(14.dp)) { content() }
    }
}

@Composable
fun ClaudeLinkScreen(startPath: String, onBack: () -> Unit, onBrowse: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab: Int by remember { mutableIntStateOf(0) }
    var planText: String by remember { mutableStateOf("") }
    var incoming: Boolean by remember { mutableStateOf(false) }
    val pending: String? by PlanInbox.pending.collectAsStateWithLifecycle()
    LaunchedEffect(pending) {
        val p = pending
        if (p != null) {
            PlanInbox.pending.value = null
            if (p.length > ClaudePlan.MAX_INPUT_CHARS) toast(ctx, "That text is too long to be a plan.")
            planText = if (p.length > ClaudePlan.MAX_INPUT_CHARS) "" else p
            tab = 1
            incoming = true
        }
    }

    var journal: ClaudeJournal? by remember { mutableStateOf<ClaudeJournal?>(null) }
    var journalLoaded: Int by remember { mutableIntStateOf(0) }
    LaunchedEffect(journalLoaded) {
        journal = withContext(Dispatchers.IO) { ClaudeLink.loadJournal(ctx) }
    }
    var askUndo: Boolean by remember { mutableStateOf(false) }
    var busy: OpState? by remember { mutableStateOf<OpState?>(null) }
    val cancel = remember { AtomicBoolean(false) }
    var undoResult: ClaudeRunResult? by remember { mutableStateOf<ClaudeRunResult?>(null) }

    fun runUndo() {
        val j = journal ?: return
        cancel.set(false)
        busy = OpState("Undoing the plan")
        scope.launch {
            val r = try {
                claudeWithService(ctx, "Undoing the plan", cancel) { report ->
                    ClaudeLink.undo(ctx, j, cancel) { s -> busy = s; report(s) }
                }
            } catch (t: Throwable) {
                ClaudeRunResult(0, 0, 1, listOf(t.message ?: "Undo failed"), false, j)
            }
            busy = null
            journal = r.journal
            undoResult = r
        }
    }

    Scaffold(topBar = { UnicornTopBar("Organise with Claude", onBack) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            val j = journal
            if (j != null) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Last plan: ${claudeCount(j.steps.size)} changes", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            val whenText = if (j.at > 0) DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(j.at)) else ""
                            Text(
                                listOf(nameOf(j.root), whenText).filter { it.isNotEmpty() }.joinToString("  ·  "),
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = { askUndo = true }, enabled = busy == null) { Text("Undo this plan") }
                    }
                }
            }
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("1  Send a file map") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("2  Apply a plan") })
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (tab == 0) {
                    ClaudeSendPane(startPath = startPath, onGoToApply = { tab = 1 })
                } else {
                    ClaudeApplyPane(
                        text = planText,
                        onText = { t -> planText = t },
                        incoming = incoming,
                        onIncomingTaken = { incoming = false },
                        onBrowse = onBrowse,
                        onApplied = { nj: ClaudeJournal? -> if (nj != null) journal = nj else journalLoaded++ },
                        canUndo = journal != null,
                        onUndo = { askUndo = true },
                    )
                }
            }
        }
    }

    if (askUndo) {
        val j = journal
        if (j == null) {
            askUndo = false
        } else ConfirmDialog(
            title = "Undo this plan?",
            text = "Moves and renames go back, new folders are removed if they are empty, tags are restored and items come back from the recycle bin.",
            confirmLabel = "Undo",
            onConfirm = { askUndo = false; runUndo() },
            onDismiss = { askUndo = false },
        )
    }
    val b = busy
    if (b != null) ProgressDialog(b, onCancel = { cancel.set(true) })
    val ur = undoResult
    if (ur != null) {
        AlertDialog(
            onDismissRequest = { undoResult = null },
            title = { Text(if (ur.cancelled) "Undo stopped" else "Undo finished") },
            text = { ClaudeResultText(ur, "undone") },
            confirmButton = { TextButton(onClick = { undoResult = null }) { Text("OK") } },
        )
    }
}

@Composable
private fun ClaudeResultText(r: ClaudeRunResult, doneWord: String) {
    Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
        Text("${claudeCount(r.done)} $doneWord  ·  ${claudeCount(r.skipped)} skipped  ·  ${claudeCount(r.failed)} failed", fontWeight = FontWeight.Medium)
        if (r.notes.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            for (n in r.notes.take(100)) Text(n, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (r.notes.size > 100) Text("and ${r.notes.size - 100} more", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------- step 1: send a file map

@Composable
private fun ClaudeSendPane(startPath: String, onGoToApply: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var root: String? by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(startPath) {
        if (root == null) {
            root = withContext(Dispatchers.IO) {
                try {
                    val f = File(startPath)
                    when {
                        startPath.isNotEmpty() && f.isDirectory -> f.absolutePath
                        startPath.isNotEmpty() && f.parentFile?.isDirectory == true -> f.parentFile?.absolutePath ?: Fs.primaryRoot()
                        else -> Fs.primaryRoot()
                    }
                } catch (t: Throwable) { Fs.primaryRoot() }
            }
        }
    }
    var depth: Int by remember { mutableIntStateOf(2) }
    var hidden: Boolean by remember { mutableStateOf(false) }
    var details: Boolean by remember { mutableStateOf(true) }
    var preview: Boolean by remember { mutableStateOf(false) }
    var note: String by remember { mutableStateOf("") }
    var picking: Boolean by remember { mutableStateOf(false) }
    var result: ClaudeMapResult? by remember { mutableStateOf<ClaudeMapResult?>(null) }
    var error: String? by remember { mutableStateOf<String?>(null) }
    var busy: OpState? by remember { mutableStateOf<OpState?>(null) }
    val cancel = remember { AtomicBoolean(false) }

    fun build() {
        val r = root ?: return
        cancel.set(false)
        error = null
        result = null
        busy = OpState("Making the file map", nameOf(r))
        val opts = ClaudeMapOptions(r, depth, hidden, details, preview, note)
        scope.launch {
            val blocked = withContext(Dispatchers.IO) { ClaudeLink.rootCheck(ctx, r) }
            if (blocked != null) {
                busy = null
                error = "Choose a folder in your phone's storage (not Android's own folder or the recycle bin)."
                return@launch
            }
            val m = withContext(Dispatchers.IO) {
                try {
                    ClaudeLink.buildMap(ctx, opts, { !cancel.get() }) { n, cur ->
                        busy = OpState("Making the file map", claudeCount(n) + " items  ·  " + cur)
                    }
                } catch (t: Throwable) { null }
            }
            busy = null
            if (m != null) result = m
            else if (!cancel.get()) error = "This folder could not be read."
        }
    }

    fun share() {
        val m = result ?: return
        scope.launch {
            val path = withContext(Dispatchers.IO) { ClaudeLink.writeShareFile(ctx, m.text) }
            val ok = path != null && Opener.share(ctx, listOf(path))
            if (ok) ClaudeLink.setLastRoot(ctx, m.root) else toast(ctx, "Could not share the file map.")
        }
    }

    fun copy() {
        val m = result ?: return
        if (m.text.length > 400_000) { toast(ctx, "The file map is too big for the clipboard. Share it as a file instead."); return }
        if (ClaudeLink.copyText(ctx, "File map", m.text)) {
            ClaudeLink.setLastRoot(ctx, m.root)
            toast(ctx, "File map copied")
        } else toast(ctx, "The clipboard did not accept the file map. Share it as a file instead.")
    }

    val r = root
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(vertical = 8.dp)) {
        ClaudeCard {
            Text("Let Claude help you tidy a folder", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                "Unicorn makes a list of the files in a folder (a file map). You share it with the Claude app, " +
                    "Claude replies with a plan, and you bring the plan back in step 2. You see every change before anything happens.",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Text("Nothing leaves your phone until you share it.", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = LocalExtra.current.accent)
        }

        ClaudeCard {
            Text("Folder", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Ic.Folder, contentDescription = null, tint = kindColor(FileKind.FOLDER), modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (r == null) "..." else nameOf(r), fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (r != null) Text(r, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                TextButton(onClick = { picking = true }, enabled = r != null) { Text("Change folder") }
            }
            Spacer(Modifier.height(10.dp))
            Text("How deep to look", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((label, d) in listOf("1 level" to 1, "2" to 2, "3" to 3, "All" to 0)) {
                    FilterChip(selected = depth == d, onClick = { depth = d; result = null }, label = { Text(label) })
                }
            }
            ClaudeSwitchRow("Include hidden files", null, hidden) { v -> hidden = v; result = null }
            ClaudeSwitchRow("Include sizes and dates", null, details) { v -> details = v; result = null }
            ClaudeSwitchRow(
                "Include a text preview of documents",
                "The first 300 characters of text files and documents. This sends parts of your files' contents.",
                preview,
            ) { v -> preview = v; result = null }
            if (preview) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("This sends parts of your files' contents", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = note, onValueChange = { t: String -> note = t; result = null },
                label = { Text("What do you want? (optional)") },
                placeholder = { Text("For example: sort my downloads by type and year") },
                minLines = 2, maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            Button(onClick = { build() }, enabled = r != null && busy == null, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Text("Make the file map", fontWeight = FontWeight.SemiBold)
            }
            val err = error
            if (err != null) {
                Spacer(Modifier.height(6.dp))
                Text(err, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
            }
        }

        val m = result
        if (m != null) {
            ClaudeCard {
                Text("File map ready", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                val parts = ArrayList<String>()
                parts.add(claudeCount(m.lines) + " lines")
                parts.add(formatSize(m.text.toByteArray(Charsets.UTF_8).size.toLong()) + " of text")
                Text(parts.joinToString("  ·  "), fontSize = 14.sp)
                Text(
                    claudeCount(m.files) + " files, " + claudeCount(m.folders) + " folders" +
                        (if (m.summarised > 0) ", " + claudeCount(m.summarised) + " folders shown as a summary" else "") +
                        (if (m.previews > 0) ", " + claudeCount(m.previews) + " text previews" else ""),
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (m.lines >= ClaudeLink.MAX_LINES || m.notListed > 0) {
                    Text("The folder is large, so deeper folders are summarised.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { share() }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Share")
                    }
                    OutlinedButton(onClick = { copy() }, modifier = Modifier.weight(1f)) {
                        Icon(Ic.Copy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Copy to clipboard")
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "Send it to the Claude app (or any assistant). When Claude replies with a plan, copy the whole reply and open step 2.",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = onGoToApply) { Text("Go to step 2") }
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    if (picking && r != null) {
        ClaudeFolderDialog(
            start = r,
            showHidden = hidden,
            onPick = { p -> root = p; result = null; picking = false },
            onDismiss = { picking = false },
        )
    }
    val b = busy
    if (b != null) ProgressDialog(b, onCancel = { cancel.set(true) })
}

@Composable
private fun ClaudeSwitchRow(title: String, hint: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp)
            if (hint != null) Text(hint, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = { v: Boolean -> onChange(v) })
    }
}

@Composable
private fun ClaudeFolderDialog(start: String, showHidden: Boolean, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var cur: String by remember { mutableStateOf(start) }
    var folders: List<FileItem>? by remember { mutableStateOf<List<FileItem>?>(null) }
    LaunchedEffect(cur) {
        folders = null
        folders = withContext(Dispatchers.IO) {
            try {
                Fs.list(cur).items.filter { it.isDir && (showHidden || !it.isHidden) && it.name != Trash.DIR_NAME }
                    .sortedWith(Comparator { a, b -> naturalCompare(a.name, b.name) })
            } catch (t: Throwable) { emptyList() }
        }
    }
    val root = Fs.primaryRoot()
    val quick = listOf(
        "Download" to joinPath(root, "Download"),
        "Documents" to joinPath(root, "Documents"),
        "DCIM" to joinPath(root, "DCIM"),
        "Pictures" to joinPath(root, "Pictures"),
        "Whole storage" to root,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose a folder") },
        text = {
            Column {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((label, p) in quick) {
                        FilterChip(selected = cur == p, onClick = { if (File(p).isDirectory) cur = p }, label = { Text(label) })
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(cur, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                HorizontalDivider(Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Box(Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 340.dp)) {
                    val list = folders
                    if (list == null) {
                        CircularProgressIndicator(Modifier.align(Alignment.Center))
                    } else {
                        LazyColumn(Modifier.fillMaxWidth()) {
                            if (cur != "/" && cur != root) {
                                item {
                                    Row(
                                        Modifier.fillMaxWidth().clickable { cur = parentOf(cur) }.padding(vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(Ic.FolderOpen, contentDescription = null, modifier = Modifier.size(20.dp))
                                        Spacer(Modifier.width(10.dp))
                                        Text("Up one level", fontSize = 14.sp)
                                    }
                                }
                            }
                            if (list.isEmpty()) {
                                item { Text("No folders inside", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 10.dp)) }
                            }
                            items(list, key = { f: FileItem -> f.path }) { f: FileItem ->
                                Row(
                                    Modifier.fillMaxWidth().clickable { cur = f.path }.padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Ic.Folder, contentDescription = null, tint = kindColor(FileKind.FOLDER), modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Text(f.name, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(cur) }) { Text("Use this folder") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---------------------------------------------------------------- step 2: apply a plan

@Composable
private fun ClaudeApplyPane(
    text: String,
    onText: (String) -> Unit,
    incoming: Boolean,
    onIncomingTaken: () -> Unit,
    onBrowse: (String) -> Unit,
    onApplied: (ClaudeJournal?) -> Unit,
    canUndo: Boolean,
    onUndo: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var plan: ClaudePlanDoc? by remember { mutableStateOf<ClaudePlanDoc?>(null) }
    var parseError: String? by remember { mutableStateOf<String?>(null) }
    var rows: List<ClaudeRow>? by remember { mutableStateOf<List<ClaudeRow>?>(null) }
    var rootIssue: String? by remember { mutableStateOf<String?>(null) }
    var rootConfirmed: Boolean by remember { mutableStateOf(false) }
    var lastRoot: String? by remember { mutableStateOf<String?>(null) }
    var showDetails: Boolean by remember { mutableStateOf(false) }
    val ticks: SnapshotStateMap<Int, Boolean> = remember { mutableStateMapOf<Int, Boolean>() }
    var busy: OpState? by remember { mutableStateOf<OpState?>(null) }
    var checking: Boolean by remember { mutableStateOf(false) }
    val cancel = remember { AtomicBoolean(false) }
    var result: ClaudeRunResult? by remember { mutableStateOf<ClaudeRunResult?>(null) }
    var resultRoot: String by remember { mutableStateOf("") }
    var askApply: Boolean by remember { mutableStateOf(false) }
    var readGen: Int by remember { mutableIntStateOf(0) }

    fun read(t: String) {
        val myGen = ++readGen
        plan = null
        rows = null
        parseError = null
        rootIssue = null
        rootConfirmed = false
        result = null
        ticks.clear()
        if (t.isBlank()) { parseError = "Paste Claude's reply first."; return }
        checking = true
        scope.launch {
            // Reading a long reply can take a moment: never on the main thread.
            val parsed = withContext(Dispatchers.Default) { ClaudePlan.parse(t) }
            if (myGen != readGen) return@launch
            val p = parsed.plan
            if (p == null) { parseError = parsed.error ?: "No plan was found in this text."; checking = false; return@launch }
            plan = p
            val checked = withContext(Dispatchers.IO) {
                try {
                    val last = ClaudeLink.lastRoot(ctx)
                    val problem = ClaudeLink.rootCheck(ctx, p.root)
                    if (problem != null) Triple(last, problem, emptyList<ClaudeRow>())
                    else {
                        val actions = ClaudePlan.validate(p) { rel -> File(ClaudePlan.abs(p.root, rel)).isDirectory }
                        val sources = actions.filter { it.ok && (it.op == PlanOp.MOVE || it.op == PlanOp.RENAME) }.map { it.path }.toHashSet()
                        val newFolders = actions.filter { it.ok && it.op == PlanOp.MKDIR }.map { it.path }.toHashSet()
                        val volume = ClaudeLink.volumeOf(ctx, p.root)
                        val out = actions.map { a ->
                            val op = a.op
                            if (!a.ok || op == null) ClaudeRow(a, false, null)
                            else if (!ClaudeLink.safeInside(volume, p.root, a.path) ||
                                ((op == PlanOp.MOVE || op == PlanOp.RENAME) && !ClaudeLink.safeInside(volume, p.root, a.destDir))
                            ) ClaudeRow(a, false, "Goes through a link to another place, so it is left alone")
                            else {
                                val src = ClaudePlan.abs(p.root, a.path)
                                when (op) {
                                    PlanOp.MKDIR -> ClaudeRow(a, true, if (Fs.exists(src)) "Already exists" else null)
                                    PlanOp.MOVE, PlanOp.RENAME -> {
                                        if (!Fs.exists(src)) ClaudeRow(a, false, "No longer exists")
                                        else {
                                            val dest = ClaudePlan.abs(p.root, a.dest)
                                            val taken = a.dest !in sources && Fs.exists(dest)
                                            // Folders on the way that do not exist yet are made too: say so.
                                            val makes = a.destDir.isNotEmpty() && a.destDir !in newFolders && !Fs.exists(ClaudePlan.abs(p.root, a.destDir))
                                            val notes = listOfNotNull(
                                                if (taken) "Something is already there, both will be kept" else null,
                                                if (makes) "Also makes the folder ${a.destDir}" else null,
                                            )
                                            ClaudeRow(a, true, notes.joinToString(". ").ifEmpty { null })
                                        }
                                    }
                                    PlanOp.TAG, PlanOp.TRASH ->
                                        if (Fs.exists(src)) ClaudeRow(a, true, null) else ClaudeRow(a, false, "No longer exists")
                                }
                            }
                        }
                        Triple(last, null, out)
                    }
                } catch (t: Throwable) {
                    Triple(null, "The plan could not be checked against your files.", emptyList<ClaudeRow>())
                }
            }
            if (myGen != readGen) return@launch
            lastRoot = checked.first
            rootIssue = checked.second
            rows = checked.third
            for (row in checked.third) if (row.tickable) ticks[row.a.id] = true
            val last = checked.first
            rootConfirmed = last != null && last.trimEnd('/') == p.root.trimEnd('/')
            checking = false
        }
    }

    LaunchedEffect(incoming) {
        if (incoming) {
            onIncomingTaken()
            if (text.isNotBlank()) read(text)
        }
    }

    fun apply() {
        val p = plan ?: return
        val list = rows ?: return
        val chosen = list.filter { it.tickable && ticks[it.a.id] == true }.map { it.a }
        if (chosen.isEmpty()) return
        cancel.set(false)
        busy = OpState("Applying the plan")
        scope.launch {
            val r = try {
                claudeWithService(ctx, "Applying the plan", cancel) { report ->
                    ClaudeLink.apply(ctx, p.root, p.summary, chosen, cancel) { s -> busy = s; report(s) }
                }
            } catch (t: Throwable) {
                ClaudeRunResult(0, 0, chosen.size, listOf(t.message ?: "Failed"), false, null)
            }
            busy = null
            resultRoot = p.root
            result = r
            plan = null
            rows = null
            onApplied(r.journal)
        }
    }

    val res = result
    if (res != null) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(vertical = 8.dp)) {
            ClaudeCard {
                Text(if (res.cancelled) "Stopped" else "Plan applied", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                ClaudeResultText(res, "done")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (canUndo && res.journal != null) {
                        OutlinedButton(onClick = onUndo, modifier = Modifier.weight(1f)) { Text("Undo this plan") }
                    }
                    Button(onClick = { onBrowse(resultRoot) }, modifier = Modifier.weight(1f)) { Text("Open folder") }
                }
                TextButton(onClick = { result = null; onText("") }) { Text("Apply another plan") }
            }
        }
        val b = busy
        if (b != null) ProgressDialog(b, onCancel = { cancel.set(true) })
        return
    }

    val p = plan
    val list = rows
    val ticked = list?.count { it.tickable && ticks[it.a.id] == true } ?: 0
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            item {
                ClaudeCard {
                    Text("Bring back Claude's plan", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Copy Claude's whole reply, then tap Paste. You can also share the reply to Unicorn.",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = {
                            val clip = ClaudeLink.readClipboard(ctx)
                            if (clip.isNullOrBlank()) toast(ctx, "The clipboard is empty.")
                            else if (clip.length > ClaudePlan.MAX_INPUT_CHARS) toast(ctx, "The copied text is too long to be a plan.")
                            else { onText(clip); read(clip) }
                        }, modifier = Modifier.weight(1f)) {
                            Icon(Ic.Paste, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Paste from clipboard")
                        }
                        OutlinedButton(onClick = { read(text) }, enabled = text.isNotBlank()) { Text("Read plan") }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = text,
                        onValueChange = { t: String -> onText(t) },
                        label = { Text("Or paste the reply here") },
                        minLines = 3, maxLines = 6,
                        textStyle = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val pe = parseError
                    if (pe != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(pe, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                    }
                    if (canUndo && p == null) {
                        TextButton(onClick = onUndo) { Text("Undo the last plan") }
                    }
                }
            }
            if (p != null) {
                item {
                    ClaudeCard {
                        Text("The plan", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        if (p.summary.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(p.summary, fontSize = 14.sp)
                        }
                        if (p.questions.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Text("Claude asks", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = LocalExtra.current.accent)
                            for (q in p.questions) Text("•  $q", fontSize = 13.sp)
                            Text(
                                "Answer these in your chat with Claude and bring back the new plan, or apply this one as it is.",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.fillMaxWidth().clickable { onBrowse(p.root) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Ic.FolderOpen, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Open folder", fontSize = 14.sp)
                                Text(p.root, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { showDetails = !showDetails }) { Text(if (showDetails) "Hide details" else "Show details") }
                        if (showDetails) {
                            Text(
                                p.json.take(20000), fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
                            )
                        }
                    }
                }
                val issue = rootIssue
                if (issue != null) {
                    item {
                        ClaudeCard {
                            Text(issue, fontSize = 14.sp, color = MaterialTheme.colorScheme.error)
                        }
                    }
                } else if (list != null && !rootConfirmed) {
                    item {
                        ClaudeCard {
                            Text("Check the folder", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            Text("This plan is for:", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(p.root, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            val lr = lastRoot
                            Spacer(Modifier.height(4.dp))
                            Text(
                                if (lr == null) "You have not sent a file map from this phone yet."
                                else "The last file map you sent was for $lr.",
                                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(onClick = { rootConfirmed = true }) { Text("Yes, this is the right folder") }
                        }
                    }
                }
                if (checking || (list == null && issue == null)) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    }
                }
                if (list != null && issue == null) {
                    if (list.isEmpty()) {
                        item { ClaudeCard { Text("This plan has no changes.", fontSize = 14.sp) } }
                    }
                    for (op in ClaudeGroups) {
                        val group = list.filter { it.a.op == op && it.a.ok }
                        val groupBad = list.filter { it.a.op == op && !it.a.ok }
                        val all = group + groupBad
                        if (all.isEmpty()) continue
                        item(key = "h-" + op.name) {
                            ClaudeGroupHeader(
                                title = op.label,
                                ticked = all.count { it.tickable && ticks[it.a.id] == true },
                                total = all.size,
                                onAll = { for (row in all) if (row.tickable) ticks[row.a.id] = true },
                                onNone = { for (row in all) if (row.tickable) ticks[row.a.id] = false },
                            )
                        }
                        items(all, key = { row: ClaudeRow -> "r-" + row.a.id }) { row: ClaudeRow ->
                            ClaudeActionRow(row, ticks[row.a.id] == true) { v -> ticks[row.a.id] = v }
                        }
                    }
                    val unknown = list.filter { it.a.op == null }
                    if (unknown.isNotEmpty()) {
                        item(key = "h-unknown") { ClaudeGroupHeader("Cannot be done", 0, unknown.size, null, null) }
                        items(unknown, key = { row: ClaudeRow -> "u-" + row.a.id }) { row: ClaudeRow ->
                            ClaudeActionRow(row, false) { }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
        if (p != null && list != null && rootIssue == null) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    if (!rootConfirmed) {
                        Text("Confirm the folder above first.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(6.dp))
                    }
                    Button(
                        onClick = { askApply = true },
                        enabled = rootConfirmed && ticked > 0 && busy == null,
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                    ) {
                        Text(if (ticked == 1) "Apply 1 change" else "Apply ${claudeCount(ticked)} changes", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    if (askApply) {
        val trashCount = list?.count { it.tickable && ticks[it.a.id] == true && it.a.op == PlanOp.TRASH } ?: 0
        ConfirmDialog(
            title = "Apply these changes?",
            text = "${claudeCount(ticked)} changes in ${p?.root ?: "this folder"}. Nothing is overwritten" +
                (if (trashCount > 0) ", and ${claudeCount(trashCount)} items go to the recycle bin (not deleted)" else "") +
                ". You can undo the plan afterwards.",
            confirmLabel = "Apply",
            onConfirm = { askApply = false; apply() },
            onDismiss = { askApply = false },
        )
    }
    val b = busy
    if (b != null) ProgressDialog(b, onCancel = { cancel.set(true) })
}

@Composable
private fun ClaudeGroupHeader(title: String, ticked: Int, total: Int, onAll: (() -> Unit)?, onNone: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 14.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title.uppercase(Locale.getDefault()), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp, color = MaterialTheme.colorScheme.primary)
            Text(
                if (onAll == null) claudeCount(total) else "${claudeCount(ticked)} of ${claudeCount(total)} ticked",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onAll != null) TextButton(onClick = onAll) { Text("All") }
        if (onNone != null) TextButton(onClick = onNone) { Text("None") }
    }
}

@Composable
private fun ClaudeActionRow(row: ClaudeRow, checked: Boolean, onChange: (Boolean) -> Unit) {
    val a = row.a
    val dim = !row.tickable
    val main = when (a.op) {
        PlanOp.MOVE -> a.path + "  →  " + a.dest
        PlanOp.RENAME -> a.path + "  →  " + a.newName
        PlanOp.TAG -> a.path + "  →  " + (if (a.tag in TagNames.indices) TagNames[a.tag] + " tag" else "no tag")
        PlanOp.MKDIR -> a.path + "/"
        PlanOp.TRASH -> a.path
        null -> a.path.ifEmpty { a.opName.ifEmpty { "Unreadable change" } }
    }
    val colour = MaterialTheme.colorScheme.onSurface.copy(alpha = if (dim) 0.45f else 1f)
    Row(
        Modifier.fillMaxWidth().clickable(enabled = row.tickable) { onChange(!checked) }.padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked && row.tickable, onCheckedChange = if (row.tickable) ({ v: Boolean -> onChange(v) }) else null, enabled = row.tickable)
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(main, fontSize = 14.sp, color = colour, maxLines = 3, overflow = TextOverflow.Ellipsis)
            val why = a.reason ?: row.note
            if (why != null) {
                Text(
                    why, fontSize = 12.sp,
                    color = if (!a.ok || dim) MaterialTheme.colorScheme.error.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (a.op == PlanOp.TAG && a.tag in TagColors.indices) {
            Surface(color = TagColors[a.tag], shape = RoundedCornerShape(5.dp), modifier = Modifier.size(10.dp)) { }
            Spacer(Modifier.width(8.dp))
        }
    }
}
