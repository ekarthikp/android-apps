package com.karthik.unicorn

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SHIZUKU_PKG = "moe.shizuku.privileged.api"

internal fun versionName(ctx: Context): String = try {
    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
} catch (t: PackageManager.NameNotFoundException) { "?" } catch (t: Throwable) { "?" }

private fun gemmaLabel(s: GemmaState): String = when (s.status) {
    GemmaStatus.NO_MODEL -> "No model chosen yet"
    GemmaStatus.IDLE -> "Uses " + nameOf(s.modelPath)
    GemmaStatus.LOADING -> "Loading the model…"
    GemmaStatus.READY -> "Ready: " + nameOf(s.modelPath)
    GemmaStatus.GENERATING -> "Working…"
    GemmaStatus.ERROR -> "Problem: " + s.message.ifEmpty { "the model could not be loaded" }
}

@Composable
fun SettingsScreen(vm: ExplorerViewModel, onBack: () -> Unit) {
    val look = LocalLook.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = Store.settings
    val p = look.prefs
    val gemma by Gemma.state.collectAsStateWithLifecycle()
    val version = remember { versionName(ctx) }
    var swipe: Boolean? by remember { mutableStateOf<Boolean?>(null) }
    var why: Boolean by remember { mutableStateOf(false) }
    var forget: Boolean by remember { mutableStateOf(false) }
    var kept: String? by remember { mutableStateOf<String?>(null) }

    Scaffold(containerColor = look.bg, topBar = { UnicornTopBar("Settings", onBack) }) { pad ->
        Column(Modifier.fillMaxSize().below(pad).verticalScroll(rememberScrollState()).padding(endRoom(pad))) {
            Group {
                SettingRow("Theme Studio", "Now: " + LookStore.nameOf(p.palette), Ic.Palette, onClick = { vm.go(Dest.Studio) }) {
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        for (c in listOf(look.accent, look.second, look.folder)) Box(Modifier.size(18.dp).clip(CircleShape).background(c))
                    }
                }
            }

            SectionTitle("Browsing")
            Group {
                ToggleRow("Previews", "Photos, videos, first pages, book and album covers", s.thumbs, Ic.Image) { v: Boolean -> Store.update { it.copy(thumbs = v) } }
                ToggleRow("Count what's in folders", null, p.folderCounts, Ic.Hash) { v: Boolean -> LookStore.update { it.copy(folderCounts = v) } }
                ToggleRow("Folders first", null, s.foldersFirst, Ic.Folder) { v: Boolean -> Store.update { it.copy(foldersFirst = v) } }
                ToggleRow("Hidden files", "Names that start with a dot", s.showHidden, Ic.Eye) { v: Boolean -> Store.update { it.copy(showHidden = v) } }
                ToggleRow("Two folders side by side", "On tablets, foldables and in landscape", s.dualPane, Ic.Columns) { v: Boolean -> Store.update { it.copy(dualPane = v) } }
                SettingRow("Swipe a file right", p.swipeRight.label, swipeIcon(p.swipeRight), onClick = { swipe = true })
                SettingRow("Swipe a file left", if (p.swipeLeft == SwipeAct.DELETE && s.useTrash) "Move to the bin" else p.swipeLeft.label, swipeIcon(p.swipeLeft), onClick = { swipe = false })
            }

            SectionTitle("Safety")
            Group {
                ToggleRow("Bin", "Deleted files wait ${Trash.KEEP_DAYS} days before they go for good", s.useTrash, Ic.Restore) { v: Boolean -> Store.update { it.copy(useTrash = v) } }
                ToggleRow("Check moves", "When files move to another drive, each copy is read back and compared before the original is removed", p.verify, Ic.Verified) { v: Boolean -> LookStore.update { it.copy(verify = v) } }
            }

            SectionTitle("Privacy")
            Group {
                SettingRow("Unicorn can't go online", "It has no internet permission, no ads and no analytics", Ic.WifiOff)
                SettingRow("What it's allowed to do", "Each permission, and what it's for", Ic.Policy, onClick = { why = true })
                SettingRow("Clear recent files and searches", "Also clears the undo history", Ic.Backspace, onClick = { forget = true })
            }

            SectionTitle("Changing phones")
            Group {
                SettingRow("Save my setup", "Colours, tags, places and folder looks in one small file", Ic.Save, onClick = {
                    scope.launch {
                        val f: String? = withContext(Dispatchers.IO) { Setup.save(ctx) }
                        if (f == null) vm.say("Couldn't save it. Is the storage full?") else kept = f
                    }
                })
                SettingRow("Bring a setup back", "From a file you saved here or on another phone", Ic.Inbox, onClick = { vm.lookForSetup() })
            }

            SectionTitle("Private AI")
            Group { SettingRow("Gemma", gemmaLabel(gemma), Ic.Brain, onClick = { vm.go(Dest.Ai(null)) }) }

            SectionTitle("Experts")
            Group {
                ToggleRow("Power tools", "Terminal, bytes view, app data and the device root", p.power, Ic.Wrench) { v: Boolean -> LookStore.update { it.copy(power = v) } }
            }
            AnimatedVisibility(p.power) { AccessPanel() }

            SectionTitle("About")
            Group {
                SettingRow("Unicorn Explorer", "Version $version", Ic.Info)
                if (ctx.getString(R.string.support_email).isNotBlank()) SettingRow("Write to us", "Something broken, missing or lovely", Ic.Chat, onClick = {
                    if (!Opener.write(ctx, "Unicorn $version", "\n\n\nUnicorn $version, Android ${android.os.Build.VERSION.RELEASE}, ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")) toast(ctx, "No app here can send it")
                })
                SettingRow("Licences", "The fonts and libraries inside", Ic.License, onClick = { vm.go(Dest.Licences) })
            }
        }
    }

    val right = swipe
    if (right != null) USheet({ swipe = null }, if (right) "Swipe a file right to…" else "Swipe a file left to…") {
        val now = if (right) p.swipeRight else p.swipeLeft
        for (a in SwipeAct.entries) {
            SheetRow(swipeIcon(a), if (a == SwipeAct.DELETE && s.useTrash) "Move to the bin" else if (a == SwipeAct.STAR) "Add a folder to Places" else a.label, trailing = { if (now == a) Icon(Ic.Check, contentDescription = "Current", tint = look.accent) }) {
                LookStore.update { if (right) it.copy(swipeRight = a) else it.copy(swipeLeft = a) }
                swipe = null
            }
        }
    }
    if (why) USheet({ why = false }, "What it's allowed to do") {
        SettingRow("All files access", "To show, copy, move and delete your files. This is the app's whole job.", Ic.Folder)
        SettingRow("See installed apps", "To list your apps with their sizes, and say which app saved a file.", Ic.Apps)
        SettingRow("Install and uninstall", "To open app files and remove apps when you ask. Android always asks you too.", Ic.Android)
        SettingRow("Usage access", "Only if you turn it on in Android: shows how much room each app takes.", Ic.Chart)
        SettingRow("Notifications", "Progress of long copies and music controls.", Ic.Info)
        SettingRow("Fingerprint", "To unlock the vault. Android does the checking; Unicorn only hears yes or no.", Ic.Fingerprint)
        Text("The internet is not on this list. Without it, nothing can be sent anywhere.", style = look.small, modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
    }
    val file = kept
    if (file != null) SetupSavedSheet(
        file, onShare = { if (!Opener.share(ctx, listOf(file))) toast(ctx, "No app here can send it") },
        onShow = { kept = null; vm.browsePath(parentOf(file)); vm.reveal(vm.current, file) }, onDismiss = { kept = null },
    )
    if (forget) ConfirmDialog(
        "Clear recent files and searches?", "The lists on the home and search screens are emptied. Things done before now can't be undone from History any more. Your files are not touched.", "Clear",
        onConfirm = { forget = false; Recents.clearAll(); scope.launch(Dispatchers.IO) { HistoryLog.clear(ctx) }; vm.say("Cleared") }, onDismiss = { forget = false },
    )
}

/** Shizuku and root: how to see Android/data, and what is still missing. */
@Composable
private fun AccessPanel() {
    val look = LocalLook.current
    val ctx = LocalContext.current
    val access by Access.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { Access.refresh(ctx) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { Access.refresh(ctx) }
    Column {
        SectionTitle("Access to app data")
        Group {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("Android keeps Android/data closed to every file manager. Shizuku opens it without root. Root also opens each app's private folder.", style = look.small)
                Spacer(Modifier.height(12.dp))
                Segmented(AccessMode.entries.map { it.label }, access.mode.ordinal) { i: Int -> Access.setMode(ctx, AccessMode.entries[i]) }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when { access.busy -> "Checking…"; access.ready -> "Working: protected folders are open"; access.mode == AccessMode.NONE -> "Off"; else -> "Not working yet" },
                        style = look.label.copy(color = if (access.ready) look.good else look.ink), modifier = Modifier.weight(1f),
                    )
                    if (!access.busy && access.mode != AccessMode.NONE) Btn("Check again", kind = BtnKind.QUIET, small = true) { Access.refresh(ctx) }
                }
                if (access.mode == AccessMode.SHIZUKU) {
                    Status("Shizuku installed", access.shizukuInstalled)
                    Status("Shizuku running", access.shizukuRunning)
                    Status("Unicorn allowed in Shizuku", access.shizukuGranted)
                    Status("Fast file helper", access.helper == HelperStatus.CONNECTED)
                    if (access.helper == HelperStatus.FAILED) Text("The fast helper did not start (" + access.helperError + "). The slower way is used instead; everything still works.", style = look.small)
                    if (access.privUid == 2000) Text("Shizuku runs without root here, so apps' private folders (/data/data) stay closed. That is Android's rule.", style = look.small, modifier = Modifier.padding(top = 4.dp))
                    Spacer(Modifier.height(10.dp))
                    when {
                        !access.shizukuInstalled -> Text("Install the Shizuku app first, start it with wireless debugging (it walks you through it), then come back.", style = look.small)
                        !access.shizukuRunning -> Btn("Open Shizuku", kind = BtnKind.SOFT, small = true) { if (!Opener.launch(ctx, SHIZUKU_PKG)) toast(ctx, "Could not open Shizuku") }
                        !access.shizukuGranted -> Btn("Ask Shizuku", kind = BtnKind.SOFT, small = true) { Access.setMode(ctx, AccessMode.SHIZUKU) }
                    }
                }
                if (access.mode == AccessMode.ROOT) {
                    Status("Root found", access.suPresent)
                    Status("Root allowed", access.rootOk)
                    if (!access.rootOk && !access.busy) { Spacer(Modifier.height(8.dp)); Btn("Ask again", kind = BtnKind.SOFT, small = true) { Access.setMode(ctx, AccessMode.ROOT) } }
                }
            }
            if (access.mode == AccessMode.SHIZUKU) ToggleRow("Fast file helper", "Turn off if copies in Android/data misbehave", Store.settings.fastHelper) { v: Boolean ->
                Store.update { it.copy(fastHelper = v) }
                Access.refresh(ctx)
            }
        }
    }
}

@Composable
private fun Status(label: String, ok: Boolean) {
    val look = LocalLook.current
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (ok) Ic.CheckCircle else Ic.Circle, contentDescription = if (ok) "Yes" else "No", tint = if (ok) look.good else look.mute, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(label, style = look.small.copy(color = look.ink))
    }
}
