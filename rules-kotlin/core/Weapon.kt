package com.ekarthikp.glassclause.core

import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Procedural rifle presence, all in milliradians of scope movement:
 * breathing (sine base + slow noise drift), Hold Breath with finite stamina and a fatigue tremor,
 * look-driven inertia for the eye-relief parallax, and curve-driven recoil split into
 * camera kick and weapon kick. Recoil is evaluated from elapsed time, so it is identical at 30, 60 or 120 FPS.
 */
class WeaponMotion(private val rifle: RifleConfig, private val seed: Int) {
    private var t = 0f
    private var phase = 0f
    var breathAmp = 1f
        private set
    var stamina = 1f
        private set
    var fatigue = 0f
        private set
    var holding = false
        private set
    private var exhausted = false
    private var rebound = 0f

    var swayX = 0f; var swayY = 0f          // breathing + tremor
    var recoilX = 0f; var recoilY = 0f      // camera recoil (Y is upward kick)
    var kick = 0f                            // weapon-model kick 0..1 (scope shadow and zoom punch)
    var lagX = 0f; var lagY = 0f            // look inertia, drives the scope ring parallax
    var boltT = 0f                           // seconds left in the bolt cycle
    var boltDip = 0f

    private var recoilT = 10f
    private var recAmpX = 0f
    private var recAmpY = 0f

    val boltPhase: Float get() = if (boltT <= 0f) 1f else 1f - boltT / rifle.boltCycle

    fun fire(rng: Rng) {
        recoilT = 0f
        recAmpY = rifle.recoilPitch * rng.range(0.9f, 1.1f)
        recAmpX = rng.sym(rifle.recoilYaw)
        boltT = rifle.boltCycle
    }

    /** [dt] is game time (slows in focus), [rdt] is real time (weapon handling stays crisp in slow motion). */
    fun update(dt: Float, rdt: Float, scoped: Float, holdReq: Boolean, lookVx: Float, lookVy: Float) {
        t += dt
        // --- Hold Breath ---
        val canHold = holdReq && !exhausted && stamina > 0f
        if (canHold) {
            if (!holding) rebound = 0f
            holding = true
            stamina -= rdt / rifle.breathStamina
            if (stamina <= 0f) { stamina = 0f; exhausted = true; fatigue = 1f; holding = false }
        } else {
            if (holding) rebound = (1f - stamina) * 0.6f
            holding = false
            stamina = clamp01(stamina + rdt / 6f)
            if (exhausted && stamina > 0.35f) exhausted = false
        }
        val ampTarget = if (holding) 0f else 1f + rebound
        breathAmp = approach(breathAmp, ampTarget, rdt * (if (holding) 4f else 1.8f))   // to zero over 0.25 s
        rebound = max(0f, rebound - rdt * 0.35f)
        fatigue = max(0f, fatigue - rdt / 2.6f)

        // --- breathing: 0.25 Hz sine base blended with low-frequency drift ---
        phase += TAU * 0.25f * dt
        val scopedMul = lerp(1f, 0.35f, scoped)            // sway damped ~65% when scoped
        val a = 1.9f * rifle.swayMul * scopedMul * breathAmp
        val driftX = (Noise.n1(t * 0.31f, seed) - 0.5f) * 2f
        val driftY = (Noise.n1(t * 0.27f, seed + 77) - 0.5f) * 2f
        var sx = a * (0.42f * sin(phase * 0.5f + 1.3f) + 0.55f * driftX)
        var sy = a * (1.0f * sin(phase) + 0.22f * sin(phase * 2f + 0.6f) + 0.45f * driftY)
        if (fatigue > 0f) {
            val f = fatigue * 1.1f * rifle.swayMul
            sx += f * (Noise.n1(t * 7.3f, seed + 5) - 0.5f) * 2f
            sy += f * (Noise.n1(t * 9.1f, seed + 9) - 0.5f) * 2f
        }
        swayX = sx; swayY = sy

        // --- look inertia: yaw weighted strongest, damped when scoped ---
        val k = lerp(1f, 0.35f, scoped)
        lagX = damp(lagX, clamp(lookVx * 0.016f, -6f, 6f) * k, 9f, rdt)
        lagY = damp(lagY, clamp(lookVy * 0.010f, -4f, 4f) * k, 9f, rdt)

        // --- recoil curves ---
        recoilT += rdt
        val c = recoilCurve(recoilT / 0.6f)
        recoilY = recAmpY * c
        recoilX = recAmpX * c
        kick = recoilCurve(recoilT / 0.32f)

        // --- bolt cycle ---
        if (boltT > 0f) {
            boltT = max(0f, boltT - rdt)
            val p = boltPhase
            boltDip = if (p < 0.8f) sin(PI_F * p / 0.8f) * 1.4f * lerp(1f, 0.5f, scoped) else 0f
        } else boltDip = 0f
    }

    private fun recoilCurve(u: Float): Float {
        if (u >= 1f || u < 0f) return 0f
        if (u < 0.1f) return smooth(u / 0.1f)
        val d = 1f - smooth((u - 0.1f) / 0.9f)
        return d * d
    }
}

/**
 * Stepped ballistics. No rigidbody projectile: the round is integrated in sight-line coordinates with
 * gravity, crosswind and quadratic drag, and the result is the impact offset from the point of aim.
 */
object Ballistics {
    private const val H = 1f / 480f
    private val bore = FloatArray(8) { Float.NaN }

    /**
     * out[0] = offset right (m), out[1] = offset down (m), out[2] = time of flight (s), out[3] = impact speed (m/s).
     * Positive wind pushes the round to the right.
     */
    fun solve(r: RifleConfig, dist: Float, windX: Float, out: FloatArray) {
        integrate(r, boreAngle(r), dist, windX, out)
    }

    /** Launch elevation that makes the round cross the sight line at the rifle's zero distance. */
    fun boreAngle(r: RifleConfig): Float {
        val cached = bore[r.id]
        if (!cached.isNaN()) return cached
        var theta = 0f
        val tmp = FloatArray(4)
        for (i in 0 until 6) {
            integrate(r, theta, r.zeroDist, 0f, tmp)
            theta += tmp[1] / r.zeroDist
        }
        bore[r.id] = theta
        return theta
    }

    private fun integrate(r: RifleConfig, theta: Float, dist: Float, windX: Float, out: FloatArray) {
        var x = 0f; var y = 0f; var z = 0f
        var vx = 0f
        var vy = -r.muzzleVelocity * sin(theta)
        var vz = r.muzzleVelocity * sqrt(max(0f, 1f - sin(theta) * sin(theta)))
        var t = 0f
        var px = 0f; var py = 0f; var pz = 0f
        val k = r.dragK
        while (z < dist && t < 4f) {
            val rx = vx - windX
            val sp = sqrt(rx * rx + vy * vy + vz * vz)
            vx += -k * sp * rx * H
            vy += (-k * sp * vy + GRAVITY) * H
            vz += -k * sp * vz * H
            px = x; py = y; pz = z
            x += vx * H; y += vy * H; z += vz * H
            t += H
        }
        val f = if (z > pz) clamp01((dist - pz) / (z - pz)) else 1f
        out[0] = px + (x - px) * f
        out[1] = py + (y - py) * f
        out[2] = t - H * (1f - f)
        out[3] = sqrt(vx * vx + vy * vy + vz * vz)
    }
}
