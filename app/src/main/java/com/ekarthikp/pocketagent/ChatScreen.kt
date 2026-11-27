package com.ekarthikp.pocketagent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private val suggestions = listOf(
    "Write a JavaScript function that checks if a word is a palindrome, test it, and save it as palindrome.js",
    "Make a small tip calculator web page and save it as tip.html",
    "Set an alarm for 7:00 tomorrow called Gym",
    "Message Sam on WhatsApp saying I will be 10 minutes late",
    "Send a message to Sam in WhatsApp tomorrow at 7 am - \"book the doctor\"",
    "Open YouTube and search for lo-fi music",
)

@Composable
fun ChatScreen(onOpenSettings: () -> Unit) {
    val items by Agent.items.collectAsStateWithLifecycle()
    val status by Agent.status.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    // Keep the newest text in view while it streams in.
    val lastLength = items.lastOrNull()?.let { it.text.length + it.detail.length } ?: 0
    LaunchedEffect(items.size, lastLength, status.busy) {
        if (items.isNotEmpty()) listState.scrollToItem(items.size)
    }
    LaunchedEffect(Unit) { Agent.refreshStatus() }
    val scheduled by Scheduler.items.collectAsStateWithLifecycle()
    val waiting = scheduled.filter { it.status == Scheduler.PENDING }.sortedBy { it.at }

    // Android can switch the app-control service off behind the app's back, so keep checking.
    var controlOn by remember { mutableStateOf(ControlService.isOn) }
    LaunchedEffect(Unit) {
        while (true) {
            controlOn = ControlService.isOn
            kotlinx.coroutines.delay(1000)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Pocket Agent", style = MaterialTheme.typography.titleLarge)
                Text(
                    statusLine(status),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (status.engine == EngineState.ERROR) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { Agent.newChat() }, enabled = !status.busy && items.isNotEmpty()) {
                Icon(Icons.Filled.Add, contentDescription = "New chat")
            }
        }

        if (waiting.isNotEmpty()) {
            val next = waiting.first()
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onOpenSettings() },
            ) {
                Text(
                    (if (waiting.size == 1) "1 scheduled message" else waiting.size.toString() + " scheduled messages") +
                        ". Next: " + Scheduler.formatTime(next.at) + " to " + next.contact + ". Tap to see or cancel.",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }

        if (!controlOn && status.engine != EngineState.NO_MODEL) {
            Surface(
                color = MaterialTheme.colorScheme.tertiaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onOpenSettings() },
            ) {
                Text(
                    "App control is off, so it cannot work in other apps like WhatsApp. Tap to turn it on.",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
        }

        if (status.engine == EngineState.NO_MODEL) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Download a model to get started", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "The assistant runs on this phone, so it needs its model file first. This is a one-time download of about 2.6 GB.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = onOpenSettings) { Text("Open Settings") }
                }
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (items.isEmpty()) {
                item(key = "intro") {
                    Column(modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
                        Text(
                            "Ask for code or a task on this phone. Try one of these:",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        for (s in suggestions) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { input = s },
                            ) {
                                Text(s, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
            items(items, key = { it.id }) { item ->
                when (item.role) {
                    Roles.USER -> UserBubble(item.text)
                    Roles.ASSISTANT -> AssistantBubble(item.text)
                    Roles.TOOL -> ToolRow(item)
                    else -> InfoRow(item.text)
                }
            }
            item(key = "footer") {
                if (status.busy || status.engine == EngineState.LOADING) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (status.engine == EngineState.LOADING) "Loading the model. The first load can take a minute."
                            else "Working...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Spacer(Modifier.height(1.dp))
                }
            }
        }

        // Input
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Ask for code or a task") },
                maxLines = 5,
                shape = RoundedCornerShape(24.dp),
            )
            Spacer(Modifier.width(8.dp))
            if (status.busy) {
                FilledTonalIconButton(onClick = { Agent.stop() }, modifier = Modifier.padding(bottom = 4.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Stop")
                }
            } else {
                FilledIconButton(
                    onClick = {
                        val text = input
                        input = ""
                        Agent.send(text)
                    },
                    enabled = input.isNotBlank() && status.engine != EngineState.NO_MODEL,
                    modifier = Modifier.padding(bottom = 4.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                }
            }
        }
    }
}

private fun statusLine(status: AgentStatus): String = when (status.engine) {
    EngineState.NO_MODEL -> "No model yet"
    EngineState.NOT_LOADED -> status.modelTitle + " - loads on your first message"
    EngineState.LOADING -> "Loading " + status.modelTitle + "..."
    EngineState.READY -> status.modelTitle + " - on this phone (" + status.backend + ")"
    EngineState.ERROR -> "Model problem: " + status.error
}

@Composable
private fun UserBubble(text: String) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp),
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            SelectionContainer {
                Text(
                    text,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

/** Splits a reply into plain text and ``` code blocks. Returns pairs of (isCode, text). */
private fun splitCode(text: String): List<Pair<Boolean, String>> {
    val parts = ArrayList<Pair<Boolean, String>>()
    val pieces = text.split("```")
    for ((i, piece) in pieces.withIndex()) {
        if (i % 2 == 0) {
            if (piece.isNotBlank()) parts.add(Pair(false, piece.trim('\n')))
        } else {
            // Drop the language name on the fence line, if there is one.
            val newline = piece.indexOf('\n')
            val firstLine = if (newline >= 0) piece.substring(0, newline).trim() else ""
            val body = if (newline >= 0 && firstLine.length <= 20 && !firstLine.contains(' ')) {
                piece.substring(newline + 1)
            } else {
                piece
            }
            if (body.isNotBlank()) parts.add(Pair(true, body.trimEnd()))
        }
    }
    return parts
}

@Composable
private fun AssistantBubble(text: String) {
    if (text.isEmpty()) return
    val context = LocalContext.current
    val parts = remember(text) { splitCode(text) }
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(18.dp, 18.dp, 18.dp, 4.dp),
            modifier = Modifier.widthIn(max = 340.dp),
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                for ((isCode, part) in parts) {
                    if (isCode) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                        ) {
                            Column {
                                SelectionContainer {
                                    Text(
                                        part,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 13.sp,
                                        lineHeight = 18.sp,
                                        modifier = Modifier
                                            .horizontalScroll(rememberScrollState())
                                            .padding(10.dp),
                                    )
                                }
                                TextButton(
                                    onClick = { copyText(context, part) },
                                    modifier = Modifier.align(Alignment.End),
                                ) { Text("Copy") }
                            }
                        }
                    } else {
                        SelectionContainer {
                            Text(part, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolRow(item: ChatItem) {
    var open by remember(item.id) { mutableStateOf(false) }
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(10.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { open = !open },
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            if (item.detail == "Running...") MaterialTheme.colorScheme.tertiary
                            else MaterialTheme.colorScheme.primary
                        ),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    item.text,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = if (open) 6 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            if (open) {
                Spacer(Modifier.height(6.dp))
                SelectionContainer {
                    Text(
                        if (item.detail.length > 2000) item.detail.substring(0, 2000) + "\n..." else item.detail,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (item.detail.isNotEmpty()) {
                Text(
                    item.detail.replace('\n', ' '),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun InfoRow(text: String) {
    Text(
        text,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        style = MaterialTheme.typography.bodySmall,
        fontStyle = FontStyle.Italic,
        textAlign = TextAlign.Center,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

fun copyText(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("Pocket Agent", text))
}
