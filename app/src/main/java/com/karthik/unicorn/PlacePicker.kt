package com.karthik.unicorn

// check:allow ColumnScope

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** A place's name as people know it: the drive's label for its top folder, else the folder's name. */
internal fun placeLabel(path: String, volumes: List<Volume>): String = volumes.firstOrNull { it.path == path }?.label ?: nameOf(path)

internal fun driveIcon(v: Volume) = if (!v.removable) Ic.Phone else if (v.usb) Ic.Usb else Ic.SdCard

/**
 * Picks a folder: the ones used lately as chips, then a small browser that lists folders only.
 * `dir` is the folder that is open; `reload` changes when its content did.
 */
@Composable
internal fun FolderBrowse(dir: String, setDir: (String) -> Unit, volumes: List<Volume>, modifier: Modifier = Modifier, reload: Int = 0, avoid: Set<String> = emptySet()) {
    val look = LocalLook.current
    val hidden = Store.settings.showHidden
    val root = Fs.primaryRoot()
    val picks = Recents.targets
    val favs = Store.bookmarks
    val quick: List<String> by produceState<List<String>>(emptyList(), picks, favs) {
        value = withContext(Dispatchers.IO) {
            (picks.take(4) + favs + listOf("Download", "Documents", "Pictures").map { joinPath(root, it) }).distinct().filter { File(it).isDirectory }.take(9)
        }
    }
    val list: Listing? by produceState<Listing?>(null, dir, reload, hidden) {
        value = null
        value = withContext(Dispatchers.IO) {
            val l = try { Fs.list(dir) } catch (t: Throwable) { Listing(dir, emptyList(), error = t.message) }
            l.copy(items = l.items.filter { it.isDir && (hidden || !it.isHidden) }.sortedWith(Comparator { a, b -> naturalCompare(a.name, b.name) }))
        }
    }
    val drive = volumes.filter { dir == it.path || dir.startsWith(it.path + "/") }.maxByOrNull { it.path.length }
    val top = dir == "/" || dir == (drive?.path ?: root)
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (volumes.size > 1) for (v in volumes) Chip(v.label, dir == v.path, icon = driveIcon(v)) { setDir(v.path) }
            for (p in quick) Chip(nameOf(p), dir == p, icon = if (p in picks) Ic.History else if (p in favs) Ic.StarFill else null) { setDir(p) }
        }
        Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 8.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(enabled = !top, onClick = { setDir(parentOf(dir)) }) { Icon(Ic.Up, contentDescription = "Up one folder", tint = if (top) look.line else look.ink) }
            Text(placeLabel(dir, volumes), style = look.heading, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
            if (drive != null) Text(formatSize(drive.free) + " free", style = look.figures)
        }
        HorizontalDivider(color = look.line)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val l = list
            when {
                l == null -> {}
                l.error != null && l.items.isEmpty() -> EmptyState(Ic.Warning, "Can't open this folder", l.error)
                l.items.isEmpty() -> EmptyState(Ic.FolderOpen, "No folders in here")
                else -> LazyColumn(Modifier.fillMaxWidth()) {
                    items(l.items, key = { f: FileItem -> f.path }) { f: FileItem ->
                        val no = f.path in avoid
                        Row(
                            Modifier.fillMaxWidth().press(shrink = 0.985f, enabled = !no) { setDir(f.path) }.heightIn(min = 56.dp).padding(horizontal = 18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FolderIcon(f.path, 38.dp)
                            Spacer(Modifier.width(14.dp))
                            Text(f.name, style = look.name.copy(color = if (no) look.mute else look.ink), maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
                            Icon(Ic.ChevronRight, contentDescription = null, tint = look.mute, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }
}

/** Copy to... / Move to...: pick a folder, make one if needed, and go. */
@Composable
internal fun FolderPickSheet(
    title: String, action: String, volumes: List<Volume>, start: String, avoid: Set<String>, blocked: (String) -> String? = { null },
    onPick: (String) -> Unit, onDismiss: () -> Unit,
) {
    val look = LocalLook.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var dir: String by remember { mutableStateOf(start) }
    var reload: Int by remember { mutableIntStateOf(0) }
    var naming: Boolean by remember { mutableStateOf(false) }
    USheet(onDismiss, title, scroll = false) {
        Column(Modifier.fillMaxHeight(0.88f)) {
            FolderBrowse(dir, { dir = it }, volumes, Modifier.weight(1f), reload, avoid)
            val why = blocked(dir)
            HorizontalDivider(color = look.line)
            if (why != null) Text(why, style = look.small, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PadButton(Ic.NewFolder, "New folder", size = 52.dp) { naming = true }
                Btn(action + " " + placeLabel(dir, volumes), Modifier.weight(1f), enabled = why == null) { onPick(dir) }
            }
        }
    }
    if (naming) TextInputDialog(
        title = "New folder in " + placeLabel(dir, volumes), label = "Name", confirmLabel = "Create", validate = { t: String -> validateFileName(t, emptySet()) },
        onConfirm = { n: String ->
            naming = false
            scope.launch {
                val made = withContext(Dispatchers.IO) { try { Fs.mkdir(dir, n) } catch (t: Throwable) { null } }
                if (made != null) { dir = made; reload++ } else toast(ctx, "Couldn't create the folder here")
            }
        },
        onDismiss = { naming = false },
    )
}

/** Drives, favourite folders and the folders things were last put in: one tap from anywhere in Files. */
@Composable
internal fun PlacesSheet(vm: ExplorerViewModel, onGo: (String) -> Unit, onPath: () -> Unit, onDismiss: () -> Unit) {
    val look = LocalLook.current
    val root = Fs.primaryRoot()
    val favs = Store.bookmarks
    val recent = Recents.targets.filter { it !in favs }.take(4)
    USheet(onDismiss, "Go to") {
        for (v in vm.volumes) {
            Row(
                Modifier.fillMaxWidth().press(shrink = 0.985f) { onGo(v.path) }.padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(driveIcon(v), contentDescription = null, tint = look.accent, modifier = Modifier.size(25.dp))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(v.label, style = look.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(formatSize(v.free) + " free of " + roundSize(v.total) + if (v.readOnly) ", read-only" else "", style = look.small)
                    Spacer(Modifier.height(6.dp))
                    HornGauge(listOf(HornPart(if (v.total > 0) v.used.toFloat() / v.total else 0f, look.accent)), ridges = 26, height = 14.dp, empty = look.raised)
                }
                if (v.removable) IconButton(onClick = { vm.eject(v); onDismiss() }) { Icon(Ic.Export, contentDescription = "Eject " + v.label, tint = look.mute) } else Spacer(Modifier.width(12.dp))
            }
        }
        for (b in vm.badDrives) SettingRow(b.label, b.why, Ic.Usb)
        if (favs.isNotEmpty()) SectionTitle("Places")
        for (p in favs) PlaceRow(p, vm.volumes) { onGo(p) }
        if (recent.isNotEmpty()) SectionTitle("Used lately")
        for (p in recent) PlaceRow(p, vm.volumes) { onGo(p) }
        SectionTitle("More")
        SheetRow(Ic.GoTo, "Type a path") { onPath() }
        if (look.prefs.power) {
            SheetRow(Ic.Android, "App data", "Android/data") { onGo(joinPath(root, "Android/data")) }
            SheetRow(Ic.Memory, "Device root", "/") { onGo("/") }
        }
    }
}

@Composable
private fun PlaceRow(path: String, volumes: List<Volume>, onClick: () -> Unit) {
    val look = LocalLook.current
    Row(Modifier.fillMaxWidth().press(shrink = 0.985f, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        FolderIcon(path, 38.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(placeLabel(path, volumes), style = look.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(browserShortParent(parentOf(path), volumes.map { it.path }).ifEmpty { placeLabel(parentOf(path), volumes) }, style = look.small, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        }
    }
}
