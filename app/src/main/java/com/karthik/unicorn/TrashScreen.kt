@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DAY_MS = 24L * 60 * 60 * 1000

private fun daysLeft(e: TrashEntry): Int {
    val age = (System.currentTimeMillis() - e.deletedAt).coerceAtLeast(0) / DAY_MS
    return (Trash.KEEP_DAYS - age).toInt().coerceAtLeast(0)
}

private fun daysLabel(n: Int): String = when (n) {
    0 -> "deleted within a day"
    1 -> "1 day left"
    else -> "$n days left"
}

private fun asItem(e: TrashEntry) = FileItem(
    path = e.trashPath, name = nameOf(e.originalPath), isDir = e.isDir, size = e.size, modified = e.deletedAt,
)

@Composable
fun TrashScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<TrashEntry>?>(null) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var busy by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<List<TrashEntry>?>(null) }
    var confirmEmpty by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableStateOf(0) }

    LaunchedEffect(reloadKey) {
        val list = withContext(Dispatchers.IO) {
            try {
                if (reloadKey == 0) Trash.purgeExpired(ctx)
                Trash.entries(ctx)
            } catch (t: Throwable) { emptyList() }
        }
        entries = list
        selected = selected.filter { p -> list.any { it.trashPath == p } }.toSet()
    }

    fun restore(list: List<TrashEntry>) {
        if (list.isEmpty()) return
        busy = "Restoring..."
        scope.launch {
            var ok = 0
            var last: String? = null
            withContext(Dispatchers.IO) {
                for (e in list) {
                    val p = try { Trash.restore(ctx, e) } catch (t: Throwable) { null }
                    if (p != null) { ok++; last = p }
                }
            }
            busy = null
            selected = emptySet()
            val where = last
            toast(
                ctx,
                when {
                    ok == 0 -> "Could not restore"
                    ok == 1 && list.size == 1 && where != null -> "Restored to " + parentOf(where)
                    ok < list.size -> "Restored $ok of ${list.size}"
                    else -> "Restored $ok items"
                },
            )
            reloadKey++
        }
    }

    fun purge(list: List<TrashEntry>) {
        busy = "Deleting..."
        scope.launch {
            var ok = 0
            withContext(Dispatchers.IO) {
                for (e in list) if (try { Trash.purge(ctx, e) } catch (t: Throwable) { false }) ok++
            }
            busy = null
            selected = emptySet()
            toast(ctx, if (ok == list.size) "Deleted forever" else "Deleted $ok of ${list.size}")
            reloadKey++
        }
    }

    val list = entries
    val selecting = selected.isNotEmpty()
    if (selecting) BackHandler { selected = emptySet() }

    Scaffold(
        topBar = {
            if (selecting) {
                UnicornTopBar("${selected.size} selected", onBack = { selected = emptySet() }) {
                    IconButton(onClick = { selected = list.orEmpty().map { it.trashPath }.toSet() }) {
                        Icon(Ic.SelectAll, contentDescription = "Select all")
                    }
                    IconButton(onClick = { restore(list.orEmpty().filter { it.trashPath in selected }) }) {
                        Icon(Ic.History, contentDescription = "Restore")
                    }
                    IconButton(onClick = { confirmDelete = list.orEmpty().filter { it.trashPath in selected } }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete forever")
                    }
                }
            } else {
                val total = list.orEmpty().sumOf { it.size }
                UnicornTopBar(
                    "Recycle bin", onBack,
                    subtitle = if (list.isNullOrEmpty()) null else "${list.size} items  ·  ${formatSize(total)}",
                ) {
                    IconButton(onClick = { reloadKey++ }) { Icon(Icons.Default.Refresh, contentDescription = "Refresh") }
                    if (!list.isNullOrEmpty()) {
                        IconButton(onClick = { confirmEmpty = true }) { Icon(Icons.Default.Delete, contentDescription = "Empty bin") }
                    }
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            when {
                list == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                list.isEmpty() -> EmptyState(
                    Icons.Default.Delete, "The recycle bin is empty",
                    "When the recycle bin is on, deleted files wait here for ${Trash.KEEP_DAYS} days so you can restore them. After that they are removed for good.",
                )
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    item {
                        Text(
                            "Items are deleted for good ${Trash.KEEP_DAYS} days after they were moved here.",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                    }
                    items(list, key = { it.trashPath }) { e ->
                        val isSel = e.trashPath in selected
                        val toggle = { selected = if (isSel) selected - e.trashPath else selected + e.trashPath }
                        FileRow(
                            item = asItem(e),
                            subtitle = "From " + shortParent(e.originalPath) + "  ·  " + formatSize(e.size) + "  ·  " + daysLabel(daysLeft(e)),
                            selected = isSel,
                            onClick = { if (selecting) toggle() else menuFor = e.trashPath },
                            onLongClick = toggle,
                            trailing = {
                                if (!selecting) {
                                    Box {
                                        IconButton(onClick = { menuFor = e.trashPath }) {
                                            Icon(Icons.Default.MoreVert, contentDescription = "Actions")
                                        }
                                        DropdownMenu(expanded = menuFor == e.trashPath, onDismissRequest = { menuFor = null }) {
                                            DropdownMenuItem(
                                                text = { Text("Restore") },
                                                leadingIcon = { Icon(Ic.History, contentDescription = null) },
                                                onClick = { menuFor = null; restore(listOf(e)) },
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Delete forever", color = MaterialTheme.colorScheme.error) },
                                                leadingIcon = { Icon(Icons.Default.Close, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                                                onClick = { menuFor = null; confirmDelete = listOf(e) },
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Select") },
                                                leadingIcon = { Icon(Ic.SelectAll, contentDescription = null) },
                                                onClick = { menuFor = null; selected = selected + e.trashPath },
                                            )
                                        }
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    val del = confirmDelete
    if (del != null) {
        ConfirmDialog(
            title = "Delete forever?",
            text = if (del.size == 1) "\"" + nameOf(del[0].originalPath) + "\" will be deleted permanently. This cannot be undone."
            else "${del.size} items (${formatSize(del.sumOf { it.size })}) will be deleted permanently. This cannot be undone.",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = { confirmDelete = null; purge(del) },
            onDismiss = { confirmDelete = null },
        )
    }
    if (confirmEmpty) {
        val all = list.orEmpty()
        ConfirmDialog(
            title = "Empty the recycle bin?",
            text = "${all.size} items (${formatSize(all.sumOf { it.size })}) will be deleted permanently. This cannot be undone.",
            confirmLabel = "Empty bin",
            destructive = true,
            onConfirm = { confirmEmpty = false; purge(all) },
            onDismiss = { confirmEmpty = false },
        )
    }
    busy?.let { ProgressDialog(OpState(it), onCancel = null) }
}

private fun shortParent(path: String): String {
    val parent = parentOf(path)
    val home = try { Fs.primaryRoot() } catch (t: Throwable) { "" }
    return if (home.isNotEmpty() && (parent == home || parent.startsWith("$home/"))) "Internal" + parent.removePrefix(home) else parent
}
