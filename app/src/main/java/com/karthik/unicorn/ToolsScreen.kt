package com.karthik.unicorn

import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Everything that is not browsing, in one list. Expert tools show when Power tools is on. */
@Composable
fun ToolsScreen(vm: ExplorerViewModel) {
    val look = LocalLook.current
    val ctx = LocalContext.current
    val root = Fs.primaryRoot()
    val here = vm.current.loc.dirPath ?: root
    val access by Access.state.collectAsStateWithLifecycle()
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = top + 6.dp, bottom = dockRoom())) {
        item(key = "title") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically) { Text("Tools", style = look.screenTitle) }
        }
        item(key = "make") {
            Group {
                SettingRow("Unicorn Text", "Write notes, edit any text or code file", Ic.EditNote, onClick = {
                    try { ctx.startActivity(Intent(ctx, PadActivity::class.java)) } catch (t: Throwable) { toast(ctx, "Could not open Unicorn Text") }
                })
                SettingRow("Theme Studio", "Colours, corners, fonts and icons", Ic.Palette, onClick = { vm.go(Dest.Studio) })
            }
        }
        item(key = "space") {
            SectionTitle("Space")
            Group {
                SettingRow("Tidy up", "Duplicates, junk, old downloads, similar photos", Ic.Broom, onClick = { vm.go(Dest.Cleaner) })
                SettingRow("Swipe to tidy", "Go through photos and files one by one: keep or bin", Ic.Swipe, onClick = { vm.go(Dest.Swipe("photos")) })
                SettingRow("Storage map", "See what takes up room, folder by folder", Ic.Chart, onClick = { vm.go(Dest.Analyzer(root)) })
                SettingRow("Apps", "Sizes, data, backup and uninstall", Ic.Apps, onClick = { vm.go(Dest.Apps) })
            }
        }
        item(key = "safe") {
            SectionTitle("Safe keeping")
            Group {
                SettingRow("Vault", "Files locked with a PIN or fingerprint", Ic.ShieldLock, onClick = { vm.go(Dest.Vault) })
                SettingRow("Bin", "Deleted files, kept for ${Trash.KEEP_DAYS} days", Ic.Restore, onClick = { vm.go(Dest.Trash) })
                SettingRow("History", "Everything Unicorn did, with undo", Ic.History, onClick = { vm.go(Dest.History) })
            }
        }
        item(key = "ai") {
            SectionTitle("Help from AI")
            Group {
                SettingRow("Private AI", "Ask about a file. Gemma runs on this phone", Ic.Brain, onClick = { vm.go(Dest.Ai(null)) })
                SettingRow("Organise with an AI chat", "Send a list of file names, get a plan back, check it, apply it", Ic.Wand, onClick = { vm.go(Dest.Claude(here)) })
            }
        }
        if (look.prefs.power) item(key = "power") {
            SectionTitle("Power tools")
            Group {
                SettingRow("Terminal", "A shell in ${nameOf(here)}", Ic.Terminal, onClick = { vm.go(Dest.Terminal(here)) })
                SettingRow("App data", if (access.ready) "Android/data, through ${access.mode.label}" else "Android/data. Needs Shizuku or root", Ic.Android, onClick = { vm.browsePath(joinPath(root, "Android/data")) })
                SettingRow("Device root", "The whole system, from /", Ic.Memory, onClick = { vm.browsePath("/") })
            }
        } else item(key = "more") {
            Group(Modifier.padding(top = 22.dp)) {
                ToggleRow("Power tools", "Terminal, app data, device root and hex view", false, Ic.Wrench) { LookStore.update { it.copy(power = true) } }
            }
        }
    }
    StatusShade()
    }
}
