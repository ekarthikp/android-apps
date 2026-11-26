@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private const val SHIZUKU_PKG = "moe.shizuku.privileged.api"

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) {
        Column(Modifier.padding(vertical = 4.dp)) { content() }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun Para(text: String) {
    Text(
        text, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

@Composable
private fun StatusLine(label: String, ok: Boolean, okText: String = "Yes", noText: String = "No") {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(8.dp).clip(CircleShape)
                .background(if (ok) LocalExtra.current.accent else MaterialTheme.colorScheme.outline),
        )
        Spacer(Modifier.width(10.dp))
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(if (ok) okText else noText, fontSize = 13.sp, color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun versionName(ctx: Context): String = try {
    val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
    val code = if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else {
        @Suppress("DEPRECATION")
        pi.versionCode.toLong()
    }
    (pi.versionName ?: "?") + " ($code)"
} catch (t: PackageManager.NameNotFoundException) { "?" } catch (t: Throwable) { "?" }

private fun gemmaLabel(s: GemmaState): String = when (s.status) {
    GemmaStatus.NO_MODEL -> "No model chosen"
    GemmaStatus.IDLE -> "Model chosen: " + nameOf(s.modelPath)
    GemmaStatus.LOADING -> "Loading the model..."
    GemmaStatus.READY -> "Ready: " + nameOf(s.modelPath)
    GemmaStatus.GENERATING -> "Working..."
    GemmaStatus.ERROR -> "Problem: " + s.message.ifEmpty { "the model could not be loaded" }
}

@Composable
fun SettingsScreen(onBack: () -> Unit, onOpenAi: () -> Unit) {
    val ctx = LocalContext.current
    val s = Store.settings
    val access by Access.state.collectAsStateWithLifecycle()
    val gemma by Gemma.state.collectAsStateWithLifecycle()
    val version = remember { versionName(ctx) }

    LaunchedEffect(Unit) { Access.refresh(ctx) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { Access.refresh(ctx) }

    Scaffold(topBar = { UnicornTopBar("Settings", onBack) }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp),
        ) {
            // ---------------- Appearance
            SectionTitle("Appearance")
            SettingsCard {
                Text("Theme", fontSize = 15.sp, modifier = Modifier.padding(start = 16.dp, top = 10.dp))
                FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (m in ThemeMode.entries) {
                        FilterChip(selected = s.theme == m, onClick = { Store.update { it.copy(theme = m) } }, label = { Text(m.label) })
                    }
                }
                Text("Accent colour", fontSize = 15.sp, modifier = Modifier.padding(start = 16.dp, top = 6.dp))
                FlowRow(
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Accents.forEachIndexed { i, c ->
                        val sel = s.accent == i
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                Modifier.size(36.dp).clip(CircleShape).background(c)
                                    .border(if (sel) 3.dp else 0.dp, if (sel) MaterialTheme.colorScheme.onSurface else Color.Transparent, CircleShape)
                                    .clickable { Store.update { it.copy(accent = i) } },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (sel) Icon(Icons.Default.Check, contentDescription = "Selected", tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                            Text(AccentNames.getOrElse(i) { "" }, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            SettingsCard {
                SwitchRow("Colourful icons", "A different colour for each file type. Off keeps the app plain grey with one accent.", s.colorful) { v -> Store.update { it.copy(colorful = v) } }
            }

            // ---------------- Browsing
            SectionTitle("Browsing")
            SettingsCard {
                SwitchRow("Show hidden files", "Files and folders whose name starts with a dot", s.showHidden) { v -> Store.update { it.copy(showHidden = v) } }
                SwitchRow("Thumbnails", "Previews for photos, videos, music and apps", s.thumbs) { v -> Store.update { it.copy(thumbs = v) } }
                SwitchRow("Folders first", "List folders before files", s.foldersFirst) { v -> Store.update { it.copy(foldersFirst = v) } }
                SwitchRow("Swipe actions", "Swipe right to share, left to delete", s.swipeActions) { v -> Store.update { it.copy(swipeActions = v) } }
                SwitchRow("Two panes on wide screens", "Side-by-side folders on tablets and in landscape", s.dualPane) { v -> Store.update { it.copy(dualPane = v) } }
            }

            // ---------------- Safety
            SectionTitle("Safety")
            SettingsCard {
                SwitchRow(
                    "Use the recycle bin",
                    "Deleted files stay in the recycle bin for ${Trash.KEEP_DAYS} days, so you can restore them. Turn off to delete right away.",
                    s.useTrash,
                ) { v -> Store.update { it.copy(useTrash = v) } }
            }

            // ---------------- Access to app data
            SectionTitle("Access to app data")
            SettingsCard {
                Spacer(Modifier.height(6.dp))
                Para("Android hides the Android/data and Android/obb folders, and each app's private folder, from every file manager.")
                Para("This is a rule of the system, not a limit of this app.")
                Para("With Shizuku (no root needed) or with root, this app can show and manage Android/data and Android/obb.")
                Para("Each app's private folder (/data/data) needs root. Shizuku started with wireless debugging runs as the shell user, and Android never lets the shell user read other apps' private folders.")
                FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (m in AccessMode.entries) {
                        FilterChip(selected = access.mode == m, onClick = { Access.setMode(ctx, m) }, label = { Text(m.label) })
                    }
                }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when {
                            access.busy -> "Checking..."
                            access.ready -> "Active: protected folders are visible"
                            access.mode == AccessMode.NONE -> "Off"
                            else -> "Not active yet"
                        },
                        fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f),
                        color = if (access.ready) LocalExtra.current.accent else MaterialTheme.colorScheme.onSurface,
                    )
                    if (access.busy) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    else TextButton(onClick = { Access.refresh(ctx) }) { Text("Check again") }
                }
                StatusLine("Shizuku installed", access.shizukuInstalled)
                StatusLine("Shizuku running", access.shizukuRunning)
                StatusLine("Shizuku permission granted", access.shizukuGranted)
                if (access.mode == AccessMode.SHIZUKU) {
                    StatusLine("Fast file helper running", access.helper == HelperStatus.CONNECTED)
                    val uidText = when (access.privUid) {
                        0 -> "Shizuku runs as root (uid 0)."
                        2000 -> "Shizuku runs as the shell user (uid 2000)."
                        else -> ""
                    }
                    if (uidText.isNotEmpty()) Para(uidText)
                    if (access.helper == HelperStatus.FAILED) {
                        Para("The fast helper did not start (" + access.helperError + "). The app uses the slower shell instead; everything still works.")
                    }
                    SwitchRow("Use the fast file helper", null, s.fastHelper) { v ->
                        Store.update { it.copy(fastHelper = v) }
                        Access.refresh(ctx)
                    }
                }
                StatusLine("su found", access.suPresent)
                StatusLine("Root granted", access.rootOk)
                Spacer(Modifier.height(8.dp))
                Text("How to use Shizuku", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 16.dp))
                Para("1. Install the Shizuku app.")
                Para("2. Open it and start it with wireless debugging (follow its steps; no computer or root needed).")
                Para("3. Come back here and pick Shizuku, then allow access when asked.")
                if (access.shizukuInstalled) {
                    OutlinedButton(
                        onClick = { if (!Opener.launch(ctx, SHIZUKU_PKG)) toast(ctx, "Could not open Shizuku") },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    ) { Text("Open Shizuku") }
                } else {
                    Para("Shizuku is not installed.")
                }
                if (access.mode == AccessMode.SHIZUKU && access.shizukuRunning && !access.shizukuGranted) {
                    OutlinedButton(
                        onClick = { Access.setMode(ctx, AccessMode.SHIZUKU) },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                    ) { Text("Ask Shizuku for permission") }
                }
                if (access.mode == AccessMode.ROOT && !access.rootOk && !access.busy) {
                    OutlinedButton(
                        onClick = { Access.setMode(ctx, AccessMode.ROOT) },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                    ) { Text("Ask for root again") }
                }
                Spacer(Modifier.height(8.dp))
            }

            // ---------------- On-device AI
            SectionTitle("On-device AI")
            SettingsCard {
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = onOpenAi).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Ic.Sparkle, contentDescription = null, tint = LocalExtra.current.accent)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Gemma", fontSize = 15.sp)
                        Text(gemmaLabel(gemma), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Open")
                }
            }

            // ---------------- Privacy
            SectionTitle("Privacy")
            SettingsCard {
                Spacer(Modifier.height(6.dp))
                Para("This app has no internet permission, no ads and no analytics. Nothing you do here leaves your phone.")
                Text("Permissions it holds", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                PermLine("All files access", "To browse, copy, move and delete your files.")
                PermLine("See installed apps", "To list apps in the app manager and show app folders.")
                PermLine("Install and uninstall packages", "So the app manager can install APKs and remove apps when you ask.")
                PermLine("Usage access", "To show how much space each app uses.")
                PermLine("Biometrics", "To unlock the vault with your fingerprint or face.")
                Spacer(Modifier.height(8.dp))
            }

            // ---------------- About
            SectionTitle("About")
            SettingsCard {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Unicorn Explorer", fontSize = 15.sp)
                        Text("Offline file manager", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("Version $version", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun PermLine(name: String, why: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(name, fontSize = 14.sp)
        Text(why, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
