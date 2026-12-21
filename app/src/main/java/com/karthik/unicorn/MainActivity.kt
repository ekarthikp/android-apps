@file:OptIn(ExperimentalLayoutApi::class)

package com.karthik.unicorn

// check:allow scaleX scaleY translationX alpha density TRIM_MEMORY_BACKGROUND initialState targetState

import android.content.Intent
import android.hardware.usb.UsbManager
import android.os.Bundle
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.animation.core.animateDpAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {
    private val vm: ExplorerViewModel by viewModels()
    private val shizukuPermission = Shizuku.OnRequestPermissionResultListener { _, _ -> vm.accessChanged() }
    private val shizukuBinder = Shizuku.OnBinderReceivedListener { vm.accessChanged() }

    override fun onCreate(savedInstanceState: Bundle?) {
        try { CrashLog.install(this) } catch (t: Throwable) { }
        super.onCreate(savedInstanceState)
        Store.init(this)
        themeBars(true)
        try {
            Shizuku.addRequestPermissionResultListener(shizukuPermission)
            Shizuku.addBinderReceivedListenerSticky(shizukuBinder)
        } catch (t: Throwable) { }
        if (savedInstanceState == null) handle(this.intent)
        setContent {
            ThemedActivity(this) { AppRoot(vm) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** Long-press shortcuts on the app icon, and Android offering Unicorn when a USB drive is plugged in. */
    private fun handle(i: Intent?) {
        when (i?.action) {
            "com.karthik.unicorn.SEARCH" -> vm.whenReady { vm.startSearch() }
            "com.karthik.unicorn.DOWNLOADS" -> vm.whenReady { vm.browsePath(joinPath(Fs.primaryRoot(), "Download")) }
            "com.karthik.unicorn.TIDY" -> vm.whenReady { vm.go(Dest.Cleaner) }
            "com.karthik.unicorn.OPEN_DIR" -> {
                val path = i.getStringExtra("path")
                if (!path.isNullOrEmpty()) vm.whenReady { vm.browsePath(path) }
            }
            UsbManager.ACTION_USB_DEVICE_ATTACHED -> vm.whenReady { vm.home(); vm.say("Reading the drive…") }
        }
    }

    override fun onResume() {
        super.onResume()
        try { Motion.init(this); LookStore.refreshPhone(this) } catch (t: Throwable) { }
        vm.onResume()
    }

    override fun onStart() {
        super.onStart()
        Jobs.visible = true
        JobDone.clear(this)
    }

    override fun onStop() {
        super.onStop()
        Jobs.visible = false
        // Leaving the app locks the vault.
        // (Skipped once when a vault file was just handed to another app, or that app could not read it.)
        if (!isChangingConfigurations && !vm.consumeVaultHold()) {
            Thread { try { Vault.lock() } catch (t: Throwable) { } }.start()
        }
    }

    @Deprecated("Android still calls it on every version Unicorn supports")
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        try { Thumbs.trim(all = level >= TRIM_MEMORY_BACKGROUND) } catch (t: Throwable) { }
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
    val look = LocalLook.current
    if (!vm.hasAccess) {
        WelcomeScreen(vm)
        return
    }

    // ---- back, with the page leaning away under the finger
    var lean: Float by remember { mutableFloatStateOf(0f) }
    var fromLeft: Boolean by remember { mutableStateOf(true) }
    PredictiveBackHandler(enabled = vm.canGoBack) { events: Flow<BackEventCompat> ->
        try {
            events.collect { e: BackEventCompat ->
                lean = if (vm.backLeaves) e.progress else 0f
                fromLeft = e.swipeEdge == BackEventCompat.EDGE_LEFT
            }
            lean = 0f
            vm.back()
        } catch (c: CancellationException) {
            lean = 0f
            throw c
        }
    }

    val d = vm.dest
    LaunchedEffect(d) { CrashLog.note("screen " + d::class.simpleName) }
    // A plan shared into the app from Claude opens the "Organise with Claude" screen.
    val inboxPlan by PlanInbox.pending.collectAsStateWithLifecycle()
    LaunchedEffect(inboxPlan) {
        if (inboxPlan != null && vm.dest !is Dest.Claude) vm.go(Dest.Claude(vm.current.loc.dirPath ?: Fs.primaryRoot()))
    }

    val depth = vm.stack.size
    var lastDepth: Int by remember { mutableIntStateOf(depth) }
    val deeper = depth > lastDepth
    SideEffect { lastDepth = depth }

    val music by MusicPlayer.state.collectAsStateWithLifecycle()
    val mini = music.queue.isNotEmpty() && d.root
    val typing = WindowInsets.isImeVisible
    // While a keyboard slides in or out the page changes height in every frame, and while it is up the dock is away.
    // The glass rests until that is over: drawing the page twice and blurring it would be wasted work.
    var calm: Boolean by remember { mutableStateOf(true) }
    LaunchedEffect(typing) { if (typing) calm = false else if (!calm) { delay(500); calm = true } }
    val glass = rememberGlass()
    val useGlass = d.root && look.prefs.glass && glassWorks && calm && !typing
    var jobs: Boolean by remember { mutableStateOf(false) }
    val desk = remember(vm) { BrowserDesk(vm) }

    val job = rememberJobShown(vm) && d !is Dest.Image && d !is Dest.Video
    // Screens without the dock make room for the job, so it never covers their last row or their buttons.
    val jobRoom: Dp by animateDpAsState(if (job && !d.root) JobPillRoom else 0.dp, Motion.move(), label = "jobRoom")

    CompositionLocalProvider(LocalBottomExtra provides (if (mini) 74.dp else 0.dp) + (if (job) JobPillRoom else 0.dp)) {
        Box(Modifier.fillMaxSize().background(look.bg).trackTouch().imePadding()) {
            Box(Modifier.fillMaxSize().glassSource(glass, useGlass)) {
                AnimatedContent(
                    targetState = d,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        if (lean > 0f) {
                            val s = 1f - 0.07f * lean
                            scaleX = s
                            scaleY = s
                            translationX = (if (fromLeft) 1f else -1f) * 18f * density * lean
                            alpha = 1f - 0.12f * lean
                        }
                    },
                    transitionSpec = { screenMove(initialState, targetState, deeper) },
                    label = "screen",
                ) { at: Dest -> Box(Modifier.fillMaxSize().padding(bottom = if (at.root || at is Dest.Image || at is Dest.Video) 0.dp else jobRoom)) { Screen(vm, at, desk) } }
            }

            AnimatedVisibility(d.root && !typing, Modifier.align(Alignment.BottomCenter), enter = fadeIn(Motion.enter()), exit = fadeOut(Motion.exit())) { DockShade() }

            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Notices(vm)
                JobPill(vm, job, if (useGlass) glass else null) { jobs = true }
                AnimatedVisibility(mini && !typing, enter = fadeIn(Motion.enter()), exit = fadeOut(Motion.exit())) {
                    Box(Modifier.padding(horizontal = 14.dp).widthIn(max = 640.dp).clip(look.panelShape).background(look.panel).ring(look.panelShape)) {
                        MusicMiniBar(onExpand = { vm.go(Dest.Music) })
                    }
                }
                AnimatedVisibility(
                    d.root && !typing,
                    enter = fadeIn(Motion.enter()) + slideInVertically(Motion.enter()) { it },
                    exit = fadeOut(Motion.exit()) + slideOutVertically(Motion.exit()) { it },
                ) { Dock(vm, if (useGlass) glass else null, desk.actions, Modifier.widthIn(max = 560.dp)) }
            }
        }
    }

    CrashPrompt()
    NotifyAskHost()
    if (jobs) JobsSheet(vm) { jobs = false }
    vm.showProblems?.let { ProblemsSheet(vm, it) }

    vm.setupAsked?.let { s -> SetupSheet(vm, s) }

    vm.conflictPrompt?.let { c -> ConflictSheet(c) }

    vm.confirmPrompt?.let { c ->
        ConfirmDialog(
            title = c.title, text = c.text, confirmLabel = c.confirmLabel,
            onConfirm = { vm.confirmPrompt = null; c.onConfirm() },
            onDismiss = { vm.confirmPrompt = null },
        )
    }
}

/** Dock tabs swap at once; other screens grow out of the place that was touched and shrink back to it. */
private fun screenMove(from: Dest, to: Dest, deeper: Boolean): ContentTransform {
    if (from.root && to.root) return ContentTransform(fadeIn(Motion.quick()), fadeOut(tween(1)), 1f, SizeTransform(clip = false))
    val origin = TransformOrigin(LastTouch.x, LastTouch.y)
    return if (deeper) ContentTransform(fadeIn(Motion.enter()) + scaleIn(Motion.enter(), 0.93f, origin), fadeOut(Motion.exit()), 1f, SizeTransform(clip = false))
    else ContentTransform(fadeIn(Motion.quick()), fadeOut(Motion.exit()) + scaleOut(Motion.exit(), 0.94f, origin), -1f, SizeTransform(clip = false))
}

@Composable
private fun Screen(vm: ExplorerViewModel, d: Dest, desk: BrowserDesk) {
    val back: () -> Unit = { if (vm.dest == d) vm.closeScreen() }
    when (d) {
        is Dest.Home -> HomeScreen(vm)
        is Dest.Browser -> BrowserScreen(vm, desk)
        is Dest.Tools -> ToolsScreen(vm)
        is Dest.Studio -> StudioScreen(onBack = back)
        is Dest.History -> HistoryScreen(vm, onBack = back)
        is Dest.Swipe -> SwipeTidyScreen(vm, d.pile, onBack = back)
        is Dest.Licences -> LicencesScreen(onBack = back)
        is Dest.Apps -> AppsScreen(onBack = back, onBrowse = { vm.browsePath(it) })
        is Dest.Analyzer -> AnalyzerScreen(startPath = d.path, onBack = back, onBrowse = { vm.browsePath(it) })
        is Dest.Cleaner -> CleanerScreen(onBack = back, onBrowse = { vm.browsePath(it) }, onOpen = { vm.open(it, listOf(it)) }, onSwipe = { vm.go(Dest.Swipe(it)) })
        is Dest.Trash -> TrashScreen(onBack = back)
        is Dest.Vault -> VaultScreen(onBack = back, onOpenFile = { vm.openPath(it) })
        is Dest.Settings -> SettingsScreen(vm, onBack = back)
        is Dest.Terminal -> TerminalScreen(startDir = d.dir, onBack = back)
        is Dest.Ai -> AiScreen(filePath = d.file, onBack = back, onRenamed = { old, new -> Store.pathChanged(old, new) })
        is Dest.Music -> MusicPlayerScreen(onBack = back)
        is Dest.Image -> ImageViewerScreen(paths = d.paths, startIndex = d.index, onBack = back, onDelete = { p, gone -> vm.binFromViewer(p, gone) })
        is Dest.Text -> TextEditorScreen(
            path = d.path, readOnly = d.readOnly, onBack = back, onPreview = { vm.go(Dest.Web(it)) }, onOpenHex = { vm.go(Dest.Hex(it)) },
            onOpenTable = { vm.go(Dest.Office(it)) }, startEditing = d.edit,
        )
        is Dest.Hex -> HexEditorScreen(path = d.path, onBack = back)
        is Dest.Pdf -> PdfViewerScreen(path = d.path, onBack = back)
        is Dest.Web -> WebViewerScreen(path = d.path, onBack = back)
        is Dest.Office -> OfficeViewerScreen(path = d.path, onBack = back)
        is Dest.Video -> VideoPlayerScreen(path = d.path, onBack = back)
        is Dest.Bundle -> BundleInstallScreen(path = d.path, onBack = back, onBrowse = { vm.closeScreen(); vm.go(Dest.Archive(d.path)) })
        is Dest.Claude -> ClaudeLinkScreen(startPath = d.path, onBack = back, onBrowse = { vm.browsePath(it) })
        is Dest.Archive -> ArchiveScreen(
            path = d.path, onBack = back,
            onOpenExtracted = { vm.openPath(it) },
            onExtractedTo = { vm.closeScreen(); vm.browsePath(it) },
        )
    }
}

/** "3 items are already there": what each choice will do, in words. */
@Composable
private fun ConflictSheet(c: ConflictPrompt) {
    AlertDialog(
        onDismissRequest = c.cancel,
        title = { Text(if (c.count == 1) "1 item already exists there" else "${c.count} items already exist there") },
        text = {
            Column {
                for (choice in Conflict.entries) {
                    val (icon, hint) = when (choice) {
                        Conflict.KEEP_BOTH -> Ic.Duplicate to "The new one gets a number"
                        Conflict.REPLACE -> Ic.Swap to "The old one is overwritten"
                        Conflict.SKIP -> Ic.Forward to "Leave the old one, copy the rest"
                        Conflict.KEEP_NEWER -> Ic.Clock to "Replace only if yours is more recent"
                    }
                    SettingRow(choice.label, hint, icon, onClick = { c.proceed(choice) })
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = c.cancel) { Text("Cancel") } },
    )
}
