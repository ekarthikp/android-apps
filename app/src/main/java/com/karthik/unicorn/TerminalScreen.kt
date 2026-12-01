@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private enum class LineKind { OUT, ERR, PROMPT, INFO }

private class TermLine(val text: String, val kind: LineKind)

private const val MAX_LINES = 4000
private const val CMD_TIMEOUT_MS = 30_000L
private const val MAX_LINE_CHARS = 2000

/**
 * Runs cmd in dir through sh, killed by `timeout` after 30 s when the device has a working one.
 * The leading cd makes a command fail instead of silently running in another folder.
 */
private fun termWrap(dir: String, cmd: String): String {
    val q = shq(cmd)
    return "cd ${shq(dir)} || exit 1; if timeout 1 true >/dev/null 2>&1; then exec timeout ${CMD_TIMEOUT_MS / 1000} sh -c $q; else exec sh -c $q; fi"
}

/** Background scope for elevated commands, so a hung command never holds the screen. */
private val termScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

private fun shortDir(dir: String): String {
    val home = try { Fs.primaryRoot() } catch (t: Throwable) { "" }
    return if (home.isNotEmpty() && (dir == home || dir.startsWith("$home/"))) "~" + dir.removePrefix(home) else dir
}

private fun unquote(s: String): String {
    val t = s.trim()
    return if (t.length >= 2 && ((t.startsWith("'") && t.endsWith("'")) || (t.startsWith("\"") && t.endsWith("\"")))) t.substring(1, t.length - 1) else t
}

/** Blocking. Resolves a `cd` target against cwd without touching the disk. */
private fun resolveDir(cwd: String, arg: String): String {
    val home = try { Fs.primaryRoot() } catch (t: Throwable) { "/" }
    val a = unquote(arg)
    val raw = when {
        a.isEmpty() || a == "~" -> home
        a.startsWith("~/") -> home + a.substring(1)
        a.startsWith("/") -> a
        else -> joinPath(cwd, a)
    }
    val parts = ArrayList<String>()
    for (p in raw.split('/')) {
        when (p) {
            "", "." -> { }
            ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
            else -> parts.add(p)
        }
    }
    return "/" + parts.joinToString("/")
}

@Composable
fun TerminalScreen(startDir: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val access by Access.state.collectAsStateWithLifecycle()
    val lines = remember { mutableStateListOf<TermLine>() }
    val history = remember { mutableStateListOf<String>() }
    var histPos by remember { mutableStateOf(-1) }
    var cwd by remember { mutableStateOf(startDir.ifEmpty { "/" }) }
    var input by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var elevated by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val useElevated = elevated && access.ready

    fun add(text: String, kind: LineKind) {
        if (text.isEmpty()) return
        val parts = text.trimEnd('\n').split('\n')
        val keep = if (parts.size > MAX_LINES) parts.subList(parts.size - MAX_LINES, parts.size) else parts
        if (keep.size < parts.size) lines.add(TermLine("(${parts.size - keep.size} earlier lines not shown)", LineKind.INFO))
        for (l in keep) lines.add(TermLine(if (l.length > MAX_LINE_CHARS) l.take(MAX_LINE_CHARS) + " ..." else l, kind))
        val extra = lines.size - MAX_LINES
        if (extra > 0) lines.removeRange(0, extra)
    }

    LaunchedEffect(Unit) {
        add("Commands run as this app in " + shortDir(cwd) + ". Type clear to wipe the screen, exit to leave.", LineKind.INFO)
    }
    LaunchedEffect(Unit) { Access.refresh(ctx) }
    // Keyed on the last line too: once the scrollback is full its size stops changing.
    LaunchedEffect(lines.size, lines.lastOrNull()) {
        if (lines.isNotEmpty()) listState.scrollToItem(lines.size - 1)
    }

    fun submit() {
        val cmd = input.trim()
        if (running) return
        input = ""
        histPos = -1
        add(shortDir(cwd) + (if (useElevated) " # " else " $ ") + cmd, LineKind.PROMPT)
        if (cmd.isEmpty()) return
        if (history.lastOrNull() != cmd) history.add(cmd)
        if (history.size > 200) history.removeAt(0)
        when {
            cmd == "clear" -> { lines.clear(); return }
            cmd == "exit" -> { onBack(); return }
        }
        val elev = useElevated
        val dirNow = cwd
        val cdMatch = Regex("^cd(?:\\s+(.*))?$").matchEntire(cmd)
        running = true
        scope.launch {
            if (cdMatch != null) {
                val target = resolveDir(dirNow, cdMatch.groupValues[1])
                val ok = withContext(Dispatchers.IO) {
                    try {
                        if (File(target).isDirectory && (elev || File(target).canRead() || !PrivShell.available())) true
                        else if (elev || PrivShell.available()) PrivShell.run("[ -d ${shq(target)} ]").ok
                        else false
                    } catch (t: Throwable) { false }
                }
                if (ok) cwd = target else add("cd: $target: no such folder or no access", LineKind.ERR)
                running = false
                return@launch
            }
            // Both shells run in termScope and are awaited with a limit: a child process that keeps the
            // output pipe open after the shell is killed must never leave the screen stuck on "Running".
            val wrapped = termWrap(dirNow, cmd)
            val d = termScope.async {
                try {
                    if (elev) PrivShell.run(wrapped) else PrivShell.runLocal(wrapped, dirNow, CMD_TIMEOUT_MS)
                } catch (t: Throwable) { ShellResult(-1, "", t.message ?: "Shell failed") }
            }
            val result: ShellResult? = withTimeoutOrNull(CMD_TIMEOUT_MS + 5_000L) { d.await() }
            if (result == null) {
                add("Stopped waiting after 30 s.", LineKind.ERR)
            } else {
                add(result.out, LineKind.OUT)
                add(result.err, LineKind.ERR)
                if (result.code == 124) add("Stopped after 30 s (exit code 124)", LineKind.ERR)
                else if (result.code != 0) add("exit code ${result.code}", LineKind.ERR)
            }
            running = false
        }
    }

    Scaffold(
        topBar = {
            UnicornTopBar("Terminal", onBack, subtitle = shortDir(cwd)) {
                IconButton(onClick = {
                    val all = lines.joinToString("\n") { it.text }
                    if (all.isEmpty()) toast(ctx, "Nothing to copy") else copyText(ctx, "Terminal", all)
                }) { Icon(Ic.Copy, contentDescription = "Copy all") }
                IconButton(onClick = { lines.clear() }) { Icon(Icons.Default.Delete, contentDescription = "Clear") }
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding()) {
            // Each line is selectable on its own: a selection spanning lazy rows crashes Compose
            // when a selected row scrolls away. "Copy all" in the top bar copies everything.
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLowest),
                    contentPadding = PaddingValues(12.dp),
                ) {
                    itemsIndexed(lines) { _, l ->
                        SelectionContainer {
                        Text(
                            l.text, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 17.sp,
                            color = when (l.kind) {
                                LineKind.OUT -> MaterialTheme.colorScheme.onSurface
                                LineKind.ERR -> MaterialTheme.colorScheme.error
                                LineKind.PROMPT -> LocalExtra.current.accent
                                LineKind.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        }
                    }
                }
            }
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (access.ready) {
                        FilterChip(
                            selected = elevated, onClick = { elevated = !elevated },
                            label = { Text("Elevated (" + access.mode.label + ")") },
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    if (running) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("Running...", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(enabled = history.isNotEmpty(), onClick = {
                        val next = if (histPos < 0) history.lastIndex else (histPos - 1).coerceAtLeast(0)
                        if (next >= 0) { histPos = next; input = history[next] }
                    }) { Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Previous command") }
                    IconButton(enabled = histPos >= 0, onClick = {
                        if (histPos >= 0 && histPos < history.lastIndex) { histPos += 1; input = history[histPos] }
                        else { histPos = -1; input = "" }
                    }) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Next command") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = input, onValueChange = { input = it }, singleLine = true,
                        prefix = { Text(if (useElevated) "# " else "$ ", fontFamily = FontFamily.Monospace, color = LocalExtra.current.accent) },
                        placeholder = { Text("Command", fontFamily = FontFamily.Monospace) },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            keyboardType = KeyboardType.Ascii,
                            imeAction = ImeAction.Send,
                        ),
                        keyboardActions = KeyboardActions(onSend = { submit() }),
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(enabled = !running, onClick = { submit() }) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Run", tint = if (running) MaterialTheme.colorScheme.onSurfaceVariant else LocalExtra.current.accent)
                    }
                }
            }
        }
    }
}
