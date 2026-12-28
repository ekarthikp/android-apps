package com.ekarthikp.glassclause.core

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.tan

/** Scope optics: sensitivity scales with true optical magnification, not an arbitrary zoom factor. */
object Optics {
    /** FOV_z = 2 * atan(tan(FOV_h / 2) / M) */
    fun zoomedFov(fovH: Float, m: Float): Float = 2f * atan(tan(fovH / 2f) / m)

    /** M = tan(FOV_h / 2) / tan(FOV_z / 2) */
    fun magnification(fovH: Float, fovZ: Float): Float = tan(fovH / 2f) / tan(fovZ / 2f)

    /** Metres of facade swept per dp of thumb travel, so a drag covers the same share of the view at any zoom. */
    fun metersPerDp(dist: Float, fovH: Float, m: Float, screenWidthDp: Float): Float =
        2f * dist * tan(zoomedFov(fovH, m) / 2f) / screenWidthDp
}

/** One Euro filter: heavy smoothing when the thumb is nearly still, almost none during a flick. */
class OneEuro(private val fcMin: Float, private val beta: Float, private val dCutoff: Float = 1f) {
    private var has = false
    private var xPrev = 0f
    private var dxPrev = 0f
    var value = 0f
        private set

    fun reset(x: Float) { has = true; xPrev = x; dxPrev = 0f; value = x }

    fun filter(x: Float, dt: Float): Float {
        if (!has) { reset(x); return x }
        val d = max(dt, 1e-4f)
        val dx = (x - xPrev) / d
        val edx = dxPrev + (dx - dxPrev) * alpha(dCutoff, d)
        val cutoff = fcMin + beta * abs(edx)
        value += (x - value) * alpha(cutoff, d)
        xPrev = x; dxPrev = edx
        return value
    }

    private fun alpha(cutoff: Float, dt: Float): Float {
        val tau = 1f / (TAU * cutoff)
        return 1f / (1f + tau / dt)
    }
}

/**
 * Touch aiming: velocity-based gain, then One Euro smoothing, with the unapplied remainder
 * paid out when the finger lifts so a fast flick never loses travel.
 * Works in dp so the feel is the same across screen densities.
 */
class TouchAim(private val cfg: TouchAimConfig) {
    private val fx = OneEuro(cfg.oneEuroFcMin, cfg.oneEuroBeta)
    private val fy = OneEuro(cfg.oneEuroFcMin, cfg.oneEuroBeta)
    private var tx = 0f; private var ty = 0f      // accelerated target position (dp)
    private var ox = 0f; private var oy = 0f      // last filtered position (dp)
    private var resX = 0f; private var resY = 0f  // residue still owed after lift
    private var outX = 0f; private var outY = 0f  // filtered movement waiting for the engine
    private var active = false
    private var moved = false
    var totalRaw = 0f                              // sum of accelerated input (diagnostics and tests)
        private set
    var totalOut = 0f
        private set

    fun begin() {
        tx = 0f; ty = 0f; ox = 0f; oy = 0f
        fx.reset(0f); fy.reset(0f)
        active = true; moved = false
    }

    /** Strictly 1:1 below accelStart, easing to accelMaxGain at accelMax. */
    fun gain(speedDps: Float): Float {
        if (speedDps <= cfg.accelStartDps) return 1f
        val t = smooth((speedDps - cfg.accelStartDps) / (cfg.accelMaxDps - cfg.accelStartDps))
        return 1f + (cfg.accelMaxGain - 1f) * t
    }

    fun move(dxDp: Float, dyDp: Float, dt: Float) {
        if (!active) return
        val d = max(dt, 0.001f)
        val g = gain(hyp(dxDp, dyDp) / d)
        tx += dxDp * g; ty += dyDp * g
        totalRaw += dxDp * g
        step(d)
        moved = true
    }

    private fun step(dt: Float) {
        val nx = fx.filter(tx, dt); val ny = fy.filter(ty, dt)
        outX += nx - ox; outY += ny - oy
        totalOut += nx - ox
        ox = nx; oy = ny
    }

    fun end() {
        if (!active) return
        resX += tx - ox; resY += ty - oy
        active = false
    }

    /** Once per frame: lets the filter settle under a resting thumb and drains any residue from a lift. */
    fun tick(dt: Float) {
        if (active && !moved) step(max(dt, 0.001f))
        moved = false
        if (resX != 0f || resY != 0f) {
            val k = 1f - exp(-dt / 0.025f)
            var px = resX * k; var py = resY * k
            resX -= px; resY -= py
            if (abs(resX) + abs(resY) < 0.02f) { px += resX; py += resY; resX = 0f; resY = 0f }
            outX += px; outY += py
            totalOut += px
        }
    }

    fun takeX(): Float { val v = outX; outX = 0f; return v }
    fun takeY(): Float { val v = outY; outY = 0f; return v }
}

/** Gyroscope micro-aim: low-pass, dead zone, then integrate angular velocity into small aim nudges. */
class GyroAim(private val cfg: TouchAimConfig) {
    private var fYaw = 0f
    private var fPitch = 0f
    private var yaw = 0f
    private var pitch = 0f

    fun feed(wYaw: Float, wPitch: Float, dt: Float) {
        if (dt <= 0f || dt > 0.2f) return
        val a = 1f - exp(-TAU * cfg.gyroLowPassHz * dt)
        fYaw += (wYaw - fYaw) * a
        fPitch += (wPitch - fPitch) * a
        yaw += dead(fYaw) * dt
        pitch += dead(fPitch) * dt
    }

    private fun dead(v: Float): Float {
        val d = cfg.gyroDeadzone
        return if (v > d) v - d else if (v < -d) v + d else 0f
    }

    fun takeYaw(): Float { val v = yaw; yaw = 0f; return v }
    fun takePitch(): Float { val v = pitch; pitch = 0f; return v }
}

class Btn {
    var x = 0f
    var y = 0f
    var r = 1f
    var down = false
    var visible = true
    fun hit(px: Float, py: Float): Boolean {
        if (!visible) return false
        val dx = px - x; val dy = py - y
        val rr = r * 1.2f
        return dx * dx + dy * dy <= rr * rr
    }
}

/**
 * Multi-touch routing for the on-screen controls. Each pointer takes a role when it lands:
 * aim, fire (which keeps aiming while held and shoots on release), hold-breath, or a one-tap button.
 * Two aim pointers pinch the zoom.
 */
class Controls(val aim: TouchAim, private val cfg: TouchAimConfig) {
    val fire = Btn(); val breath = Btn(); val reload = Btn()
    val zoomIn = Btn(); val zoomOut = Btn(); val pause = Btn(); val extract = Btn()
    var w = 1f; var h = 1f; var density = 1f
    var lefty = false

    private val pid = IntArray(MAXP) { -1 }
    private val role = IntArray(MAXP)
    private val lx = FloatArray(MAXP)
    private val ly = FloatArray(MAXP)
    private val lt = DoubleArray(MAXP)
    private val slop = FloatArray(MAXP)
    private var aimers = 0
    private var pinchD = 0f

    var fireHeld = false
    var fireShot = false
    var breathHeld = false
    var reloadTap = false
    var pauseTap = false
    var extractTap = false
    var zoomSteps = 0
    var pinch = 1f
    var anyDown = false

    fun layout(w: Float, h: Float, density: Float, il: Float, it: Float, ir: Float, ib: Float) {
        this.w = w; this.h = h; this.density = density
        val d = density
        val left = il + 16f * d; val right = w - ir - 16f * d
        val bottom = h - ib - 14f * d; val top = it + 12f * d
        fun sx(fromRight: Float): Float = if (lefty) left + fromRight else right - fromRight
        fun ox(fromLeft: Float): Float = if (lefty) right - fromLeft else left + fromLeft
        fire.r = 46f * d; fire.x = sx(62f * d); fire.y = bottom - 62f * d
        reload.r = 26f * d; reload.x = sx(150f * d); reload.y = bottom - 34f * d
        zoomIn.r = 24f * d; zoomIn.x = sx(34f * d); zoomIn.y = bottom - 252f * d
        zoomOut.r = 24f * d; zoomOut.x = sx(34f * d); zoomOut.y = bottom - 196f * d
        breath.r = 42f * d; breath.x = ox(60f * d); breath.y = bottom - 58f * d
        pause.r = 20f * d; pause.x = left + 22f * d; pause.y = top + 22f * d
        extract.r = 30f * d; extract.x = right - 40f * d; extract.y = top + 96f * d
    }

    private fun slotOf(id: Int): Int { for (i in 0 until MAXP) if (pid[i] == id) return i; return -1 }

    fun down(id: Int, x: Float, y: Float, t: Double) {
        var s = slotOf(id)
        if (s < 0) s = slotOf(-1)
        if (s < 0) return
        anyDown = true
        val r = when {
            pause.hit(x, y) -> { pauseTap = true; R_OTHER }
            extract.hit(x, y) -> { extractTap = true; R_OTHER }
            zoomIn.hit(x, y) -> { zoomSteps++; R_OTHER }
            zoomOut.hit(x, y) -> { zoomSteps--; R_OTHER }
            reload.hit(x, y) -> { reloadTap = true; R_OTHER }
            fire.hit(x, y) -> { fireHeld = true; fire.down = true; R_FIRE }
            breath.hit(x, y) -> { breathHeld = true; breath.down = true; R_BREATH }
            else -> R_AIM
        }
        pid[s] = id; role[s] = r; lx[s] = x; ly[s] = y; lt[s] = t; slop[s] = 0f
        if (r == R_AIM || r == R_FIRE) { if (aimers == 0) aim.begin(); aimers++ }
        pinchD = pinchDistance()
    }

    fun move(id: Int, x: Float, y: Float, t: Double) {
        val s = slotOf(id)
        if (s < 0) return
        val dx = (x - lx[s]) / density; val dy = (y - ly[s]) / density
        val dt = (t - lt[s]).toFloat()
        lx[s] = x; ly[s] = y; lt[s] = t
        val r = role[s]
        if (r != R_AIM && r != R_FIRE) return
        if (r == R_AIM && aimPointers() >= 2) {
            val nd = pinchDistance()
            if (pinchD > 8f * density && nd > 8f * density) pinch *= nd / pinchD
            pinchD = nd
            return
        }
        val dead = if (r == R_FIRE) cfg.fireDeadzoneDp else cfg.deadzoneDp
        if (slop[s] < dead) {
            slop[s] += hyp(dx, dy)
            if (slop[s] < dead) return
        }
        aim.move(dx, dy, dt)
    }

    fun up(id: Int, cancelled: Boolean) {
        val s = slotOf(id)
        if (s < 0) return
        when (role[s]) {
            R_FIRE -> { fireHeld = false; fire.down = false; if (!cancelled) fireShot = true }
            R_BREATH -> { breathHeld = false; breath.down = false }
        }
        if (role[s] == R_AIM || role[s] == R_FIRE) { aimers--; if (aimers <= 0) { aimers = 0; aim.end() } }
        pid[s] = -1
        pinchD = pinchDistance()
    }

    fun cancelAll() {
        for (i in 0 until MAXP) if (pid[i] != -1) up(pid[i], true)
        clearFrame()
    }

    private fun aimPointers(): Int { var c = 0; for (i in 0 until MAXP) if (pid[i] != -1 && role[i] == R_AIM) c++; return c }

    private fun pinchDistance(): Float {
        var a = -1; var b = -1
        for (i in 0 until MAXP) if (pid[i] != -1 && role[i] == R_AIM) { if (a < 0) a = i else if (b < 0) b = i }
        return if (a >= 0 && b >= 0) hyp(lx[a] - lx[b], ly[a] - ly[b]) else 0f
    }

    /** Called by the engine after it has read this frame's one-shot flags. */
    fun clearFrame() {
        fireShot = false; reloadTap = false; pauseTap = false; extractTap = false
        zoomSteps = 0; pinch = 1f; anyDown = false
    }

    companion object {
        const val MAXP = 8
        const val R_AIM = 0
        const val R_FIRE = 1
        const val R_BREATH = 2
        const val R_OTHER = 3
    }
}
