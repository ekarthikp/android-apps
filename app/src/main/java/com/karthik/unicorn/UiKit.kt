@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.karthik.unicorn

// check:allow maxWidth

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import android.widget.Toast
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Safe from any thread: a toast made off the main thread would throw, so it is posted to the main thread. */
fun toast(ctx: Context, msg: String) {
    val app = ctx.applicationContext ?: ctx
    val show = Runnable { try { Toast.makeText(app, msg, Toast.LENGTH_SHORT).show() } catch (t: Throwable) { } }
    val main = android.os.Looper.getMainLooper()
    if (android.os.Looper.myLooper() == main) show.run() else android.os.Handler(main).post(show)
}

/** "Just now", "5 min ago", "2 h ago", "Yesterday, 14:02", "Mon, 14:02", "12 Dec", "12 Dec 2024". */
fun whenLabel(ms: Long, now: Long = System.currentTimeMillis()): String {
    if (ms <= 0) return ""
    val ago = now - ms
    if (ago in -60_000L..59_999L) return "Just now"
    if (ago in 0..3_599_999L) return "${ago / 60_000} min ago"
    val c = Calendar.getInstance()
    c.timeInMillis = now
    val year = c.get(Calendar.YEAR)
    c.set(Calendar.HOUR_OF_DAY, 0)
    c.set(Calendar.MINUTE, 0)
    c.set(Calendar.SECOND, 0)
    c.set(Calendar.MILLISECOND, 0)
    val today = c.timeInMillis
    val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
    if (ms >= today && ago >= 0) return if (ago < 6 * 3_600_000L) "${ago / 3_600_000} h ago" else "Today, $time"
    c.add(Calendar.DAY_OF_MONTH, -1)
    if (ms >= c.timeInMillis && ago >= 0) return "Yesterday, $time"
    c.add(Calendar.DAY_OF_MONTH, -5)
    if (ms >= c.timeInMillis && ago >= 0) return SimpleDateFormat("EEE", Locale.getDefault()).format(Date(ms)) + ", " + time
    c.timeInMillis = ms
    val f = if (c.get(Calendar.YEAR) == year) "d MMM" else "d MMM yyyy"
    return SimpleDateFormat(f, Locale.getDefault()).format(Date(ms))
}

/** 1204 -> "1,204" in the phone's own style. */
fun countLabel(n: Int): String = String.format(Locale.getDefault(), "%,d", n)

/** Keeps the clock readable while a page without a top bar scrolls under it. */
@Composable
fun StatusShade(modifier: Modifier = Modifier) {
    val bg = LocalLook.current.bg
    val h = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(h).background(bg.copy(alpha = 0.94f)))
        Box(Modifier.fillMaxWidth().height(10.dp).background(Brush.verticalGradient(listOf(bg.copy(alpha = 0.94f), bg.copy(alpha = 0f)))))
    }
}

/** Starts a page under its top bar. The page itself runs on under the navigation bar; [endRoom] keeps its last row clear of it. */
@Composable
fun Modifier.below(pad: PaddingValues): Modifier {
    val d = LocalLayoutDirection.current
    return this.padding(start = pad.calculateStartPadding(d), top = pad.calculateTopPadding(), end = pad.calculateEndPadding(d))
}

/** The same for a page that is not in a Scaffold. */
@Composable
fun endRoom(): PaddingValues = PaddingValues(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp)

/** The empty stretch after the last row: past the navigation bar, or past a bar of buttons. */
fun endRoom(pad: PaddingValues): PaddingValues = PaddingValues(bottom = pad.calculateBottomPadding() + 24.dp)

/** A hairline around a surface: the app's only kind of edge. */
@Composable
fun Modifier.ring(shape: Shape, color: Color = LocalLook.current.line): Modifier = this.border(1.dp, color, shape)

// ---------------------------------------------------------------- top bar

@Composable
fun barColors(): TopAppBarColors {
    val look = LocalLook.current
    return TopAppBarDefaults.topAppBarColors(
        containerColor = look.bg, scrolledContainerColor = look.bg,
        navigationIconContentColor = look.ink, titleContentColor = look.ink, actionIconContentColor = look.ink,
    )
}

/** Standard top bar: back arrow (when onBack != null), title, optional line under it, action icons. */
@Composable
fun UnicornTopBar(
    title: String,
    onBack: (() -> Unit)?,
    subtitle: String? = null,
    /** File names keep their ending in sight; the title of a book reads from the start. */
    fileName: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val look = LocalLook.current
    TopAppBar(
        title = {
            Column(Modifier.padding(start = if (onBack == null) 4.dp else 0.dp)) {
                if (title.isNotEmpty()) Text(title, maxLines = 1, overflow = if (fileName) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis, style = look.heading, modifier = Modifier.semantics { heading() })
                if (!subtitle.isNullOrEmpty()) Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = look.small)
            }
        },
        navigationIcon = {
            if (onBack != null) IconButton(onClick = onBack) { Icon(Ic.Back, contentDescription = "Back") }
        },
        actions = actions,
        colors = barColors(),
    )
}

/** A square icon button on its own surface, for the few actions that stand alone. */
@Composable
fun PadButton(
    icon: ImageVector, desc: String, modifier: Modifier = Modifier, size: Dp = 46.dp, on: Boolean = false, enabled: Boolean = true,
    onLong: (() -> Unit)? = null, onClick: () -> Unit,
) {
    val look = LocalLook.current
    Box(
        modifier.size(size).alpha(if (enabled) 1f else 0.4f)
            .press(look.control, enabled = enabled, shrink = 0.93f, role = Role.Button, onLong = onLong, onClick = onClick)
            .background(if (on) look.accentSoft else look.panel).ring(look.control, if (on) Color.Transparent else look.line),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = desc, tint = if (on) look.onAccentSoft else look.ink, modifier = Modifier.size(size * 0.48f)) }
}

// ---------------------------------------------------------------- buttons, chips, switches

enum class BtnKind { MAIN, SOFT, QUIET, DANGER }

@Composable
fun Btn(
    text: String, modifier: Modifier = Modifier, kind: BtnKind = BtnKind.MAIN, icon: ImageVector? = null,
    enabled: Boolean = true, small: Boolean = false, onClick: () -> Unit,
) {
    val look = LocalLook.current
    val bg = when (kind) { BtnKind.MAIN -> look.accent; BtnKind.SOFT -> look.accentSoft; BtnKind.QUIET -> Color.Transparent; BtnKind.DANGER -> look.danger }
    val fg = when (kind) { BtnKind.MAIN -> look.onAccent; BtnKind.SOFT -> look.onAccentSoft; BtnKind.QUIET -> look.accent; BtnKind.DANGER -> look.onDanger }
    Row(
        modifier.height(if (small) 42.dp else 52.dp).alpha(if (enabled) 1f else 0.42f)
            .press(if (small) look.chip else look.control, enabled = enabled, role = Role.Button, onClick = onClick)
            .background(bg).padding(horizontal = if (small) 14.dp else 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(if (small) 18.dp else 21.dp))
            Spacer(Modifier.width(if (small) 7.dp else 9.dp))
        }
        Text(text, style = look.label.copy(color = fg), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Chip(
    text: String, on: Boolean, modifier: Modifier = Modifier, icon: ImageVector? = null, trailing: String? = null,
    onLong: (() -> Unit)? = null, onClick: () -> Unit,
) {
    val look = LocalLook.current
    val fg = if (on) look.onAccentSoft else look.ink
    Row(
        modifier.height(40.dp).press(look.chip, role = Role.Button, onLong = onLong, onClick = onClick)
            .background(if (on) look.accentSoft else look.bg).ring(look.chip, if (on) Color.Transparent else look.line)
            .semantics { selected = on }.padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = if (on) fg else look.mute, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(7.dp))
        }
        Text(text, style = look.label.copy(color = fg, fontSize = look.small.fontSize * 1.06f), maxLines = 1)
        if (trailing != null) {
            Spacer(Modifier.width(7.dp))
            Text(trailing, style = look.figures.copy(color = if (on) fg else look.mute), maxLines = 1)
        }
    }
}

/** Two to four choices side by side; the marker slides to the one picked. */
@Composable
fun Segmented(options: List<String>, picked: Int, modifier: Modifier = Modifier, icons: List<ImageVector>? = null, onPick: (Int) -> Unit) {
    val look = LocalLook.current
    val view = LocalView.current
    BoxWithConstraints(modifier.fillMaxWidth().height(46.dp).clip(look.control).background(look.raised).padding(4.dp)) {
        val w = maxWidth / options.size.coerceAtLeast(1)
        val x: Dp by animateDpAsState(w * picked.coerceIn(0, options.lastIndex.coerceAtLeast(0)), Motion.move(), label = "segment")
        Box(Modifier.offset(x = x).width(w).fillMaxHeight().clip(look.chip).background(if (look.dark) look.top else look.panel))
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { i, o ->
                Row(
                    Modifier.weight(1f).fillMaxHeight().press(look.chip, role = Role.Tab) { if (i != picked) { Buzz.tick(view); onPick(i) } }
                        .semantics { selected = i == picked },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
                ) {
                    val c = if (i == picked) look.ink else look.mute
                    if (icons != null) {
                        Icon(icons[i], contentDescription = null, tint = c, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(o, style = look.label.copy(color = c, fontSize = look.small.fontSize * 1.04f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
fun USwitch(checked: Boolean, onChange: ((Boolean) -> Unit)?) {
    val look = LocalLook.current
    Switch(
        checked = checked, onCheckedChange = onChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = look.onAccent, checkedTrackColor = look.accent, checkedBorderColor = Color.Transparent,
            uncheckedThumbColor = look.mute, uncheckedTrackColor = look.raised, uncheckedBorderColor = look.line,
        ),
    )
}

@Composable
fun USlider(value: Float, onChange: (Float) -> Unit, range: ClosedFloatingPointRange<Float>, modifier: Modifier = Modifier, steps: Int = 0, onDone: () -> Unit = {}) {
    val look = LocalLook.current
    val view = LocalView.current
    Slider(
        value = value, valueRange = range, steps = steps, modifier = modifier, onValueChangeFinished = onDone,
        onValueChange = { v: Float ->
            if (steps > 0 && v != value) Buzz.tick(view)
            onChange(v)
        },
        colors = SliderDefaults.colors(
            thumbColor = look.accent, activeTrackColor = look.accent, inactiveTrackColor = look.raised,
            activeTickColor = look.onAccent.copy(alpha = 0.5f), inactiveTickColor = look.mute.copy(alpha = 0.5f),
        ),
    )
}

// ---------------------------------------------------------------- groups and rows

/** A quiet panel that holds related rows. */
@Composable
fun Group(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val look = LocalLook.current
    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(look.panelShape).background(look.panel).padding(vertical = 6.dp),
        content = content,
    )
}

/** Icon, title, one line of help, and something on the right. */
@Composable
fun SettingRow(
    title: String, hint: String? = null, icon: ImageVector? = null, modifier: Modifier = Modifier, danger: Boolean = false,
    enabled: Boolean = true, onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null,
) {
    val look = LocalLook.current
    val base = modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.45f)
    val m = if (onClick != null) base.press(shrink = 0.985f, enabled = enabled, onClick = onClick) else base
    Row(m.heightIn(min = 58.dp).padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = if (danger) look.danger else look.mute, modifier = Modifier.size(23.dp))
            Spacer(Modifier.width(16.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = look.name.copy(color = if (danger) look.danger else look.ink))
            if (!hint.isNullOrEmpty()) Text(hint, style = look.small)
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

@Composable
fun ToggleRow(title: String, hint: String?, checked: Boolean, icon: ImageVector? = null, onChange: (Boolean) -> Unit) {
    SettingRow(title, hint, icon, onClick = { onChange(!checked) }) { USwitch(checked, onChange) }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    val look = LocalLook.current
    Row(modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 22.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = look.heading, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).semantics { heading() })
        if (action != null) Btn(action, kind = BtnKind.QUIET, small = true, onClick = onAction)
    }
}

/** Standard list row for a file: picture, name, when it changed, tag dot, and its size on the right. */
@Composable
fun FileRow(
    item: FileItem,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    selected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    /** How far someone got in it, 0..1, drawn as a small horn. Below 0: nothing. */
    part: Float = -1f,
    trailing: (@Composable () -> Unit)? = null,
) {
    val look = LocalLook.current
    Row(
        modifier.fillMaxWidth().press(shrink = 0.985f, onLong = onLongClick, onClick = onClick)
            .background(if (selected) look.accentSoft else Color.Transparent)
            .heightIn(min = look.rowHeight).padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileThumb(item, look.rowIcon)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = look.name, modifier = Modifier.alpha(if (item.isHidden) 0.6f else 1f))
            val sub = subtitle ?: whenLabel(item.modified)
            if (sub.isNotEmpty()) Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, style = look.small)
            if (part >= 0f) HornGauge(listOf(HornPart(part, look.accent)), Modifier.padding(top = 5.dp).widthIn(max = 220.dp), ridges = 24, height = 9.dp)
        }
        val tag = Store.tags[item.path]
        if (tag != null) {
            Spacer(Modifier.width(8.dp))
            TagDot(tag, 10)
        }
        Spacer(Modifier.width(10.dp))
        if (trailing != null) trailing() else if (!item.isDir) Text(formatSize(item.size), style = look.figures, maxLines = 1)
    }
}

/** Small round dot used for tag colours. */
@Composable
fun TagDot(index: Int, size: Int = 12) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(TagColors[index.coerceIn(0, TagColors.lastIndex)]))
}

/** Nothing here: one line, a hint, and (if there is one) the thing to do about it. */
@Composable
fun EmptyState(icon: ImageVector, title: String, hint: String? = null, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    val look = LocalLook.current
    Column(
        modifier.fillMaxSize().padding(horizontal = 36.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = look.mute.copy(alpha = 0.7f), modifier = Modifier.size(46.dp))
        Spacer(Modifier.height(14.dp))
        Text(title, style = look.subheading, textAlign = TextAlign.Center)
        if (!hint.isNullOrEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(hint, style = look.small, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 320.dp))
        }
        if (action != null) {
            Spacer(Modifier.height(18.dp))
            Btn(action, kind = BtnKind.SOFT, onClick = onAction)
        }
    }
}

// ---------------------------------------------------------------- sheets

/** Bottom sheet with a title. Its content scrolls when it is taller than the screen. */
@Composable
fun USheet(onDismiss: () -> Unit, title: String? = null, scroll: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val look = LocalLook.current
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = state, containerColor = look.panel, contentColor = look.ink,
        shape = RoundedCornerShape(topStart = look.r(28), topEnd = look.r(28)),
        dragHandle = { Box(Modifier.padding(top = 10.dp, bottom = 8.dp).size(width = 36.dp, height = 4.dp).clip(CircleShape).background(look.line)) },
    ) {
        val m = Modifier.fillMaxWidth()
        Column(if (scroll) m.verticalScroll(rememberScrollState()) else m) {
            if (title != null) {
                Text(
                    title, style = look.heading, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 10.dp).semantics { heading() },
                )
            }
            content(this)
            Spacer(Modifier.navigationBarsPadding().height(14.dp))
        }
    }
}

@Composable
fun SheetRow(icon: ImageVector, label: String, hint: String? = null, danger: Boolean = false, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    SettingRow(label, hint, icon, danger = danger, onClick = onClick, trailing = trailing)
}

// ---------------------------------------------------------------- text fields

/** Search box and other one-line inputs that sit on the page. */
@Composable
fun Field(
    value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier, icon: ImageVector? = Ic.Search,
    focus: FocusRequester? = null, ime: ImeAction = ImeAction.Search, onIme: () -> Unit = {}, tag: String = "field", trailing: (@Composable () -> Unit)? = null,
) {
    val look = LocalLook.current
    Row(
        modifier.fillMaxWidth().height(54.dp).clip(look.control).background(look.panel).ring(look.control).padding(start = 15.dp, end = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = look.mute, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(11.dp))
        }
        val base = Modifier.weight(1f).testTag(tag)
        // Words put in from outside (a suggestion that was tapped) leave the cursor after them, ready to go on typing.
        var held: TextFieldValue by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
        BasicTextField(
            value = if (held.text == value) held else TextFieldValue(value, TextRange(value.length)),
            onValueChange = { v: TextFieldValue -> held = v; if (v.text != value) onChange(v.text) }, singleLine = true, textStyle = look.name, cursorBrush = SolidColor(look.accent),
            keyboardOptions = KeyboardOptions(imeAction = ime),
            keyboardActions = KeyboardActions(onAny = { onIme() }),
            modifier = if (focus != null) base.focusRequester(focus) else base,
            decorationBox = { inner: @Composable () -> Unit ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, style = look.name.copy(color = look.mute), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            },
        )
        if (value.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Ic.Close, contentDescription = "Clear", tint = look.mute, modifier = Modifier.size(20.dp)) }
        if (trailing != null) trailing()
    }
}

// ---------------------------------------------------------------- dialogs

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    destructive: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmLabel, color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * One-line text prompt with the keyboard already up. `validate` returns an error message, or null when the text is
 * fine. For file names, `nameOnly` selects the part before the extension, so typing replaces the name and keeps ".pdf".
 */
@Composable
fun TextInputDialog(
    title: String,
    initial: String = "",
    label: String = "",
    confirmLabel: String = "OK",
    validate: (String) -> String? = { null },
    nameOnly: Boolean = false,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var value: TextFieldValue by remember {
        val end = if (nameOnly) splitName(initial).first.length else initial.length
        mutableStateOf(TextFieldValue(initial, TextRange(0, end)))
    }
    val text = value.text
    val error = validate(text)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(60); try { focus.requestFocus() } catch (t: Throwable) { } }
    val ok = error == null && text.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value, onValueChange = { v: TextFieldValue -> value = v }, singleLine = true,
                label = if (label.isEmpty()) null else ({ Text(label) }),
                isError = error != null && text.isNotEmpty(),
                supportingText = if (error != null && text.isNotEmpty()) ({ Text(error) }) else null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (ok) onConfirm(text.trim()) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onConfirm(text.trim()) }) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Password / PIN prompt. `numeric` shows the number keyboard. */
@Composable
fun PasswordDialog(
    title: String,
    message: String? = null,
    error: String? = null,
    numeric: Boolean = false,
    confirmLabel: String = "OK",
    onConfirm: (CharArray) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                if (message != null) {
                    Text(message, style = LocalLook.current.small)
                    Spacer(Modifier.height(10.dp))
                }
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.NumberPassword else KeyboardType.Password),
                    isError = error != null,
                    supportingText = if (error != null) ({ Text(error) }) else null,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(enabled = text.isNotEmpty(), onClick = { onConfirm(text.toCharArray()) }) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Progress of a job a screen runs itself (backup, clean up, vault). File copies use the dock instead. */
@Composable
fun ProgressDialog(state: OpState, onCancel: (() -> Unit)?) {
    val look = LocalLook.current
    AlertDialog(
        onDismissRequest = {},
        title = { Text(state.title) },
        text = {
            Column {
                if (state.detail.isNotEmpty()) {
                    Text(state.detail, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = look.small)
                    Spacer(Modifier.height(12.dp))
                }
                val f = if (state.total > 0) (state.done.toFloat() / state.total.toFloat()).coerceIn(0f, 1f) else -1f
                HornProgress(f, height = 20.dp)
                if (state.total > 0) {
                    Spacer(Modifier.height(10.dp))
                    Text(formatSize(state.done) + " of " + formatSize(state.total), style = look.figures)
                }
            }
        },
        confirmButton = {
            if (onCancel != null) TextButton(onClick = onCancel) { Text("Cancel") }
        },
    )
}

/** "Working on it", for the middle of a page that has nothing to show yet. */
@Composable
fun Busy(modifier: Modifier = Modifier, color: Color = LocalLook.current.accent, track: Color = LocalLook.current.raised) {
    HornProgress(-1f, modifier.width(130.dp), color = color, track = track, height = 16.dp)
}

/** A number that counts up to its value instead of jumping. */
@Composable
fun CountUp(value: Long, style: TextStyle, modifier: Modifier = Modifier, format: (Long) -> String) {
    val f: Float by animateFloatAsState(value.toFloat(), Motion.fill(), label = "count")
    val shown = if (f.roundToInt().toLong() == value || kotlin.math.abs(f - value) < value * 0.002f + 1f) value else f.toLong()
    Text(format(shown), style = style, maxLines = 1, modifier = modifier)
}

/**
 * Thumbnails: a memory cache in front of a disk cache. Videos, album art and app icons are slow to make, so once
 * made they are kept (at most 80 MB) and appear at once the next time.
 */
object Thumbs {
    private const val DISK_MAX = 80L * 1024 * 1024
    private val cache = object : LruCache<String, Bitmap>(32 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val gate = Semaphore(4)
    @Volatile private var pruned = false

    private fun keyOf(item: FileItem, px: Int) = item.path + "|" + item.modified + "|" + px

    /** The thumbnail if it is already in memory. Cheap; any thread. */
    fun ready(item: FileItem, px: Int): Bitmap? = cache.get(keyOf(item, px))

    /** Frees the memory cache when Android asks for memory back. */
    fun trim(all: Boolean) { if (all) cache.evictAll() else cache.trimToSize(12 * 1024) }

    private fun slow(item: FileItem): Boolean =
        item.kind == FileKind.VIDEO || item.kind == FileKind.AUDIO || item.kind == FileKind.APK || item.kind == FileKind.PDF || item.kind == FileKind.DOC || (item.kind == FileKind.IMAGE && item.size > 6L * 1024 * 1024)

    private fun diskFile(ctx: Context, key: String): File = File(File(ctx.cacheDir, "thumbs"), TextKeys.sha1Hex(key) + ".webp")

    private fun fromDisk(ctx: Context, key: String): Bitmap? {
        val f = diskFile(ctx, key)
        if (!f.isFile) return null
        return try { BitmapFactory.decodeFile(f.absolutePath) } catch (t: Throwable) { null }
    }

    private fun toDisk(ctx: Context, key: String, b: Bitmap) {
        try {
            val f = diskFile(ctx, key)
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            @Suppress("DEPRECATION")
            val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
            FileOutputStream(tmp).use { out -> b.compress(format, 82, out) }
            tmp.renameTo(f)
        } catch (t: Throwable) { }
        prune(ctx)
    }

    private fun prune(ctx: Context) {
        if (pruned) return
        pruned = true
        try {
            val all = File(ctx.cacheDir, "thumbs").listFiles()?.sortedByDescending { it.lastModified() } ?: return
            var sum = 0L
            for (f in all) { sum += f.length(); if (sum > DISK_MAX) f.delete() }
        } catch (t: Throwable) { }
    }
    private val RASTER = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif")

    fun supports(item: FileItem): Boolean {
        if (item.isDir || item.viaShell) return false
        return when (item.kind) {
            FileKind.IMAGE -> item.ext in RASTER
            FileKind.VIDEO, FileKind.AUDIO -> true
            FileKind.APK -> item.ext == "apk"
            FileKind.PDF -> item.size in 1..300L * 1024 * 1024
            FileKind.DOC -> item.ext == "epub"
            else -> false
        }
    }

    suspend fun load(ctx: Context, item: FileItem, px: Int): Bitmap? {
        val key = keyOf(item, px)
        cache.get(key)?.let { return it }
        val bmp = gate.withPermit {
            withContext(Dispatchers.IO) {
                try {
                    val keep = slow(item)
                    (if (keep) fromDisk(ctx, key) else null) ?: decode(ctx, item, px)?.also { b -> if (keep) toDisk(ctx, key, b) }
                } catch (t: Throwable) { null }
            }
        }
        if (bmp != null) cache.put(key, bmp)
        return bmp
    }

    private fun decode(ctx: Context, item: FileItem, px: Int): Bitmap? = when (item.kind) {
        FileKind.IMAGE -> decodeSampled(item.path, px, Bitmap.Config.RGB_565)
        FileKind.VIDEO -> {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(item.path)
                r.getFrameAtTime(-1)?.let { scaleDown(it, px) }
            } finally {
                try { r.release() } catch (t: Throwable) { }
            }
        }
        FileKind.AUDIO -> {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(item.path)
                val art = r.embeddedPicture
                if (art == null) null else BitmapFactory.decodeByteArray(art, 0, art.size)?.let { scaleDown(it, px) }
            } finally {
                try { r.release() } catch (t: Throwable) { }
            }
        }
        FileKind.APK -> {
            val pm = ctx.packageManager
            val ai = pm.getPackageArchiveInfo(item.path, 0)?.applicationInfo
            if (ai == null) null else {
                ai.sourceDir = item.path
                ai.publicSourceDir = item.path
                ai.loadIcon(pm).toBitmap(px.coerceAtLeast(48), px.coerceAtLeast(48))
            }
        }
        FileKind.PDF -> firstPage(item.path, px)
        FileKind.DOC -> Epub.cover(File(item.path))?.let { decodeBytes(it, px) }
        else -> null
    }

    /** The top of a PDF's first page, on white. */
    private fun firstPage(path: String, px: Int): Bitmap? =
        android.os.ParcelFileDescriptor.open(File(path), android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            android.graphics.pdf.PdfRenderer(fd).use { r ->
                if (r.pageCount == 0) null else r.openPage(0).use { page ->
                    val w = px.coerceIn(64, 700)
                    val h = (w.toLong() * page.height / page.width.coerceAtLeast(1)).toInt().coerceIn(w / 3, w * 2)
                    val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    b.eraseColor(android.graphics.Color.WHITE)
                    page.render(b, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    b
                }
            }
        }

    private fun decodeBytes(bytes: ByteArray, px: Int): Bitmap? {
        val o = BitmapFactory.Options()
        o.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var n = 1
        while (o.outWidth / (n * 2) >= px && o.outHeight / (n * 2) >= px) n *= 2
        o.inJustDecodeBounds = false
        o.inSampleSize = n
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
    }

    private fun scaleDown(src: Bitmap, px: Int): Bitmap {
        val big = maxOf(src.width, src.height)
        if (big <= px * 2) return src
        val f = (px * 2).toFloat() / big
        return Bitmap.createScaledBitmap(src, (src.width * f).toInt().coerceAtLeast(1), (src.height * f).toInt().coerceAtLeast(1), true)
    }

    /** Degrees (0, 90, 180, 270) the image must be rotated by, read from EXIF. */
    fun exifRotation(path: String): Int = try {
        when (ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (t: Throwable) { 0 }

    /**
     * Decodes an image file so that its shorter side is at least `minPx` when possible (power-of-two
     * downsampling), already rotated upright. Returns null when the file is not a decodable image.
     * Blocking: call off the main thread.
     */
    fun decodeSampled(path: String, minPx: Int, config: Bitmap.Config = Bitmap.Config.ARGB_8888): Bitmap? {
        val bounds = BitmapFactory.Options()
        bounds.inJustDecodeBounds = true
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= minPx && bounds.outHeight / (sample * 2) >= minPx) sample *= 2
        val opts = BitmapFactory.Options()
        opts.inSampleSize = sample
        opts.inPreferredConfig = config
        val bmp = BitmapFactory.decodeFile(path, opts) ?: return null
        val rot = if (extOf(path) in setOf("jpg", "jpeg", "heic", "heif", "webp")) exifRotation(path) else 0
        if (rot == 0) return bmp
        val m = Matrix()
        m.postRotate(rot.toFloat())
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }
}
