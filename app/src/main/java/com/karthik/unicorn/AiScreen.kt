@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.horizontalScroll
import android.net.Uri
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private class AiMsg(val id: Long, val fromUser: Boolean, val text: String, val error: Boolean = false, val hidden: Boolean = false)

private enum class AiPurpose { CHAT, NAME }

/** One request to Gemma: what the user sees in the chat, and what the model gets. */
private class AiRequest(val display: String, val question: String, val purpose: AiPurpose)

/** What Gemma can use from the open file. */
private class FileContext(val item: FileItem, val text: String?, val isImage: Boolean, val note: String)

private const val NAME_PROMPT =
    "Suggest one short, descriptive file name for this file based on its content. " +
        "Reply with the name only: no extension, no quotes, no explanation, at most 6 words."

/** Chat with the on-device model. filePath != null: the screen opens focused on that file (summarise, suggest a name, ask about it). */
@Composable
fun AiScreen(filePath: String?, onBack: () -> Unit, onRenamed: (oldPath: String, newPath: String) -> Unit) {
    val ctx = LocalContext.current
    remember { Gemma.init(ctx); true }
    val st: GemmaState by Gemma.state.collectAsStateWithLifecycle()
    var changing: Boolean by remember { mutableStateOf(false) }
    var menuOpen: Boolean by remember { mutableStateOf(false) }
    var chatKey: Int by remember { mutableStateOf(0) }
    var curPath: String? by remember { mutableStateOf(filePath) }
    val supported = remember { Gemma.abiSupported() }
    val hasModel = st.status != GemmaStatus.NO_MODEL && Store.settings.aiModelPath.isNotEmpty()
    val showChat = supported && hasModel && !changing

    if (changing && hasModel) {
        BackHandler { changing = false }
    }

    val subtitle = when {
        !showChat -> ""
        curPath != null -> nameOf(curPath ?: "")
        st.status == GemmaStatus.LOADING -> "Waking up"
        st.status == GemmaStatus.GENERATING -> "Writing"
        st.status == GemmaStatus.READY -> "On this phone, " + Gemma.backendInUse
        else -> "On this phone"
    }

    Scaffold(topBar = {
        UnicornTopBar(title = "Private AI", onBack = onBack, subtitle = subtitle, actions = {
            if (showChat) {
                IconButton(onClick = { chatKey++ }) { Icon(Ic.Add, contentDescription = "Start over") }
                Box {
                    IconButton(onClick = { menuOpen = true }) { Icon(Ic.MoreVert, contentDescription = "More") }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("Start over") }, onClick = { menuOpen = false; chatKey++ })
                        val gpu = Store.settings.aiUseGpu
                        DropdownMenuItem(
                            text = { Text(if (gpu) "Slower but steadier (CPU)" else "Faster (GPU)") },
                            onClick = {
                                menuOpen = false
                                Store.update { it.copy(aiUseGpu = !gpu) }
                                Gemma.unload()
                                chatKey++
                            },
                        )
                        DropdownMenuItem(text = { Text("Free its memory") }, onClick = {
                            menuOpen = false
                            Gemma.unload()
                            toast(ctx, "Done. It wakes up again when you ask something.")
                        })
                        DropdownMenuItem(text = { Text("Use another model") }, onClick = {
                            menuOpen = false
                            changing = true
                        })
                    }
                }
            }
        })
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad)) {
            when {
                !supported -> EmptyState(
                    Ic.Sparkle, "This phone can't run it",
                    "The AI needs a newer kind of processor. Everything else in Unicorn works as usual.",
                )
                !showChat -> AiSetupPane(
                    current = st,
                    onChosen = { path ->
                        Gemma.setModel(ctx, path)
                        changing = false
                        chatKey++
                    },
                )
                else -> {
                    // A fresh chat each time chatKey changes.
                    key(chatKey) {
                        AiChatPane(
                            filePath = curPath,
                            state = st,
                            onRenamed = { old, new ->
                                curPath = new
                                onRenamed(old, new)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AiSetupPane(current: GemmaState, onChosen: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var searching: Boolean by remember { mutableStateOf(false) }
    var searched: Boolean by remember { mutableStateOf(false) }
    val found: MutableList<FileItem> = remember { mutableStateListOf<FileItem>() }
    val ram = remember { Gemma.deviceRamBytes(ctx) }
    val access = remember { Fs.hasStorageAccess(ctx) }

    val look = LocalLook.current
    fun search() {
        searching = true
        searched = false
        found.clear()
        scope.launch {
            try {
                findModels { batch -> scope.launch { for (x in batch) if (found.none { f -> f.path == x.path }) found.add(x) } }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                toast(ctx, "The search stopped: " + (t.message ?: "error"))
            }
            searching = false
            searched = true
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 28.dp)) {
        item {
            Text("An AI that stays on this phone", style = look.screenTitle)
            Spacer(Modifier.height(8.dp))
            Text("Gemma can sum up a document, find a good name for a file or say what is in a photo. Nothing you ask it leaves your phone, because this app can't go online at all.", style = look.body.copy(color = look.mute))
            Spacer(Modifier.height(18.dp))
            Text("That is also why you fetch it yourself, once:", style = look.body)
            Spacer(Modifier.height(10.dp))
            Step(1, "Open its page in your browser", Gemma.MODEL_REPO)
            Step(2, "Download the file", Gemma.MODEL_FILE + ", " + Gemma.MODEL_SIZE)
            Step(3, "Come back here and look for it", if (ram > 0) "It needs about 6 GB of memory. This phone has " + formatSize(ram) + "." else "It needs about 6 GB of memory.")
            Spacer(Modifier.height(16.dp))
            Btn("Open its page", Modifier.fillMaxWidth(), kind = BtnKind.SOFT, icon = Ic.OpenNew) {
                try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://huggingface.co/" + Gemma.MODEL_REPO)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (t: Throwable) { toast(ctx, "No browser to open it with") }
            }
            Spacer(Modifier.height(8.dp))
            Btn(if (searching) "Looking…" else "Look for it on this phone", Modifier.fillMaxWidth(), icon = Ic.Search, enabled = !searching) { search() }
            if (searching) HornProgress(-1f, Modifier.padding(top = 14.dp))
            if (current.message.isNotEmpty()) Text(current.message, style = look.small.copy(color = look.danger), modifier = Modifier.padding(top = 12.dp))
            if (!access) Text("Unicorn can't see your downloads yet. Allow access to your files first.", style = look.small.copy(color = look.danger), modifier = Modifier.padding(top = 12.dp))
            if (searched && !searching && found.isEmpty()) Text("It isn't on this phone yet. The file is called " + Gemma.MODEL_FILE + ".", style = look.body, modifier = Modifier.padding(top = 14.dp))
            Text("With 12 GB of memory you can also use the larger " + Gemma.BIG_MODEL_FILE + " (" + Gemma.BIG_MODEL_SIZE + "). It answers better and slower.", style = look.small, modifier = Modifier.padding(top = 16.dp))
        }
        if (found.isNotEmpty()) {
            item { SectionTitle("Found on this phone") }
            items(found.toList(), key = { x: FileItem -> x.path }) { f: FileItem ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FileIconBox(FileKind.MODEL, 44.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(f.name, style = look.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(formatSize(f.size) + ", in " + nameOf(f.parent), style = look.small)
                    }
                    Spacer(Modifier.width(10.dp))
                    Btn("Use it", kind = BtnKind.SOFT, small = true) { onChosen(f.path) }
                }
            }
        }
    }
}

@Composable
private fun Step(n: Int, title: String, hint: String) {
    val look = LocalLook.current
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(look.accentSoft), contentAlignment = Alignment.Center) { Text("$n", style = look.label.copy(color = look.onAccentSoft)) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = look.name)
            Text(hint, style = look.small)
        }
    }
}

/** Quick look in the usual places, then a full walk of primary storage. Blocking work runs on IO. */
private suspend fun findModels(onBatch: (List<FileItem>) -> Unit) = withContext(Dispatchers.IO) {
    val root = Fs.primaryRoot()
    val quick = ArrayList<FileItem>()
    fun scan(dir: File, depth: Int) {
        val kids = try { dir.listFiles() } catch (t: Throwable) { null } ?: return
        for (k in kids) {
            try {
                if (k.isFile && Gemma.isModelFile(k.name)) {
                    quick.add(FileItem(k.absolutePath, k.name, false, k.length(), k.lastModified()))
                } else if (k.isDirectory && depth > 0 && !k.name.startsWith(".") && k.name != "Android") {
                    scan(k, depth - 1)
                }
            } catch (t: Throwable) { }
        }
    }
    scan(File(root, "Download"), 3)
    scan(File(root), 1)
    if (quick.isNotEmpty()) onBatch(quick.distinctBy { it.path })
    val job = coroutineContext[Job]
    Fs.search(root, ".litertlm", false, { job?.isActive != false }) { batch ->
        val hits = batch.filter { !it.isDir && Gemma.isModelFile(it.name) }
        if (hits.isNotEmpty()) onBatch(hits)
    }
}

@Composable
private fun AiChatPane(filePath: String?, state: GemmaState, onRenamed: (String, String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val msgs: MutableList<AiMsg> = remember { mutableStateListOf<AiMsg>() }
    var input: String by remember { mutableStateOf("") }
    var job: Job? by remember { mutableStateOf<Job?>(null) }
    var lastFailed: AiRequest? by remember { mutableStateOf<AiRequest?>(null) }
    var suggestion: String? by remember { mutableStateOf<String?>(null) }
    var renaming: Boolean by remember { mutableStateOf(false) }
    var nextId: Long by remember { mutableStateOf(1L) }
    var flagged: AiMsg? by remember { mutableStateOf<AiMsg?>(null) }
    val listState = rememberLazyListState()
    val busy = job != null

    var fileCtx: FileContext? by remember { mutableStateOf<FileContext?>(null) }
    var fileLoading: Boolean by remember { mutableStateOf(filePath != null) }

    LaunchedEffect(filePath) {
        if (filePath == null) { fileCtx = null; fileLoading = false; return@LaunchedEffect }
        fileLoading = true
        fileCtx = withContext(Dispatchers.IO) { loadFileContext(filePath) }
        fileLoading = false
    }
    LaunchedEffect(Unit) { Gemma.preload(ctx) }
    LaunchedEffect(msgs.size, msgs.lastOrNull()?.text?.length) {
        if (msgs.isNotEmpty()) {
            try { listState.animateScrollToItem(msgs.size - 1) } catch (c: CancellationException) { throw c } catch (t: Throwable) { }
        }
    }

    fun setMsg(id: Long, text: String, error: Boolean = false) {
        val i = msgs.indexOfFirst { it.id == id }
        if (i >= 0) msgs[i] = AiMsg(id, false, text, error)
    }

    fun start(req: AiRequest) {
        if (job != null) return
        lastFailed = null
        if (req.purpose == AiPurpose.NAME) suggestion = null
        val fc = fileCtx
        // Earlier finished turns: a user message followed by a good reply.
        val history = ArrayList<Pair<String, String>>()
        for (i in 0 until msgs.size - 1) {
            val a = msgs[i]
            val b = msgs[i + 1]
            if (a.fromUser && !b.fromUser && !b.error && !b.hidden && b.text.isNotBlank()) history.add(a.text to b.text)
        }
        msgs.add(AiMsg(nextId++, true, req.display))
        val replyId = nextId++
        msgs.add(AiMsg(replyId, false, ""))
        job = scope.launch {
            var got = ""
            try {
                val prompt = buildPrompt(fc, req.question)
                val image = if (fc != null && fc.isImage) fc.item.path else null
                Gemma.chat(ctx, history, prompt, image).collect { t ->
                    got = t
                    setMsg(replyId, t)
                }
                if (got.isBlank()) {
                    setMsg(replyId, "Gemma gave an empty answer.", true)
                    lastFailed = req
                } else if (req.purpose == AiPurpose.NAME && fc != null) {
                    val base = cleanSuggestedName(got, fc.item.ext)
                    if (base.isNotEmpty()) suggestion = base + splitName(fc.item.name).second
                }
            } catch (c: CancellationException) {
                setMsg(replyId, if (got.isBlank()) "Stopped." else "$got\n\n(stopped)")
            } catch (t: Throwable) {
                setMsg(replyId, Gemma.describe(t), true)
                lastFailed = req
            } finally {
                job = null
            }
        }
    }

    fun ask(display: String, question: String, purpose: AiPurpose = AiPurpose.CHAT) {
        start(AiRequest(display, question, purpose))
    }

    val look = LocalLook.current
    Column(Modifier.fillMaxSize().imePadding()) {
        if (filePath != null) Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(look.panelShape).background(look.panel).padding(vertical = 14.dp)) {
            val fc = fileCtx
            Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                if (fc != null) FileThumb(fc.item, 46.dp) else FileIconBox(kindOfName(nameOf(filePath)), 46.dp)
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Text(nameOf(filePath), style = look.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(if (fileLoading) "Reading it…" else if (fc == null) "This file couldn't be opened" else fc.note.ifEmpty { formatSize(fc.item.size) }, style = look.small)
                }
            }
            if (fc != null && (fc.text != null || fc.isImage)) Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                fun chip(label: String, prompt: String, purpose: AiPurpose = AiPurpose.CHAT): () -> Unit = { if (!busy) ask(label, prompt, purpose) }
                Chip("Sum it up", false, onClick = chip("Sum it up", "Summarise this file in a short paragraph."))
                Chip("Key points", false, onClick = chip("Key points", "List the key points of this file as short lines starting with a dash."))
                Chip("Find a better name", false, onClick = chip("Find a better name", NAME_PROMPT, AiPurpose.NAME))
                Chip("What is this?", false, onClick = chip("What is this?", "Explain what this file is and what it is about, in simple words."))
            }
            val s = suggestion
            if (s != null && fc != null) Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp)) {
                Text("Better name", style = look.small)
                SelectionContainer { Text(s, style = look.subheading) }
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Btn("Rename it", kind = BtnKind.SOFT, small = true, enabled = !renaming) {
                        renaming = true
                        val item = fc.item
                        scope.launch {
                            val newPath = withContext(Dispatchers.IO) { try { Fs.rename(item, s) } catch (t: Throwable) { null } }
                            renaming = false
                            if (newPath == null) toast(ctx, "That name is taken") else {
                                suggestion = null
                                toast(ctx, "Renamed to " + nameOf(newPath))
                                onRenamed(item.path, newPath)
                            }
                        }
                    }
                    Btn("Keep the old one", kind = BtnKind.QUIET, small = true) { suggestion = null }
                }
            }
        }

        when (state.status) {
            GemmaStatus.LOADING -> Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Text("Waking up. This takes a few seconds.", style = look.small)
                Spacer(Modifier.height(8.dp))
                HornProgress(-1f)
            }
            GemmaStatus.ERROR -> Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp).clip(look.panelShape).background(look.dangerSoft).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(state.message, style = look.small.copy(color = look.onDangerSoft), modifier = Modifier.weight(1f))
                Btn("Try again", kind = BtnKind.QUIET, small = true) { scope.launch { Gemma.preload(ctx) } }
            }
            else -> {}
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (msgs.isEmpty()) EmptyState(Ic.Sparkle, if (filePath != null) "Ask about this file" else "Ask anything", "The answers are made on this phone.")
            else LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(msgs.toList(), key = { x: AiMsg -> x.id }) { m: AiMsg ->
                    val last = m === msgs.lastOrNull()
                    val done = !m.fromUser && !m.error && !m.hidden && !(busy && last) && m.text.isNotBlank()
                    AiBubble(
                        msg = m, writing = busy && last && !m.fromUser,
                        onCopy = if (done) ({ copyText(ctx, "Answer", m.text) }) else null, onFlag = if (done) ({ flagged = m }) else null,
                        onRetry = if (m.error && last && lastFailed != null && !busy) ({
                            val req = lastFailed
                            if (req != null) {
                                if (msgs.size >= 2) { msgs.removeAt(msgs.size - 1); msgs.removeAt(msgs.size - 1) }
                                start(req)
                            }
                        }) else null,
                    )
                }
            }
        }

        val bad = flagged
        if (bad != null) FlagSheet(bad.text, { flagged = null }) {
            val i = msgs.indexOfFirst { it.id == bad.id }
            if (i >= 0) msgs[i] = AiMsg(bad.id, false, "", hidden = true)
        }

        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.Bottom) {
            Box(Modifier.weight(1f).heightIn(min = 54.dp).clip(look.control).background(look.panel).ring(look.control).padding(horizontal = 16.dp, vertical = 15.dp), contentAlignment = Alignment.CenterStart) {
                BasicTextField(
                    value = input, onValueChange = { input = it }, maxLines = 5, textStyle = look.body, cursorBrush = SolidColor(look.accent), modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner: @Composable () -> Unit ->
                        if (input.isEmpty()) Text(if (filePath != null) "Ask about this file" else "Ask anything", style = look.body.copy(color = look.mute))
                        inner()
                    },
                )
            }
            Spacer(Modifier.width(8.dp))
            val send = !busy && input.isNotBlank() && !fileLoading
            Box(
                Modifier.size(54.dp).press(look.control, enabled = busy || send, shrink = 0.92f, role = Role.Button) {
                    if (busy) job?.cancel() else { val q = input.trim(); input = ""; ask(q, q) }
                }.background(if (busy || send) look.accent else look.raised),
                contentAlignment = Alignment.Center,
            ) { Icon(if (busy) Ic.Stop else Ic.Send, contentDescription = if (busy) "Stop" else "Send", tint = if (busy || send) look.onAccent else look.mute, modifier = Modifier.size(24.dp)) }
        }
    }
}

/** An answer someone does not want to see: it goes at once, the reason stays on the phone, and it can be sent to the maker. */
@Composable
private fun FlagSheet(answer: String, onDismiss: () -> Unit, onFlag: () -> Unit) {
    val ctx = LocalContext.current
    val look = LocalLook.current
    val scope = rememberCoroutineScope()
    var why: String? by remember { mutableStateOf<String?>(null) }
    val reason = why
    USheet(onDismiss, if (reason == null) "What's wrong with this answer?" else "It's hidden") {
        if (reason == null) {
            for (r in listOf("Offensive or hurtful", "Dangerous or illegal", "Sexual", "Wrong or made up")) SheetRow(Ic.Flag, r) {
                why = r
                onFlag()
                scope.launch(Dispatchers.IO) { AiFlags.add(ctx, r, answer) }
            }
            Text("The answer disappears and Gemma won't build on it.", style = look.small, modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
        } else {
            Text("Gemma won't build on it any more. Unicorn can't go online, so nothing was sent. If you want us to know, send it yourself.", style = look.body, modifier = Modifier.padding(horizontal = 20.dp))
            Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn("Send the report", Modifier.weight(1f), kind = BtnKind.SOFT) { if (!AiFlags.send(ctx, reason, answer)) toast(ctx, "No app here can send it"); onDismiss() }
                Btn("Done", Modifier.weight(1f)) { onDismiss() }
            }
        }
    }
}

/** Flagged answers, kept in a small file on the phone. */
internal object AiFlags {
    private const val MAX = 200_000L

    /** Blocking. */
    fun add(ctx: Context, why: String, answer: String) {
        try {
            val f = File(ctx.filesDir, "ai_flags.txt")
            if (f.length() > MAX) f.delete()
            f.appendText(java.util.Date().toString() + "\n" + why + "\n" + answer.take(4000) + "\n\n")
        } catch (t: Throwable) { }
    }

    fun send(ctx: Context, why: String, answer: String): Boolean {
        val text = "Flagged as: $why\n\nThe answer:\n" + answer.take(4000)
        return Opener.write(ctx, "Unicorn: a flagged AI answer", text)
    }
}

@Composable
private fun AiBubble(msg: AiMsg, writing: Boolean, onCopy: (() -> Unit)?, onFlag: (() -> Unit)?, onRetry: (() -> Unit)?) {
    val look = LocalLook.current
    val fg = if (msg.fromUser) look.onAccentSoft else if (msg.error) look.onDangerSoft else look.ink
    Box(Modifier.fillMaxWidth(), contentAlignment = if (msg.fromUser) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            // What you said is short and sits on the right; answers get the full width, like a page.
            (if (msg.fromUser) Modifier.widthIn(max = 320.dp).clip(look.panelShape).background(look.accentSoft) else if (msg.error) Modifier.fillMaxWidth().clip(look.panelShape).background(look.dangerSoft) else Modifier.fillMaxWidth())
                .padding(horizontal = if (msg.fromUser || msg.error) 15.dp else 4.dp, vertical = 10.dp),
        ) {
            if (msg.hidden) Text("You flagged this answer, so it's hidden.", style = look.small)
            else if (msg.text.isEmpty() && writing) HornProgress(-1f, Modifier.width(110.dp), height = 14.dp)
            else SelectionContainer { Text(msg.text, style = look.body.copy(color = fg)) }
            if (onRetry != null) Btn("Try again", Modifier.padding(top = 8.dp), kind = BtnKind.SOFT, small = true, onClick = onRetry)
            if (onCopy != null && onFlag != null) Row(Modifier.padding(top = 2.dp)) {
                IconButton(onClick = onCopy) { Icon(Ic.Copy, contentDescription = "Copy the answer", tint = look.mute, modifier = Modifier.size(19.dp)) }
                IconButton(onClick = onFlag) { Icon(Ic.Flag, contentDescription = "Flag the answer", tint = look.mute, modifier = Modifier.size(19.dp)) }
            }
        }
    }
}

/** Blocking. Reads what Gemma can use from a file. */
private fun loadFileContext(path: String): FileContext? {
    val f = File(path)
    val item = try {
        if (!f.exists()) return null
        FileItem(f.absolutePath, f.name, f.isDirectory, if (f.isDirectory) 0L else f.length(), f.lastModified())
    } catch (t: Throwable) {
        return null
    }
    if (item.isDir) return FileContext(item, null, false, "Gemma can only read files, not folders.")
    if (item.kind == FileKind.IMAGE) {
        return FileContext(item, null, true, "Gemma will look at this picture.")
    }
    val text: String? = try {
        if (FileText.canExtract(item.name)) FileText.extract(item.path, Gemma.MAX_DOC_CHARS) else null
    } catch (t: Throwable) {
        null
    }
    return when {
        text == null -> FileContext(item, null, false, "Gemma can't read this kind of file. You can still ask general questions below.")
        text.isBlank() -> FileContext(item, null, false, "This file has no readable text.")
        else -> {
            val t = text.take(Gemma.MAX_DOC_CHARS)
            val note = if (text.length >= Gemma.MAX_DOC_CHARS) "Long file: Gemma reads the first part." else ""
            FileContext(item, t, false, note)
        }
    }
}

private fun buildPrompt(fc: FileContext?, question: String): String {
    if (fc == null) return question
    val sb = StringBuilder()
    sb.append("File name: ").append(fc.item.name).append('\n')
    if (fc.text != null) {
        sb.append("File content:\n\"\"\"\n").append(fc.text).append("\n\"\"\"\n\n")
    } else if (fc.isImage) {
        sb.append("The attached picture is this file.\n\n")
    } else {
        sb.append("(The content of this file is not available.)\n\n")
    }
    sb.append(question)
    return sb.toString()
}

/** Turns a model reply into a safe file name without extension, or "" when nothing usable. */
private fun cleanSuggestedName(reply: String, ext: String): String {
    var s = reply.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return ""
    s = s.replace(Regex("^(file ?name|name|suggested name)\\s*[:\\-]\\s*", RegexOption.IGNORE_CASE), "")
    s = s.trim().trim('"', '\'', '`', '*', '_', '.', ' ')
    if (ext.isNotEmpty() && s.lowercase(Locale.ROOT).endsWith("." + ext.lowercase(Locale.ROOT))) {
        s = s.dropLast(ext.length + 1)
    }
    s = s.replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1F]"), " ").replace(Regex("\\s+"), " ").trim().trim('.')
    return s.take(80).trim()
}
