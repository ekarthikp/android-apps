package com.karthik.unicorn

// check:allow scaleX scaleY translationX translationY rotationZ alpha size

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

/** What can be gone through one by one. */
enum class Pile(val id: String, val label: String, val icon: ImageVector) {
    SCREENSHOTS("screenshots", "Screenshots", Ic.Screenshot),
    PHOTOS("photos", "Photos", Ic.Image),
    DOWNLOADS("downloads", "Downloads", Ic.Download),
    VIDEOS("videos", "Videos", Ic.Video),
    BIG("big", "Big files", Ic.Scale),
}

/** Files the user chose to keep, so they are not asked about again. Hashes only. Blocking; any thread. */
object Kept {
    private const val CAP = 60_000
    private var set: HashSet<String>? = null
    private fun file(ctx: Context) = File(ctx.filesDir, "kept.txt")
    private fun key(f: FileItem) = TextKeys.sha1Hex(f.path + "|" + f.size).take(14)

    @Synchronized private fun load(ctx: Context): HashSet<String> {
        set?.let { return it }
        val s = HashSet<String>()
        try { if (file(ctx).isFile) file(ctx).forEachLine { if (it.length == 14 && s.size < CAP) s.add(it) } } catch (t: Throwable) { }
        set = s
        return s
    }

    @Synchronized fun has(ctx: Context, f: FileItem): Boolean = key(f) in load(ctx)

    @Synchronized fun add(ctx: Context, items: List<FileItem>) {
        val s = load(ctx)
        val fresh = items.map { key(it) }.filter { s.add(it) }
        if (fresh.isEmpty()) return
        try { file(ctx).appendText(fresh.joinToString("\n", postfix = "\n")) } catch (t: Throwable) { }
    }

    @Synchronized fun forget(ctx: Context) { set = HashSet(); try { file(ctx).delete() } catch (t: Throwable) { } }
}

/** One round of tidying. Lives outside the screen so opening a file and coming back does not start it again. */
class TidyRound(val pile: Pile) {
    var cards: List<FileItem>? by mutableStateOf<List<FileItem>?>(null)
    var at: Int by mutableIntStateOf(0)
    /** true = keep, false = bin, in the order they were decided. */
    var said: List<Boolean> by mutableStateOf<List<Boolean>>(emptyList())

    val binned: List<FileItem> get() { val c = cards ?: return emptyList(); return said.mapIndexedNotNull { i, keep -> if (keep) null else c.getOrNull(i) } }
    val kept: List<FileItem> get() { val c = cards ?: return emptyList(); return said.mapIndexedNotNull { i, keep -> if (keep) c.getOrNull(i) else null } }

    companion object { var last: TidyRound? = null }
}

/** Blocking. */
private fun pileOf(ctx: Context, p: Pile): List<FileItem> {
    val all = when (p) {
        Pile.SCREENSHOTS -> MediaIndex.query(ctx, Category.IMAGES).filter { it.path.contains("/screenshot", ignoreCase = true) }
        Pile.PHOTOS -> MediaIndex.query(ctx, Category.IMAGES).filter { !it.path.contains("/screenshot", ignoreCase = true) }
        Pile.VIDEOS -> MediaIndex.query(ctx, Category.VIDEOS)
        Pile.BIG -> MediaIndex.query(ctx, Category.LARGE)
        Pile.DOWNLOADS -> Fs.list(joinPath(Fs.primaryRoot(), "Download")).items.filter { !it.isDir && !it.isHidden }.sortedBy { it.modified }
    }
    return all.filter { !it.isHidden && !Kept.has(ctx, it) }.distinctBy { it.path }
}

/** Blocking. A picture of the file for its card, or null when an icon has to do. */
private suspend fun cardPicture(ctx: Context, f: FileItem): Bitmap? = try {
    when (f.kind) {
        FileKind.IMAGE -> Thumbs.decodeSampled(f.path, 1100)
        FileKind.VIDEO, FileKind.AUDIO, FileKind.APK -> Thumbs.load(ctx, f, 720)
        FileKind.PDF -> ParcelFileDescriptor.open(File(f.path), ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                if (r.pageCount == 0) null else r.openPage(0).use { page ->
                    val w = 800
                    val b = Bitmap.createBitmap(w, (w.toFloat() * page.height / page.width).toInt().coerceIn(1, 1600), Bitmap.Config.ARGB_8888)
                    b.eraseColor(android.graphics.Color.WHITE)
                    page.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    b
                }
            }
        }
        else -> null
    }
} catch (t: Throwable) { null }

/** Go through files one at a time: right to keep, left for the bin. Nothing moves until the end, and even then it can be undone. */
@Composable
fun SwipeTidyScreen(vm: ExplorerViewModel, pile: String, onBack: () -> Unit) {
    val look = LocalLook.current
    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var kind: Pile by remember { mutableStateOf(TidyRound.last?.takeIf { it.cards != null && it.said.isNotEmpty() }?.pile ?: Pile.entries.firstOrNull { it.id == pile } ?: Pile.PHOTOS) }
    var round: TidyRound by remember { mutableStateOf(TidyRound.last?.takeIf { it.pile == kind } ?: TidyRound(kind)) }
    var leaving: Boolean by remember { mutableStateOf(false) }
    var party: Int by remember { mutableIntStateOf(0) }
    val x: Animatable<Float, AnimationVector1D> = remember { Animatable(0f) }
    val y: Animatable<Float, AnimationVector1D> = remember { Animatable(0f) }

    LaunchedEffect(round) {
        TidyRound.last = round
        if (round.cards == null) round.cards = withContext(Dispatchers.IO) { try { pileOf(ctx, round.pile) } catch (t: Throwable) { emptyList() } }
    }
    val cards = round.cards
    val at = round.at
    val bin = round.binned
    val bytes = bin.sumOf { it.size }
    val over = cards != null && at >= cards.size

    fun finish(leave: Boolean) {
        val gone = round.binned
        val keep = round.kept
        scope.launch(Dispatchers.IO) { Kept.add(ctx.applicationContext, keep) }
        if (gone.isNotEmpty()) { vm.delete(gone, permanent = false); Buzz.ok(view) }
        TidyRound.last = null
        if (leave) onBack() else { party++; round = TidyRound(kind) }
    }
    fun decide(keep: Boolean, width: Float) {
        val c = round.cards ?: return
        if (round.at >= c.size) return
        scope.launch {
            x.animateTo((if (keep) 1f else -1f) * width * 1.35f, Motion.exit())
            round.said = round.said + keep
            round.at = round.at + 1
            x.snapTo(0f)
            y.snapTo(0f)
        }
    }
    fun undo() {
        if (round.said.isEmpty()) return
        Buzz.tick(view)
        round.said = round.said.dropLast(1)
        round.at = round.at - 1
    }
    fun leave() { if (round.said.isEmpty()) { TidyRound.last = null; onBack() } else leaving = true }
    BackHandler { leave() }

    Box(Modifier.fillMaxSize().background(look.bg)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(64.dp).padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { leave() }) { Icon(Ic.Back, contentDescription = "Back", tint = look.ink) }
                Text("Swipe to tidy", style = look.heading, modifier = Modifier.weight(1f))
                if (round.said.isNotEmpty()) Btn("Finish", kind = BtnKind.SOFT, small = true) { leaving = true }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in Pile.entries) Chip(p.label, kind == p, icon = p.icon) {
                    if (p != kind) {
                        if (round.said.isNotEmpty()) finish(leave = false)
                        kind = p
                        round = TidyRound(p)
                    }
                }
            }
            if (cards != null && cards.isNotEmpty()) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    HornProgress((at.toFloat() / cards.size).coerceIn(0f, 1f), height = 16.dp, live = false)
                    Spacer(Modifier.height(6.dp))
                    Row {
                        Text(countLabel(minOf(at + 1, cards.size)) + " of " + countLabel(cards.size), style = look.figures, modifier = Modifier.weight(1f))
                        Text(if (bin.isEmpty()) "Nothing for the bin yet" else formatSize(bytes) + " for the bin", style = look.figures.copy(color = if (bin.isEmpty()) look.mute else look.ink))
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 22.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                when {
                    cards == null -> {}
                    cards.isEmpty() -> EmptyState(Ic.CheckCircle, "Nothing left to go through", "Files you keep aren't asked about again", action = "Ask about them again") {
                        scope.launch { withContext(Dispatchers.IO) { Kept.forget(ctx.applicationContext) }; round = TidyRound(kind) }
                    }
                    over -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        LaunchedEffect(Unit) { party++; Buzz.ok(view) }
                        Text("You reached the end", style = look.screenTitle, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(6.dp))
                        Text(if (bin.isEmpty()) "You kept everything." else countLabel(bin.size) + (if (bin.size == 1) " file, " else " files, ") + formatSize(bytes) + ", ready for the bin.", style = look.body.copy(color = look.mute), textAlign = TextAlign.Center)
                        Spacer(Modifier.height(20.dp))
                        Btn(if (bin.isEmpty()) "Done" else "Move them to the bin") { finish(leave = true) }
                    }
                    else -> {
                        for (k in minOf(at + 2, cards.lastIndex) downTo at) {
                            val f = cards[k]
                            val depth = k - at
                            key(f.path) { FileCard(f, depth, x, y, onDecide = { keep, w -> decide(keep, w) }, onOpen = { vm.open(f, listOf(f)) }) }
                        }
                    }
                }
            }
            if (cards != null && cards.isNotEmpty() && !over) {
                Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 10.dp, bottom = 18.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    RoundBtn("Bin", Ic.Delete, look.dangerSoft, look.onDangerSoft, 72) { Buzz.tick(view); decide(false, 1400f) }
                    RoundBtn("Undo", Ic.Undo, look.panel, if (round.said.isEmpty()) look.line else look.ink, 54) { undo() }
                    RoundBtn("Keep", Ic.Heart, look.accentSoft, look.onAccentSoft, 72) { Buzz.tick(view); decide(true, 1400f) }
                }
            }
        }
        Celebrate(party)
    }

    if (leaving) USheet({ leaving = false }, if (bin.isEmpty()) "Finish here?" else "Move ${countLabel(bin.size)} to the bin?") {
        Text(
            if (bin.isEmpty()) "You kept ${countLabel(round.kept.size)}. They won't be asked about again."
            else "That's ${formatSize(bytes)}. They wait in the bin for ${Trash.KEEP_DAYS} days, so you can still change your mind.",
            style = look.body.copy(color = look.mute), modifier = Modifier.padding(horizontal = 20.dp),
        )
        Spacer(Modifier.height(16.dp))
        Btn(if (bin.isEmpty()) "Finish" else "Move to the bin", Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { leaving = false; finish(leave = true) }
        Btn("Leave without changing anything", Modifier.fillMaxWidth().padding(horizontal = 16.dp), kind = BtnKind.QUIET) { leaving = false; TidyRound.last = null; onBack() }
    }
}

@Composable
private fun RoundBtn(label: String, icon: ImageVector, bg: Color, fg: Color, size: Int, onClick: () -> Unit) {
    val look = LocalLook.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(size.dp).press(CircleShape, shrink = 0.9f, role = Role.Button, onClick = onClick).background(bg), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = fg, modifier = Modifier.size((size * 0.42f).dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(label, style = look.tiny)
    }
}

@Composable
private fun FileCard(f: FileItem, depth: Int, x: Animatable<Float, AnimationVector1D>, y: Animatable<Float, AnimationVector1D>, onDecide: (Boolean, Float) -> Unit, onOpen: () -> Unit) {
    val look = LocalLook.current
    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val pic: ImageBitmap? by produceState<ImageBitmap?>(null, f.path) { if (depth > 0) delay(30); value = withContext(Dispatchers.IO) { cardPicture(ctx.applicationContext, f)?.asImageBitmap() } }
    var armed: Boolean by remember { mutableStateOf(false) }
    val top = depth == 0
    Column(
        Modifier.fillMaxSize()
            .graphicsLayer {
                if (top) {
                    translationX = x.value
                    translationY = y.value
                    rotationZ = (x.value / size.width.coerceAtLeast(1f)) * 9f
                } else {
                    // The cards underneath come forward as the top one leaves.
                    val go = (abs(x.value) / size.width.coerceAtLeast(1f)).coerceIn(0f, 1f)
                    val d = depth - go
                    val s = 1f - 0.05f * d
                    scaleX = s
                    scaleY = s
                    translationY = 16.dp.toPx() * d
                }
            }
            .then(if (!top) Modifier else Modifier.pointerInput(f.path) {
                detectDragGestures(
                    onDragEnd = {
                        val w = size.width.toFloat()
                        val go = armed
                        armed = false
                        if (go) onDecide(x.value > 0, w) else scope.launch { launch { x.animateTo(0f, Motion.move()) }; launch { y.animateTo(0f, Motion.move()) } }
                    },
                    onDragCancel = { armed = false; scope.launch { launch { x.animateTo(0f, Motion.move()) }; launch { y.animateTo(0f, Motion.move()) } } },
                ) { change, d ->
                    change.consume()
                    val nx = x.value + d.x
                    scope.launch { x.snapTo(nx); y.snapTo(y.value + d.y * 0.4f) }
                    val far = abs(nx) > size.width * 0.27f
                    if (far != armed) { armed = far; if (far) Buzz.edge(view) else Buzz.tick(view) }
                }
            })
            .press(look.dockShape, shrink = 1f, enabled = top, label = "Open", onClick = onOpen).background(look.panel).ring(look.dockShape),
    ) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val b = pic
            if (b != null) Image(b, contentDescription = f.name, contentScale = if (f.kind == FileKind.PDF || f.kind == FileKind.APK) ContentScale.Fit else ContentScale.Crop, modifier = Modifier.fillMaxSize().then(if (f.kind == FileKind.APK) Modifier.padding(60.dp) else Modifier))
            else FileIconBox(f.kind, 120.dp, ext = f.ext)
            if (top) {
                Stamp("Keep", look.accent, look.onAccent, Modifier.align(Alignment.TopStart)) { (x.value / 260f).coerceIn(0f, 1f) }
                Stamp("Bin", look.danger, look.onDanger, Modifier.align(Alignment.TopEnd)) { (-x.value / 260f).coerceIn(0f, 1f) }
            }
        }
        Column(Modifier.fillMaxWidth().background(look.panel).padding(horizontal = 18.dp, vertical = 14.dp)) {
            Text(f.name, style = look.label, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Row {
                Text(whenLabel(f.modified) + ", in " + nameOf(f.parent), style = look.small, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(10.dp))
                Text(formatSize(f.size), style = look.figures)
            }
        }
    }
}

@Composable
private fun Stamp(text: String, bg: Color, fg: Color, modifier: Modifier, strength: () -> Float) {
    val look = LocalLook.current
    Box(modifier.padding(18.dp).graphicsLayer { alpha = strength(); val s = 0.85f + 0.15f * strength(); scaleX = s; scaleY = s }.clip(look.control).background(bg).padding(horizontal = 18.dp, vertical = 9.dp)) {
        Text(text, style = look.heading.copy(color = fg))
    }
}
