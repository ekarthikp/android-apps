@file:OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

// check:allow maxWidth ColumnScope

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/*
 * One bar at the bottom that always holds the next thing you might want to do: move around the app, act on what is
 * selected, or drop what you picked up. Messages and running jobs sit just above it.
 */

private val DockHeight = 66.dp
private val DockGap = 12.dp

/** Room a scrolling screen leaves at its end so nothing hides behind the dock. */
@Composable
fun dockRoom(): Dp = DockHeight + DockGap * 2 + LocalBottomExtra.current + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

/** Quiets the page where it runs out behind the dock, so half a row never peeks out below it. */
@Composable
fun DockShade(modifier: Modifier = Modifier) {
    val bg = LocalLook.current.bg
    val h = DockHeight + DockGap + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(
        modifier.fillMaxWidth().height(h).background(
            Brush.verticalGradient(0f to bg.copy(alpha = 0f), 0.45f to bg.copy(alpha = 0.5f), 0.8f to bg.copy(alpha = 0.93f), 1f to bg.copy(alpha = 0.97f)),
        ),
    )
}

/** Height of whatever else sits above the dock all the time (the music bar). */
val LocalBottomExtra = compositionLocalOf { 0.dp }

private enum class DockMode { NAV, SELECT, TRAY }

/** What the browser wants the dock to do with the selection. */
class SelectActions(
    val onDelete: () -> Unit, val onMore: () -> Unit,
    val onCopy: () -> Unit, val onMove: () -> Unit, val onShare: () -> Unit, val onClear: () -> Unit,
)

@Composable
fun Dock(vm: ExplorerViewModel, glass: GlassState?, actions: SelectActions?, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val pane = vm.current
    val clip = vm.clipboard
    val browsing = vm.dest is Dest.Browser
    val mode = when {
        browsing && pane.selection.isNotEmpty() && actions != null -> DockMode.SELECT
        browsing && clip != null -> DockMode.TRAY
        else -> DockMode.NAV
    }
    val left = look.prefs.leftHand
    Row(
        modifier.fillMaxWidth().padding(horizontal = 14.dp).height(DockHeight),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val pill: @Composable () -> Unit = {
            Box(Modifier.weight(1f).fillMaxHeight().glass(glass, look.dockShape)) {
                AnimatedContent(
                    targetState = mode,
                    transitionSpec = {
                        (fadeIn(Motion.enter()) + slideInVertically(Motion.enter()) { it / 3 }) togetherWith (fadeOut(Motion.exit()) + slideOutVertically(Motion.exit()) { -it / 4 })
                    },
                    label = "dock",
                ) { m: DockMode ->
                    when (m) {
                        DockMode.NAV -> NavPill(vm)
                        DockMode.SELECT -> if (actions != null) SelectPill(vm, pane, actions)
                        DockMode.TRAY -> TrayPill(vm)
                    }
                }
            }
        }
        val round: @Composable () -> Unit = { RoundAction(vm, mode, actions) }
        if (left) { round(); pill() } else { pill(); round() }
    }
}

@Composable
private fun RoundAction(vm: ExplorerViewModel, mode: DockMode, actions: SelectActions?) {
    val look = LocalLook.current
    val icon = if (mode == DockMode.NAV) Ic.Search else Ic.Close
    val desc = when (mode) { DockMode.NAV -> "Search"; DockMode.SELECT -> "Clear selection"; DockMode.TRAY -> "Put down" }
    val bg = if (mode == DockMode.NAV) look.accent else look.raised
    val fg = if (mode == DockMode.NAV) look.onAccent else look.ink
    Box(
        Modifier.size(DockHeight).press(look.dockShape, shrink = 0.93f, role = Role.Button) {
            when (mode) {
                DockMode.NAV -> vm.startSearch()
                DockMode.SELECT -> actions?.onClear?.invoke()
                DockMode.TRAY -> vm.clearClipboard()
            }
        }.background(bg),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(targetState = icon to desc, transitionSpec = { (fadeIn(Motion.enter()) + scaleIn(Motion.enter(), 0.8f)) togetherWith fadeOut(Motion.exit()) }, label = "round") { p: Pair<ImageVector, String> ->
            Icon(p.first, contentDescription = p.second, tint = fg, modifier = Modifier.size(27.dp))
        }
    }
}

private class Tab(val label: String, val icon: ImageVector, val filled: ImageVector, val dest: Dest)

private val Tabs = listOf(
    Tab("Home", Ic.Home, Ic.HomeFill, Dest.Home),
    Tab("Files", Ic.Folder, Ic.FolderFill, Dest.Browser),
    Tab("Tools", Ic.Widgets, Ic.WidgetsFill, Dest.Tools),
)

@Composable
private fun NavPill(vm: ExplorerViewModel) {
    val look = LocalLook.current
    val view = LocalView.current
    val at = Tabs.indexOfFirst { it.dest == vm.dest }.coerceAtLeast(0)
    BoxWithConstraints(Modifier.fillMaxSize().padding(6.dp)) {
        val w = maxWidth / Tabs.size
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val x: Dp by animateDpAsState(w * (if (rtl) Tabs.lastIndex - at else at), Motion.move(), label = "tab")
        Box(Modifier.offset(x = if (rtl) -(w * Tabs.lastIndex - x) else x).width(w).fillMaxHeight().clip(look.panelShape).background(look.accentSoft))
        Row(Modifier.fillMaxSize()) {
            Tabs.forEachIndexed { i, t ->
                val on = i == at
                Column(
                    Modifier.weight(1f).fillMaxHeight().press(look.panelShape, shrink = 0.94f, role = Role.Tab) { if (!on) Buzz.tick(view); vm.dock(t.dest) }
                        .semantics { selected = on },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    Icon(if (on) t.filled else t.icon, contentDescription = null, tint = if (on) look.onAccentSoft else look.mute, modifier = Modifier.size(24.dp))
                    Text(t.label, style = look.tiny.copy(color = if (on) look.ink else look.mute), maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun DockAction(label: String, icon: ImageVector, modifier: Modifier, tint: Color = LocalLook.current.ink, onClick: () -> Unit) {
    val look = LocalLook.current
    Column(
        modifier.fillMaxHeight().press(look.panelShape, shrink = 0.93f, role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(23.dp))
        Text(label, style = look.tiny.copy(color = tint), maxLines = 1)
    }
}

@Composable
private fun SelectPill(vm: ExplorerViewModel, pane: Pane, a: SelectActions) {
    val look = LocalLook.current
    val adding = vm.clipboard != null
    Row(Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 5.dp)) {
        if (adding) DockAction("Add", Ic.Add, Modifier.weight(1f), look.accent) { vm.addSelection(pane) }
        else DockAction("Copy", Ic.Copy, Modifier.weight(1f), onClick = a.onCopy)
        DockAction("Move", Ic.Move, Modifier.weight(1f), onClick = a.onMove)
        DockAction("Share", Ic.Share, Modifier.weight(1f), onClick = a.onShare)
        DockAction("Delete", Ic.Delete, Modifier.weight(1f), look.danger, a.onDelete)
        DockAction("More", Ic.MoreHoriz, Modifier.weight(1f), onClick = a.onMore)
    }
}

/** What was picked up: a small pile, how many, and the two ways to put it down. */
@Composable
private fun TrayPill(vm: ExplorerViewModel) {
    val look = LocalLook.current
    val clip = vm.clipboard ?: return
    val here = vm.current.loc is Loc.Dir
    val n = clip.items.size
    Row(Modifier.fillMaxSize().padding(start = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(48.dp).height(42.dp)) {
            val few = clip.items.take(3)
            few.asReversed().forEachIndexed { i, f ->
                val k = few.size - 1 - i
                Box(Modifier.offset(x = (k * 5).dp, y = (k * 2).dp).rotate(k * 7f)) { FileThumb(f, 36.dp) }
            }
        }
        Spacer(Modifier.width(6.dp))
        Text(countLabel(n), style = look.subheading, maxLines = 1)
        Spacer(Modifier.weight(1f))
        Btn("Move here", kind = if (clip.cut) BtnKind.MAIN else BtnKind.QUIET, small = true, enabled = here) { vm.paste(vm.current, cut = true) }
        Spacer(Modifier.width(2.dp))
        Btn("Copy here", kind = if (clip.cut) BtnKind.QUIET else BtnKind.MAIN, small = true, enabled = here) { vm.paste(vm.current, cut = false) }
    }
}

// ---------------------------------------------------------------- messages and jobs above the dock

/** Collects the view model's messages and shows the newest one until it times out or is swiped away. */
@Composable
fun Notices(vm: ExplorerViewModel, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val ctx = LocalContext.current
    val view = LocalView.current
    var now: UiMessage? by remember { mutableStateOf<UiMessage?>(null) }
    var shown: Boolean by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        vm.messages.collect { m: UiMessage ->
            now = m
            shown = true
            if (m.bad) Buzz.no(view) else if (m.action != null) Buzz.ok(view)
        }
    }
    LaunchedEffect(now, shown) {
        val m = now
        if (m == null || !shown) return@LaunchedEffect
        // People who need more time (screen readers, slow readers) get the time they set in Android.
        val base = if (m.action != null) 7000 else 3800 + m.text.length * 12
        val ms = try {
            val am = ctx.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            if (android.os.Build.VERSION.SDK_INT >= 29 && am != null) am.getRecommendedTimeoutMillis(base, 2 or 4) else base
        } catch (t: Throwable) { base }
        delay(ms.toLong())
        shown = false
    }
    // Screens without the dock have their own buttons down there. Undo stays in History.
    val rootNow = vm.dest.root
    LaunchedEffect(rootNow) { if (!rootNow) shown = false }
    AnimatedVisibility(
        visible = shown && now != null, modifier = modifier,
        enter = fadeIn(Motion.enter()) + slideInVertically(Motion.enter()) { it / 2 },
        exit = fadeOut(Motion.exit()) + slideOutVertically(Motion.exit()) { it / 3 },
    ) {
        val m = now ?: return@AnimatedVisibility
        Row(
            Modifier.padding(horizontal = 14.dp).widthIn(max = 640.dp).fillMaxWidth().clip(look.panelShape).background(look.ink)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = "Dismiss") { shown = false }
                .padding(start = 16.dp, end = 6.dp, top = 5.dp, bottom = 5.dp).semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (m.bad) {
                Icon(Ic.Error, contentDescription = null, tint = Color(ColorMath.readable(look.c.danger, 4.0, look.c.ink)), modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
            }
            Text(m.text, style = look.label.copy(color = look.bg, fontWeight = null), maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
            val act = m.action
            if (m.actionLabel != null && act != null) {
                val link = Color(ColorMath.readable(look.c.accent, 4.6, look.c.ink))
                Box(
                    Modifier.height(44.dp).press(look.chip, role = Role.Button) { shown = false; act() }.padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(m.actionLabel, style = look.label.copy(color = link), maxLines = 1) }
            }
        }
    }
}

/** How much of the screen the job takes, with the space around it. */
val JobPillRoom = 100.dp

private fun runningOp(vm: ExplorerViewModel): Op? = vm.ops.firstOrNull { it.big && (it.phase == OpPhase.RUNNING || it.phase == OpPhase.PAUSED) }

/** A copy that is over in a blink does not need a progress bar flashing past. */
@Composable
fun rememberJobShown(vm: ExplorerViewModel): Boolean {
    val op = runningOp(vm)
    var ripe: Boolean by remember(op?.id) { mutableStateOf(false) }
    LaunchedEffect(op?.id) { if (op != null) { delay(350); ripe = true } }
    return op != null && ripe
}

/** The big job that is running: how far, how long, pause and stop. Tap for the whole queue. */
@Composable
fun JobPill(vm: ExplorerViewModel, shown: Boolean, glass: GlassState?, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val look = LocalLook.current
    val op = runningOp(vm)
    var last: Op? by remember { mutableStateOf<Op?>(null) }
    if (op != null) last = op
    AnimatedVisibility(
        visible = op != null && shown, modifier = modifier,
        enter = fadeIn(Motion.enter()) + slideInVertically(Motion.enter()) { it / 2 },
        exit = fadeOut(Motion.exit()) + slideOutVertically(Motion.exit()) { it / 3 },
    ) {
        val o = op ?: last ?: return@AnimatedVisibility
        val waiting = vm.ops.count { it.big && it.phase == OpPhase.WAITING }
        Column(
            Modifier.padding(horizontal = 14.dp).widthIn(max = 640.dp).fillMaxWidth().glass(glass, look.panelShape)
                .press(shrink = 0.985f, label = "Show jobs", onClick = onOpen).padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(o.title, style = look.label, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    Text(jobLine(o, waiting), style = look.figures, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { vm.togglePause(o) }) { Icon(if (o.phase == OpPhase.PAUSED) Ic.Play else Ic.Pause, contentDescription = if (o.phase == OpPhase.PAUSED) "Carry on" else "Pause", tint = look.ink, modifier = Modifier.size(22.dp)) }
                IconButton(onClick = { vm.cancelOp(o) }) { Icon(Ic.Close, contentDescription = "Stop", tint = look.ink, modifier = Modifier.size(22.dp)) }
            }
            HornProgress(o.fraction, Modifier.padding(end = 10.dp), height = 18.dp, color = if (o.phase == OpPhase.PAUSED) look.mute else look.accent, track = look.top)
        }
    }
}

private fun jobLine(o: Op, waiting: Int): String {
    val more = if (waiting > 0) ", $waiting more after this" else ""
    if (o.phase == OpPhase.PAUSED) return "Paused at " + formatSize(o.done) + more
    if (o.total <= 0) return (o.item.ifEmpty { "Getting ready" }) + more
    val left = o.left
    return formatSize(o.done) + " of " + formatSize(o.total) + (if (left.isNotEmpty()) ", $left" else "") + more
}

/** Every job: running, waiting and the ones that hit problems. */
@Composable
fun JobsSheet(vm: ExplorerViewModel, onDismiss: () -> Unit) {
    val look = LocalLook.current
    val jobs = vm.ops.filter { it.big || it.problems.isNotEmpty() }
    LaunchedEffect(jobs.isEmpty()) { if (jobs.isEmpty()) onDismiss() }
    USheet(onDismiss, "Jobs") {
        for (o in jobs) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                Text(o.title, style = look.label, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                when {
                    o.phase == OpPhase.WAITING -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Waiting for its turn", style = look.small, modifier = Modifier.weight(1f))
                        Btn("Remove", kind = BtnKind.QUIET, small = true) { vm.cancelOp(o) }
                    }
                    o.active -> {
                        Text(o.item, style = look.small, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        Spacer(Modifier.height(8.dp))
                        HornProgress(o.fraction, height = 22.dp)
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(jobLine(o, 0), style = look.figures)
                                if (o.perSecond > 0 && o.phase == OpPhase.RUNNING) Text(formatSize(o.perSecond) + " a second", style = look.figures)
                            }
                            Btn(if (o.phase == OpPhase.PAUSED) "Carry on" else "Pause", kind = BtnKind.SOFT, small = true) { vm.togglePause(o) }
                            Spacer(Modifier.width(6.dp))
                            Btn("Stop", kind = BtnKind.QUIET, small = true) { vm.cancelOp(o) }
                        }
                    }
                    else -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(o.result, style = look.small, modifier = Modifier.weight(1f))
                        Btn("See which", kind = BtnKind.SOFT, small = true) { onDismiss(); vm.showProblems = o }
                    }
                }
            }
        }
    }
}

/** Which files failed, why, and one button to try only those again. */
@Composable
fun ProblemsSheet(vm: ExplorerViewModel, op: Op) {
    val look = LocalLook.current
    val close = { vm.showProblems = null; vm.dismissOp(op) }
    USheet(close, if (op.problems.size == 1) "1 file had a problem" else "${op.problems.size} files had a problem") {
        for (group in op.problems.groupBy { it.reason }) {
            Text(group.key, style = look.label.copy(color = look.danger), modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp))
            for (f in group.value.take(40)) {
                Text(nameOf(f.path), style = look.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp))
                Text(parentOf(f.path), style = look.small, maxLines = 1, overflow = TextOverflow.StartEllipsis, modifier = Modifier.padding(horizontal = 20.dp))
            }
            if (group.value.size > 40) Text("and ${group.value.size - 40} more", style = look.small, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        }
        val again = op.retry
        if (again != null) {
            Btn("Try these again", Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp), icon = Ic.Refresh) { close(); again() }
        }
    }
}

// ---------------------------------------------------------------- the + button

class NewChoice(val label: String, val icon: ImageVector, val onClick: () -> Unit)

/** Opens upwards into its choices, nearest the thumb first. */
@Composable
fun NewButton(choices: List<NewChoice>, open: Boolean, setOpen: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val left = look.prefs.leftHand
    val turn: Float by animateFloatAsState(if (open) 45f else 0f, Motion.move(), label = "plus")
    Column(modifier, horizontalAlignment = if (left) Alignment.Start else Alignment.End) {
        AnimatedVisibility(open, enter = fadeIn(Motion.enter()) + slideInVertically(Motion.enter()) { it / 4 }, exit = fadeOut(Motion.exit())) {
            Column(horizontalAlignment = if (left) Alignment.Start else Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                for (c in choices) {
                    Row(
                        Modifier.height(54.dp).press(look.control, role = Role.Button) { setOpen(false); c.onClick() }.background(look.panel).ring(look.control).padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(c.icon, contentDescription = null, tint = look.accent, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(c.label, style = look.label)
                    }
                }
            }
        }
        Box(
            Modifier.size(58.dp).press(look.panelShape, shrink = 0.92f, role = Role.Button) { setOpen(!open) }.background(if (open) look.ink else look.accentSoft),
            contentAlignment = Alignment.Center,
        ) { Icon(Ic.Add, contentDescription = if (open) "Close" else "New", tint = if (open) look.bg else look.onAccentSoft, modifier = Modifier.size(28.dp).rotate(turn)) }
    }
}

/** Dims the page while the + choices are open; tapping it closes them. */
@Composable
fun Dimmer(on: Boolean, onClick: () -> Unit) {
    val a: Float by animateFloatAsState(if (on) 1f else 0f, Motion.quick(), label = "dim")
    if (a > 0.01f) {
        Box(
            Modifier.fillMaxSize().alpha(a).background(LocalLook.current.bg.copy(alpha = 0.78f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = "Close", enabled = on, onClick = onClick),
        )
    }
}
