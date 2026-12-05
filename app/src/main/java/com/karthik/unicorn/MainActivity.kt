@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

import android.Manifest
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku
import java.io.File

class MainActivity : ComponentActivity() {
    private val vm: ExplorerViewModel by viewModels()
    private val shizukuPermission = Shizuku.OnRequestPermissionResultListener { _, _ -> vm.accessChanged() }
    private val shizukuBinder = Shizuku.OnBinderReceivedListener { vm.accessChanged() }

    override fun onCreate(savedInstanceState: Bundle?) {
        try { CrashLog.install(this) } catch (t: Throwable) { }
        super.onCreate(savedInstanceState)
        applyBars(true)
        try {
            Shizuku.addRequestPermissionResultListener(shizukuPermission)
            Shizuku.addBinderReceivedListenerSticky(shizukuBinder)
        } catch (t: Throwable) { }
        setContent {
            val s = Store.settings
            UnicornTheme(s.theme, s.accent) {
                val dark = LocalExtra.current.dark
                LaunchedEffect(dark) { applyBars(dark) }
                AppRoot(vm)
            }
        }
    }

    /** Status bar icons are always light (every top bar is dark or accent coloured). */
    private fun applyBars(dark: Boolean) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = if (dark) SystemBarStyle.dark(AndroidColor.TRANSPARENT)
            else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
        )
    }

    override fun onResume() {
        super.onResume()
        vm.onResume()
    }

    override fun onStop() {
        super.onStop()
        // Leaving the app locks the vault.
        // (Skipped once when a vault file was just handed to another app, or that app could not read it.)
        if (!isChangingConfigurations && !vm.consumeVaultHold()) {
            Thread { try { Vault.lock() } catch (t: Throwable) { } }.start()
        }
    }

    override fun onDestroy() {
        try {
            Shizuku.removeRequestPermissionResultListener(shizukuPermission)
            Shizuku.removeBinderReceivedListener(shizukuBinder)
        } catch (t: Throwable) { }
        if (isFinishing) try { Gemma.unload() } catch (t: Throwable) { }
        super.onDestroy()
    }
}

@Composable
fun AppRoot(vm: ExplorerViewModel) {
    if (!vm.hasAccess) {
        PermissionScreen(vm)
        return
    }
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val ctxForDrawer = LocalContext.current

    LaunchedEffect(Unit) {
        vm.messages.collect { m ->
            snack.currentSnackbarData?.dismiss()
            launch {
                val r = snack.showSnackbar(
                    message = m.text,
                    actionLabel = m.actionLabel,
                    duration = if (m.action != null) SnackbarDuration.Long else SnackbarDuration.Short,
                )
                if (r == SnackbarResult.ActionPerformed) m.action?.invoke()
            }
        }
    }

    BackHandler(enabled = drawer.isOpen || vm.stack.size > 1) {
        if (drawer.isOpen) scope.launch { moveDrawer(drawer, ctxForDrawer, open = false) } else vm.back()
    }

    val d = vm.dest
    LaunchedEffect(d) { CrashLog.note("screen " + d::class.simpleName) }
    // A plan shared into the app from Claude opens the "Organise with Claude" screen.
    val inboxPlan by PlanInbox.pending.collectAsStateWithLifecycle()
    LaunchedEffect(inboxPlan) {
        if (inboxPlan != null && vm.dest !is Dest.Claude) vm.go(Dest.Claude(vm.current.loc.dirPath ?: Fs.primaryRoot()))
    }
    val music by MusicPlayer.state.collectAsStateWithLifecycle()
    val showMini = music.queue.isNotEmpty() && (d is Dest.Home || d is Dest.Browser)
    val openDrawer: () -> Unit = { scope.launch { moveDrawer(drawer, ctxForDrawer, open = true) } }
    val back: () -> Unit = { vm.closeScreen() }
    val drawerAllowed = d is Dest.Home || (d is Dest.Browser && !Store.settings.swipeActions)

    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = drawer.isOpen || drawerAllowed,
        drawerContent = { DrawerContent(vm) { scope.launch { moveDrawer(drawer, ctxForDrawer, open = false) } } },
    ) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
            Column(Modifier.fillMaxSize()) {
                val inner = if (showMini) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier
                Box(Modifier.weight(1f).fillMaxWidth().then(inner)) {
                    key(d) {
                        when (d) {
                            is Dest.Home -> HomeScreen(vm, openDrawer)
                            is Dest.Browser -> BrowserScreen(vm, openDrawer)
                            is Dest.Apps -> AppsScreen(onBack = back, onBrowse = { vm.browsePath(it) })
                            is Dest.Analyzer -> AnalyzerScreen(startPath = d.path, onBack = back, onBrowse = { vm.browsePath(it) })
                            is Dest.Cleaner -> CleanerScreen(onBack = back, onBrowse = { vm.browsePath(it) }, onOpen = { vm.open(it, listOf(it)) })
                            is Dest.Trash -> TrashScreen(onBack = back)
                            is Dest.Vault -> VaultScreen(onBack = back, onOpenFile = { vm.openPath(it) })
                            is Dest.Settings -> SettingsScreen(onBack = back, onOpenAi = { vm.go(Dest.Ai(null)) })
                            is Dest.Terminal -> TerminalScreen(startDir = d.dir, onBack = back)
                            is Dest.Ai -> AiScreen(filePath = d.file, onBack = back, onRenamed = { old, new -> Store.pathChanged(old, new) })
                            is Dest.Music -> MusicPlayerScreen(onBack = back)
                            is Dest.Image -> ImageViewerScreen(paths = d.paths, startIndex = d.index, onBack = back)
                            is Dest.Text -> TextEditorScreen(path = d.path, readOnly = d.readOnly, onBack = back, onPreview = { vm.go(Dest.Web(it)) }, onOpenHex = { vm.go(Dest.Hex(it)) })
                            is Dest.Hex -> HexEditorScreen(path = d.path, onBack = back)
                            is Dest.Pdf -> PdfViewerScreen(path = d.path, onBack = back)
                            is Dest.Web -> WebViewerScreen(path = d.path, onBack = back)
                            is Dest.Office -> OfficeViewerScreen(path = d.path, onBack = back)
                            is Dest.Video -> VideoPlayerScreen(path = d.path, onBack = back)
                            is Dest.Bundle -> BundleInstallScreen(
                                path = d.path, onBack = back,
                                onBrowse = { vm.closeScreen(); vm.go(Dest.Archive(d.path)) },
                            )
                            is Dest.Claude -> ClaudeLinkScreen(startPath = d.path, onBack = back, onBrowse = { vm.browsePath(it) })
                            is Dest.Archive -> ArchiveScreen(
                                path = d.path, onBack = back,
                                onOpenExtracted = { vm.openPath(it) },
                                onExtractedTo = { vm.closeScreen(); vm.browsePath(it) },
                            )
                        }
                    }
                }
                if (showMini) {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Box(Modifier.fillMaxWidth().navigationBarsPadding()) {
                            MusicMiniBar(onExpand = { vm.go(Dest.Music) })
                        }
                    }
                }
            }
            SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 76.dp))
        }
    }

    CrashPrompt()
    NotifyAskHost()

    val op by vm.op.collectAsStateWithLifecycle()
    op?.let { ProgressDialog(it, onCancel = { vm.cancelOp() }) }

    vm.conflictPrompt?.let { c ->
        AlertDialog(
            onDismissRequest = c.cancel,
            title = { Text(if (c.count == 1) "1 item already exists there" else "${c.count} items already exist there") },
            text = {
                Column {
                    Text("What should happen to items with the same name?", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    for (choice in Conflict.entries) {
                        TextButton(onClick = { c.proceed(choice) }, modifier = Modifier.fillMaxWidth()) {
                            Text(choice.label, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Start, fontSize = 16.sp)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = c.cancel) { Text("Cancel") } },
        )
    }

    vm.confirmPrompt?.let { c ->
        ConfirmDialog(
            title = c.title, text = c.text, confirmLabel = c.confirmLabel,
            onConfirm = { vm.confirmPrompt = null; c.onConfirm() },
            onDismiss = { vm.confirmPrompt = null },
        )
    }
}

@Composable
private fun PermissionScreen(vm: ExplorerViewModel) {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.onResume() }
    val accent = LocalExtra.current.accent
    Box(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF161B24), Color(0xFF0D1016)))),
    ) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(Modifier.size(96.dp).clip(RoundedCornerShape(28.dp)).background(accent.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
                Icon(Ic.Folder, contentDescription = null, tint = accent, modifier = Modifier.size(54.dp))
            }
            Spacer(Modifier.height(22.dp))
            Text("Unicorn Explorer", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.height(8.dp))
            Text("Your files. Nobody else's business.", fontSize = 15.sp, color = Color(0xFFB9C0D0))
            Spacer(Modifier.height(28.dp))
            PermissionPoint(Ic.Shield, "No internet permission", "This app cannot go online, so nothing about you or your files can leave the phone.")
            PermissionPoint(Ic.EyeOff, "No ads, no trackers", "No analytics and no accounts.")
            PermissionPoint(Ic.Folder, "Needs access to your files", "A file manager has to see every folder. Android asks you to switch that on once.")
            Spacer(Modifier.height(26.dp))
            Button(
                onClick = {
                    if (Build.VERSION.SDK_INT >= 30) {
                        try {
                            ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + ctx.packageName)))
                        } catch (e: Exception) {
                            try { ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) } catch (e2: Exception) { toast(ctx, "Open Settings and allow all files access for Unicorn Explorer") }
                        }
                    } else {
                        launcher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
                    }
                },
                modifier = Modifier.fillMaxWidth().height(54.dp),
                shape = RoundedCornerShape(16.dp),
            ) { Text("Allow access to files", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
            Spacer(Modifier.height(10.dp))
            Text(
                if (Build.VERSION.SDK_INT >= 30) "Switch on \"Allow access to manage all files\", then come back." else "Tap Allow when Android asks.",
                fontSize = 13.sp, color = Color(0xFF8E97AA), textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun PermissionPoint(icon: ImageVector, title: String, body: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = LocalExtra.current.accent, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            Text(body, fontSize = 13.sp, color = Color(0xFFB9C0D0), lineHeight = 18.sp)
        }
    }
}

@Composable
private fun DrawerContent(vm: ExplorerViewModel, close: () -> Unit) {
    val accent = LocalExtra.current.accent
    val primary = Fs.primaryRoot()
    ModalDrawerSheet {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 16.dp, top = 22.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(accent.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
                    Icon(Ic.Folder, contentDescription = null, tint = accent)
                }
                Spacer(Modifier.width(14.dp))
                Column {
                    Text("Unicorn Explorer", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("Offline. No trackers.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            DrawerItem(Icons.Default.Home, "Home") { vm.home(); close() }

            DrawerHeader("Storage")
            for (v in vm.volumes) {
                DrawerItem(if (v.removable) Ic.SdCard else Ic.Phone, v.label, formatSize(v.free) + " free") { vm.browsePath(v.path); close() }
            }
            DrawerItem(Ic.Storage, "Device root", "/") { vm.browsePath("/"); close() }
            DrawerItem(Ic.Android, "App data", "Android/data") { vm.browsePath(joinPath(primary, "Android/data")); close() }

            val quick = listOf("Download", "DCIM", "Pictures", "Documents", "Movies", "Music")
                .map { joinPath(primary, it) }.filter { File(it).isDirectory }
            if (quick.isNotEmpty() || Store.bookmarks.isNotEmpty()) {
                DrawerHeader("Favourites")
                for (b in Store.bookmarks) DrawerItem(Icons.Default.Star, nameOf(b), parentOf(b)) { vm.browsePath(b); close() }
                for (q in quick) DrawerItem(Ic.Folder, nameOf(q)) { vm.browsePath(q); close() }
            }

            DrawerHeader("Library")
            DrawerItem(Ic.Image, "Images") { vm.browse(Loc.Cat(Category.IMAGES)); close() }
            DrawerItem(Ic.Video, "Videos") { vm.browse(Loc.Cat(Category.VIDEOS)); close() }
            DrawerItem(Ic.Music, "Music") { vm.browse(Loc.Cat(Category.AUDIO)); close() }
            DrawerItem(Ic.Doc, "Documents") { vm.browse(Loc.Cat(Category.DOCS)); close() }
            DrawerItem(Ic.History, "Timeline") { vm.browse(Loc.Cat(Category.RECENT)); close() }
            DrawerItem(Ic.Storage, "Large files") { vm.browse(Loc.Cat(Category.LARGE)); close() }

            DrawerHeader("Tools")
            DrawerItem(Ic.Apps, "Apps and their data") { vm.go(Dest.Apps); close() }
            DrawerItem(Ic.Chart, "Storage map") { vm.go(Dest.Analyzer(primary)); close() }
            DrawerItem(Ic.Broom, "Clean up") { vm.go(Dest.Cleaner); close() }
            DrawerItem(Icons.Default.Lock, "Vault") { vm.go(Dest.Vault); close() }
            DrawerItem(Ic.Sparkle, "Ask Gemma") { vm.go(Dest.Ai(null)); close() }
            DrawerItem(Ic.Swap, "Organise with Claude") { vm.go(Dest.Claude(vm.current.loc.dirPath ?: primary)); close() }
            DrawerItem(Ic.History, "Recycle bin") { vm.go(Dest.Trash); close() }
            DrawerItem(Ic.Terminal, "Terminal") { vm.go(Dest.Terminal(vm.current.loc.dirPath ?: primary)); close() }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Row(
                Modifier.fillMaxWidth().clickable { Store.update { it.copy(showHidden = !it.showHidden) } }.padding(horizontal = 28.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (Store.settings.showHidden) Ic.Eye else Ic.EyeOff, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(14.dp))
                Text("Show hidden files", modifier = Modifier.weight(1f), fontSize = 15.sp)
                Switch(checked = Store.settings.showHidden, onCheckedChange = { on -> Store.update { it.copy(showHidden = on) } })
            }
            DrawerItem(Icons.Default.Settings, "Settings") { vm.go(Dest.Settings); close() }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun DrawerHeader(text: String) {
    Text(
        text.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 28.dp, top = 16.dp, bottom = 6.dp),
    )
}

@Composable
private fun DrawerItem(icon: ImageVector, label: String, detail: String? = null, onClick: () -> Unit) {
    NavigationDrawerItem(
        label = {
            Column {
                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
                if (detail != null) Text(detail, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        selected = false,
        onClick = onClick,
        icon = { Icon(icon, contentDescription = null) },
        modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding).height(if (detail != null) 54.dp else 48.dp),
    )
}

/** Small round dot used for tag colours. */
@Composable
fun TagDot(index: Int, size: Int = 12) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(TagColors[index.coerceIn(0, TagColors.lastIndex)]))
}

/** True when the phone's "Remove animations" / animator scale 0 is on. */
private fun animationsOff(ctx: android.content.Context): Boolean = try {
    Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
} catch (t: Throwable) { false }

/**
 * Opens or closes the drawer. With animations turned off the drawer is snapped instead of animated, so the
 * Menu button still works for people who use "Remove animations".
 */
private suspend fun moveDrawer(drawer: androidx.compose.material3.DrawerState, ctx: android.content.Context, open: Boolean) {
    val target = if (open) DrawerValue.Open else DrawerValue.Closed
    try {
        if (animationsOff(ctx)) drawer.snapTo(target) else if (open) drawer.open() else drawer.close()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (t: Throwable) {
        try { drawer.snapTo(target) } catch (t2: Throwable) { }
    }
}
