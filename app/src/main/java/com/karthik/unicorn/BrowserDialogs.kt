@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Every dialog or sheet the browser can show. Item lists are captured when the dialog opens. */
internal sealed class BrowserDialog {
    class Delete(val items: List<FileItem>) : BrowserDialog()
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
            is BrowserDialog.Delete -> BrowserDeleteDialog(vm, d.items, close)
            is BrowserDialog.Rename -> {
                val item = d.item
                val others = d.taken - item.name
                TextInputDialog(
                    title = "Rename",
                    initial = item.name,
                    label = "Name",
                    confirmLabel = "Rename",
                    validate = { t: String -> if (t.trim() == item.name) null else validateFileName(t, others) },
                    onConfirm = { t: String -> close(); vm.rename(item, t) },
                    onDismiss = close,
                )
            }
            is BrowserDialog.NewFolder -> {
                val taken = browserTakenNames(d.pane)
                TextInputDialog(
                    title = "New folder",
                    label = "Name",
                    confirmLabel = "Create",
                    validate = { t: String -> validateFileName(t, taken) },
                    onConfirm = { t: String -> close(); vm.mkdir(d.pane, t) },
                    onDismiss = close,
                )
            }
            is BrowserDialog.NewFile -> {
                val taken = browserTakenNames(d.pane)
                TextInputDialog(
                    title = "New file",
                    label = "Name",
                    confirmLabel = "Create",
                    validate = { t: String -> validateFileName(t, taken) },
                    onConfirm = { t: String -> close(); vm.newFile(d.pane, t) },
                    onDismiss = close,
                )
            }
            is BrowserDialog.More -> BrowserMoreSheet(vm, d.pane, d.items, setDialog)
            is BrowserDialog.Compress -> {
                val one = d.items.singleOrNull()
                val initial = if (one != null) {
                    if (one.isDir) one.name else splitName(one.name).first
                } else d.pane.loc.title.ifBlank { "Archive" }
                BrowserCompressDialog(
                    initialName = initial,
                    onConfirm = { n: String, pw: CharArray? -> close(); vm.compress(d.pane, d.items, n, pw) },
                    onDismiss = close,
                )
            }
            is BrowserDialog.Properties -> PropertiesDialog(d.items, close)
            is BrowserDialog.Tag -> TagPickerDialog(d.paths, close)
            is BrowserDialog.BatchRename -> BatchRenameDialog(
                d.items,
                onDismiss = close,
                onApply = { pairs: List<Pair<FileItem, String>> -> close(); vm.batchRename(pairs) },
            )
            is BrowserDialog.QuickLook -> QuickLookSheet(
                d.item,
                onDismiss = close,
                onOpen = { close(); browserOpenItem(vm, d.pane, d.item, d.siblings) },
            )
            is BrowserDialog.SaveSearch -> TextInputDialog(
                title = "Save search",
                initial = d.pane.searchQuery?.trim() ?: "",
                label = "Name",
                confirmLabel = "Save",
                validate = { t: String -> if (t.contains('\n')) "One line only" else null },
                onConfirm = { t: String -> close(); vm.saveSearch(d.pane, t) },
                onDismiss = close,
            )
            is BrowserDialog.Sort -> BrowserSortDialog(vm.current.loc, close)
        }
    }
}

// ---------------------------------------------------------------- More sheet

@Composable
private fun BrowserSheetRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(label, fontSize = 15.sp) },
        leadingContent = { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    )
}

@Composable
private fun BrowserMoreSheet(vm: ExplorerViewModel, pane: Pane, items: List<FileItem>, setDialog: (BrowserDialog?) -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val close: () -> Unit = { setDialog(null) }
    val one = items.singleOrNull()
    val file = one?.takeIf { !it.isDir }
    val files = items.filter { !it.isDir }
    val other = vm.otherPane(pane)?.takeIf { it.loc is Loc.Dir }
    val anyHidden = items.any { it.isHidden }
    val anyShown = items.any { !it.isHidden }
    val anyImage = items.any { it.kind == FileKind.IMAGE }
    ModalBottomSheet(onDismissRequest = close, sheetState = sheet) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            SectionTitle(if (items.size == 1) items[0].name else "${items.size} selected")
            if (one != null) {
                BrowserSheetRow(Icons.Default.Info, "Quick look") { setDialog(BrowserDialog.QuickLook(pane, one, pane.visible)) }
            }
            if (files.isNotEmpty()) {
                BrowserSheetRow(Icons.Default.Share, "Share") { close(); vm.share(items, false) }
            }
            if (anyImage) {
                BrowserSheetRow(Icons.Default.Share, "Share without location") { close(); vm.share(items, true) }
            }
            BrowserSheetRow(Ic.Archive, "Compress to zip") { setDialog(BrowserDialog.Compress(pane, items)) }
            if (file != null && Archives.isArchive(file.name)) {
                BrowserSheetRow(Ic.Archive, "Extract here") { close(); vm.extract(file, false) }
                BrowserSheetRow(Ic.FolderOpen, "Extract to a folder") { close(); vm.extract(file, true) }
            }
            BrowserSheetRow(Icons.Default.Info, "Properties") { setDialog(BrowserDialog.Properties(items)) }
            BrowserSheetRow(Ic.Tag, "Tag") { setDialog(BrowserDialog.Tag(items.map { it.path })) }
            if (one != null && one.isDir) {
                val fav = Store.isBookmarked(one.path)
                BrowserSheetRow(Icons.Default.Star, if (fav) "Remove from favourites" else "Add to favourites") {
                    close(); Store.toggleBookmark(one.path)
                }
            }
            if (anyShown) {
                BrowserSheetRow(Ic.EyeOff, "Hide") { close(); vm.toggleHidden(items.filter { !it.isHidden }) }
            }
            if (anyHidden) {
                BrowserSheetRow(Ic.Eye, "Unhide") { close(); vm.toggleHidden(items.filter { it.isHidden }) }
            }
            if (file != null) {
                BrowserSheetRow(Icons.AutoMirrored.Filled.ExitToApp, "Open with") { close(); vm.openAs(file, "with") }
                BrowserSheetRow(Ic.Doc, "Open as text") { close(); vm.openAs(file, "text") }
                BrowserSheetRow(Ic.Hex, "Open as hex") { close(); vm.openAs(file, "hex") }
                BrowserSheetRow(Ic.File, "Open as web page") { close(); vm.openAs(file, "web") }
                BrowserSheetRow(Ic.Sparkle, "Ask Gemma about this") { close(); vm.openAs(file, "ai") }
            }
            if (items.size >= 2) {
                BrowserSheetRow(Icons.Default.Edit, "Batch rename") { setDialog(BrowserDialog.BatchRename(items)) }
            }
            if (other != null) {
                val otherTitle = browserLocTitle(vm, other.loc)
                BrowserSheetRow(Ic.Copy, "Copy to “$otherTitle”") { vm.sendToOtherPane(pane, move = false); close() }
                BrowserSheetRow(Ic.Cut, "Move to “$otherTitle”") { vm.sendToOtherPane(pane, move = true); close() }
            }
            if (files.isNotEmpty()) {
                BrowserSheetRow(Icons.Default.Lock, "Move to vault") { close(); vm.moveToVault(items) }
            }
            if (one != null && one.parent != pane.loc.dirPath) {
                BrowserSheetRow(Ic.FolderOpen, "Show in folder") { close(); vm.enterPath(pane, one.parent) }
            }
            Spacer(Modifier.navigationBarsPadding().height(8.dp))
        }
    }
}

// ---------------------------------------------------------------- Delete

@Composable
private fun BrowserDeleteDialog(vm: ExplorerViewModel, items: List<FileItem>, onDismiss: () -> Unit) {
    val trashable: Int? by produceState<Int?>(null, items) {
        value = withContext(Dispatchers.IO) { try { vm.trashableCount(items) } catch (t: Throwable) { 0 } }
    }
    var permanent: Boolean by remember { mutableStateOf(false) }
    val n = items.size
    val what = if (n == 1) "“" + items[0].name + "”" else "$n items"
    val inside = if (items.any { it.isDir }) " and everything inside" else ""
    val t = trashable
    val err = MaterialTheme.colorScheme.error

    val title: String
    val body: String
    val boxLabel: String?
    val confirmLabel: String
    val destructive: Boolean
    when {
        t == null -> {
            title = "Delete $what?"; body = "Checking..."; boxLabel = null; confirmLabel = "Delete"; destructive = false
        }
        t == n -> {
            title = "Delete $what?"
            body = if (permanent) "Deletes $what$inside permanently. This can't be undone."
            else "Moves $what$inside to the recycle bin. You can restore from there for ${Trash.KEEP_DAYS} days."
            boxLabel = "Delete permanently"
            confirmLabel = if (permanent) "Delete permanently" else "Delete"
            destructive = permanent
        }
        t > 0 -> {
            title = "Delete $n items?"
            body = if (permanent) "Deletes all $n items$inside permanently. This can't be undone."
            else "$t go to the recycle bin for ${Trash.KEEP_DAYS} days. ${n - t} can't go there and will be deleted permanently."
            boxLabel = "Delete all permanently"
            confirmLabel = if (permanent) "Delete permanently" else "Delete"
            destructive = permanent
        }
        else -> {
            title = "Delete $what permanently?"
            body = "This can't be undone." + (if (inside.isNotEmpty()) " Folders are deleted with everything inside." else "") +
                (if (!Store.settings.useTrash) " The recycle bin is off in Settings." else " These are in a place the recycle bin can't reach.")
            boxLabel = null
            confirmLabel = "Delete permanently"
            destructive = true
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(body)
                if (boxLabel != null) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier.fillMaxWidth().clickable { permanent = !permanent }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = permanent, onCheckedChange = null)
                        Spacer(Modifier.width(10.dp))
                        Text(boxLabel, fontSize = 14.sp)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = t != null,
                onClick = { onDismiss(); vm.delete(items, permanent = permanent || t == 0) },
            ) { Text(confirmLabel, color = if (destructive) err else MaterialTheme.colorScheme.primary) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---------------------------------------------------------------- Compress

@Composable
private fun BrowserCompressDialog(initialName: String, onConfirm: (String, CharArray?) -> Unit, onDismiss: () -> Unit) {
    var name: String by remember { mutableStateOf(initialName) }
    var protect: Boolean by remember { mutableStateOf(false) }
    var password: String by remember { mutableStateOf("") }
    val nameError = validateFileName(name, emptySet())
    val ok = name.isNotBlank() && nameError == null && (!protect || password.isNotEmpty())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Compress to zip") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { v: String -> name = v },
                    singleLine = true,
                    label = { Text("Name") },
                    suffix = { Text(".zip") },
                    isError = nameError != null,
                    supportingText = if (nameError != null) ({ Text(nameError) }) else null,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth().clickable { protect = !protect }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = protect, onCheckedChange = null)
                    Spacer(Modifier.width(10.dp))
                    Text("Protect with a password", fontSize = 14.sp)
                }
                if (protect) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { v: String -> password = v },
                        singleLine = true,
                        label = { Text("Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "AES-256. Without the password the files can't be opened.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = ok,
                onClick = { onConfirm(name.trim(), if (protect) password.toCharArray() else null) },
            ) { Text("Compress") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---------------------------------------------------------------- Sort

@Composable
private fun BrowserRadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Text(label, fontSize = 15.sp)
    }
}

@Composable
private fun BrowserSortDialog(loc: Loc, onDismiss: () -> Unit) {
    val s = Store.settings
    val (ascLabel, descLabel) = when (s.sortBy) {
        SortBy.NAME, SortBy.TYPE -> "A to Z" to "Z to A"
        SortBy.SIZE -> "Smallest first" to "Largest first"
        SortBy.DATE -> "Oldest first" to "Newest first"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sort") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Sort by", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(4.dp))
                for (by in SortBy.entries) {
                    BrowserRadioRow(by.label, s.sortBy == by) { Store.update { st -> st.copy(sortBy = by) } }
                }
                Spacer(Modifier.height(10.dp))
                Text("Order", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(4.dp))
                BrowserRadioRow(ascLabel, s.sortAsc) { Store.update { st -> st.copy(sortAsc = true) } }
                BrowserRadioRow(descLabel, !s.sortAsc) { Store.update { st -> st.copy(sortAsc = false) } }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().clickable { Store.update { st -> st.copy(foldersFirst = !st.foldersFirst) } }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Folders first", fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Switch(checked = s.foldersFirst, onCheckedChange = { on: Boolean -> Store.update { st -> st.copy(foldersFirst = on) } })
                }
                if (loc == Loc.Cat(Category.RECENT) || loc == Loc.Cat(Category.LARGE)) {
                    Spacer(Modifier.height(8.dp))
                    Text("Timeline and Large files keep their own order.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}
