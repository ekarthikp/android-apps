package com.karthik.unicorn

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun actIcon(k: ActKind): ImageVector = when (k) {
    ActKind.COPY -> Ic.Copy
    ActKind.MOVE -> Ic.Move
    ActKind.RENAME -> Ic.Rename
    ActKind.BIN -> Ic.Delete
    ActKind.DELETE -> Ic.DeleteForever
    ActKind.CREATE -> Ic.NewFolder
    ActKind.ZIP -> Ic.Archive
    ActKind.UNZIP -> Ic.Unzip
    ActKind.VAULT -> Ic.ShieldLock
    ActKind.HIDE -> Ic.EyeOff
}

/** Everything Unicorn did to your files, newest first. Most of it can be undone, even days later. */
@Composable
fun HistoryScreen(vm: ExplorerViewModel, onBack: () -> Unit) {
    val look = LocalLook.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val tick = HistoryLog.tick
    var clearing: Boolean by remember { mutableStateOf(false) }
    val list: List<Act>? by produceState<List<Act>?>(null, tick) { value = withContext(Dispatchers.IO) { HistoryLog.all(ctx) } }
    Scaffold(
        containerColor = look.bg,
        topBar = {
            UnicornTopBar("History", onBack, actions = {
                if (!list.isNullOrEmpty()) IconButton(onClick = { clearing = true }) { Icon(Ic.Delete, contentDescription = "Clear history") }
            })
        },
    ) { pad ->
        val l = list
        if (l == null) return@Scaffold
        if (l.isEmpty()) {
            EmptyState(Ic.History, "Nothing yet", "Copies, moves, renames and deletes show up here, each with an undo", Modifier.padding(pad))
            return@Scaffold
        }
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(l, key = { a: Act -> a.id }) { a: Act ->
                Row(Modifier.animateItem().fillMaxWidth().heightIn(min = 64.dp).padding(start = 20.dp, end = 10.dp, top = 6.dp, bottom = 6.dp).alpha(if (a.undone) 0.5f else 1f), verticalAlignment = Alignment.CenterVertically) {
                    Icon(actIcon(a.kind), contentDescription = null, tint = if (a.kind == ActKind.DELETE) look.danger else look.mute, modifier = Modifier.size(23.dp))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(a.text, style = look.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text((if (a.place.isNotEmpty()) a.place + ", " else "") + whenLabel(a.time).replaceFirstChar { it.lowercase() } + if (a.undone) ", undone" else "", style = look.small, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (a.canUndo) Btn("Undo", kind = BtnKind.QUIET, small = true) { vm.undo(a) }
                }
            }
            item(key = "end") { Text("The last 300 things are kept, on this phone only.", style = look.small, modifier = Modifier.navigationBarsPadding().padding(20.dp)) }
        }
    }
    if (clearing) ConfirmDialog(
        "Clear the history?", "Your files stay as they are. You just can't undo these from here any more.", "Clear",
        onConfirm = { clearing = false; scope.launch(Dispatchers.IO) { HistoryLog.clear(ctx) } }, onDismiss = { clearing = false },
    )
}
