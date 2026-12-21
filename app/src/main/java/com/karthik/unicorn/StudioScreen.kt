@file:OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.karthik.unicorn

// check:allow ColumnScope drawRoundRect drawCircle AnimatedVisibility

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.random.Random

/** Everything about how the app looks and feels, with the result in front of you while you change it. */
@Composable
fun StudioScreen(onBack: () -> Unit) {
    RevealHost { Studio(onBack) }
}

private enum class Slot(val label: String, val hint: String) {
    ACCENT("Main colour", "Buttons, ticks and progress"),
    SECOND("Second colour", "Small highlights"),
    FOLDER("Folders", "Every folder without its own colour"),
    TINT("Background tint", "How the page is coloured"),
}

@Composable
private fun Studio(onBack: () -> Unit) {
    val look = LocalLook.current
    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val reveal = LocalReveal.current
    val prefs = look.prefs
    val draft = LookStore.draft
    val seed = LookStore.seed()
    var slot: Slot? by remember { mutableStateOf<Slot?>(null) }
    var naming: Boolean by remember { mutableStateOf(false) }
    var pasting: Boolean by remember { mutableStateOf(false) }
    var spins: Int by remember { mutableIntStateOf(0) }

    // Work is never lost: a palette left unsaved is kept under a plain name.
    DisposableEffect(Unit) { onDispose { LookStore.draft?.let { LookStore.saveMine(freeName(), it) } } }

    fun change(apply: () -> Unit) { scope.launch { if (reveal != null) reveal.change(apply) else apply() } }
    fun pick(id: String) { Buzz.tick(view); change { LookStore.draft = null; LookStore.update { it.copy(palette = id) } } }

    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val s = withContext(Dispatchers.IO) { photoSeed(ctx, uri) }
            if (s == null) toast(ctx, "Couldn't read that picture") else reveal?.change { LookStore.draft = s }
        }
    }

    Column(Modifier.fillMaxSize().background(look.bg).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(start = 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Ic.Back, contentDescription = "Back", tint = look.ink) }
            Text("Theme Studio", style = look.heading, modifier = Modifier.weight(1f))
            IconButton(onClick = {
                Buzz.pick(view)
                spins++
                change { LookStore.draft = ColorEngine.shuffle(Random(System.nanoTime())) }
            }) { Icon(Ic.Dice, contentDescription = "Surprise me", tint = look.accent, modifier = Modifier.rotate(spins * 90f)) }
        }
        Preview(Modifier.padding(horizontal = 16.dp))
        Box(Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 110.dp)) {
                item(key = "palettes") {
                    SectionTitle("Palettes")
                    val rows = rememberLazyListState()
                    val phone = if (LookStore.phoneAvailable) listOf(Triple("phone", "Phone colours", LookStore.seedOf("phone"))) else emptyList()
                    val mine = LookStore.mine.map { Triple("mine:" + it.name, it.name, it.seed) }
                    val all = mine + PalettePresets.map { Triple(it.id, it.name, it.seed) } + phone
                    LaunchedEffect(Unit) { val i = all.indexOfFirst { it.first == prefs.palette }; if (i > 2) try { rows.scrollToItem(i - 1) } catch (t: Throwable) { } }
                    LazyRow(state = rows, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.height(148.dp)) {
                        items(all, key = { t: Triple<String, String, PaletteSeed> -> t.first }) { t: Triple<String, String, PaletteSeed> ->
                            PaletteCard(t.third, t.second, draft == null && prefs.palette == t.first) { pick(t.first) }
                        }
                    }
                }
                item(key = "own") {
                    SectionTitle("Make your own")
                    Group {
                        for (s in Slot.entries) {
                            val c = when (s) { Slot.ACCENT -> seed.accent; Slot.SECOND -> seed.second; Slot.FOLDER -> seed.folder; Slot.TINT -> seed.tint }
                            SettingRow(s.label, s.hint, onClick = { slot = s }) {
                                Box(Modifier.size(width = 54.dp, height = 34.dp).clip(look.chip).background(Color(c)).ring(look.chip, look.ink.copy(alpha = 0.14f)))
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Btn("From a photo", Modifier.weight(1f), kind = BtnKind.SOFT, small = true, icon = Ic.Photos) {
                            try { photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } catch (t: Throwable) { toast(ctx, "No app can pick a photo") }
                        }
                        Btn("Surprise me", Modifier.weight(1f), kind = BtnKind.SOFT, small = true, icon = Ic.Dice) { Buzz.pick(view); spins++; change { LookStore.draft = ColorEngine.shuffle(Random(System.nanoTime())) } }
                    }
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Btn("Copy code", Modifier.weight(1f), kind = BtnKind.QUIET, small = true, icon = Ic.Copy) { copyText(ctx, "Unicorn palette", LookStore.seed().code()) }
                        Btn("Use a code", Modifier.weight(1f), kind = BtnKind.QUIET, small = true, icon = Ic.Paste) { pasting = true }
                    }
                    if (draft == null && prefs.palette.startsWith("mine:")) {
                        Btn("Delete “${prefs.palette.substring(5)}”", Modifier.padding(horizontal = 16.dp), kind = BtnKind.QUIET, small = true, icon = Ic.Delete) { change { LookStore.deleteMine(prefs.palette.substring(5)) } }
                    }
                }
                item(key = "mode") {
                    SectionTitle("Light and dark")
                    Segmented(ThemeMode.entries.map { if (it == ThemeMode.SYSTEM) "Auto" else it.label }, modeIndex(), Modifier.padding(horizontal = 16.dp)) { i: Int ->
                        change { Store.update { it.copy(theme = ThemeMode.entries[i]) } }
                    }
                    Spacer(Modifier.height(10.dp))
                    Labelled("Contrast") { Segmented(listOf("Soft", "Normal", "High"), prefs.contrast) { i: Int -> LookStore.update { it.copy(contrast = i) } } }
                }
                item(key = "shape") {
                    SectionTitle("Shapes")
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (st in IconStyle.entries) StyleCard(st, prefs.iconStyle == st, Modifier.weight(1f)) { LookStore.update { it.copy(iconStyle = st) } }
                    }
                    Spacer(Modifier.height(6.dp))
                    Group {
                        ToggleRow("A colour for every file type", "Off keeps files plain and only colours folders", prefs.vivid) { on: Boolean -> LookStore.update { it.copy(vivid = on) } }
                    }
                    Spacer(Modifier.height(10.dp))
                    Labelled("Corners") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(24.dp).ring(RoundedCornerShape(2.dp), look.mute))
                            USlider(prefs.corners, { v: Float -> LookStore.update { it.copy(corners = v) } }, 0.2f..1.6f, Modifier.weight(1f).padding(horizontal = 10.dp))
                            Box(Modifier.size(24.dp).ring(CircleShape, look.mute))
                        }
                    }
                    Labelled("Row height") { Segmented(RowSize.entries.map { it.label }, prefs.rows.ordinal) { i: Int -> LookStore.update { it.copy(rows = RowSize.entries[i]) } } }
                }
                item(key = "text") {
                    SectionTitle("Text")
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.height(92.dp)) {
                        items(FontChoice.entries.toList(), key = { f: FontChoice -> f.name }) { f: FontChoice ->
                            val on = prefs.font == f
                            Column(
                                Modifier.size(width = 112.dp, height = 88.dp).press(look.control, shrink = 0.95f, role = Role.Button) { Buzz.tick(view); LookStore.update { it.copy(font = f) } }
                                    .background(if (on) look.accentSoft else look.panel).padding(12.dp),
                                verticalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("Ag 01", style = TextStyle(fontFamily = Fonts.title(f), fontWeight = FontWeight.Bold, fontSize = 24.sp, color = if (on) look.onAccentSoft else look.ink), maxLines = 1)
                                Text(f.label, style = look.small.copy(fontFamily = Fonts.text(f), color = if (on) look.onAccentSoft else look.mute), maxLines = 1)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Labelled("Size") {
                        var size: Float by remember { mutableFloatStateOf(prefs.textScale) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("A", style = look.small)
                            USlider(size, { v: Float -> size = v }, 0.85f..1.3f, Modifier.weight(1f).padding(horizontal = 10.dp), steps = 8, onDone = { LookStore.update { it.copy(textScale = (size * 20).roundToInt() / 20f) } })
                            Text("A", style = look.screenTitle)
                        }
                    }
                }
                item(key = "feel") {
                    SectionTitle("Feel")
                    Labelled("Motion") { Segmented(MotionLevel.entries.map { it.label }, prefs.motion.ordinal) { i: Int -> LookStore.update { it.copy(motion = MotionLevel.entries[i]) } } }
                    Group {
                        ToggleRow("Small vibrations", "A tick when something is picked up or lets go", prefs.haptics, Ic.Vibrate) { on: Boolean -> LookStore.update { it.copy(haptics = on) }; if (on) Buzz.ok(view) }
                        if (glassWorks) ToggleRow("Frosted glass", "The bar at the bottom blurs what is behind it", prefs.glass, Ic.Blur) { on: Boolean -> LookStore.update { it.copy(glass = on) } }
                        ToggleRow("Left-handed", "Puts search and the + button under your left thumb", prefs.leftHand, Ic.HandLeft) { on: Boolean -> LookStore.update { it.copy(leftHand = on) } }
                    }
                }
            }
            val bar: Modifier = Modifier.align(Alignment.BottomCenter)
            // Written out in full: inside a Column the short name means the Column's own version.
            androidx.compose.animation.AnimatedVisibility(
                visible = draft != null, modifier = bar, enter = fadeIn(Motion.enter()) + slideInVertically(Motion.enter()) { it / 2 }, exit = fadeOut(Motion.exit()) + slideOutVertically(Motion.exit()) { it / 2 },
            ) {
                Row(
                    Modifier.navigationBarsPadding().padding(16.dp).fillMaxWidth().clip(look.dockShape).background(look.panel).ring(look.dockShape).padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Btn("Go back", Modifier.weight(1f), kind = BtnKind.QUIET) { change { LookStore.draft = null } }
                    Btn("Keep it", Modifier.weight(1f)) { naming = true }
                }
            }
        }
    }

    val open = slot
    if (open != null) ColorSheet(open, seed, { s: PaletteSeed -> LookStore.draft = s }) { slot = null }
    if (naming) TextInputDialog(
        title = "Name your palette", initial = freeName(), label = "Name", confirmLabel = "Keep",
        onConfirm = { n: String -> naming = false; LookStore.draft?.let { LookStore.saveMine(n, it) }; Buzz.ok(view) }, onDismiss = { naming = false },
    )
    if (pasting) TextInputDialog(
        title = "Use a palette code", label = "UX-…", confirmLabel = "Use it", validate = { t: String -> if (PaletteSeed.parse(t.trim()) == null) "That isn't a palette code" else null },
        onConfirm = { t: String -> pasting = false; val s = PaletteSeed.parse(t.trim()); if (s != null) change { LookStore.draft = s } }, onDismiss = { pasting = false },
    )
}

private fun modeIndex(): Int = Store.settings.theme.ordinal

private fun freeName(): String {
    var n = 1
    while (true) {
        val name = if (n == 1) "My palette" else "My palette $n"
        if (LookStore.mine.none { it.name.equals(name, ignoreCase = true) }) return name
        n++
    }
}

/** Blocking. A small copy of the picture is enough to find its colours. */
private fun photoSeed(ctx: Context, uri: Uri): PaletteSeed? = try {
    val o = BitmapFactory.Options()
    o.inJustDecodeBounds = true
    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
    val p = BitmapFactory.Options()
    p.inSampleSize = (maxOf(o.outWidth, o.outHeight) / 160).coerceAtLeast(1)
    val b = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, p) }
    if (b == null || b.width < 1 || b.height < 1) null else {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        ColorEngine.fromPixels(px)
    }
} catch (t: Throwable) { null }

@Composable
private fun Labelled(label: String, content: @Composable () -> Unit) {
    val look = LocalLook.current
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        Text(label, style = look.small, modifier = Modifier.padding(start = 4.dp, bottom = 5.dp))
        content()
    }
}

/** A slice of the real app, drawn with the same parts, so what you see is what you get. */
@Composable
private fun Preview(modifier: Modifier) {
    val look = LocalLook.current
    val now = remember { System.currentTimeMillis() }
    val rows = remember {
        listOf(
            FileItem("/preview/Holiday", "Holiday", true, 0, now - 3_600_000L * 3),
            FileItem("/preview/Invoice March.pdf", "Invoice March.pdf", false, 184_320, now - 60_000L * 12),
        )
    }
    Column(modifier.fillMaxWidth().clip(look.panelShape).ring(look.panelShape).background(look.bg).padding(top = 14.dp, bottom = 10.dp)) {
        Column(Modifier.padding(horizontal = 18.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("61.4 GB", style = look.screenTitle)
                Spacer(Modifier.width(8.dp))
                Text("free", style = look.small, modifier = Modifier.padding(bottom = 3.dp).weight(1f))
                Btn("Tidy up", kind = BtnKind.MAIN, small = true) { }
            }
            Spacer(Modifier.height(8.dp))
            HornGauge(
                listOf(HornPart(0.24f, look.accent), HornPart(0.22f, look.kind(FileKind.VIDEO)), HornPart(0.18f, look.kind(FileKind.IMAGE)), HornPart(0.12f, look.kind(FileKind.ARCHIVE))),
                height = 30.dp,
            )
        }
        Spacer(Modifier.height(6.dp))
        for (r in rows) FileRow(r, onClick = { }, trailing = if (r.isDir) ({ Text("128", style = look.figures) }) else null, selected = false)
    }
}

/** A palette shown as a tiny page: its background, folder, accent, second colour and text. */
@Composable
private fun PaletteCard(seed: PaletteSeed, name: String, on: Boolean, onClick: () -> Unit) {
    val look = LocalLook.current
    val c = remember(seed, look.dark) { ColorEngine.build(seed, look.dark) }
    val shape = RoundedCornerShape(look.r(20))
    Column(
        Modifier.size(width = 104.dp, height = 144.dp).press(shape, shrink = 0.95f, role = Role.Button, onClick = onClick).background(Color(c.bg))
            .ring(shape, if (on) look.accent else Color(c.line)).semantics { contentDescription = name + if (on) ", in use" else "" }.padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FolderPicture(42.dp, color = Color(c.folder), back = Color(c.folderBack))
            Spacer(Modifier.weight(1f))
            if (on) Box(Modifier.size(22.dp).clip(CircleShape).background(Color(c.accent)), contentAlignment = Alignment.Center) { Icon(Ic.Check, contentDescription = null, tint = Color(c.onAccent), modifier = Modifier.size(15.dp)) }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.weight(1.7f).height(18.dp).clip(RoundedCornerShape(look.r(7))).background(Color(c.accent)))
            Box(Modifier.weight(1f).height(18.dp).clip(RoundedCornerShape(look.r(7))).background(Color(c.second)))
        }
        Spacer(Modifier.height(5.dp))
        Box(Modifier.fillMaxWidth(0.8f).height(6.dp).clip(CircleShape).background(Color(c.top)))
        Spacer(Modifier.weight(1f))
        Text(name, style = look.small.copy(color = Color(c.ink), fontWeight = FontWeight(600)), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** One icon style, shown with a folder and a file drawn in it. */
@Composable
private fun StyleCard(style: IconStyle, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    val own = remember(look, style) { Look(look.c, look.prefs.copy(iconStyle = style)) }
    Column(
        modifier.press(look.control, shrink = 0.95f, role = Role.Button, onClick = onClick).background(if (on) look.accentSoft else look.panel).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CompositionLocalProvider(LocalLook provides own) {
            Row {
                FileIconBox(FileKind.FOLDER, 38.dp)
                Spacer(Modifier.width(4.dp))
                FileIconBox(FileKind.PDF, 38.dp, ext = "pdf")
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(style.label, style = look.small.copy(color = if (on) look.onAccentSoft else look.ink))
    }
}

// ---------------------------------------------------------------- picking one colour

/**
 * Hue, strength and brightness as three tracks painted with the colours you would get. Any choice works: the engine
 * keeps text readable whatever is picked here.
 */
@Composable
private fun ColorSheet(slot: Slot, seed: PaletteSeed, onSeed: (PaletteSeed) -> Unit, onDismiss: () -> Unit) {
    val look = LocalLook.current
    val start = when (slot) { Slot.ACCENT -> seed.accent; Slot.SECOND -> seed.second; Slot.FOLDER -> seed.folder; Slot.TINT -> seed.tint }
    val first = remember { ColorMath.toOklch(start) }
    var h: Float by remember { mutableFloatStateOf(first.h.toFloat()) }
    var c: Float by remember { mutableFloatStateOf(first.c.toFloat()) }
    var l: Float by remember { mutableFloatStateOf(first.l.toFloat()) }
    var amount: Float by remember { mutableFloatStateOf(seed.tintAmount.toFloat()) }
    var hex: String by remember { mutableStateOf(ColorMath.hex(start)) }
    val base = rememberUpdatedState(seed)

    fun send(argb: Int) {
        val s = base.value
        onSeed(when (slot) {
            Slot.ACCENT -> s.copy(accent = argb)
            Slot.SECOND -> s.copy(second = argb)
            Slot.FOLDER -> s.copy(folder = argb)
            Slot.TINT -> s.copy(tint = argb, tintAmount = amount.roundToInt())
        })
    }
    fun now(): Int = ColorMath.fromOklch(l.toDouble(), c.toDouble(), h.toDouble())
    fun moved() { val x = now(); hex = ColorMath.hex(x); send(x) }
    fun jump(argb: Int) {
        val o = ColorMath.toOklch(argb)
        h = o.h.toFloat(); c = o.c.toFloat(); l = o.l.toFloat()
        hex = ColorMath.hex(argb)
        send(argb)
    }

    USheet(onDismiss, slot.label) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(54.dp).clip(look.control).background(Color(now())))
            Spacer(Modifier.width(12.dp))
            Field(hex, { t: String -> hex = t.take(7); val v = ColorMath.parseHex(t); if (v != null && t.trim().removePrefix("#").length == 6) { val o = ColorMath.toOklch(v); h = o.h.toFloat(); c = o.c.toFloat(); l = o.l.toFloat(); send(v) } }, "#17A398", Modifier.weight(1f), icon = Ic.Hash, ime = ImeAction.Done, tag = "hex")
        }
        Spacer(Modifier.height(16.dp))
        val hues = remember { (0..24).map { Color(ColorMath.fromOklch(0.72, 0.15, it * 15.0)) } }
        Track("Colour", h / 360f, hues, Color(now())) { v: Float -> h = v * 360f; if (c < 0.03f) c = 0.12f; moved() }
        if (slot != Slot.TINT) {
            val strong = (0..8).map { Color(ColorMath.fromOklch(l.toDouble(), it * 0.035, h.toDouble())) }
            Track("Strength", c / 0.28f, strong, Color(now())) { v: Float -> c = v * 0.28f; moved() }
            val bright = (0..8).map { Color(ColorMath.fromOklch(0.35 + it * 0.07, c.toDouble(), h.toDouble())) }
            Track("Brightness", (l - 0.35f) / 0.56f, bright, Color(now())) { v: Float -> l = 0.35f + v * 0.56f; moved() }
        } else {
            val amounts = (0..5).map { Color(ColorEngine.build(seed.copy(tintAmount = it * 20), look.dark).bg) }
            Track("How much", amount / 100f, amounts, Color(look.c.bg)) { v: Float -> amount = v * 100f; send(now()) }
        }
        val friends = remember(slot, seed.accent) { ColorEngine.friends(if (slot == Slot.ACCENT) seed.folder else seed.accent) }
        Text(if (slot == Slot.ACCENT) "Goes well with your folders" else "Goes well with your main colour", style = look.small, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 8.dp))
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (f in friends.take(7)) {
                Box(Modifier.size(46.dp).press(CircleShape, shrink = 0.88f, role = Role.Button) { jump(f) }.background(Color(f)).semantics { contentDescription = ColorMath.hex(f) })
            }
        }
        Spacer(Modifier.height(16.dp))
        Btn("Done", Modifier.fillMaxWidth().padding(horizontal = 16.dp), onClick = onDismiss)
    }
}

@Composable
private fun Track(label: String, value: Float, colors: List<Color>, knob: Color, onChange: (Float) -> Unit) {
    val look = LocalLook.current
    val change = rememberUpdatedState(onChange)
    val v = value.coerceIn(0f, 1f)
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        Text(label, style = look.small)
        Canvas(
            Modifier.fillMaxWidth().height(48.dp)
                .semantics { contentDescription = label; progressBarRangeInfo = ProgressBarRangeInfo(v, 0f..1f); setProgress { t: Float -> change.value(t.coerceIn(0f, 1f)); true } }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val d = awaitFirstDown()
                        val pad = size.height / 2f
                        fun at(x: Float) = ((x - pad) / (size.width - pad * 2)).coerceIn(0f, 1f)
                        change.value(at(d.position.x))
                        d.consume()
                        drag(d.id) { p -> change.value(at(p.position.x)); p.consume() }
                    }
                },
        ) {
            val pad = size.height / 2f
            val th = 22.dp.toPx()
            val top = (size.height - th) / 2f
            drawRoundRect(Brush.horizontalGradient(colors, startX = pad, endX = size.width - pad), Offset(pad - th / 2, top), Size(size.width - pad * 2 + th, th), CornerRadius(th / 2, th / 2))
            val x = pad + (size.width - pad * 2) * v
            drawCircle(look.bg, 17.dp.toPx(), Offset(x, size.height / 2))
            drawCircle(look.ink, 16.dp.toPx(), Offset(x, size.height / 2))
            drawCircle(look.bg, 14.dp.toPx(), Offset(x, size.height / 2))
            drawCircle(knob, 11.5.dp.toPx(), Offset(x, size.height / 2))
        }
        Spacer(Modifier.height(4.dp))
    }
}
