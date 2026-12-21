@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.produceState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.background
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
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
private fun ClaudeCard(content: @Composable ColumnScope.() -> Unit) {
    val look = LocalLook.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(look.panelShape).background(look.panel).padding(16.dp), content = content)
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

    val look = LocalLook.current
    Column(Modifier.fillMaxSize().background(look.bg)) {
        UnicornTopBar("Organise with an AI chat", onBack)
        Column(Modifier.fillMaxSize()) {
            val j = journal
            if (j != null) Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp).clip(look.panelShape).background(look.panel).padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Last plan: ${claudeCount(j.steps.size)} changes", style = look.label)
                    Text(listOf(nameOf(j.root), if (j.at > 0) whenLabel(j.at).replaceFirstChar { it.lowercase() } else "").filter { it.isNotEmpty() }.joinToString(", "), style = look.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Btn("Undo this plan", kind = BtnKind.QUIET, small = true, enabled = busy == null) { askUndo = true }
            }
            Segmented(listOf("1. Send a file map", "2. Apply a plan"), tab, Modifier.padding(horizontal = 16.dp)) { i: Int -> tab = i }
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
            text = "Moves and renames go back, new folders are removed if they are empty, tags are restored and items come back from the bin.",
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
        Text("${claudeCount(r.done)} $doneWord, ${claudeCount(r.skipped)} skipped, ${claudeCount(r.failed)} failed", style = LocalLook.current.label)
        if (r.notes.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            for (n in r.notes.take(100)) Text(n, style = LocalLook.current.small)
            if (r.notes.size > 100) Text("and ${r.notes.size - 100} more", style = LocalLook.current.small)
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
                error = "Choose a folder in your phone's storage (not Android's own folder or the bin)."
                return@launch
            }
            val m = withContext(Dispatchers.IO) {
                try {
                    ClaudeLink.buildMap(ctx, opts, { !cancel.get() }) { n, cur ->
                        busy = OpState("Making the file map", claudeCount(n) + " items, " + cur)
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

    val look = LocalLook.current
    val r = root
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(vertical = 8.dp)) {
        ClaudeCard {
            Text("Let an AI chat plan the tidy-up", style = look.subheading)
            Spacer(Modifier.height(6.dp))
            Text("Unicorn writes a list of the file names in a folder. You give it to an AI app you trust, it answers with a plan, and you bring that back here. You see every change before anything happens.", style = look.small)
            Spacer(Modifier.height(8.dp))
            Text("Nothing leaves your phone until you share it.", style = look.small.copy(color = look.accent))
        }

        ClaudeCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FolderIcon(r ?: "", 42.dp)
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (r == null) "…" else if (r == Fs.primaryRoot()) "Internal storage" else nameOf(r), style = look.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (r != null && r != Fs.primaryRoot()) Text("in " + placePath(parentOf(r)), style = look.small, maxLines = 1, overflow = TextOverflow.StartEllipsis)
                }
                Btn("Change", kind = BtnKind.QUIET, small = true, enabled = r != null) { picking = true }
            }
            Spacer(Modifier.height(14.dp))
            Text("How deep to look", style = look.small)
            Spacer(Modifier.height(6.dp))
            val levels = listOf(1, 2, 3, 0)
            Segmented(listOf("1 level", "2", "3", "All"), levels.indexOf(depth)) { i: Int -> depth = levels[i]; result = null }
            Spacer(Modifier.height(8.dp))
            ClaudeSwitchRow("Hidden files too", null, hidden) { v -> hidden = v; result = null }
            ClaudeSwitchRow("Sizes and dates", null, details) { v -> details = v; result = null }
            ClaudeSwitchRow("The first words of documents", if (preview) "This sends parts of what your files say, not just their names." else "300 letters of each. Off: only names are sent.", preview) { v -> preview = v; result = null }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = note, onValueChange = { t: String -> note = t; result = null },
                label = { Text("What do you want? (optional)") }, placeholder = { Text("Sort my downloads by type and year") },
                minLines = 2, maxLines = 4, shape = look.control, modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            Btn("Make the file map", Modifier.fillMaxWidth(), enabled = r != null && busy == null) { build() }
            val err = error
            if (err != null) Text(err, style = look.small.copy(color = look.danger), modifier = Modifier.padding(top = 8.dp))
        }

        val m = result
        if (m != null) {
            ClaudeCard {
                Text("The file map is ready", style = look.subheading)
                Spacer(Modifier.height(4.dp))
                Text(
                    claudeCount(m.files) + " files and " + claudeCount(m.folders) + " folders, " + formatSize(m.text.toByteArray(Charsets.UTF_8).size.toLong()) + " of text" +
                        (if (m.summarised > 0) ". " + claudeCount(m.summarised) + " deeper folders are only summed up" else "") +
                        (if (m.previews > 0) ". It includes the first words of " + claudeCount(m.previews) + " documents" else ""),
                    style = look.small,
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Btn("Share it", Modifier.weight(1f), icon = Ic.Share) { share() }
                    Btn("Copy it", Modifier.weight(1f), kind = BtnKind.SOFT, icon = Ic.Copy) { copy() }
                }
                Spacer(Modifier.height(12.dp))
                Text("When your AI app answers with a plan, copy the whole answer and go to step 2.", style = look.small)
                Btn("Go to step 2", kind = BtnKind.QUIET, small = true) { onGoToApply() }
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    val volumes: List<Volume> by produceState<List<Volume>>(emptyList()) { value = withContext(Dispatchers.IO) { Fs.volumes(ctx) } }
    if (picking && r != null) FolderPickSheet("Which folder?", "Use", volumes, r, emptySet(), onPick = { p: String -> root = p; result = null; picking = false }, onDismiss = { picking = false })
    val b = busy
    if (b != null) ProgressDialog(b, onCancel = { cancel.set(true) })
}

@Composable
private fun ClaudeSwitchRow(title: String, hint: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    val look = LocalLook.current
    Row(Modifier.fillMaxWidth().press(look.chip, shrink = 0.99f) { onChange(!checked) }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = look.name)
            if (hint != null) Text(hint, style = look.small)
        }
        Spacer(Modifier.width(10.dp))
        USwitch(checked) { v: Boolean -> onChange(v) }
    }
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
        if (t.isBlank()) { parseError = "Paste the reply first."; return }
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

    val look = LocalLook.current
    val res = result
    if (res != null) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(vertical = 8.dp)) {
            ClaudeCard {
                Text(if (res.cancelled) "Stopped" else "Plan applied", style = look.subheading)
                Spacer(Modifier.height(6.dp))
                ClaudeResultText(res, "done")
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (canUndo && res.journal != null) Btn("Undo this plan", Modifier.weight(1f), kind = BtnKind.SOFT, onClick = onUndo)
                    Btn("Open folder", Modifier.weight(1f)) { onBrowse(resultRoot) }
                }
                Btn("Apply another plan", Modifier.padding(top = 6.dp), kind = BtnKind.QUIET, small = true) { result = null; onText("") }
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
                    Text("Bring the plan back", style = look.subheading)
                    Spacer(Modifier.height(4.dp))
                    Text("Copy the whole answer in your AI app, then paste it here. You can also share the answer to Unicorn.", style = look.small)
                    Spacer(Modifier.height(12.dp))
                    Btn("Paste from clipboard", Modifier.fillMaxWidth(), icon = Ic.Paste) {
                        val clip = ClaudeLink.readClipboard(ctx)
                        if (clip.isNullOrBlank()) toast(ctx, "Nothing has been copied yet")
                        else if (clip.length > ClaudePlan.MAX_INPUT_CHARS) toast(ctx, "That text is too long to be a plan")
                        else { onText(clip); read(clip) }
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = text, onValueChange = { t: String -> onText(t) }, label = { Text("Or put the answer here yourself") },
                        minLines = 3, maxLines = 6, textStyle = look.small.copy(color = look.ink), shape = look.control, modifier = Modifier.fillMaxWidth(),
                    )
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Btn("Read plan", kind = BtnKind.SOFT, small = true, enabled = text.isNotBlank()) { read(text) }
                        if (canUndo && p == null) Btn("Undo the last plan", kind = BtnKind.QUIET, small = true, onClick = onUndo)
                    }
                    val pe = parseError
                    if (pe != null) Text(pe, style = look.small.copy(color = look.danger), modifier = Modifier.padding(top = 8.dp))
                }
            }
            if (p != null) {
                item {
                    ClaudeCard {
                        Text("The plan", style = look.subheading)
                        if (p.summary.isNotEmpty()) Text(p.summary, style = look.body, modifier = Modifier.padding(top = 4.dp))
                        if (p.questions.isNotEmpty()) {
                            Text("It asks", style = look.label, modifier = Modifier.padding(top = 12.dp))
                            for (q in p.questions) Text(q, style = look.body, modifier = Modifier.padding(top = 4.dp))
                            Text("Answer in your AI chat and bring back the new plan, or apply this one as it is.", style = look.small, modifier = Modifier.padding(top = 4.dp))
                        }
                        Row(Modifier.fillMaxWidth().press(look.chip, shrink = 0.985f) { onBrowse(p.root) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            FolderIcon(p.root, 36.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(nameOf(p.root), style = look.name)
                                Text(placePath(p.root), style = look.small, maxLines = 1, overflow = TextOverflow.StartEllipsis)
                            }
                            Icon(Ic.ChevronRight, contentDescription = "Open folder", tint = look.mute, modifier = Modifier.size(20.dp))
                        }
                        Btn(if (showDetails) "Hide its exact words" else "Show its exact words", kind = BtnKind.QUIET, small = true) { showDetails = !showDetails }
                        if (showDetails) Text(
                            p.json.take(20000), style = look.tiny.copy(fontFamily = Fonts.mono),
                            modifier = Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
                        )
                    }
                }
                val issue = rootIssue
                if (issue != null) {
                    item {
                        ClaudeCard {
                            Text(issue, style = look.body.copy(color = look.danger))
                        }
                    }
                } else if (list != null && !rootConfirmed) {
                    item {
                        ClaudeCard {
                            Text("Is this the right folder?", style = look.subheading)
                            Text(placePath(p.root), style = look.body, modifier = Modifier.padding(top = 4.dp))
                            val lr = lastRoot
                            Text(if (lr == null) "You haven't sent a file map from this phone yet." else "The last file map you sent was for " + placePath(lr) + ".", style = look.small, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
                            Btn("Yes, this is the right folder", kind = BtnKind.SOFT, small = true) { rootConfirmed = true }
                        }
                    }
                }
                if (checking || (list == null && issue == null)) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 24.dp)) { HornProgress(-1f) }
                    }
                }
                if (list != null && issue == null) {
                    if (list.isEmpty()) {
                        item { ClaudeCard { Text("This plan changes nothing.", style = look.body) } }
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
            Column(Modifier.fillMaxWidth().background(look.panel).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (!rootConfirmed) Text("Say which folder it is first.", style = look.small, modifier = Modifier.padding(bottom = 8.dp))
                Btn(if (ticked == 1) "Apply 1 change" else "Apply ${claudeCount(ticked)} changes", Modifier.fillMaxWidth(), enabled = rootConfirmed && ticked > 0 && busy == null) { askApply = true }
            }
        }
    }

    if (askApply) {
        val trashCount = list?.count { it.tickable && ticks[it.a.id] == true && it.a.op == PlanOp.TRASH } ?: 0
        ConfirmDialog(
            title = "Apply these changes?",
            text = "${claudeCount(ticked)} changes in ${p?.root ?: "this folder"}. Nothing is overwritten" +
                (if (trashCount > 0) ", and ${claudeCount(trashCount)} items go to the bin (not deleted)" else "") +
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
            Text(title, style = LocalLook.current.subheading)
            Text(if (onAll == null) claudeCount(total) else "${claudeCount(ticked)} of ${claudeCount(total)} ticked", style = LocalLook.current.small)
        }
        if (onAll != null) Btn("All", kind = BtnKind.QUIET, small = true, onClick = onAll)
        if (onNone != null) Btn("None", kind = BtnKind.QUIET, small = true, onClick = onNone)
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
    val look = LocalLook.current
    Row(
        Modifier.fillMaxWidth().press(shrink = 0.985f, enabled = row.tickable, role = Role.Checkbox) { onChange(!checked) }.heightIn(min = 52.dp).padding(horizontal = 18.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val on = checked && row.tickable
        Icon(if (on) Ic.CheckCircle else Ic.Circle, contentDescription = if (on) "Will be done" else "Will be left alone", tint = if (on) look.accent else look.line, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(main, style = look.name.copy(fontSize = 15.sp, color = if (dim) look.mute else look.ink), maxLines = 3, overflow = TextOverflow.Ellipsis)
            val why = a.reason ?: row.note
            if (why != null) Text(why, style = look.small.copy(color = if (!a.ok || dim) look.danger else look.mute))
        }
        if (a.op == PlanOp.TAG && a.tag in TagColors.indices) {
            TagDot(a.tag, 12)
        }
    }
}
