package com.ekarthikp.glassclause.core

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

const val TAU = 6.2831855f
const val PI_F = 3.1415927f
const val GRAVITY = 9.81f

fun clamp(v: Float, lo: Float, hi: Float): Float = if (v < lo) lo else if (v > hi) hi else v
fun clamp01(v: Float): Float = if (v < 0f) 0f else if (v > 1f) 1f else v
fun clampI(v: Int, lo: Int, hi: Int): Int = if (v < lo) lo else if (v > hi) hi else v
fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
fun smooth(t: Float): Float { val x = clamp01(t); return x * x * (3f - 2f * x) }
fun invLerp(a: Float, b: Float, v: Float): Float = if (b == a) 0f else clamp01((v - a) / (b - a))
fun approach(cur: Float, target: Float, step: Float): Float =
    if (cur < target) min(cur + step, target) else max(cur - step, target)

/** Frame-rate independent exponential smoothing toward [target]. */
fun damp(cur: Float, target: Float, rate: Float, dt: Float): Float = target + (cur - target) * exp(-rate * dt)
fun hyp(x: Float, y: Float): Float = sqrt(x * x + y * y)

fun pointInPoly(pts: FloatArray, x: Float, y: Float): Boolean {
    var inside = false
    val n = pts.size / 2
    var j = n - 1
    for (i in 0 until n) {
        val xi = pts[i * 2]; val yi = pts[i * 2 + 1]
        val xj = pts[j * 2]; val yj = pts[j * 2 + 1]
        if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
        j = i
    }
    return inside
}

fun distSeg(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
    val dx = bx - ax; val dy = by - ay
    val l2 = dx * dx + dy * dy
    val t = if (l2 < 1e-9f) 0f else clamp01(((px - ax) * dx + (py - ay) * dy) / l2)
    return hyp(px - (ax + dx * t), py - (ay + dy * t))
}

// ---- colour helpers (packed ARGB ints) ----
fun argb(a: Int, r: Int, g: Int, b: Int): Int =
    (clampI(a, 0, 255) shl 24) or (clampI(r, 0, 255) shl 16) or (clampI(g, 0, 255) shl 8) or clampI(b, 0, 255)

fun rgb(r: Int, g: Int, b: Int): Int = argb(255, r, g, b)
fun withA(c: Int, a: Float): Int = (c and 0x00FFFFFF) or (((clamp01(a) * 255f) + 0.5f).toInt() shl 24)
fun mulA(c: Int, a: Float): Int {
    val ca = (c ushr 24) and 255
    return (c and 0x00FFFFFF) or (((ca * clamp01(a)) + 0.5f).toInt() shl 24)
}

fun mix(c0: Int, c1: Int, t: Float): Int {
    val u = clamp01(t)
    val a = lerp(((c0 ushr 24) and 255).toFloat(), ((c1 ushr 24) and 255).toFloat(), u)
    val r = lerp(((c0 ushr 16) and 255).toFloat(), ((c1 ushr 16) and 255).toFloat(), u)
    val g = lerp(((c0 ushr 8) and 255).toFloat(), ((c1 ushr 8) and 255).toFloat(), u)
    val b = lerp((c0 and 255).toFloat(), (c1 and 255).toFloat(), u)
    return argb((a + 0.5f).toInt(), (r + 0.5f).toInt(), (g + 0.5f).toInt(), (b + 0.5f).toInt())
}

/** Multiplies RGB by [k], keeps alpha. */
fun shade(c: Int, k: Float): Int = argb(
    (c ushr 24) and 255,
    (((c ushr 16) and 255) * k).toInt(),
    (((c ushr 8) and 255) * k).toInt(),
    ((c and 255) * k).toInt()
)

/** Component-wise multiply of two colours (alpha taken from [c0]). */
fun mulRgb(c0: Int, c1: Int): Int = argb(
    (c0 ushr 24) and 255,
    ((c0 ushr 16) and 255) * ((c1 ushr 16) and 255) / 255,
    ((c0 ushr 8) and 255) * ((c1 ushr 8) and 255) / 255,
    (c0 and 255) * (c1 and 255) / 255
)

/** Small deterministic xorshift generator; patrol seeds, particles and recoil all draw from one of these. */
class Rng(seed: Long) {
    private var s: Long = if (seed == 0L) -7046029254386353131L else seed

    fun nextLong(): Long {
        s = s xor (s shl 13); s = s xor (s ushr 7); s = s xor (s shl 17)
        return s
    }

    /** Uniform in [0, 1). */
    fun f(): Float = ((nextLong() ushr 40).toInt() and 0xFFFFFF) / 16777216f
    fun range(a: Float, b: Float): Float = a + (b - a) * f()
    fun sym(a: Float): Float = (f() * 2f - 1f) * a
    fun int(n: Int): Int = if (n <= 0) 0 else ((nextLong() ushr 33) % n).toInt()
    fun chance(p: Float): Boolean = f() < p
}

/** Hash-lattice value noise. A non-zero period makes it tile, which the texture baker relies on. */
object Noise {
    fun hash(x: Int, y: Int, seed: Int): Float {
        var h = x * 374761393 + y * 668265263 + seed * 1274126177
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0xFFFFFF) / 16777215f
    }

    private fun wrap(i: Int, p: Int): Int {
        if (p <= 0) return i
        val m = i % p
        return if (m < 0) m + p else m
    }

    fun value(x: Float, y: Float, seed: Int, px: Int = 0, py: Int = 0): Float {
        val xf = floor(x); val yf = floor(y)
        val x0 = xf.toInt(); val y0 = yf.toInt()
        val fx = x - xf; val fy = y - yf
        val sx = fx * fx * (3f - 2f * fx); val sy = fy * fy * (3f - 2f * fy)
        val a = hash(wrap(x0, px), wrap(y0, py), seed)
        val b = hash(wrap(x0 + 1, px), wrap(y0, py), seed)
        val c = hash(wrap(x0, px), wrap(y0 + 1, py), seed)
        val d = hash(wrap(x0 + 1, px), wrap(y0 + 1, py), seed)
        return lerp(lerp(a, b, sx), lerp(c, d, sx), sy)
    }

    fun fbm(x: Float, y: Float, seed: Int, oct: Int, px: Int = 0, py: Int = 0): Float {
        var amp = 0.5f; var sum = 0f; var norm = 0f
        var fx = x; var fy = y; var ppx = px; var ppy = py
        for (o in 0 until oct) {
            sum += amp * value(fx, fy, seed + o * 31, ppx, ppy)
            norm += amp; amp *= 0.5f
            fx *= 2f; fy *= 2f; ppx *= 2; ppy *= 2
        }
        return sum / norm
    }

    /** 1D drift noise in [0, 1]. */
    fun n1(t: Float, seed: Int): Float = value(t, 0.5f, seed)
}
