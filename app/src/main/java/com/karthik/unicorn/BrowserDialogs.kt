@file:OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

// check:allow ColumnScope

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Every dialog or sheet the browser can show. Item lists are captured when the dialog opens. */
sealed class BrowserDialog {
    class Delete(val items: List<FileItem>, val forGood: Boolean = false) : BrowserDialog()
    class Rename(val item: FileItem, val taken: Set<String>) : BrowserDialog()
    class NewFolder(val pane: Pane) : BrowserDialog()
    class NewFile(val pane: Pane) : BrowserDialog()
    class More(val pane: Pane, val items: List<FileItem>) : BrowserDialog()
    class Compress(val pane: Pane, val items: List<FileItem>) : BrowserDialog()
    class Properties(val items: List<FileItem>) : BrowserDialog()
    class Tag(val paths: List<String>) : BrowserDialog()
    class BatchRename(val items: List<FileItem>) : BrowserDialog()
    class QuickLook(val pane: Pane, val item: FileItem, val siblings: List<FileItem>) : BrowserDialog()
    class SaveSearch(val pane: Pane) : BrowserDialog()
    class GoTo(val pane: Pane, val initial: String) : BrowserDialog()
    class Places(val pane: Pane) : BrowserDialog()
    class SendTo(val items: List<FileItem>, val move: Boolean, val start: String) : BrowserDialog()
    class Style(val path: String) : BrowserDialog()
    class OpenAs(val item: FileItem) : BrowserDialog()
    object Sort : BrowserDialog()
}

/** Names already used in the pane's folder (hidden ones included). */
internal fun browserTakenNames(pane: Pane): Set<String> =
    pane.listing?.items?.mapTo(HashSet()) { it.name } ?: emptySet()

/**
 * Names known to be used next to `item` (same parent folder). Search results and library views hold
 * items from many folders, so the whole listing would block names that are free where the item lives.
 * Fs.rename still refuses a real clash.
 */
internal fun browserSiblingNames(pane: Pane, item: FileItem): Set<String> {
    val out = HashSet<String>()
    pane.listing?.items?.forEach { if (it.parent == item.parent) out.add(it.name) }
    return out
}

/**
 * Turns what the user typed or pasted into an absolute, clean path: trims spaces and quotes, accepts
 * file:// links, resolves a relative path against `base`, and removes ".", ".." and doubled slashes.
 * Null when nothing usable was given.
 */
internal fun browserNormalizePath(raw: String, base: String?): String? {
    var t = raw.trim().trim('"', '\'').trim()
    if (t.startsWith("file://")) t = browserPercentDecode(t.removePrefix("file://"))
    if (t.isEmpty()) return null
    if (!t.startsWith("/")) {
        if (base == null) return null
        t = joinPath(base, t)
    }
    val parts = ArrayList<String>()
    for (seg in t.split('/')) {
        when (seg) {
            "", "." -> {}
            ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
            else -> parts.add(seg)
        }
    }
    return "/" + parts.joinToString("/")
}

/** Decodes %XX escapes (UTF-8) and leaves everything else, including '+', as it is. */
private fun browserPercentDecode(s: String): String {
    if (!s.contains('%')) return s
    val out = java.io.ByteArrayOutputStream()
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '%' && i + 2 < s.length) {
            val v = s.substring(i + 1, i + 3).toIntOrNull(16)
            if (v != null) { out.write(v); i += 3; continue }
        }
        val bytes = c.toString().toByteArray(Charsets.UTF_8)
        out.write(bytes, 0, bytes.size)
        i++
    }
    return String(out.toByteArray(), Charsets.UTF_8)
}

/** Error message for a new file or folder name, or null when it is fine. Blank returns null (the dialog disables OK). */
internal fun validateFileName(name: String, taken: Set<String>): String? {
    val n = name.trim()
    if (n.isEmpty()) return null
    if (n.contains('/') || n.contains('\u0000')) return "A name can't contain /"
    if (n == "." || n == "..") return "That name isn't allowed"
    if (n.toByteArray(Charsets.UTF_8).size > 255) return "That name is too long"
    if (taken.any { it.equals(n, ignoreCase = true) }) return "Something with this name is already here"
    return null
}

@Composable
internal fun BrowserDialogHost(vm: ExplorerViewModel, dialog: BrowserDialog?, setDialog: (BrowserDialog?) -> Unit) {
    val d = dialog ?: return
    val close: () -> Unit = { setDialog(null) }
    key(d) {
        when (d) {
            is BrowserDialog.Delete -> DeleteDialog(vm, d.items, d.forGood, close)
            is BrowserDialog.Rename -> {
                val item = d.item
                val others = d.taken - item.name
                TextInputDialog(
                    title = "Rename", initial = item.name, label = "Name", confirmLabel = "Rename", nameOnly = !item.isDir,
                    validate = { t: String -> if (t.trim() == item.name) null else validateFileName(t, others) },
                    onConfirm = { t: String -> close(); vm.rename(item, t) }, onDismiss = close,
                )
            }
            is BrowserDialog.NewFolder -> {
                val taken = browserTakenNames(d.pane)
                TextInputDialog(
                    title = "New folder", label = "Name", confirmLabel = "Create", validate = { t: String -> validateFileName(t, taken) },
                    onConfirm = { t: String -> close(); vm.mkdir(d.pane, t) }, onDismiss = close,
                )
            }
            is BrowserDialog.NewFile -> {
                val taken = browserTakenNames(d.pane)
                TextInputDialog(
                    title = "New text file", initial = freeNoteName(taken), label = "Name", confirmLabel = "Create", nameOnly = true,
                    validate = { t: String -> validateFileName(t, taken) },
                    onConfirm = { t: String -> close(); vm.newFile(d.pane, if (t.contains('.')) t else "$t.txt") }, onDismiss = close,
                )
            }
            is BrowserDialog.More -> MoreSheet(vm, d.pane, d.items, setDialog)
            is BrowserDialog.Compress -> {
                val one = d.items.singleOrNull()
                val initial = if (one != null) {
                    if (one.isDir) one.name else splitName(one.name).first
                } else d.pane.loc.title.ifBlank { "Archive" }
                CompressDialog(initial, onConfirm = { n: String, pw: CharArray? -> close(); vm.compress(d.pane, d.items, n, pw) }, onDismiss = close)
            }
            is BrowserDialog.Properties -> PropertiesDialog(d.items, close)
            is BrowserDialog.Tag -> TagPickerDialog(d.paths, close)
            is BrowserDialog.BatchRename -> BatchRenameDialog(d.items, onDismiss = close, onApply = { pairs: List<Pair<FileItem, String>> -> close(); vm.batchRename(pairs) })
            is BrowserDialog.QuickLook -> QuickLookSheet(d.item, onDismiss = close, onOpen = { close(); browserOpenItem(vm, d.pane, d.item, d.siblings) })
            is BrowserDialog.SaveSearch -> TextInputDialog(
                title = "Keep this search", initial = d.pane.searchQuery?.trim()?.ifEmpty { d.pane.filterKind?.label ?: "" } ?: "", label = "Name", confirmLabel = "Keep",
                validate = { t: String -> if (t.contains('\n')) "One line only" else null },
                onConfirm = { t: String -> close(); vm.saveSearch(d.pane, t) }, onDismiss = close,
            )
            is BrowserDialog.GoTo -> GoToDialog(vm, d.pane, d.initial, close)
            is BrowserDialog.Sort -> ViewSheet(vm.current.loc, close)
            is BrowserDialog.Places -> PlacesSheet(vm, onGo = { p: String -> close(); vm.enterPath(d.pane, p) }, onPath = { setDialog(BrowserDialog.GoTo(d.pane, d.pane.loc.dirPath ?: "")) }, onDismiss = close)
            is BrowserDialog.SendTo -> {
                val froms = d.items.map { it.parent }.distinct()
                FolderPickSheet(
                    title = (if (d.move) "Move " else "Copy ") + (if (d.items.size == 1) "“" + d.items[0].name + "”" else "${d.items.size} items"), action = if (d.move) "Move to" else "Copy to",
                    volumes = vm.volumes, start = Recents.targets.firstOrNull { it !in froms } ?: d.start, avoid = d.items.filter { it.isDir }.mapTo(HashSet()) { it.path },
                    blocked = { p: String -> if (d.move && froms.size == 1 && froms[0] == p) "They are already in this folder" else null },
                    onPick = { p: String -> close(); vm.sendTo(d.items, p, d.move) }, onDismiss = close,
                )
            }
            is BrowserDialog.Style -> FolderStyleSheet(d.path, close)
            is BrowserDialog.OpenAs -> OpenAsSheet(vm, d.item, close)
        }
    }
}

private fun freeNoteName(taken: Set<String>): String {
    var n = 1
    while (true) {
        val name = if (n == 1) "Note.txt" else "Note $n.txt"
        if (taken.none { it.equals(name, ignoreCase = true) }) return name
        n++
    }
}

// ---------------------------------------------------------------- More

/** One of the quick actions at the top of a sheet. */
@Composable
internal fun Tile(label: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    Column(
        modifier.height(76.dp).press(look.control, shrink = 0.95f, role = Role.Button, onClick = onClick).background(look.raised),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = look.ink, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(5.dp))
        Text(label, style = look.small.copy(color = look.ink), maxLines = 1)
    }
}

@Composable
private fun MoreSheet(vm: ExplorerViewModel, pane: Pane, items: List<FileItem>, setDialog: (BrowserDialog?) -> Unit) {
    val look = LocalLook.current
    val close: () -> Unit = { setDialog(null) }
    val one = items.singleOrNull()
    val file = one?.takeIf { !it.isDir }
    val files = items.filter { !it.isDir }
    val other = vm.otherPane(pane)?.takeIf { it.loc is Loc.Dir }
    USheet(close) {
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (one != null) { FileThumb(one, 48.dp); Spacer(Modifier.width(14.dp)) }
            Column(Modifier.weight(1f)) {
                Text(one?.name ?: (countLabel(items.size) + " selected"), style = look.subheading, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val size = files.sumOf { it.size }
                Text(if (one != null) (if (file != null) formatSize(file.size) + ", " else "") + whenLabel(one.modified).replaceFirstChar { it.lowercase() } else formatSize(size), style = look.small)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (one != null) Tile("Rename", Ic.Rename, Modifier.weight(1f)) { setDialog(BrowserDialog.Rename(one, browserSiblingNames(pane, one))) }
            else Tile("Rename all", Ic.Rename, Modifier.weight(1f)) { setDialog(BrowserDialog.BatchRename(items)) }
            Tile("Details", Ic.Info, Modifier.weight(1f)) { setDialog(BrowserDialog.Properties(items)) }
            Tile("Zip", Ic.Archive, Modifier.weight(1f)) { setDialog(BrowserDialog.Compress(pane, items)) }
            Tile("Tag", Ic.Tag, Modifier.weight(1f)) { setDialog(BrowserDialog.Tag(items.map { it.path })) }
        }
        Spacer(Modifier.height(8.dp))
        if (one != null) SheetRow(Ic.Eye, "Quick look") { setDialog(BrowserDialog.QuickLook(pane, one, pane.visible)) }
        if (file != null) {
            SheetRow(Ic.OpenNew, "Open with another app") { close(); vm.openAs(file, "with") }
            SheetRow(Ic.Doc, "Open as…") { setDialog(BrowserDialog.OpenAs(file)) }
        }
        if (file != null && Archives.isArchive(file.name)) {
            SheetRow(Ic.Unzip, "Extract into its own folder") { close(); vm.extract(file, true) }
            SheetRow(Ic.FolderOpen, "Extract here") { close(); vm.extract(file, false) }
        }
        HorizontalDivider(color = look.line, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        SheetRow(Ic.Copy, "Copy to…") { setDialog(BrowserDialog.SendTo(items, false, pane.loc.dirPath ?: Fs.primaryRoot())) }
        SheetRow(Ic.Move, "Move to…") { setDialog(BrowserDialog.SendTo(items, true, pane.loc.dirPath ?: Fs.primaryRoot())) }
        if (other != null) {
            val t = browserLocTitle(vm, other.loc)
            SheetRow(Ic.Columns, "Copy to the other side", t) { vm.sendToOtherPane(pane, move = false); close() }
            SheetRow(Ic.Columns, "Move to the other side", t) { vm.sendToOtherPane(pane, move = true); close() }
        }
        if (one != null && one.parent != pane.loc.dirPath) SheetRow(Ic.FolderOpen, "Show in its folder") { close(); vm.reveal(pane, one.path) }
        if (one != null && one.isDir) {
            val fav = Store.isBookmarked(one.path)
            SheetRow(if (fav) Ic.StarFill else Ic.Star, if (fav) "Remove from Places" else "Add to Places") { close(); Store.toggleBookmark(one.path); vm.clearSelection(pane) }
            SheetRow(Ic.Palette, "Colour and emoji") { setDialog(BrowserDialog.Style(one.path)) }
        }
        HorizontalDivider(color = look.line, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        if (items.any { it.kind == FileKind.IMAGE }) SheetRow(Ic.Share, "Share without the location", "Removes where the photo was taken from the copy that is sent") { close(); vm.share(items, true) }
        if (files.isNotEmpty()) SheetRow(Ic.ShieldLock, "Lock in the vault") { close(); vm.moveToVault(items) }
        if (items.any { !it.isHidden }) SheetRow(Ic.EyeOff, "Hide") { close(); vm.toggleHidden(items.filter { !it.isHidden }) }
        if (items.any { it.isHidden }) SheetRow(Ic.Eye, "Stop hiding") { close(); vm.toggleHidden(items.filter { it.isHidden }) }
        if (file != null) SheetRow(Ic.Brain, "Ask the private AI about it") { close(); vm.openAs(file, "ai") }
        SheetRow(Ic.DeleteForever, "Delete for good", "Skips the bin", danger = true) { setDialog(BrowserDialog.Delete(items, forGood = true)) }
    }
}

@Composable
private fun OpenAsSheet(vm: ExplorerViewModel, item: FileItem, close: () -> Unit) {
    USheet(close, "Open as") {
        SheetRow(Ic.EditNote, "Text", "In the text editor") { close(); vm.openAs(item, "text") }
        SheetRow(Ic.Web, "Web page") { close(); vm.openAs(item, "web") }
        SheetRow(Ic.Hex, "Bytes", "In the hex editor") { close(); vm.openAs(item, "hex") }
    }
}

// ---------------------------------------------------------------- a folder's own colour and emoji

private val FolderColors: List<Int> = listOf(
    0xFFE5484D, 0xFFF76B15, 0xFFFFB224, 0xFFB5C02E, 0xFF46A758, 0xFF12A594, 0xFF0EA5C6, 0xFF3E7BFA, 0xFF6E56CF, 0xFFAB4ABA, 0xFFE93D82, 0xFF8D7B6A, 0xFF7B8794,
).map { it.toInt() }

private val FolderEmoji = listOf(
    "📚", "💼", "🎓", "🏠", "✈️", "🎵", "🎮", "🍳", "💪", "💰", "🧾", "❤️", "👶", "🐶", "🌱", "🎨", "📷", "🎬", "🔧", "💡", "🔬", "⚽", "🚗", "🛒", "🎁", "⭐", "🔥", "🌙", "☕", "🦄",
)

@Composable
private fun FolderStyleSheet(path: String, close: () -> Unit) {
    val look = LocalLook.current
    val style = LookStore.folders[path] ?: FolderStyle()
    var own: String by remember { mutableStateOf(if (style.emoji.isNotEmpty() && style.emoji !in FolderEmoji) style.emoji else "") }
    USheet(close) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            FolderIcon(path, 84.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(nameOf(path), style = look.heading, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("Shown everywhere in Unicorn", style = look.small)
            }
        }
        SectionTitle("Colour")
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (c in listOf(0) + FolderColors) {
                val on = style.color == c
                Box(
                    Modifier.size(48.dp).press(CircleShape, shrink = 0.9f, role = Role.Button) { LookStore.setFolder(path, style.copy(color = c)) }
                        .semantics { contentDescription = if (c == 0) "Theme colour" else ColorMath.hex(c) },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(if (on) 44.dp else 38.dp).press(CircleShape) { LookStore.setFolder(path, style.copy(color = c)) }.background(if (c == 0) look.folder else Color(c)), contentAlignment = Alignment.Center) {
                        if (on) Icon(Ic.Check, contentDescription = "Current", tint = Color(ColorMath.inkOn(if (c == 0) argb(look.folder) else c)), modifier = Modifier.size(20.dp))
                        else if (c == 0) Icon(Ic.AutoBright, contentDescription = null, tint = Color(ColorMath.inkOn(argb(look.folder))), modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
        SectionTitle("Emoji")
        FlowRow(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (e in listOf("") + FolderEmoji) {
                val on = style.emoji == e
                Box(
                    Modifier.size(46.dp).press(look.chip, shrink = 0.88f, role = Role.Button) { own = ""; LookStore.setFolder(path, style.copy(emoji = e)) }.background(if (on) look.accentSoft else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) { if (e.isEmpty()) Icon(Ic.Cancel, contentDescription = "No emoji", tint = look.mute, modifier = Modifier.size(24.dp)) else Text(e, fontSize = 24.sp) }
            }
        }
        Field(
            own, { t: String -> val v = t.take(8); own = v; if (v.isNotBlank()) LookStore.setFolder(path, style.copy(emoji = v.trim())) }, "Or type your own emoji",
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp), icon = Ic.Emoji, ime = ImeAction.Done, tag = "emoji",
        )
        Btn("Done", Modifier.fillMaxWidth().padding(horizontal = 16.dp), onClick = close)
    }
}

// ---------------------------------------------------------------- Delete

@Composable
private fun DeleteDialog(vm: ExplorerViewModel, items: List<FileItem>, forGood: Boolean, onDismiss: () -> Unit) {
    val trashable: Int? by produceState<Int?>(if (forGood) 0 else null, items) {
        if (!forGood) value = withContext(Dispatchers.IO) { try { vm.trashableCount(items) } catch (t: Throwable) { 0 } }
    }
    val n = items.size
    val what = if (n == 1) "“" + items[0].name + "”" else "$n items"
    val inside = if (items.any { it.isDir }) " Folders go with everything inside them." else ""
    val t = trashable
    val some = t != null && t > 0 && t < n
    val bytes = items.filter { !it.isDir }.sumOf { it.size }
    val size = if (bytes > 0) " (" + formatSize(bytes) + ")" else ""
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (some) "Delete $what?" else "Delete $what for good?") },
        text = {
            Text(
                when {
                    t == null -> "Checking…"
                    some -> "$t can go to the bin. The other ${n - t} are somewhere the bin can't reach, so they'd be deleted for good."
                    forGood -> "This skips the bin and can't be undone$size.$inside"
                    !Store.settings.useTrash -> "The bin is turned off in Settings, so this can't be undone$size.$inside"
                    else -> "The bin can't reach this place, so this can't be undone$size.$inside"
                },
            )
        },
        confirmButton = {
            TextButton(enabled = t != null, onClick = { onDismiss(); vm.delete(items, permanent = !some) }) { Text(if (some) "Delete" else "Delete for good", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Keep") } },
    )
}

// ---------------------------------------------------------------- Compress

@Composable
private fun CompressDialog(initialName: String, onConfirm: (String, CharArray?) -> Unit, onDismiss: () -> Unit) {
    val look = LocalLook.current
    var name: String by remember { mutableStateOf(initialName) }
    var protect: Boolean by remember { mutableStateOf(false) }
    var password: String by remember { mutableStateOf("") }
    val nameError = validateFileName(name, emptySet())
    val ok = name.isNotBlank() && nameError == null && (!protect || password.isNotEmpty())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Make a zip") },
        text = {
            Column {
                OutlinedTextField(
                    value = name, onValueChange = { v: String -> name = v }, singleLine = true, label = { Text("Name") }, suffix = { Text(".zip") },
                    isError = nameError != null, supportingText = if (nameError != null) ({ Text(nameError) }) else null, modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth().clickable { protect = !protect }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = protect, onCheckedChange = null)
                    Spacer(Modifier.width(12.dp))
                    Text("Lock it with a password", style = look.name)
                }
                if (protect) {
                    OutlinedTextField(
                        value = password, onValueChange = { v: String -> password = v }, singleLine = true, label = { Text("Password") },
                        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("AES-256. If you lose the password, nobody can open it, Unicorn included.", style = look.small)
                }
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onConfirm(name.trim(), if (protect) password.toCharArray() else null) }) { Text("Make zip") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---------------------------------------------------------------- Sort and view

/**
 * Applies a view change either to this place only (`here`) or app-wide. An app-wide change also clears
 * this folder's own value for the same setting, so the folder you are looking at follows it at once.
 */
private fun applyView(
    loc: Loc, here: Boolean, own: (FolderViewPref) -> FolderViewPref, global: (AppSettings) -> AppSettings, clear: (FolderViewPref) -> FolderViewPref,
) {
    val dir = loc.viewKey
    if (here && dir != null) {
        Store.setFolderView(dir, own(viewOf(loc) ?: FolderViewPref()))
    } else {
        Store.update(global)
        if (dir != null) {
            val f = Store.folderView(dir)
            if (f != null) Store.setFolderView(dir, clear(f))
        }
    }
}

@Composable
private fun ViewSheet(loc: Loc, onDismiss: () -> Unit) {
    val look = LocalLook.current
    val s = Store.settings
    // Images, Music and so on always keep a view of their own.
    val library = loc is Loc.Cat
    val dir = loc.viewKey
    val own: FolderViewPref? = viewOf(loc)
    var onlyHere: Boolean by remember { mutableStateOf(own != null) }
    val here = (onlyHere || library) && dir != null
    // Show what this folder actually uses: its own value where it has one, else the app-wide one.
    val by = own?.sortBy ?: s.sortBy
    val asc = own?.sortAsc ?: s.sortAsc
    val foldersFirst = own?.foldersFirst ?: s.foldersFirst
    val grid = own?.grid ?: s.grid
    val fixed = loc == Loc.Cat(Category.RECENT) || loc == Loc.Cat(Category.LARGE)
    val (up, downwards) = when (by) {
        SortBy.NAME, SortBy.TYPE -> "A to Z" to "Z to A"
        SortBy.SIZE -> "Smallest first" to "Largest first"
        SortBy.DATE -> "Oldest first" to "Newest first"
    }
    USheet(onDismiss, "Sort and view") {
        Segmented(listOf("List", "Grid"), if (grid) 1 else 0, Modifier.padding(horizontal = 16.dp), icons = listOf(Ic.ListView, Ic.Grid)) { i: Int ->
            applyView(loc, here, { f -> f.copy(grid = i == 1) }, { st -> st.copy(grid = i == 1) }, { f -> f.copy(grid = null) })
        }
        if (grid) {
            Text("Pinch the grid to change the size of the pictures.", style = look.small, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp))
            ToggleRow("Names under photos", null, look.prefs.photoNames) { on: Boolean -> LookStore.update { it.copy(photoNames = on) } }
        }
        Spacer(Modifier.height(16.dp))
        if (!fixed) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((k, icon) in listOf(SortBy.NAME to Ic.SortAz, SortBy.DATE to Ic.Clock, SortBy.SIZE to Ic.Scale, SortBy.TYPE to Ic.File)) {
                    Chip(if (k == SortBy.DATE) "Date" else k.label, by == k, icon = icon) {
                        // Newest and largest are what people look for, so those start at the top.
                        val a = if (by == k) asc else k == SortBy.NAME || k == SortBy.TYPE
                        applyView(loc, here, { f -> f.copy(sortBy = k, sortAsc = a) }, { st -> st.copy(sortBy = k, sortAsc = a) }, { f -> f.copy(sortBy = null, sortAsc = null) })
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Segmented(listOf(up, downwards), if (asc) 0 else 1, Modifier.padding(horizontal = 16.dp)) { i: Int ->
                applyView(loc, here, { f -> f.copy(sortAsc = i == 0) }, { st -> st.copy(sortAsc = i == 0) }, { f -> f.copy(sortAsc = null) })
            }
            Spacer(Modifier.height(8.dp))
            ToggleRow("Folders first", null, foldersFirst) { on: Boolean ->
                applyView(loc, here, { f -> f.copy(foldersFirst = on) }, { st -> st.copy(foldersFirst = on) }, { f -> f.copy(foldersFirst = null) })
            }
            ToggleRow("Headings", "Today, last month, over 1 GB", look.prefs.headings) { on: Boolean -> LookStore.update { it.copy(headings = on) } }
        }
        ToggleRow("Hidden files", null, s.showHidden) { on: Boolean -> Store.update { it.copy(showHidden = on) } }
        if (dir != null && !library) ToggleRow("Remember for this folder only", null, onlyHere) { on: Boolean ->
            onlyHere = on
            if (!on) Store.setFolderView(dir, null)
        }
    }
}

// ---------------------------------------------------------------- Go to path

@Composable
private fun GoToDialog(vm: ExplorerViewModel, pane: Pane, initial: String, onDismiss: () -> Unit) {
    var value: TextFieldValue by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    var error: String? by remember { mutableStateOf<String?>(null) }
    var busy: Boolean by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(60); try { fr.requestFocus() } catch (t: Throwable) { } }
    val go: () -> Unit = go@{
        if (busy) return@go
        val path = browserNormalizePath(value.text, pane.loc.dirPath)
        if (path == null) { error = "Type a full path, starting with /"; return@go }
        busy = true
        error = null
        scope.launch {
            // Fs.itemOf also asks the elevated shell, so protected folders (Android/data with Shizuku) work.
            val item = withContext(Dispatchers.IO) { try { Fs.itemOf(path) } catch (t: Throwable) { null } }
            busy = false
            when {
                item == null -> error = "Nothing found at $path"
                item.isDir -> { vm.enter(pane, Loc.Dir(path)); onDismiss() }
                else -> { vm.reveal(pane, path); onDismiss() }
            }
        }
    }
    val err = error
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Go to path") },
        text = {
            OutlinedTextField(
                value = value, onValueChange = { v: TextFieldValue -> value = v; error = null }, singleLine = true, label = { Text("Path") }, isError = err != null,
                supportingText = { Text(err ?: "A folder, or a file to show in its folder") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { go() }),
                modifier = Modifier.fillMaxWidth().focusRequester(fr),
            )
        },
        confirmButton = { TextButton(enabled = !busy && value.text.isNotBlank(), onClick = go) { Text("Go") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
