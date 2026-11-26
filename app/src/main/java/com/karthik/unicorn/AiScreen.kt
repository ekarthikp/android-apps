@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private class AiMsg(val id: Long, val fromUser: Boolean, val text: String, val error: Boolean = false)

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
        !showChat -> "On-device AI"
        curPath != null -> nameOf(curPath ?: "")
        st.status == GemmaStatus.LOADING -> "Loading..."
        st.status == GemmaStatus.GENERATING -> "Writing..."
        st.status == GemmaStatus.READY -> "On this phone · " + Gemma.backendInUse
        else -> "On this phone"
    }

    Scaffold(topBar = {
        UnicornTopBar(title = "Gemma", onBack = onBack, subtitle = subtitle, actions = {
            if (showChat) {
                IconButton(onClick = { chatKey++ }) { Icon(Icons.Default.Add, contentDescription = "New chat") }
                Box {
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("New chat") }, onClick = { menuOpen = false; chatKey++ })
                        val gpu = Store.settings.aiUseGpu
                        DropdownMenuItem(
                            text = { Text(if (gpu) "Run on CPU" else "Run on GPU") },
                            onClick = {
                                menuOpen = false
                                Store.update { it.copy(aiUseGpu = !gpu) }
                                Gemma.unload()
                                chatKey++
                            },
                        )
                        DropdownMenuItem(text = { Text("Unload model") }, onClick = {
                            menuOpen = false
                            Gemma.unload()
                            toast(ctx, "Model unloaded. It loads again when you ask something.")
                        })
                        DropdownMenuItem(text = { Text("Change model") }, onClick = {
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
                    Ic.Sparkle, "This phone can't run Gemma",
                    "The on-device AI engine needs a 64-bit ARM or x86_64 processor. Everything else in the app works as usual.",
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

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            ) {
                Column(Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Ic.Sparkle, contentDescription = null, tint = LocalExtra.current.accent, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.width(12.dp))
                        Text("Set up Gemma", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Gemma is an AI model that runs right here on your phone. Nothing you ask and no file you open is uploaded. " +
                            "This app can't even go online.",
                        fontSize = 14.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "So the model is a one-time download you do yourself in your browser:",
                        fontSize = 14.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("1. On Hugging Face, open " + Gemma.MODEL_REPO, fontSize = 14.sp)
                    Text("2. Download the file " + Gemma.MODEL_FILE + " (" + Gemma.MODEL_SIZE + ")", fontSize = 14.sp)
                    Text("3. Come back here and tap Find model files", fontSize = 14.sp)
                    Spacer(Modifier.height(10.dp))
                    val ramText = if (ram > 0) " This phone has about " + formatSize(ram) + " of RAM." else ""
                    Text(
                        "It needs about 6 GB of RAM." + ramText + " Phones with 12 GB can also use the larger " +
                            Gemma.BIG_MODEL_FILE + " (" + Gemma.BIG_MODEL_SIZE + ").",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (current.message.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text(current.message, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                    }
                    if (!access) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "The app doesn't have file access yet, so it can't see your downloads. Allow it first.",
                            fontSize = 13.sp, color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Button(
                        enabled = !searching,
                        onClick = {
                            searching = true
                            searched = false
                            found.clear()
                            scope.launch {
                                try {
                                    findModels { batch ->
                                        scope.launch {
                                            for (x in batch) if (found.none { f -> f.path == x.path }) found.add(x)
                                        }
                                    }
                                } catch (c: CancellationException) {
                                    throw c
                                } catch (t: Throwable) {
                                    toast(ctx, "Search stopped: " + (t.message ?: "error"))
                                }
                                searching = false
                                searched = true
                            }
                        },
                    ) { Text(if (searching) "Searching..." else "Find model files") }
                }
            }
        }
        if (searching) {
            item {
                Row(Modifier.padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Looking for .litertlm files...", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (found.isNotEmpty()) {
            item { SectionTitle("Model files on this phone") }
            items(found.toList(), key = { x: FileItem -> x.path }) { f: FileItem ->
                FileRow(
                    item = f,
                    subtitle = formatSize(f.size) + "  ·  " + parentOf(f.path),
                    onClick = { onChosen(f.path) },
                    trailing = { TextButton(onClick = { onChosen(f.path) }) { Text("Use this") } },
                )
            }
        } else if (searched && !searching) {
            item {
                Text(
                    "No .litertlm files found. Download " + Gemma.MODEL_FILE + " in your browser first, then search again.",
                    fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                )
            }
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
            if (a.fromUser && !b.fromUser && !b.error && b.text.isNotBlank()) history.add(a.text to b.text)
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

    Column(Modifier.fillMaxSize().imePadding()) {
        if (filePath != null) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
            ) {
                Column(Modifier.padding(14.dp)) {
                    val fc = fileCtx
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (fc != null) FileThumb(fc.item, 44.dp) else FileIconBox(kindOfName(nameOf(filePath)), 44.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(nameOf(filePath), maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            val sub = when {
                                fileLoading -> "Reading file..."
                                fc == null -> "Can't open this file"
                                else -> formatSize(fc.item.size)
                            }
                            Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (fc != null && fc.note.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(fc.note, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val usable = fc != null && (fc.text != null || fc.isImage)
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AssistChip(enabled = usable && !busy, onClick = {
                            ask("Summarise", "Summarise this file in a short paragraph.")
                        }, label = { Text("Summarise") })
                        AssistChip(enabled = usable && !busy, onClick = {
                            ask("Key points", "List the key points of this file as short lines starting with a dash.")
                        }, label = { Text("Key points") })
                        AssistChip(enabled = usable && !busy, onClick = {
                            ask("Suggest a name", NAME_PROMPT, AiPurpose.NAME)
                        }, label = { Text("Suggest a name") })
                        AssistChip(enabled = usable && !busy, onClick = {
                            ask("Explain this", "Explain what this file is and what it is about, in simple words.")
                        }, label = { Text("Explain this") })
                    }
                    val s = suggestion
                    if (s != null && fc != null) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Suggested name", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                SelectionContainer { Text(s, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
                            }
                            TextButton(onClick = { suggestion = null }) { Text("Dismiss") }
                            Button(enabled = !renaming, onClick = {
                                renaming = true
                                val item = fc.item
                                scope.launch {
                                    val newPath = withContext(Dispatchers.IO) {
                                        try { Fs.rename(item, s) } catch (t: Throwable) { null }
                                    }
                                    renaming = false
                                    if (newPath == null) {
                                        toast(ctx, "Could not rename. The name may already be taken.")
                                    } else {
                                        suggestion = null
                                        toast(ctx, "Renamed to " + nameOf(newPath))
                                        onRenamed(item.path, newPath)
                                    }
                                }
                            }) { Text("Rename") }
                        }
                    }
                }
            }
        }

        when (state.status) {
            GemmaStatus.LOADING -> Row(Modifier.padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Loading Gemma... this can take a few seconds.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            GemmaStatus.ERROR -> Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp),
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                    Spacer(Modifier.width(10.dp))
                    Text(state.message, fontSize = 13.sp, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.weight(1f))
                    TextButton(onClick = { scope.launch { Gemma.preload(ctx) } }) { Text("Retry") }
                }
            }
            else -> {}
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (msgs.isEmpty()) {
                EmptyState(
                    Ic.Sparkle,
                    if (filePath != null) "Ask about this file" else "Ask Gemma anything",
                    "It runs on this phone. Nothing leaves it.",
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(msgs.toList(), key = { x: AiMsg -> x.id }) { m: AiMsg ->
                        AiBubble(
                            msg = m,
                            writing = busy && m === msgs.lastOrNull() && !m.fromUser,
                            onRetry = if (m.error && m === msgs.lastOrNull() && lastFailed != null && !busy) {
                                {
                                    val req = lastFailed
                                    if (req != null) {
                                        if (msgs.size >= 2) { msgs.removeAt(msgs.size - 1); msgs.removeAt(msgs.size - 1) }
                                        start(req)
                                    }
                                }
                            } else null,
                        )
                    }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text(if (filePath != null) "Ask about this file" else "Message Gemma") },
                maxLines = 5,
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            if (busy) {
                FilledIconButton(onClick = { job?.cancel() }) {
                    Box(Modifier.size(14.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.onPrimary))
                }
            } else {
                FilledIconButton(
                    enabled = input.isNotBlank() && !fileLoading,
                    onClick = {
                        val q = input.trim()
                        input = ""
                        ask(q, q)
                    },
                ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send") }
            }
        }
    }
}

@Composable
private fun AiBubble(msg: AiMsg, writing: Boolean, onRetry: (() -> Unit)?) {
    val shape = RoundedCornerShape(18.dp)
    val bg = when {
        msg.fromUser -> MaterialTheme.colorScheme.primaryContainer
        msg.error -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val fg = when {
        msg.fromUser -> MaterialTheme.colorScheme.onPrimaryContainer
        msg.error -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = if (msg.fromUser) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier.widthIn(max = 320.dp).clip(shape).background(bg).padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            if (!msg.fromUser && !msg.error) {
                Text("Gemma", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = LocalExtra.current.accent)
                Spacer(Modifier.height(2.dp))
            }
            if (msg.text.isEmpty() && writing) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Thinking...", fontSize = 14.sp, color = fg)
                }
            } else {
                SelectionContainer { Text(msg.text, fontSize = 15.sp, color = fg) }
            }
            if (onRetry != null) {
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = onRetry) { Text("Retry") }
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
