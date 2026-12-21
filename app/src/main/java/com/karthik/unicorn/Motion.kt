@file:OptIn(ExperimentalFoundationApi::class)

package com.karthik.unicorn

// check:allow scaleX scaleY record drawLayer drawContent clipPath drawImage size awaitPointerEvent drawShard density renderEffect drawRect

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import kotlin.math.hypot
import kotlin.math.max
import kotlin.random.Random

/**
 * One place for how things move. 100 to 300 ms, fast start, exits quicker than entrances, nothing from scale 0.
 * Off when the user says so here or in Android's "Remove animations".
 */
object Motion {
    @Volatile private var systemOn = true

    fun init(ctx: Context) {
        systemOn = try {
            Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
        } catch (t: Throwable) { true }
    }

    val on: Boolean get() = systemOn && LookStore.prefs.motion != MotionLevel.OFF
    val lively: Boolean get() = systemOn && LookStore.prefs.motion == MotionLevel.LIVELY

    val Out = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

    /** Something changes place or size. */
    fun <T> move(): FiniteAnimationSpec<T> = when {
        !on -> snap()
        lively -> spring(dampingRatio = 0.80f, stiffness = 480f)
        else -> tween(200, easing = Out)
    }

    fun <T> enter(): FiniteAnimationSpec<T> = if (on) tween(if (lively) 260 else 180, easing = Out) else snap()
    fun <T> exit(): FiniteAnimationSpec<T> = if (on) tween(if (lively) 170 else 120, easing = Out) else snap()
    fun <T> quick(): FiniteAnimationSpec<T> = if (on) tween(120, easing = Out) else snap()

    /** Quantities filling up. */
    fun <T> fill(): FiniteAnimationSpec<T> = if (on) tween(if (lively) 700 else 350, easing = Out) else snap()
}

/** Small vibrations that confirm a gesture. All off with one switch. */
object Buzz {
    private fun play(v: View, kind: Int) {
        if (LookStore.prefs.haptics) try { v.performHapticFeedback(kind) } catch (t: Throwable) { }
    }

    /** Passing a notch: a slider step, one more item in a drag selection. */
    fun tick(v: View) = play(v, if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK)

    /** Something was picked up. */
    fun pick(v: View) = play(v, HapticFeedbackConstants.LONG_PRESS)

    fun ok(v: View) = play(v, if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)

    fun no(v: View) = play(v, if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS)

    /** The finger crossed the line where letting go will act. */
    fun edge(v: View) = play(v, if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE else HapticFeedbackConstants.CONTEXT_CLICK)
}

/** Clickable that gives a little under the finger. */
@Composable
fun Modifier.press(
    shape: Shape? = null,
    enabled: Boolean = true,
    shrink: Float = 0.97f,
    label: String? = null,
    role: Role? = null,
    onLong: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier {
    val src = remember { MutableInteractionSource() }
    val down: Boolean by src.collectIsPressedAsState()
    val s: Float by animateFloatAsState(if (down && Motion.on) shrink else 1f, Motion.quick(), label = "press")
    return this
        .graphicsLayer { scaleX = s; scaleY = s }
        .then(if (shape != null) Modifier.clip(shape) else Modifier)
        .combinedClickable(
            interactionSource = src, indication = LocalIndication.current, enabled = enabled,
            onClickLabel = label, role = role, onLongClick = onLong, onClick = onClick,
        )
}

/** Where the finger last went down, as a fraction of the window: screens open from there and close back to it. */
object LastTouch {
    var x = 0.5f
        private set
    var y = 0.6f
        private set

    fun set(fx: Float, fy: Float) {
        x = fx.coerceIn(0f, 1f)
        y = fy.coerceIn(0f, 1f)
    }
}

fun Modifier.trackTouch(): Modifier = this.pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            val c = e.changes.firstOrNull() ?: continue
            if (c.pressed && !c.previousPressed && size.width > 0 && size.height > 0) {
                LastTouch.set(c.position.x / size.width, c.position.y / size.height)
            }
        }
    }
}

// ---------------------------------------------------------------- a new theme spreads out from the finger

class RevealState internal constructor(private val layer: GraphicsLayer) {
    internal var shot: ImageBitmap? by mutableStateOf<ImageBitmap?>(null)
    internal val grow: Animatable<Float, AnimationVector1D> = Animatable(0f)
    internal var at = Offset(0.5f, 0.5f)

    /** Takes a picture of the screen as it is, applies the change, then uncovers it in a growing circle. */
    suspend fun change(apply: () -> Unit) {
        if (!Motion.on) { apply(); return }
        val pic = try { layer.toImageBitmap() } catch (t: Throwable) { null }
        at = Offset(LastTouch.x, LastTouch.y)
        grow.snapTo(0f)
        shot = pic
        apply()
        if (pic == null) return
        try {
            withFrameNanos { }
            withFrameNanos { }
            grow.animateTo(1f, tween(if (Motion.lively) 520 else 280, easing = Motion.Out))
        } finally {
            shot = null
        }
    }
}

val LocalReveal = staticCompositionLocalOf<RevealState?> { null }

/** Wrap a screen whose controls change the theme. */
@Composable
fun RevealHost(content: @Composable () -> Unit) {
    val layer = rememberGraphicsLayer()
    val st = remember(layer) { RevealState(layer) }
    CompositionLocalProvider(LocalReveal provides st) {
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier.fillMaxSize().drawWithContent {
                    val page = this
                    layer.record { page.drawContent() }
                    drawLayer(layer)
                },
            ) { content() }
            val pic = st.shot
            if (pic != null) {
                Canvas(Modifier.fillMaxSize()) {
                    val c = Offset(size.width * st.at.x, size.height * st.at.y)
                    val far = hypot(max(c.x, size.width - c.x), max(c.y, size.height - c.y))
                    val r = far * st.grow.value
                    val hole = Path()
                    hole.addOval(Rect(center = c, radius = r))
                    clipPath(hole, ClipOp.Difference) { drawImage(pic) }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- one small celebration

private class Shard(val x: Float, val vx: Float, val vy: Float, val spin: Float, val w: Float, val h: Float, val color: Color)

/** Horn ridges tossed up from the middle once each time `key` changes to a new non-zero value. */
@Composable
fun Celebrate(key: Int, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    var t: Float by remember { mutableFloatStateOf(-1f) }
    val shards: List<Shard> = remember(key) {
        val rnd = Random(key * 31 + 7)
        val cs = listOf(look.accent, look.second, look.folder, look.kind(FileKind.VIDEO), look.kind(FileKind.IMAGE))
        List(46) {
            Shard(
                x = rnd.nextFloat() * 0.3f + 0.35f, vx = (rnd.nextFloat() - 0.5f) * 1.5f, vy = -(0.75f + rnd.nextFloat() * 0.75f),
                spin = (rnd.nextFloat() - 0.5f) * 900f, w = 5f + rnd.nextFloat() * 5f, h = 14f + rnd.nextFloat() * 14f, color = cs[it % cs.size],
            )
        }
    }
    LaunchedEffect(key) {
        if (key == 0 || !Motion.on) return@LaunchedEffect
        val start = withFrameNanos { it }
        t = 0f
        while (t < 1.7f) t = (withFrameNanos { it } - start) / 1e9f
        t = -1f
    }
    if (t < 0f) return
    Canvas(modifier.fillMaxSize()) { for (s in shards) drawShard(s, t) }
}

private fun DrawScope.drawShard(s: Shard, t: Float) {
    val k = density
    val x = size.width * (s.x + s.vx * t * 0.42f)
    val y = size.height * (0.52f + s.vy * t * 0.62f + 0.72f * t * t)
    val fade = (1f - (t - 1.1f) / 0.6f).coerceIn(0f, 1f)
    rotate(s.spin * t, pivot = Offset(x, y)) {
        val p = Path()
        p.moveTo(x - s.w * k * 0.2f, y - s.h * k / 2)
        p.lineTo(x + s.w * k, y - s.h * k / 2)
        p.lineTo(x + s.w * k * 0.2f, y + s.h * k / 2)
        p.lineTo(x - s.w * k, y + s.h * k / 2)
        p.close()
        drawPath(p, s.color, alpha = fade)
    }
}

// ---------------------------------------------------------------- frosted glass

/**
 * Lets a bar blur whatever scrolls behind it (Android 12+). `source` goes on the content, `glass` on the bar.
 * Below Android 12, or with the switch off, the bar is simply solid.
 */
class GlassState internal constructor(internal val layer: GraphicsLayer)

@Composable
fun rememberGlass(): GlassState {
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassState(layer) }
}

val glassWorks: Boolean get() = Build.VERSION.SDK_INT >= 31

fun Modifier.glassSource(g: GlassState, enabled: Boolean): Modifier = if (!enabled) this else this.drawWithContent {
    val page = this
    g.layer.record { page.drawContent() }
    drawLayer(g.layer)
}

/**
 * The bar itself: what is behind it, blurred, under a thin wash of the panel colour and a hairline rim.
 * With g = null it is solid for the moment; when the glass comes back the wash thins out softly.
 */
@Composable
fun Modifier.glass(g: GlassState?, shape: Shape): Modifier {
    val look = LocalLook.current
    if (!glassWorks || !look.prefs.glass) return this.clip(shape).background(look.panel).ring(shape)
    val soft = rememberGraphicsLayer()
    var at: Offset by remember { mutableStateOf(Offset.Zero) }
    val clear: Float by animateFloatAsState(if (g != null) 1f else 0f, Motion.enter(), label = "glass")
    val panel = look.panel
    val thin = if (look.dark) 0.62f else 0.70f
    val page = look.bg
    return this
        .onGloballyPositioned { c -> at = c.positionInRoot() }
        .clip(shape)
        .drawBehind {
            if (g == null) drawRect(panel)
            else {
                val r = 16f * density
                soft.renderEffect = BlurEffect(r, r, TileMode.Clamp)
                soft.record { translate(-at.x, -at.y) { drawLayer(g.layer) } }
                // The page has no paint of its own behind its text: without this the sharp text would show through the blur.
                drawRect(page)
                drawLayer(soft)
                drawRect(panel, alpha = 1f - (1f - thin) * clear)
            }
        }
        .ring(shape, if (look.dark) look.ink.copy(alpha = 0.13f) else look.line)
}
