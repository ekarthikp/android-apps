package com.karthik.unicorn

// check:allow horn size contentDescription setProgress awaitPointerEvent

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.setProgress
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/** One coloured part of the horn, as a fraction of the whole. */
class HornPart(val fraction: Float, val color: Color)

/** The outline of ridge `i` of a horn lying on its side, thick end on the left. */
private fun ridgePath(w: Float, thick: Float, thin: Float, n: Int, i: Int, midY: Float, gap: Float): Path {
    val pitch = w / n
    fun h(x: Float): Float = (thick - thin) * max(0f, 1f - x / w).pow(0.8f) + thin
    val x0 = i * pitch
    val x1 = (i + 1) * pitch
    val h0 = h(x0)
    val h1 = h(x1)
    val lean = pitch * 0.55f
    val a = lean * (h0 / thick)
    val b = lean * (h1 / thick)
    val left = x0 + gap / 2 + lean
    val right = x1 - gap / 2 + lean
    val bulge = max(0.6f, h0 * 0.075f)
    val midX = (left + right) / 2
    val p = Path()
    p.moveTo(left + a, midY - h0 / 2)
    p.quadraticTo(midX + a, midY - h0 / 2 - bulge, right + b, midY - h1 / 2)
    p.quadraticTo(right + lean * 0.1f, midY, right - b, midY + h1 / 2)
    p.quadraticTo(midX - a, midY + h0 / 2 + bulge, left - a, midY + h0 / 2)
    p.quadraticTo(left + lean * 0.1f, midY, left + a, midY - h0 / 2)
    p.close()
    return p
}

/** Remembers the ridge outlines for a size, so an animating horn does not rebuild them every frame. */
private class Ridges {
    private var key = ""
    private var paths: List<Path> = emptyList()

    fun of(w: Float, h: Float, n: Int, gap: Float): List<Path> {
        val k = "$w|$h|$n|$gap"
        if (k != key) {
            // The ridges lean right, so the last one needs room.
            val lean = (w / n) * 0.55f * 2f
            val thick = h * 0.86f
            paths = List(n) { i -> ridgePath(w - lean, thick, max(h * 0.09f, 2f), n, i, h / 2f, gap) }
            key = k
        }
        return paths
    }
}

private fun DrawScope.horn(paths: List<Path>, colorAt: (Int) -> Color) {
    for (i in paths.indices) drawPath(paths[i], colorAt(i))
}

/**
 * The storage gauge. Each ridge is the same amount of space, coloured by what fills it; empty ridges are free space.
 * `grow` runs 0 to 1 to fill it from the base.
 */
@Composable
fun HornGauge(parts: List<HornPart>, modifier: Modifier = Modifier, ridges: Int = 32, height: Dp = 46.dp, grow: Float = 1f, empty: Color = LocalLook.current.raised) {
    val cache = remember { Ridges() }
    Canvas(modifier.fillMaxWidth().height(height)) {
        val paths = cache.of(size.width, size.height, ridges, 1.6.dp.toPx())
        horn(paths) { i ->
            val at = (i + 0.5f) / ridges
            var sum = 0f
            var c = empty
            for (p in parts) {
                sum += p.fraction
                if (at <= sum) { c = if (at <= grow) p.color else empty; break }
            }
            c
        }
    }
}

/** Progress of something running. fraction < 0 means "working, no idea how long": light travels along the horn. live = false: it only moves when the number does. */
@Composable
fun HornProgress(
    fraction: Float,
    modifier: Modifier = Modifier,
    color: Color = LocalLook.current.accent,
    track: Color = LocalLook.current.raised,
    height: Dp = 16.dp,
    ridges: Int = 28,
    live: Boolean = true,
) {
    val cache = remember { Ridges() }
    val shown: Float by animateFloatAsState(fraction.coerceIn(0f, 1f), Motion.move(), label = "horn")
    // Only while something is really running: a pulse that nobody needs keeps the whole phone awake.
    val beats = fraction < 0f || (live && fraction < 1f)
    val phase: Float = if (beats) {
        val run = rememberInfiniteTransition(label = "hornRun")
        val p: Float by run.animateFloat(0f, 1f, infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Restart), label = "hornPhase")
        p
    } else 0.5f
    val info = if (fraction < 0f) ProgressBarRangeInfo.Indeterminate else ProgressBarRangeInfo(fraction.coerceIn(0f, 1f), 0f..1f)
    Canvas(modifier.fillMaxWidth().height(height).semantics { progressBarRangeInfo = info }) {
        val paths = cache.of(size.width, size.height, ridges, 1.4.dp.toPx())
        val ph = if (Motion.on) phase else 0.5f
        horn(paths) { i ->
            val at = i.toFloat() / ridges
            if (fraction < 0f) {
                val d = (at - ph * 1.4f + 0.2f)
                val lit = if (d in -0.32f..0f) 1f + d / 0.32f else 0f
                lerp(track, color, lit.coerceIn(0f, 1f))
            } else {
                val edge = shown * ridges
                when {
                    i + 1 <= edge -> color
                    i < edge -> {
                        // The ridge being filled breathes, so a slow copy never looks stuck.
                        val pulse = 0.55f + 0.45f * sin(ph * 6.2832f * 2f)
                        lerp(track, color, max(edge - i, 0.35f * pulse + 0.25f).coerceIn(0f, 1f))
                    }
                    else -> track
                }
            }
        }
    }
}

/** A seek bar in the shape of the horn. Touch or drag anywhere on it; the ridge being filled is partly lit. */
@Composable
fun HornSeek(
    fraction: Float, onDrag: (Float) -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    color: Color = LocalLook.current.accent, track: Color = LocalLook.current.top, height: Dp = 48.dp, ridges: Int = 44, name: String = "Position",
) {
    val cache = remember { Ridges() }
    val drag: (Float) -> Unit by rememberUpdatedState(onDrag)
    val done: () -> Unit by rememberUpdatedState(onDone)
    val touch = if (!enabled) Modifier else Modifier.pointerInput(Unit) {
        awaitEachGesture {
            val d = awaitFirstDown()
            fun at(x: Float) = drag((x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f))
            at(d.position.x)
            d.consume()
            while (true) {
                val e = awaitPointerEvent()
                val c = e.changes.firstOrNull { it.id == d.id } ?: break
                if (!c.pressed) break
                if (c.position != c.previousPosition) { at(c.position.x); c.consume() }
            }
            done()
        }
    }
    Canvas(
        modifier.fillMaxWidth().height(height).then(touch).semantics {
            contentDescription = name
            progressBarRangeInfo = ProgressBarRangeInfo(fraction.coerceIn(0f, 1f), 0f..1f)
            if (enabled) setProgress { v: Float -> drag(v.coerceIn(0f, 1f)); done(); true }
        },
    ) {
        val paths = cache.of(size.width, size.height, ridges, 1.6.dp.toPx())
        val edge = fraction.coerceIn(0f, 1f) * ridges
        horn(paths) { i -> if (i + 1 <= edge) color else if (i < edge) lerp(track, color, (edge - i).coerceIn(0f, 1f)) else track }
    }
}

/** Three bars that dance beside the song that is playing. Still when animations are off or the song is paused. */
@Composable
fun Dancing(on: Boolean, modifier: Modifier = Modifier, color: Color = LocalLook.current.accent) {
    val run = rememberInfiniteTransition(label = "dance")
    val t: Float by run.animateFloat(0f, 6.2832f, infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart), label = "danceT")
    Canvas(modifier) {
        val w = size.width / 5f
        for (i in 0..2) {
            val h = if (on && Motion.on) 0.35f + 0.3f * (1f + sin(t * (i + 1) + i * 1.7f)) else 0.35f
            drawRoundRect(color, Offset(i * 2 * w, size.height * (1f - h)), Size(w, size.height * h), CornerRadius(w / 2f, w / 2f))
        }
    }
}
