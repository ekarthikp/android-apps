@file:OptIn(ExperimentalMaterial3Api::class)

package com.mangazone.reader.ui.sources

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mangazone.reader.MangaZoneApp
import com.mangazone.reader.R
import com.mangazone.reader.data.db.SourceEntity
import com.mangazone.reader.data.model.ORIGIN_BACKEND
import com.mangazone.reader.data.model.ORIGIN_BUILTIN
import com.mangazone.reader.data.net.friendlyMessage
import com.mangazone.reader.data.repo.AppSettings
import com.mangazone.reader.ui.components.ConfirmDialog
import com.mangazone.reader.ui.components.EmptyState
import com.mangazone.reader.ui.components.ModePill
import com.mangazone.reader.ui.components.Pill
import com.mangazone.reader.ui.components.relativeTime
import com.mangazone.reader.ui.theme.MZ
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SourcesViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as MangaZoneApp).container

    val sources: StateFlow<List<SourceEntity>> = c.sources.observeSources()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val settings: StateFlow<AppSettings> = c.settings.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun setEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch { c.sources.setEnabled(id, enabled) }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            c.sources.delete(id)
            _messages.emit("Source deleted")
        }
    }

    fun duplicate(id: String) {
        viewModelScope.launch {
            val cfg = c.sources.config(id) ?: return@launch
            val copy = c.sources.save(cfg.copy(id = "", name = "${cfg.name} copy"), existingId = null)
            _messages.emit("Created “${copy.name}”")
        }
    }

    fun sync() {
        if (_syncing.value) return
        viewModelScope.launch {
            _syncing.value = true
            try {
                _messages.emit(c.sources.syncFromBackend())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _messages.emit("Sync failed: ${e.friendlyMessage()}")
            } finally {
                _syncing.value = false
            }
        }
    }

    fun exportJson(): String = c.sources.exportJson(sources.value)

    fun import(text: String) {
        viewModelScope.launch {
            try {
                val n = c.sources.importJson(text)
                _messages.emit(if (n == 1) "Imported 1 source" else "Imported $n sources")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _messages.emit("Import failed: ${e.friendlyMessage()}")
            }
        }
    }
}

@Composable
fun SourcesScreen(
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    vm: SourcesViewModel = viewModel(),
) {
    val sources by vm.sources.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val syncing by vm.syncing.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var menuOpen by remember { mutableStateOf(false) }
    var importOpen by remember { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<SourceEntity?>(null) }

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbar.showSnackbar(it) }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Sources") },
                actions = {
                    if (settings.hasBackend) {
                        if (syncing) {
                            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            }
                        } else {
                            IconButton(onClick = { vm.sync() }) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Sync from backend")
                            }
                        }
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "More")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Import from JSON") },
                                leadingIcon = { Icon(painterResource(R.drawable.ic_download), contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    importOpen = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Share as JSON") },
                                leadingIcon = { Icon(painterResource(R.drawable.ic_upload), contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    shareText(context, vm.exportJson())
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Copy JSON") },
                                onClick = {
                                    menuOpen = false
                                    copyText(context, vm.exportJson())
                                },
                            )
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAdd,
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("Add source") },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "summary") {
                val enabled = sources.count { it.enabled }
                Text(
                    buildString {
                        append("${sources.size} sources · $enabled enabled")
                        if (settings.hasBackend) {
                            append("\nBackend registry · last sync ${relativeTime(settings.lastSyncAt)}")
                            if (settings.lastSyncMessage.isNotBlank()) append("\n${settings.lastSyncMessage}")
                        } else {
                            append("\nSources run on this phone. Add a backend in Settings to sync a shared list.")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
            if (sources.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        title = "No sources yet",
                        message = "Add any HTTPS manga site with CSS selectors, a JSON API, or an RSS feed.",
                        actionLabel = "Add source",
                        onAction = onAdd,
                    )
                }
            }
            items(sources, key = { it.id }) { source ->
                SourceCard(
                    source = source,
                    onClick = { onEdit(source.id) },
                    onToggle = { vm.setEnabled(source.id, it) },
                    onEdit = { onEdit(source.id) },
                    onDuplicate = { vm.duplicate(source.id) },
                    onDelete = { toDelete = source },
                )
            }
        }
    }

    if (importOpen) {
        ImportDialog(
            onDismiss = { importOpen = false },
            onImport = {
                importOpen = false
                vm.import(it)
            },
        )
    }
    toDelete?.let { s ->
        ConfirmDialog(
            title = "Delete “${s.name}”?",
            message = "Its titles, reading history and downloaded chapters will be removed too.",
            confirmLabel = "Delete",
            onConfirm = { vm.delete(s.id) },
            onDismiss = { toDelete = null },
        )
    }
}

@Composable
private fun SourceCard(
    source: SourceEntity,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Row(
            Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        source.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    ModePill(source.mode)
                    when (source.origin) {
                        ORIGIN_BACKEND -> Pill("backend", MZ.Cyan)
                        ORIGIN_BUILTIN -> Pill("starter", MZ.Rose)
                    }
                }
                Text(
                    source.baseUrl,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${source.lang.uppercase()} · ${if (source.enabled) "enabled" else "disabled"}",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (source.enabled) MZ.Emerald else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            Switch(checked = source.enabled, onCheckedChange = onToggle)
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "Source options")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Edit") }, onClick = {
                        menu = false
                        onEdit()
                    })
                    DropdownMenuItem(text = { Text("Duplicate") }, onClick = {
                        menu = false
                        onDuplicate()
                    })
                    DropdownMenuItem(text = { Text("Delete", color = MaterialTheme.colorScheme.error) }, onClick = {
                        menu = false
                        onDelete()
                    })
                }
            }
        }
    }
}

@Composable
private fun ImportDialog(onDismiss: () -> Unit, onImport: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import sources") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Paste a JSON array of sources, a single source object, or the response of your backend's /api/v1/sources.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("JSON") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = 320.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onImport(text) }, enabled = text.isNotBlank()) { Text("Import") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "application/json"
        putExtra(Intent.EXTRA_TEXT, text)
        putExtra(Intent.EXTRA_SUBJECT, "MangaZone sources")
    }
    context.startActivity(Intent.createChooser(send, "Share sources").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun copyText(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard?.setPrimaryClip(ClipData.newPlainText("MangaZone sources", text))
    com.mangazone.reader.ui.components.toast(context, "Sources JSON copied")
}
