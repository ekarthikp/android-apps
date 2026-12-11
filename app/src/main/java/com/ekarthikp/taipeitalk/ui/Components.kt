@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.ekarthikp.taipeitalk.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ekarthikp.taipeitalk.AnswerState
import com.ekarthikp.taipeitalk.R
import com.ekarthikp.taipeitalk.core.Phrase
import com.ekarthikp.taipeitalk.core.Pinyin
import com.ekarthikp.taipeitalk.core.Token
import com.ekarthikp.taipeitalk.core.ToneAnalyzer
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

enum class Choice { IDLE, SELECTED, CORRECT, WRONG, DIM }

enum class BtnStyle { Primary, Accent, Blue, Secondary, Danger, Gold, Purple }

// ------------------------------------------------------------------------------------------ art & icons

/** Fluent 3D artwork for an emoji string (falls back to the system emoji). */
@Composable
fun Art(pic: String, size: Dp, modifier: Modifier = Modifier) {
    val ids = remember(pic) { EmojiArt.ids(pic) }
    if (ids == null || ids.isEmpty()) {
        Text(pic, fontSize = (size.value * 0.78f).sp, modifier = modifier, textAlign = TextAlign.Center, lineHeight = (size.value * 0.95f).sp)
        return
    }
    if (ids.size == 1) {
        Image(painterResource(ids[0]), contentDescription = null, modifier = modifier.size(size), contentScale = ContentScale.Fit)
        return
    }
    val each = size * 0.64f
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        ids.forEach { Image(painterResource(it), contentDescription = null, modifier = Modifier.size(each), contentScale = ContentScale.Fit) }
    }
}

@Composable
fun AppIcon(res: Int, tint: Color, size: Dp = 24.dp, modifier: Modifier = Modifier) {
    Icon(painterResource(res), contentDescription = null, tint = tint, modifier = modifier.size(size))
}

/** A wrapping row of 3D chips; one can be selected. */
@Composable
fun <T> ChipChoices(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { (key, label) ->
            val on = key == selected
            Tile(
                state = if (on) Choice.SELECTED else Choice.IDLE, onClick = { onSelect(key) },
                shape = RoundedCornerShape(14.dp), padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) Brand.BlueLip else p.text, maxLines = 1)
            }
        }
    }
}

/** Sliders in brand blue on a neutral track, without step dots. */
@Composable
fun appSliderColors(): SliderColors = SliderDefaults.colors(
    thumbColor = Brand.Blue,
    activeTrackColor = Brand.Blue,
    inactiveTrackColor = LocalPalette.current.cardBorder,
    activeTickColor = Color.Transparent,
    inactiveTickColor = Color.Transparent,
)

// ------------------------------------------------------------------------------------------ 3D press surfaces

private data class BtnColors(val face: Color, val lip: Color, val text: Color, val border: Color?)

@Composable
private fun btnColors(style: BtnStyle): BtnColors {
    val p = LocalPalette.current
    return when (style) {
        BtnStyle.Primary -> BtnColors(Brand.Green, Brand.GreenLip, Color.White, null)
        BtnStyle.Accent -> BtnColors(Brand.Lantern, Brand.LanternLip, Color.White, null)
        BtnStyle.Blue -> BtnColors(Brand.Blue, Brand.BlueLip, Color.White, null)
        BtnStyle.Danger -> BtnColors(Brand.Red, Brand.RedLip, Color.White, null)
        BtnStyle.Gold -> BtnColors(Brand.Gold, Brand.GoldLip, Color(0xFF5A4200), null)
        BtnStyle.Purple -> BtnColors(Brand.Purple, Brand.PurpleLip, Color.White, null)
        BtnStyle.Secondary -> BtnColors(p.card, p.cardBorder, Brand.Blue, p.cardBorder)
    }
}

/** Chunky button that sinks into its lip when pressed. */
@Composable
fun PushButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: BtnStyle = BtnStyle.Primary,
    enabled: Boolean = true,
    height: Dp = 52.dp,
    icon: Int? = null,
    art: String? = null,
) {
    val c = btnColors(style)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val lipH = 4.dp
    val sink by animateFloatAsState(if (pressed || !enabled) 1f else 0f, tween(60), label = "sink")
    val shape = RoundedCornerShape(16.dp)
    val face = if (enabled) c.face else LocalPalette.current.cardBorder
    val lip = if (enabled) c.lip else LocalPalette.current.cardBorder
    val txt = if (enabled) c.text else LocalPalette.current.subtle
    Box(
        modifier.height(height + lipH)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick),
    ) {
        Box(Modifier.fillMaxWidth().height(height).align(Alignment.BottomCenter).clip(shape).background(lip))
        Box(
            Modifier.fillMaxWidth().height(height).offset(y = lipH * sink).clip(shape).background(face)
                .then(if (c.border != null) Modifier.border(2.dp, c.border, shape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.padding(horizontal = 14.dp)) {
                if (art != null) {
                    Art(art, 26.dp)
                    Spacer(Modifier.width(8.dp))
                }
                if (icon != null) {
                    AppIcon(icon, txt, 22.dp)
                    Spacer(Modifier.width(8.dp))
                }
                var fontSize by remember(text) { mutableFloatStateOf(15f) }
                Text(
                    text.uppercase(), color = txt, fontFamily = Inter, fontWeight = FontWeight.ExtraBold,
                    fontSize = fontSize.sp, letterSpacing = 0.8.sp, maxLines = 1, softWrap = false,
                    onTextLayout = { r -> if (r.didOverflowWidth && fontSize > 10f) fontSize -= 1f },
                )
            }
        }
    }
}

/** A white tile with a border and a bottom lip; used for answer options and cards. */
@Composable
fun Tile(
    modifier: Modifier = Modifier,
    state: Choice = Choice.IDLE,
    onClick: (() -> Unit)? = null,
    shape: Shape = RoundedCornerShape(16.dp),
    padding: PaddingValues = PaddingValues(14.dp),
    fill: Color? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val p = LocalPalette.current
    val (bg, border) = when (state) {
        Choice.IDLE -> (fill ?: p.card) to p.cardBorder
        Choice.SELECTED -> (if (p.dark) Color(0xFF16394D) else Brand.SelBg) to Brand.SelBorder
        Choice.CORRECT -> (if (p.dark) Color(0xFF233A12) else Brand.GoodBg) to Brand.Green
        Choice.WRONG -> (if (p.dark) Color(0xFF4A1C1C) else Brand.BadBg) to Brand.Red
        Choice.DIM -> (fill ?: p.card) to p.cardBorder.copy(alpha = 0.6f)
    }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val lip = 4.dp
    val sink = if (pressed && onClick != null && state != Choice.DIM) 1f else 0f
    Box(
        modifier.then(
            if (onClick != null) Modifier.clickable(interactionSource = interaction, indication = null, enabled = state != Choice.DIM) { onClick() }
            else Modifier,
        ),
        propagateMinConstraints = true,
    ) {
        Box(Modifier.matchParentSize().padding(top = lip).clip(shape).background(border))
        Box(
            Modifier.padding(bottom = lip).offset(y = lip * sink).clip(shape).background(bg).border(2.dp, border, shape).padding(padding),
            content = content,
        )
    }
}

/** Card with the same flat-3D look (border + lip). */
@Composable
fun Card3D(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    fill: Color? = null,
    padding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Tile(modifier, Choice.IDLE, onClick, RoundedCornerShape(20.dp), padding, fill) {
        Column(content = content)
    }
}

@Composable
fun ProgressTrack(progress: Float, modifier: Modifier = Modifier, color: Color = Brand.Green, height: Dp = 16.dp) {
    val anim by animateFloatAsState(progress.coerceIn(0f, 1f), tween(450), label = "progress")
    val p = LocalPalette.current
    Box(modifier.height(height).clip(RoundedCornerShape(50)).background(p.cardBorder)) {
        if (anim > 0f) {
            Box(Modifier.fillMaxWidth(anim).height(height).clip(RoundedCornerShape(50)).background(color)) {
                Box(
                    Modifier.padding(start = height * 0.6f, end = height * 0.6f, top = height * 0.25f).fillMaxWidth().height(height * 0.22f)
                        .clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.3f)),
                )
            }
        }
    }
}

// ------------------------------------------------------------------------------------------ text

/** Pinyin with each syllable coloured by tone. */
@Composable
fun PinyinText(
    phrase: Phrase,
    style: TextStyle,
    modifier: Modifier = Modifier,
    colored: Boolean = true,
    textAlign: TextAlign? = null,
) {
    val colors = (0..5).map { ToneColors.of(it) }
    val text = remember(phrase, colored, colors) {
        buildAnnotatedString {
            var first = true
            for (t in phrase.tokens) {
                if (t.isPunct) {
                    append(Phrase.punctToLatin(t.chars))
                    continue
                }
                if (!first) append(" ")
                first = false
                if (t.isLatin) {
                    append(t.chars)
                    continue
                }
                t.syllables.forEachIndexed { i, s ->
                    if (i > 0) {
                        val f = Pinyin.split(s).base.firstOrNull()
                        if (f == 'a' || f == 'e' || f == 'o') append("'")
                    }
                    if (colored) withStyle(SpanStyle(color = colors[Pinyin.tone(s).coerceIn(0, 5)])) { append(s) } else append(s)
                }
            }
        }
    }
    Text(text, style = style, modifier = modifier, textAlign = textAlign)
}

@Composable
fun TokenPinyin(token: Token, style: TextStyle, colored: Boolean = true) {
    PinyinText(Phrase(listOf(token)), style, colored = colored)
}

/** Characters (optional), tone-coloured pinyin and English. */
@Composable
fun PhraseBlock(
    phrase: Phrase,
    english: String?,
    showPinyin: Boolean,
    showChars: Boolean,
    modifier: Modifier = Modifier,
    big: Boolean = false,
    center: Boolean = true,
) {
    val align = if (center) TextAlign.Center else TextAlign.Start
    Column(modifier, horizontalAlignment = if (center) Alignment.CenterHorizontally else Alignment.Start) {
        if (showChars) {
            Text(phrase.text, style = if (big) BigChinese else MaterialTheme.typography.titleLarge.copy(fontFamily = null), textAlign = align)
        }
        if (showPinyin || !showChars) {
            PinyinText(
                phrase,
                if (big) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleMedium,
                textAlign = align,
            )
        }
        if (english != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                english, style = if (big) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                color = LocalPalette.current.subtle, textAlign = align,
            )
        }
    }
}

// ------------------------------------------------------------------------------------------ buttons

@Composable
fun RoundButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    color: Color = Brand.Blue,
    lip: Color = Brand.BlueLip,
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(size * 0.3f),
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val lipH = (size.value * 0.08f).coerceIn(3f, 6f).dp
    val sink = if (pressed) 1f else 0f
    Box(
        modifier.size(size, size + lipH)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick),
    ) {
        Box(Modifier.size(size).align(Alignment.BottomCenter).clip(shape).background(if (enabled) lip else lip.copy(alpha = 0.4f)))
        Box(
            Modifier.size(size).offset(y = lipH * sink).clip(shape).background(if (enabled) color else color.copy(alpha = 0.4f)),
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

@Composable
fun SoundButton(onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 72.dp) {
    RoundButton(onClick, modifier, size, Brand.Blue, Brand.BlueLip) {
        AppIcon(R.drawable.ic_volume, Color.White, size * 0.5f)
    }
}

@Composable
fun SlowButton(onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 52.dp) {
    RoundButton(onClick, modifier, size, LocalPalette.current.card, LocalPalette.current.cardBorder) {
        Box(Modifier.fillMaxSize().border(2.dp, LocalPalette.current.cardBorder, RoundedCornerShape(size * 0.3f)), contentAlignment = Alignment.Center) {
            Art("🐢", size * 0.6f)
        }
    }
}

@Composable
fun SoundPair(onPlay: () -> Unit, onSlow: () -> Unit, size: Dp = 76.dp) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        SoundButton(onPlay, size = size)
        SlowButton(onSlow, size = size * 0.68f)
    }
}

@Composable
fun MicButton(onClick: () -> Unit, listening: Boolean, level: Float, modifier: Modifier = Modifier, size: Dp = 88.dp) {
    val pulse = rememberInfiniteTransition(label = "pulse")
    val wave by pulse.animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart), label = "wave")
    Box(modifier.size(size * 1.5f), contentAlignment = Alignment.Center) {
        if (listening) {
            val grow = 1f + wave * 0.45f + level * 0.15f
            Box(Modifier.size(size * grow).clip(CircleShape).background(Brand.Red.copy(alpha = 0.22f * (1f - wave))))
            Box(Modifier.size(size * (1.08f + level * 0.25f)).clip(CircleShape).background(Brand.Red.copy(alpha = 0.18f)))
        }
        RoundButton(
            onClick, size = size, color = if (listening) Brand.Red else Brand.Blue,
            lip = if (listening) Brand.RedLip else Brand.BlueLip, shape = CircleShape,
        ) {
            AppIcon(if (listening) R.drawable.ic_stop else R.drawable.ic_mic, Color.White, size * 0.46f)
        }
    }
}

// ------------------------------------------------------------------------------------------ answer options

@Composable
fun PictureOption(pic: String, label: String?, state: Choice, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Tile(modifier.aspectRatio(0.92f), state, onClick, RoundedCornerShape(20.dp), PaddingValues(10.dp)) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Art(pic, 88.dp)
            if (label != null) {
                Spacer(Modifier.height(6.dp))
                Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 2)
            }
        }
    }
}

@Composable
fun TextOption(
    state: Choice,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Tile(modifier.fillMaxWidth(), state, onClick, RoundedCornerShape(16.dp), PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(12.dp))
            }
            Box(Modifier.weight(1f)) { content() }
        }
    }
}

/** Bottom bar: Check, then green/red feedback with Continue. */
@Composable
fun CheckBar(
    answer: AnswerState?,
    checkEnabled: Boolean,
    onCheck: () -> Unit,
    onContinue: () -> Unit,
    checkLabel: String = "Check",
    extra: String? = null,
) {
    val p = LocalPalette.current
    if (answer == null) {
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().height(2.dp).background(p.cardBorder))
            PushButton(checkLabel, onCheck, Modifier.fillMaxWidth().padding(16.dp), BtnStyle.Primary, enabled = checkEnabled)
        }
        return
    }
    val good = answer.correct
    val bg = if (good) (if (p.dark) Color(0xFF233A12) else Brand.GoodBg) else (if (p.dark) Color(0xFF4A1C1C) else Brand.BadBg)
    val fg = if (good) Brand.Good else Brand.Bad
    Column(Modifier.fillMaxWidth().background(bg).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                AppIcon(if (answer.skipped) R.drawable.ic_chevron else if (good) R.drawable.ic_check else R.drawable.ic_close, fg, 26.dp)
            }
            Spacer(Modifier.width(10.dp))
            Text(answer.title, style = MaterialTheme.typography.headlineSmall, color = fg)
        }
        if (!answer.skipped && !good && (answer.pinyin != null || answer.meaning != null)) {
            Spacer(Modifier.height(6.dp))
            Text("Correct answer:", style = MaterialTheme.typography.labelLarge, color = fg)
            if (answer.pinyin != null) Text(answer.pinyin, style = MaterialTheme.typography.titleMedium, color = fg)
            if (answer.meaning != null) Text(answer.meaning, style = MaterialTheme.typography.bodyMedium, color = fg)
        } else if (!answer.skipped && good && answer.meaning != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                (answer.pinyin?.let { "$it · " } ?: "") + answer.meaning,
                style = MaterialTheme.typography.bodyMedium, color = fg,
            )
        }
        if (extra != null) {
            Spacer(Modifier.height(4.dp))
            Text(extra, style = MaterialTheme.typography.bodySmall, color = fg)
        }
        Spacer(Modifier.height(12.dp))
        PushButton("Continue", onContinue, Modifier.fillMaxWidth(), if (good) BtnStyle.Primary else BtnStyle.Danger)
    }
}

// ------------------------------------------------------------------------------------------ misc

@Composable
fun ScreenTopBar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) { AppIcon(R.drawable.ic_back, LocalPalette.current.subtle, 26.dp) }
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f), maxLines = 1)
        actions()
    }
}

@Composable
fun SceneImage(scene: String, modifier: Modifier = Modifier) {
    Image(painterResource(Scenes.res(scene)), contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)
}

@Composable
fun StatPill(emoji: String, text: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, color: Color? = null) {
    Row(
        modifier.clip(RoundedCornerShape(12.dp))
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Art(emoji, 24.dp)
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.titleMedium, color = color ?: MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text, style = MaterialTheme.typography.titleLarge,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 22.dp, bottom = 8.dp),
    )
}

@Composable
fun ToneCurve(tone: Int, modifier: Modifier = Modifier.size(34.dp, 22.dp), color: Color = ToneColors.of(tone)) {
    val pts = ToneAnalyzer.target(tone)
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val p = Path()
        pts.forEachIndexed { i, lv ->
            val x = if (tone == 5) w * 0.3f + i / (pts.size - 1f) * w * 0.4f else i / (pts.size - 1f) * w
            val y = h - (lv - 1f) / 4f * h * 0.84f - h * 0.08f
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        drawPath(p, color, style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round))
        if (tone == 5) drawCircle(color, 3.dp.toPx(), Offset(w * 0.5f, h * 0.6f))
    }
}

@Composable
fun Pill(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(), color = Color.White, fontFamily = Inter, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp, letterSpacing = 0.8.sp,
        modifier = modifier.clip(RoundedCornerShape(50)).background(color).padding(horizontal = 10.dp, vertical = 3.dp),
    )
}

/** Falling confetti for celebrations. */
@Composable
fun Confetti(modifier: Modifier = Modifier) {
    val pieces = remember {
        val r = Random(42)
        List(70) { Triple(r.nextFloat(), r.nextFloat(), r.nextInt(6)) }
    }
    val colors = listOf(Brand.Green, Brand.Blue, Brand.Gold, Brand.Red, Brand.Purple, Brand.Orange)
    val t = rememberInfiniteTransition(label = "confetti")
    val fall by t.animateFloat(0f, 1f, infiniteRepeatable(tween(3800, easing = LinearEasing), RepeatMode.Restart), label = "fall")
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        pieces.forEachIndexed { i, (x0, phase, c) ->
            val prog = (fall + phase) % 1f
            val x = x0 * w + sin((prog * 6.28f) + i) * 18f
            val y = -20f + prog * (h + 40f)
            rotate(prog * 720f + i * 30f, Offset(x, y)) {
                drawRect(colors[c], topLeft = Offset(x - 5f, y - 8f), size = androidx.compose.ui.geometry.Size(10f, 16f))
            }
            if (i % 5 == 0) drawCircle(colors[(c + 2) % 6], 4f, Offset(x + cos(prog * 9f) * 10f, y))
        }
    }
}

fun trackLabel(track: String) = when (track) {
    "family" -> "Her family"
    "taipei" -> "Taipei"
    else -> "Basics"
}

fun trackColor(track: String) = when (track) {
    "family" -> Brand.Family
    "taipei" -> Brand.Taipei
    else -> Brand.Basics
}
