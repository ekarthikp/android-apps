package com.ekarthikp.pocketagent

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private class Entry(val name: String, val isDir: Boolean, val size: Long)

@Composable
fun FilesScreen() {
    val context = LocalContext.current
    var dir by rememberSaveable { mutableStateOf("") }
    var openPath by rememberSaveable { mutableStateOf<String?>(null) }
    var previewPath by rememberSaveable { mutableStateOf<String?>(null) }

    val preview = previewPath
    val open = openPath
    when {
        preview != null -> HtmlPreview(preview, onClose = { previewPath = null })
        open != null -> FileEditor(
            path = open,
            onClose = { openPath = null },
            onPreview = { previewPath = open },
        )
        else -> FileList(
            dir = dir,
            onDirChange = { dir = it },
            onOpen = { openPath = it },
        )
    }
}

@Composable
private fun FileList(dir: String, onDirChange: (String) -> Unit, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    var entries by remember { mutableStateOf<List<Entry>>(emptyList()) }
    var reload by remember { mutableIntStateOf(0) }
    var showNew by remember { mutableStateOf(false) }

    BackHandler(enabled = dir.isNotEmpty()) { onDirChange(dir.substringBeforeLast('/', "")) }

    // Re-read the folder regularly so files the assistant writes show up by themselves.
    LaunchedEffect(dir, reload) {
        while (true) {
            entries = withContext(Dispatchers.IO) {
                val folder = Workspace.resolve(context, dir) ?: Workspace.root(context)
                (folder.listFiles() ?: emptyArray<File>())
                    .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
                    .map { Entry(it.name, it.isDirectory, it.length()) }
            }
            delay(2000)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (dir.isNotEmpty()) {
                IconButton(onClick = { onDirChange(dir.substringBeforeLast('/', "")) }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Up one folder")
                }
            } else {
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Files", style = MaterialTheme.typography.titleLarge)
                Text(
                    if (dir.isEmpty()) "Workspace" else "Workspace/$dir",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { showNew = true }) {
                Icon(Icons.Filled.Add, contentDescription = "New file")
            }
        }
        if (entries.isEmpty()) {
            Text(
                "Nothing here yet. Code and files the assistant writes are saved in this workspace, and you can open, edit and run them here.",
                modifier = Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(entries, key = { it.name }) { entry ->
                    val path = if (dir.isEmpty()) entry.name else dir + "/" + entry.name
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { if (entry.isDir) onDirChange(path) else onOpen(path) }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (entry.isDir) entry.name + "/" else entry.name,
                            modifier = Modifier.weight(1f),
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!entry.isDir) {
                            Text(
                                sizeLabel(entry.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    if (showNew) {
        var name by remember { mutableStateOf("") }
        var problem by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNew = false },
            title = { Text("New file") },
            text = {
                Column {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it; problem = "" },
                        singleLine = true,
                        placeholder = { Text("notes.md or app/main.js") },
                    )
                    if (problem.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(problem, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val clean = name.trim().trim('/')
                    val path = if (dir.isEmpty()) clean else "$dir/$clean"
                    val file = if (clean.isEmpty()) null else Workspace.resolve(context, path)
                    when {
                        file == null -> {
                            problem = "Enter a file name."
                        }
                        file.exists() -> {
                            problem = "That name is already used."
                        }
                        else -> {
                            try {
                                file.parentFile?.mkdirs()
                                file.writeText("")
                                showNew = false
                                reload++
                                onOpen(Workspace.relative(context, file))
                            } catch (e: Exception) {
                                problem = "Could not create the file."
                            }
                        }
                    }
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showNew = false }) { Text("Cancel") } },
        )
    }
}

private fun sizeLabel(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
}

@Composable
private fun FileEditor(path: String, onClose: () -> Unit, onPreview: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val file = remember(path) { Workspace.resolve(context, path) }
    var loaded by remember(path) { mutableStateOf(false) }
    var tooLarge by remember(path) { mutableStateOf(false) }
    var text by remember(path) { mutableStateOf("") }
    var savedText by remember(path) { mutableStateOf("") }
    var output by remember(path) { mutableStateOf<String?>(null) }
    var running by remember(path) { mutableStateOf(false) }
    var confirmDelete by remember(path) { mutableStateOf(false) }

    BackHandler { onClose() }

    LaunchedEffect(path) {
        if (file == null || !file.isFile) {
            onClose()
            return@LaunchedEffect
        }
        val content = withContext(Dispatchers.IO) {
            if (file.length() > 300_000L) null else try {
                file.readText()
            } catch (e: Exception) {
                ""
            }
        }
        if (content == null) {
            tooLarge = true
        } else {
            text = content
            savedText = content
        }
        loaded = true
    }

    val name = path.substringAfterLast('/')
    val extension = name.substringAfterLast('.', "").lowercase()
    val canRun = extension == "js" || extension == "sh" || extension == "html" || extension == "htm"
    val dirty = text != savedText

    fun saveNow(): Boolean {
        val target = file ?: return false
        return try {
            target.writeText(text)
            savedText = text
            true
        } catch (e: Exception) {
            false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 4.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text(
                if (dirty) "$name *" else name,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconButton(onClick = { confirmDelete = true }) {
                Icon(Icons.Filled.Delete, contentDescription = "Delete file")
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = { saveNow() }, enabled = dirty && !tooLarge) { Text("Save") }
            if (canRun) {
                OutlinedButton(
                    enabled = !running && !tooLarge,
                    onClick = {
                        saveNow()
                        if (extension == "html" || extension == "htm") {
                            onPreview()
                        } else {
                            running = true
                            scope.launch {
                                output = try {
                                    if (extension == "js") {
                                        JsRunner.run(context, text)
                                    } else {
                                        Tools.execute(context, "run_shell", mapOf("command" to "sh '" + path.replace("'", "'\\''") + "'"))
                                    }
                                } catch (e: Exception) {
                                    "Error: " + (e.message ?: e.javaClass.simpleName)
                                }
                                running = false
                            }
                        }
                    },
                ) { Text(if (extension == "html" || extension == "htm") "Preview" else if (running) "Running..." else "Run") }
            }
            OutlinedButton(onClick = { copyText(context, text) }, enabled = !tooLarge) { Text("Copy all") }
        }
        when {
            !loaded -> Text("Opening...", modifier = Modifier.padding(16.dp))
            tooLarge -> Text(
                "This file is too large to edit here.",
                modifier = Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp),
            )
        }
    }

    val shown = output
    if (shown != null) {
        AlertDialog(
            onDismissRequest = { output = null },
            title = { Text("Output") },
            text = {
                Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(shown, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                }
            },
            confirmButton = { TextButton(onClick = { output = null }) { Text("Close") } },
            dismissButton = { TextButton(onClick = { copyText(context, shown) }) { Text("Copy") } },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete $name?") },
            text = { Text("The file is removed from the workspace. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    try {
                        file?.delete()
                    } catch (_: Exception) {
                    }
                    onClose()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun HtmlPreview(path: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val file: File? = remember(path) { Workspace.resolve(context, path) }
    BackHandler { onClose() }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 12.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text(
                "Preview: " + path.substringAfterLast('/'),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (file == null || !file.isFile) {
            Text("The file is no longer there.", modifier = Modifier.padding(16.dp))
        } else {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.allowFileAccess = true
                        settings.domStorageEnabled = true
                        webViewClient = WebViewClient()
                        loadUrl("file://" + file.absolutePath)
                    }
                },
                onRelease = { it.destroy() },
            )
        }
    }
}
