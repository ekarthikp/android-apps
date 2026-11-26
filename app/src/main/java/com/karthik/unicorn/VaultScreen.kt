@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.util.Arrays
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c != null) {
        if (c is Activity) return c
        c = if (c is ContextWrapper) c.baseContext else null
    }
    return null
}

private enum class VaultPhase { LOADING, SETUP, LOCKED, OPEN }

private fun waitText(ms: Long): String {
    val s = (ms + 999) / 1000
    return if (s >= 60) "Too many wrong tries. Try again in ${(s + 59) / 60} min." else "Too many wrong tries. Try again in $s s."
}

/** The encrypted vault. onOpenFile gets a decrypted temp path. */
@Composable
fun VaultScreen(onBack: () -> Unit, onOpenFile: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    DisposableEffect(Unit) {
        val act = ctx.findActivity()
        try { act?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE) } catch (t: Throwable) { }
        onDispose {
            try { act?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) } catch (t: Throwable) { }
        }
    }

    var setupKey: Int by remember { mutableStateOf(0) }
    var phase: VaultPhase by remember { mutableStateOf(if (Vault.isUnlocked) VaultPhase.OPEN else VaultPhase.LOADING) }
    LaunchedEffect(Unit) {
        if (phase == VaultPhase.LOADING) {
            val setUp = withContext(Dispatchers.IO) { try { Vault.isSetUp(ctx) } catch (t: Throwable) { false } }
            phase = if (setUp) VaultPhase.LOCKED else VaultPhase.SETUP
        }
    }

    // MainActivity locks the vault in onStop: do not keep showing the file list when the user comes back
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        if (phase == VaultPhase.OPEN && !Vault.isUnlocked) phase = VaultPhase.LOCKED
    }

    when (phase) {
        VaultPhase.LOADING -> Scaffold(topBar = { UnicornTopBar("Vault", onBack) }) { pad ->
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
        VaultPhase.SETUP -> key(setupKey) {
            VaultSetup(onBack) { pin ->
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { try { Vault.setUp(ctx, pin) } catch (t: Throwable) { false } }
                    Arrays.fill(pin, '0')
                    if (ok) { phase = VaultPhase.OPEN; toast(ctx, "Vault created") }
                    else { setupKey++; toast(ctx, "Could not create the vault") }
                }
            }
        }
        VaultPhase.LOCKED -> VaultLocked(onBack, onUnlocked = { phase = VaultPhase.OPEN })
        VaultPhase.OPEN -> VaultOpen(onBack, onOpenFile, onLocked = {
            Vault.lock()
            phase = VaultPhase.LOCKED
        })
    }
}

// ------------------------------------------------------------------ PIN pad

@Composable
private fun PinDots(count: Int, error: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(22.dp)) {
        val shown = maxOf(count, 4)
        for (i in 0 until shown) {
            val filled = i < count
            val c = if (error) MaterialTheme.colorScheme.error else LocalExtra.current.accent
            Box(
                Modifier.size(14.dp).clip(CircleShape)
                    .background(if (filled) c else MaterialTheme.colorScheme.surfaceContainerHighest),
            )
        }
    }
}

@Composable
private fun PadKey(onClick: () -> Unit, enabled: Boolean = true, content: @Composable () -> Unit) {
    Box(
        Modifier.size(76.dp).clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** Full PIN entry: title, message, dots and a number pad. onSubmit receives the digits. */
@Composable
private fun PinPad(
    title: String,
    message: String,
    error: String?,
    busy: Boolean,
    resetKey: Int,
    onSubmit: (CharArray) -> Unit,
    extra: (@Composable () -> Unit)? = null,
    locked: Boolean = false,
) {
    // busy: a PIN is being checked (spinner); locked: wrong-try back-off (keys off, the error text stays visible)
    val off = busy || locked
    var digits: String by remember(resetKey) { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(12.dp))
        Icon(Icons.Default.Lock, contentDescription = null, tint = LocalExtra.current.accent, modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(10.dp))
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(6.dp))
        Text(message, fontSize = 14.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(22.dp))
        PinDots(digits.length, error != null)
        Spacer(Modifier.height(10.dp))
        Box(Modifier.height(40.dp), contentAlignment = Alignment.Center) {
            if (busy) CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            else if (error != null) Text(error, fontSize = 13.sp, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(8.dp))
        val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"))
        for (r in rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                for (d in r) {
                    PadKey(onClick = { if (digits.length < 16) digits += d }, enabled = !off) {
                        Text(d, fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            PadKey(onClick = { digits = digits.dropLast(1) }, enabled = !off && digits.isNotEmpty()) {
                Icon(Icons.Default.Clear, contentDescription = "Delete digit", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            PadKey(onClick = { if (digits.length < 16) digits += "0" }, enabled = !off) {
                Text("0", fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface)
            }
            PadKey(onClick = {
                val pin = digits.toCharArray()
                digits = ""
                onSubmit(pin)
            }, enabled = !off && digits.length >= 4) {
                Icon(
                    Icons.Default.Check, contentDescription = "OK",
                    tint = if (digits.length >= 4) LocalExtra.current.accent else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                )
            }
        }
        if (extra != null) {
            Spacer(Modifier.height(18.dp))
            extra()
        }
        Spacer(Modifier.height(16.dp))
    }
}

// ------------------------------------------------------------------ setup

@Composable
private fun VaultSetup(onBack: () -> Unit, onCreate: (CharArray) -> Unit) {
    var first: CharArray? by remember { mutableStateOf<CharArray?>(null) }
    var error: String? by remember { mutableStateOf<String?>(null) }
    var reset: Int by remember { mutableStateOf(0) }
    var busy: Boolean by remember { mutableStateOf(false) }
    BackHandler(enabled = first != null && !busy) {
        first?.let { Arrays.fill(it, '0') }
        first = null
        error = null
        reset++
    }
    Scaffold(topBar = { UnicornTopBar("Vault", onBack) }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            val f = first
            if (f == null) {
                PinPad(
                    title = "Create a PIN",
                    message = "The vault keeps files encrypted with a PIN only you know, so other apps and people cannot open them. " +
                        "If you forget the PIN, the files cannot be recovered.",
                    error = error, busy = busy, resetKey = reset,
                    onSubmit = { pin ->
                        if (!Vault.isValidPin(pin)) { error = "Use at least 4 digits"; Arrays.fill(pin, '0') }
                        else { first = pin; error = null; reset++ }
                    },
                )
            } else {
                PinPad(
                    title = "Enter the PIN again",
                    message = "Type the same PIN once more to confirm it.",
                    error = error, busy = busy, resetKey = reset,
                    onSubmit = { pin ->
                        if (pin.contentEquals(f)) {
                            Arrays.fill(pin, '0')
                            busy = true
                            onCreate(f)
                        } else {
                            Arrays.fill(pin, '0')
                            Arrays.fill(f, '0')
                            first = null
                            error = "The PINs did not match. Start again."
                            reset++
                        }
                    },
                )
            }
        }
    }
}

// ------------------------------------------------------------------ locked

@Composable
private fun VaultLocked(onBack: () -> Unit, onUnlocked: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var error: String? by remember { mutableStateOf<String?>(null) }
    var busy: Boolean by remember { mutableStateOf(false) }
    var reset: Int by remember { mutableStateOf(0) }
    var fpOffered: Boolean by remember { mutableStateOf(false) }
    var waitMs: Long by remember { mutableStateOf(0L) }

    LaunchedEffect(Unit) {
        fpOffered = withContext(Dispatchers.IO) { try { Vault.fingerprintUnlockOffered(ctx) } catch (t: Throwable) { false } }
        waitMs = withContext(Dispatchers.IO) { try { Vault.lockoutRemaining(ctx) } catch (t: Throwable) { 0L } }
    }
    LaunchedEffect(waitMs) {
        if (waitMs > 0) {
            error = waitText(waitMs)
            delay(1000)
            waitMs = withContext(Dispatchers.IO) { try { Vault.lockoutRemaining(ctx) } catch (t: Throwable) { 0L } }
            if (waitMs == 0L) error = null
        }
    }

    fun fingerprint() {
        Vault.unlockWithFingerprint(ctx) { msg ->
            when {
                msg == null -> onUnlocked()
                msg.isEmpty() -> {}
                else -> {
                    error = msg
                    scope.launch { fpOffered = withContext(Dispatchers.IO) { try { Vault.fingerprintUnlockOffered(ctx) } catch (t: Throwable) { false } } }
                }
            }
        }
    }

    Scaffold(topBar = { UnicornTopBar("Vault", onBack) }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            PinPad(
                title = "Vault is locked",
                message = "Enter your PIN to open it.",
                error = error,
                busy = busy,
                locked = waitMs > 0,
                resetKey = reset,
                onSubmit = { pin ->
                    // key derivation (600,000 iterations, up to two slots) runs on IO; the pad shows a spinner meanwhile
                    busy = true
                    error = null
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { try { Vault.unlock(ctx, pin) } catch (t: Throwable) { PinResult(false) } }
                        Arrays.fill(pin, '0')
                        busy = false
                        reset++
                        if (r.ok) onUnlocked()
                        else if (r.waitMs > 0) waitMs = r.waitMs
                        else error = "Wrong PIN"
                    }
                },
                extra = if (fpOffered) ({
                    TextButton(onClick = { fingerprint() }, enabled = !busy) {
                        Icon(Ic.Fingerprint, contentDescription = null, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Use fingerprint")
                    }
                }) else null,
            )
        }
    }
}

// ------------------------------------------------------------------ unlocked

private enum class PinFlow { NONE, CHANGE_OLD, CHANGE_NEW, CHANGE_CONFIRM, SECOND_NEW, SECOND_CONFIRM }

@Composable
private fun VaultOpen(onBack: () -> Unit, onOpenFile: (String) -> Unit, onLocked: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var entries: List<VaultEntry>? by remember { mutableStateOf<List<VaultEntry>?>(null) }
    var loadError: Boolean by remember { mutableStateOf(false) }
    var refresh: Int by remember { mutableStateOf(0) }
    var selected: Set<String> by remember { mutableStateOf<Set<String>>(emptySet()) }
    var op: OpState? by remember { mutableStateOf<OpState?>(null) }
    var cancelFlag: BooleanArray by remember { mutableStateOf(BooleanArray(1)) }
    var confirmDelete: List<VaultEntry>? by remember { mutableStateOf<List<VaultEntry>?>(null) }
    var menuFor: String? by remember { mutableStateOf<String?>(null) }
    var showSettings: Boolean by remember { mutableStateOf(false) }

    // settings state
    var fpSupported: Boolean by remember { mutableStateOf(false) }
    var fpOn: Boolean by remember { mutableStateOf(false) }
    var canSecond: Boolean by remember { mutableStateOf(false) }
    var hasSecond: Boolean by remember { mutableStateOf(false) }
    var flow: PinFlow by remember { mutableStateOf(PinFlow.NONE) }
    var flowError: String? by remember { mutableStateOf<String?>(null) }
    var flowPins: List<CharArray> by remember { mutableStateOf<List<CharArray>>(emptyList()) }
    var confirmRemoveSecond: Boolean by remember { mutableStateOf(false) }

    LaunchedEffect(refresh) {
        if (!Vault.isUnlocked) { onLocked(); return@LaunchedEffect }
        val list = withContext(Dispatchers.IO) { try { Vault.entries(ctx) } catch (t: Throwable) { null } }
        entries = list ?: emptyList()
        loadError = list == null
        val ids = (list ?: emptyList()).map { it.id }.toSet()
        selected = selected.filter { it in ids }.toSet()
    }

    LaunchedEffect(showSettings) {
        if (showSettings) {
            fpSupported = withContext(Dispatchers.IO) { try { Vault.fingerprintSupported(ctx) } catch (t: Throwable) { false } }
            fpOn = withContext(Dispatchers.IO) { try { Vault.fingerprintEnabledHere(ctx) } catch (t: Throwable) { false } }
            canSecond = Vault.canManageSecondPin()
            hasSecond = if (canSecond) withContext(Dispatchers.IO) { try { Vault.hasSecondPin(ctx) } catch (t: Throwable) { false } } else false
        }
    }

    BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }

    fun clearFlow() {
        for (p in flowPins) Arrays.fill(p, '0')
        flowPins = emptyList()
        flow = PinFlow.NONE
        flowError = null
    }

    fun runOp(title: String, total: Long, block: (OpCallbacks) -> Unit, after: () -> Unit) {
        val flag = BooleanArray(1)
        cancelFlag = flag
        op = OpState(title, total = total)
        scope.launch {
            var done = 0L
            var lastName = ""
            var lastUi = 0L
            val cb = OpCallbacks(
                isActive = { !flag[0] },
                onProgress = { name, delta ->
                    done += delta
                    lastName = name
                    val now = System.currentTimeMillis()
                    if (now - lastUi > 100) {
                        lastUi = now
                        val d = done
                        val n = lastName
                        scope.launch { op = OpState(title, nameOf(n), d, total) }
                    }
                },
            )
            withContext(Dispatchers.IO) { block(cb) }
            op = null
            after()
        }
    }

    fun openEntry(e: VaultEntry) {
        var result: String? = null
        var err: String? = null
        runOp("Opening", e.size, { cb ->
            try { result = Vault.openFile(ctx, e, cb) } catch (t: Throwable) { err = t.message ?: "Could not open the file" }
        }) {
            val r = result
            if (r != null) onOpenFile(r) else if (err != null) toast(ctx, err ?: "Could not open the file")
        }
    }

    fun exportEntries(list: List<VaultEntry>) {
        var ok = 0
        var lastPath = ""
        var err: String? = null
        runOp("Exporting", list.sumOf { it.size }, { cb ->
            for (e in list) {
                if (!cb.isActive()) break
                try {
                    val p = Vault.export(ctx, e, cb)
                    if (p != null) { ok++; lastPath = p }
                } catch (t: Throwable) {
                    err = t.message ?: "Could not export " + e.name
                }
            }
        }) {
            selected = emptySet()
            when {
                err != null && ok == 0 -> toast(ctx, err ?: "Could not export")
                ok == 1 -> toast(ctx, "Exported to " + parentOf(lastPath))
                ok > 1 -> toast(ctx, "Exported $ok files" + if (err != null) ". Some failed." else "")
            }
        }
    }

    fun deleteEntries(list: List<VaultEntry>) {
        var n = 0
        runOp("Deleting", 0, { n = Vault.delete(ctx, list.map { it.id }) }) {
            selected = emptySet()
            toast(ctx, if (n == list.size) "Deleted" else "Deleted $n of ${list.size}")
            refresh++
        }
    }

    val list = entries
    val selecting = selected.isNotEmpty()
    val title = if (selecting) "${selected.size} selected" else "Vault"

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.pointerInput(Unit) { detectTapGestures(onDoubleTap = { onLocked() }) },
                    )
                },
                navigationIcon = {
                    if (selecting) IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Default.Close, contentDescription = "Cancel selection") }
                    else IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    if (selecting && list != null) {
                        IconButton(onClick = { selected = if (selected.size == list.size) emptySet() else list.map { it.id }.toSet() }) {
                            Icon(Ic.SelectAll, contentDescription = "Select all")
                        }
                        IconButton(onClick = { exportEntries(list.filter { it.id in selected }) }) {
                            Icon(Ic.Download, contentDescription = "Export")
                        }
                        IconButton(onClick = { confirmDelete = list.filter { it.id in selected } }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete")
                        }
                    } else {
                        IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.Settings, contentDescription = "Vault settings") }
                    }
                    TextButton(onClick = onLocked) {
                        Icon(Icons.Default.Lock, contentDescription = null, tint = LocalExtra.current.onBar, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Lock", color = LocalExtra.current.onBar, fontWeight = FontWeight.SemiBold)
                    }
                },
                colors = barColors(),
            )
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            when {
                list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                loadError -> EmptyState(Icons.Default.Lock, "The vault list could not be read", "Lock the vault and open it again.")
                list.isEmpty() -> EmptyState(
                    Ic.Shield, "The vault is empty",
                    "In the file browser, select files and choose \"Move to vault\". They are encrypted and only visible here.",
                )
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(list, key = { x: VaultEntry -> x.id }) { e: VaultEntry ->
                        val item = FileItem(path = "vault:" + e.id, name = e.name, isDir = false, size = e.size, modified = e.added)
                        val isSel = e.id in selected
                        FileRow(
                            item = item,
                            subtitle = formatSize(e.size) + "  ·  added " + formatDate(e.added),
                            selected = isSel,
                            onClick = {
                                if (selecting) selected = if (isSel) selected - e.id else selected + e.id
                                else openEntry(e)
                            },
                            onLongClick = { selected = if (isSel) selected - e.id else selected + e.id },
                            trailing = if (selecting) null else ({
                                Box {
                                    IconButton(onClick = { menuFor = e.id }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                                    DropdownMenu(expanded = menuFor == e.id, onDismissRequest = { menuFor = null }) {
                                        DropdownMenuItem(text = { Text("Open") }, onClick = { menuFor = null; openEntry(e) })
                                        DropdownMenuItem(text = { Text("Export") }, onClick = { menuFor = null; exportEntries(listOf(e)) })
                                        DropdownMenuItem(text = { Text("Delete") }, onClick = { menuFor = null; confirmDelete = listOf(e) })
                                    }
                                }
                            }),
                        )
                    }
                }
            }
        }
    }

    val cd = confirmDelete
    if (cd != null) {
        ConfirmDialog(
            title = if (cd.size == 1) "Delete from vault?" else "Delete ${cd.size} files from vault?",
            text = "The encrypted " + (if (cd.size == 1) "file is" else "files are") + " removed for good. Export first if you want to keep a copy.",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = { confirmDelete = null; deleteEntries(cd) },
            onDismiss = { confirmDelete = null },
        )
    }

    val o = op
    if (o != null) {
        val cancellable = o.title == "Opening" || o.title == "Exporting"
        ProgressDialog(o, onCancel = if (cancellable) ({ cancelFlag[0] = true }) else null)
    }

    if (showSettings) {
        ModalBottomSheet(onDismissRequest = { showSettings = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding()) {
                Text("Vault settings", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp))
                Text(
                    "Use a PIN of 6 or more digits. A short PIN is the weakest part of any vault.",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SettingRow("Change PIN", "Your files stay as they are.") { flow = PinFlow.CHANGE_OLD; flowError = null }
                    if (fpSupported) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Ic.Fingerprint, contentDescription = null, tint = LocalExtra.current.accent)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Fingerprint unlock", fontSize = 15.sp)
                                Text("Your PIN always works too.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = fpOn, onCheckedChange = { on ->
                                if (on) {
                                    Vault.enableFingerprint(ctx) { msg ->
                                        if (msg == null) { fpOn = true; toast(ctx, "Fingerprint unlock is on") }
                                        else if (msg != "Cancelled") toast(ctx, msg)
                                    }
                                } else {
                                    Vault.disableFingerprint(ctx)
                                    fpOn = false
                                }
                            })
                        }
                    }
                }
                if (canSecond) {
                    Spacer(Modifier.height(12.dp))
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Second PIN", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "A second PIN opens a different, harmless vault. If someone makes you unlock, give them that PIN. " +
                                    "Nothing on screen shows which vault is open.",
                                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(8.dp))
                            Row {
                                TextButton(onClick = { flow = PinFlow.SECOND_NEW; flowError = null }) {
                                    Text(if (hasSecond) "Change second PIN" else "Set second PIN")
                                }
                                if (hasSecond) {
                                    TextButton(onClick = { confirmRemoveSecond = true }) {
                                        Text("Remove", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }

    if (confirmRemoveSecond) {
        ConfirmDialog(
            title = "Remove the second PIN?",
            text = "The files in the second vault are erased for good.",
            confirmLabel = "Remove",
            destructive = true,
            onConfirm = {
                confirmRemoveSecond = false
                scope.launch {
                    val err = withContext(Dispatchers.IO) { try { Vault.removeSecondPin(ctx) } catch (t: Throwable) { "Could not remove the second PIN" } }
                    if (err == null) { hasSecond = false; toast(ctx, "Second PIN removed") } else toast(ctx, err)
                }
            },
            onDismiss = { confirmRemoveSecond = false },
        )
    }

    when (flow) {
        PinFlow.NONE -> {}
        PinFlow.CHANGE_OLD -> PasswordDialog(
            title = "Change PIN", message = "Enter your current PIN.", error = flowError, numeric = true, confirmLabel = "Next",
            onConfirm = { p -> flowPins = listOf(p); flowError = null; flow = PinFlow.CHANGE_NEW },
            onDismiss = { clearFlow() },
        )
        PinFlow.CHANGE_NEW, PinFlow.SECOND_NEW -> PasswordDialog(
            title = if (flow == PinFlow.CHANGE_NEW) "New PIN" else "Second PIN",
            message = if (flow == PinFlow.CHANGE_NEW) "At least 4 digits." else "At least 4 digits, different from your vault PIN. Setting it erases anything stored in the second vault before.",
            error = flowError, numeric = true, confirmLabel = "Next",
            onConfirm = { p ->
                if (!Vault.isValidPin(p)) { Arrays.fill(p, '0'); flowError = "Use at least 4 digits" }
                else {
                    flowPins = flowPins + p
                    flowError = null
                    flow = if (flow == PinFlow.CHANGE_NEW) PinFlow.CHANGE_CONFIRM else PinFlow.SECOND_CONFIRM
                }
            },
            onDismiss = { clearFlow() },
        )
        PinFlow.CHANGE_CONFIRM, PinFlow.SECOND_CONFIRM -> PasswordDialog(
            title = "Confirm PIN", message = "Enter the new PIN again.", error = flowError, numeric = true, confirmLabel = "Save",
            onConfirm = { p ->
                val newPin = flowPins.lastOrNull()
                if (newPin == null || !p.contentEquals(newPin)) {
                    Arrays.fill(p, '0')
                    flowError = "The PINs did not match"
                } else {
                    Arrays.fill(p, '0')
                    val isChange = flow == PinFlow.CHANGE_CONFIRM
                    val pins = flowPins
                    flowPins = emptyList()
                    flow = PinFlow.NONE
                    flowError = null
                    op = OpState("Saving PIN")
                    scope.launch {
                        val err = withContext(Dispatchers.IO) {
                            try {
                                if (isChange) Vault.changePin(ctx, pins[0], pins[1]) else Vault.setSecondPin(ctx, pins[0])
                            } catch (t: Throwable) { "Could not save the PIN" }
                        }
                        for (x in pins) Arrays.fill(x, '0')
                        op = null
                        if (err == null) {
                            if (!isChange) hasSecond = true
                            toast(ctx, if (isChange) "PIN changed" else "Second PIN set")
                        } else toast(ctx, err)
                    }
                }
            },
            onDismiss = { clearFlow() },
        )
    }
}

@Composable
private fun SettingRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Lock, contentDescription = null, tint = LocalExtra.current.accent)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp)
            Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
