@file:OptIn(ExperimentalMaterial3Api::class)

package com.mangazone.reader.ui.settings

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.mangazone.reader.MangaZoneApp
import com.mangazone.reader.data.download.Downloads
import com.mangazone.reader.data.net.friendlyMessage
import com.mangazone.reader.data.repo.AppSettings
import com.mangazone.reader.data.repo.ReaderMode
import com.mangazone.reader.ui.components.ConfirmDialog
import com.mangazone.reader.ui.components.SectionTitle
import com.mangazone.reader.ui.components.formatBytes
import com.mangazone.reader.ui.components.relativeTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as MangaZoneApp).container

    val settings: StateFlow<AppSettings> = c.settings.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()
    private val _downloadsSize = MutableStateFlow(0L)
    val downloadsSize: StateFlow<Long> = _downloadsSize.asStateFlow()
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    init {
        refreshSize()
    }

    fun refreshSize() {
        viewModelScope.launch {
            _downloadsSize.value = withContext(Dispatchers.IO) { Downloads.sizeBytes(getApplication()) }
        }
    }

    private fun save(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    fun setBackendUrl(v: String) {
        viewModelScope.launch {
            c.settings.setBackendUrl(v)
            if (v.isNotBlank()) syncNow()
        }
    }
    fun setApiKey(v: String) = save { c.settings.setApiKey(v) }
    fun setSyncOnLaunch(v: Boolean) = save { c.settings.setSyncOnLaunch(v) }
    fun setUseImageProxy(v: Boolean) = save { c.settings.setUseImageProxy(v) }
    fun setReaderMode(v: ReaderMode) = save { c.settings.setReaderMode(v) }
    fun setVolumeKeys(v: Boolean) = save { c.settings.setVolumeKeyPaging(v) }
    fun setKeepScreenOn(v: Boolean) = save { c.settings.setKeepScreenOn(v) }
    fun setWifiOnly(v: Boolean) = save { c.settings.setWifiOnly(v) }
    fun setAmoled(v: Boolean) = save { c.settings.setAmoled(v) }

    fun syncNow() {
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

    fun deleteAllDownloads() {
        viewModelScope.launch {
            c.manga.deleteEveryDownload()
            refreshSize()
            _messages.emit("All downloads deleted")
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    fun clearImageCache() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val loader = getApplication<Application>().imageLoader
                loader.memoryCache?.clear()
                loader.diskCache?.clear()
                runCatching { c.http.client.cache?.evictAll() }
            }
            _messages.emit("Image and page cache cleared")
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            c.manga.clearHistory()
            _messages.emit("Reading history cleared")
        }
    }
}

private enum class EditTarget { NONE, BACKEND_URL, API_KEY, READER_MODE }

@Composable
fun SettingsScreen(vm: SettingsViewModel = viewModel()) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val syncing by vm.syncing.collectAsStateWithLifecycle()
    val size by vm.downloadsSize.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var editing by rememberSaveable { mutableStateOf(EditTarget.NONE) }
    var confirmDownloads by remember { mutableStateOf(false) }
    var confirmHistory by remember { mutableStateOf(false) }
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "1.0"
    }

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbar.showSnackbar(it) }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { TopAppBar(title = { Text("Settings") }) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "backend") {
                SettingsCard("Backend registry") {
                    ClickRow(
                        title = "Backend URL",
                        subtitle = s.backendUrl.ifBlank { "Not set. The app runs every source on the phone." },
                        onClick = { editing = EditTarget.BACKEND_URL },
                    )
                    ClickRow(
                        title = "API key",
                        subtitle = if (s.apiKey.isBlank()) "Not set" else "Set · sent as a Bearer token",
                        onClick = { editing = EditTarget.API_KEY },
                    )
                    SwitchRow(
                        title = "Sync sources on launch",
                        subtitle = "Pull GET /api/v1/sources each time the app starts",
                        checked = s.syncOnLaunch,
                        enabled = s.hasBackend,
                        onChange = vm::setSyncOnLaunch,
                    )
                    SwitchRow(
                        title = "Load images through the backend proxy",
                        subtitle = "Uses /api/v1/proxy/image for WebP compression and hotlink-protected hosts",
                        checked = s.useImageProxy,
                        enabled = s.hasBackend,
                        onChange = vm::setUseImageProxy,
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Last sync: ${relativeTime(s.lastSyncAt)}", style = MaterialTheme.typography.bodyMedium)
                            if (s.lastSyncMessage.isNotBlank()) {
                                Text(
                                    s.lastSyncMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        FilledTonalButton(onClick = { vm.syncNow() }, enabled = s.hasBackend && !syncing) {
                            if (syncing) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Text("Sync now")
                            }
                        }
                    }
                }
            }
            item(key = "reader") {
                SettingsCard("Reader") {
                    ClickRow(
                        title = "Default reading mode",
                        subtitle = s.readerMode.label,
                        onClick = { editing = EditTarget.READER_MODE },
                    )
                    SwitchRow(
                        title = "Volume keys turn pages",
                        subtitle = "Volume down goes forward, volume up goes back",
                        checked = s.volumeKeyPaging,
                        onChange = vm::setVolumeKeys,
                    )
                    SwitchRow(
                        title = "Keep screen on while reading",
                        subtitle = null,
                        checked = s.keepScreenOn,
                        onChange = vm::setKeepScreenOn,
                    )
                }
            }
            item(key = "downloads") {
                SettingsCard("Downloads") {
                    SwitchRow(
                        title = "Download on Wi-Fi only",
                        subtitle = "Queued chapters wait for an unmetered network",
                        checked = s.wifiOnlyDownloads,
                        onChange = vm::setWifiOnly,
                    )
                    ClickRow(
                        title = "Delete all downloads",
                        subtitle = "${formatBytes(size)} used by offline chapters",
                        onClick = { confirmDownloads = true },
                    )
                }
            }
            item(key = "appearance") {
                SettingsCard("Appearance") {
                    SwitchRow(
                        title = "AMOLED true black",
                        subtitle = "Pure black backgrounds everywhere, not only in the reader",
                        checked = s.amoledBlack,
                        onChange = vm::setAmoled,
                    )
                }
            }
            item(key = "data") {
                SettingsCard("Data") {
                    ClickRow(
                        title = "Clear image cache",
                        subtitle = "Covers and pages are fetched again when needed",
                        onClick = { vm.clearImageCache() },
                    )
                    ClickRow(
                        title = "Clear reading history",
                        subtitle = "Forget the reading position of every title",
                        onClick = { confirmHistory = true },
                    )
                }
            }
            item(key = "about") {
                Text(
                    "MangaZone $version · Kotlin, Jetpack Compose, Room, WorkManager, Coil",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp),
                )
            }
        }
    }

    when (editing) {
        EditTarget.BACKEND_URL -> TextInputDialog(
            title = "Backend URL",
            initial = s.backendUrl,
            label = "https://api.example.com",
            hint = "Your MangaZone backend. It must answer GET /api/v1/sources with a JSON list of source definitions.",
            keyboardType = KeyboardType.Uri,
            password = false,
            onDismiss = { editing = EditTarget.NONE },
            onConfirm = {
                vm.setBackendUrl(it)
                editing = EditTarget.NONE
            },
        )
        EditTarget.API_KEY -> TextInputDialog(
            title = "API key",
            initial = s.apiKey,
            label = "Key or JWT",
            hint = "Sent as Authorization: Bearer <key> to the backend. Leave blank for none.",
            keyboardType = KeyboardType.Password,
            password = true,
            onDismiss = { editing = EditTarget.NONE },
            onConfirm = {
                vm.setApiKey(it)
                editing = EditTarget.NONE
            },
        )
        EditTarget.READER_MODE -> AlertDialog(
            onDismissRequest = { editing = EditTarget.NONE },
            title = { Text("Default reading mode") },
            text = {
                Column {
                    ReaderMode.entries.forEach { mode ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    vm.setReaderMode(mode)
                                    editing = EditTarget.NONE
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = s.readerMode == mode, onClick = {
                                vm.setReaderMode(mode)
                                editing = EditTarget.NONE
                            })
                            Text(mode.label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    Text(
                        "You can also switch per title from the reader's top bar.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
            confirmButton = { TextButton(onClick = { editing = EditTarget.NONE }) { Text("Close") } },
        )
        EditTarget.NONE -> Unit
    }

    if (confirmDownloads) {
        ConfirmDialog(
            title = "Delete all downloads?",
            message = "Every offline chapter will be removed. Titles and reading history stay.",
            confirmLabel = "Delete",
            onConfirm = { vm.deleteAllDownloads() },
            onDismiss = { confirmDownloads = false },
        )
    }
    if (confirmHistory) {
        ConfirmDialog(
            title = "Clear reading history?",
            message = "Reading positions for every title will be forgotten.",
            confirmLabel = "Clear",
            onConfirm = { vm.clearHistory() },
            onDismiss = { confirmHistory = false },
        )
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Column {
        SectionTitle(title, modifier = Modifier.padding(horizontal = 4.dp))
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
            Column(Modifier.padding(vertical = 4.dp)) { content() }
        }
    }
}

@Composable
private fun ClickRow(title: String, subtitle: String?, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = if (subtitle != null) {
            { Text(subtitle) }
        } else {
            null
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = if (subtitle != null) {
            { Text(subtitle) }
        } else {
            null
        },
        trailingContent = { Switch(checked = checked, onCheckedChange = onChange, enabled = enabled) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(enabled = enabled) { onChange(!checked) },
    )
}

@Composable
private fun TextInputDialog(
    title: String,
    initial: String,
    label: String,
    hint: String?,
    keyboardType: KeyboardType,
    password: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(label) },
                    singleLine = true,
                    visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (hint != null) {
                    Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(text) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
