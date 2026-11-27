package com.ekarthikp.pocketagent

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val models by ModelStore.states.collectAsStateWithLifecycle()
    val status by Agent.status.collectAsStateWithLifecycle()
    val scheduled by Scheduler.items.collectAsStateWithLifecycle()

    var selected by remember { mutableStateOf(Prefs.selectedModel(context)) }
    var useGpu by remember { mutableStateOf(Prefs.useGpu(context)) }
    var controlOn by remember { mutableStateOf(ControlService.isOn) }
    var confirmDownload by remember { mutableStateOf<ModelInfo?>(null) }
    var confirmDelete by remember { mutableStateOf<ModelInfo?>(null) }
    var importProgress by remember { mutableStateOf<Float?>(null) }
    var importMessage by remember { mutableStateOf("") }

    val ramGb = remember { ModelStore.totalRamGb(context) }
    val largeOk = remember { ModelStore.canRunLargeModel(context) }

    // Keep download progress, the loaded-model state and the app-control switch up to date.
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Scheduler.load(context) } }

    LaunchedEffect(Unit) {
        while (true) {
            withContext(Dispatchers.IO) { ModelStore.refresh(context) }
            Agent.refreshStatus()
            controlOn = ControlService.isOn
            selected = Prefs.selectedModel(context)
            delay(1000)
        }
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            importProgress = 0f
            importMessage = ""
            scope.launch {
                try {
                    val name = ModelStore.importFrom(context, uri) { p -> importProgress = p }
                    importMessage = "Imported $name."
                } catch (e: Exception) {
                    importMessage = "Import failed: " + (e.message ?: e.javaClass.simpleName)
                }
                importProgress = null
                withContext(Dispatchers.IO) { ModelStore.refresh(context) }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.titleLarge)

        // ---- Scheduled messages ----
        if (scheduled.isNotEmpty()) {
            Section("Scheduled messages") {
                Text(
                    "A message goes out at its time if the phone is unlocked. If the phone is locked with a PIN or fingerprint, it goes out the moment you next unlock it. Tip: with Samsung's Extend Unlock set to keep the phone unlocked at home, the app can wake the phone, send on time and lock it again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                for (m in scheduled.sortedByDescending { it.at }) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                "To " + m.contact + " in " + m.app + " - " + Scheduler.formatTime(m.at),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text("\"" + m.message + "\"", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                when (m.status) {
                                    Scheduler.PENDING -> if (m.at <= System.currentTimeMillis()) "Due. Waiting for the phone to be unlocked." else "Waiting for its time."
                                    Scheduler.SENDING -> "Sending now."
                                    Scheduler.SENT -> "Sent. " + m.note
                                    Scheduler.MISSED -> "Skipped. " + m.note
                                    else -> "Not sent. " + m.note
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (m.status == Scheduler.FAILED || m.status == Scheduler.MISSED) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (m.status == Scheduler.PENDING) {
                                    OutlinedButton(onClick = { Scheduler.sendNow(context, m.id) }) { Text("Send now") }
                                    TextButton(onClick = { Scheduler.remove(context, m.id) }) { Text("Cancel") }
                                } else if (m.status != Scheduler.SENDING) {
                                    TextButton(onClick = { Scheduler.remove(context, m.id) }) { Text("Clear") }
                                }
                            }
                        }
                    }
                }
            }
        }

        // ---- Model ----
        Section("Model") {
            Text(
                "The assistant's brain is a model file stored on this phone. Nothing you type leaves the phone. This phone has about ${"%.0f".format(ramGb)} GB of memory.",
                style = MaterialTheme.typography.bodyMedium,
            )
            for (state in models) {
                val info = state.info
                val isSelected = state.ready && info.fileName == selected
                Spacer(Modifier.height(4.dp))
                Surface(
                    color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            if (isSelected) info.title + " (in use)" else info.title,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(info.note, style = MaterialTheme.typography.bodySmall)
                        if (info.fileName == "gemma-4-E4B-it.litertlm" && !largeOk) {
                            Text(
                                "This phone has less memory than this model wants, so Android may close the app while it loads. The E2B model is the safer choice here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (state.downloading) {
                            Spacer(Modifier.height(8.dp))
                            if (state.progress >= 0f) {
                                LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                        if (state.status.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(state.status, style = MaterialTheme.typography.bodySmall)
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            when {
                                state.downloading -> OutlinedButton(onClick = {
                                    ModelStore.cancelDownload(context, info)
                                }) { Text("Cancel download") }

                                state.ready -> {
                                    if (!isSelected) {
                                        Button(
                                            enabled = !status.busy,
                                            onClick = {
                                                Prefs.setSelectedModel(context, info.fileName)
                                                selected = info.fileName
                                                Agent.unload()
                                            },
                                        ) { Text("Use this") }
                                    }
                                    OutlinedButton(
                                        enabled = !status.busy,
                                        onClick = { confirmDelete = info },
                                    ) { Text("Delete") }
                                }

                                info.url != null -> Button(onClick = { confirmDownload = info }) { Text("Download") }

                                else -> {}
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            Text(
                when (status.engine) {
                    EngineState.NO_MODEL -> "No model is on the phone yet."
                    EngineState.NOT_LOADED -> "Not loaded. It loads when you send your first message."
                    EngineState.LOADING -> "Loading. The first load can take a minute."
                    EngineState.READY -> "Loaded and ready, running on the " +
                        (if (status.backend == "GPU") "graphics chip." else "processor.")
                    EngineState.ERROR -> "Could not load: " + status.error
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (status.engine == EngineState.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (status.engine == EngineState.NOT_LOADED || status.engine == EngineState.ERROR) {
                    OutlinedButton(onClick = { Agent.preload() }, enabled = !status.busy) { Text("Load now") }
                }
                if (status.engine == EngineState.READY) {
                    OutlinedButton(onClick = { Agent.unload() }, enabled = !status.busy) { Text("Free memory") }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Use the graphics chip", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Faster replies. Turn off if the model fails to load or the app closes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = useGpu,
                    enabled = !status.busy && status.engine != EngineState.LOADING,
                    onCheckedChange = {
                        useGpu = it
                        Prefs.setUseGpu(context, it)
                        Agent.unload()
                    },
                )
            }

            OutlinedButton(
                enabled = importProgress == null,
                onClick = { importer.launch(arrayOf("*/*")) },
            ) { Text("Import a .litertlm file") }
            val progress = importProgress
            if (progress != null) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                Text("Copying the file...", style = MaterialTheme.typography.bodySmall)
            }
            if (importMessage.isNotEmpty()) {
                Text(importMessage, style = MaterialTheme.typography.bodySmall)
            }
        }

        // ---- Control other apps ----
        Section("Control other apps") {
            Text(
                if (controlOn) "On. The assistant can read the screen and tap, type and scroll in other apps while it works on a task you gave it."
                else "Off. Turn this on to let the assistant open other apps and operate them for you.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "It never types into password fields and cannot press system permission or install prompts. A notification with a Stop button stays up while it works. It is a small model and can tap the wrong thing, so watch it on anything that matters.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    try {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (_: Exception) {
                    }
                }) { Text(if (controlOn) "Accessibility settings" else "Turn on") }
                OutlinedButton(onClick = {
                    try {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (_: Exception) {
                    }
                }) { Text("App info") }
            }
            Text(
                "If app control keeps switching itself off: Samsung does that when it puts the app to sleep. Tap App info, then Battery, and choose Unrestricted.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!controlOn) {
                Text(
                    "How: tap Turn on, then Installed apps, then Pocket Agent app control, and switch it on. If Android says the setting is restricted, tap App info here, open the three-dot menu at the top right, choose Allow restricted settings, then try again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // ---- About ----
        Section("What it can do") {
            Text(
                "Code: writes files into its workspace (see the Files tab), runs JavaScript and shell scripts, and previews web pages. Python cannot run on the phone.\n\n" +
                    "Phone: alarms, timers, calendar events, flashlight, opening apps and web pages, reading a web page.\n\n" +
                    "Other apps: with app control on, it can send a message for you now or at a time you set (WhatsApp and similar apps), and open an app and tap, type and scroll in it.\n\n" +
                    "Limits: it is a small on-device model, far less capable than cloud assistants. It works best on short, clear tasks, and stops after 16 steps per request.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Spacer(Modifier.height(8.dp))
    }

    val toDownload = confirmDownload
    if (toDownload != null) {
        AlertDialog(
            onDismissRequest = { confirmDownload = null },
            title = { Text("Download " + toDownload.title + "?") },
            text = {
                Text("This downloads about ${"%.1f".format(toDownload.sizeBytes / 1e9)} GB from Hugging Face. Use Wi-Fi if you can. It keeps going if you leave the app.")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDownload = null
                    ModelStore.startDownload(context, toDownload)
                }) { Text("Download") }
            },
            dismissButton = { TextButton(onClick = { confirmDownload = null }) { Text("Cancel") } },
        )
    }

    val toDelete = confirmDelete
    if (toDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete " + toDelete.title + "?") },
            text = { Text("The model file is removed from the phone. You can download it again later.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    if (toDelete.fileName == Prefs.selectedModel(context)) Agent.unload()
                    scope.launch {
                        // Give the unload a moment so the file is not in use.
                        delay(600)
                        withContext(Dispatchers.IO) {
                            ModelStore.delete(context, toDelete.fileName)
                            ModelStore.refresh(context)
                        }
                        Agent.refreshStatus()
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}
