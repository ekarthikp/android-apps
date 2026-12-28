package com.ekarthikp.glassclause.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

enum class Ai { PATROL, DISTRACTED, SUSPICIOUS, INVESTIGATING, ALERTED, EVACUATING, MUSTER, COMBAT, FLEE, DEAD, GONE }

object Cause {
    const val NONE = 0
    const val BULLET = 1
    const val FALL = 2
    const val ELECTRIC = 3
    const val CRUSH = 4
    const val STEAM = 5
    const val COLLAPSE = 6
}

/** Eleven-joint skeleton shared by animation, hit tests, ragdolls and drawing. */
object Skel {
    const val N = 11
    const val HEAD = 0
    const val NECK = 1
    const val HIP = 2
    const val LELB = 3
    const val LHAND = 4
    const val RELB = 5
    const val RHAND = 6
    const val LKNEE = 7
    const val LFOOT = 8
    const val RKNEE = 9
    const val RFOOT = 10
    const val TORSO = 0.56f
    const val NECKLEN = 0.17f
    const val UA = 0.30f
    const val LA = 0.27f
    const val UL = 0.47f
    const val LL = 0.46f
    val stickA = intArrayOf(0, 1, 1, 3, 1, 5, 2, 7, 2, 9)
    val stickB = intArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
    val stickL = floatArrayOf(NECKLEN, TORSO, UA, LA, UA, LA, UL, LL, UL, LL)
    // Inverse masses: most of the weight sits in the chest and pelvis, so falls read as heavy rather than wooden.
    val invMass = floatArrayOf(12f, 3.1f, 3.8f, 25f, 40f, 25f, 40f, 14f, 20f, 14f, 20f)
}

class Npc(val id: Int, val def: NpcDef) {
    var x = def.x
    var y = 0f
    var floor = def.floor
    var facing = 1
    var front = false
    var ai = Ai.PATROL
    var pose = Pose.IDLE
    var poseT = 0f
    var stopT = 0f
    var routeIdx = 0
    var atStop = false
    var goalFloor = def.floor
    var goalX = def.x
    var transit = 0f
    var transitPortal = -1
    var transitTo = -1
    var speed = 0f
    var walkPhase = 0f
    var scare = 0
    var susT = 0f
    var susX = 0f
    var susFloor = 0
    var softSus = false
    var investigateBody = -1
    var lureProp = -1
    var visT = 0f
    var burstT = 0f
    var alive = true
    var cause = Cause.NONE
    var headshot = false
    var bodyHidden = false
    var bodyFound = false
    var bodyReported = false
    var hp = 2
    var convulse = 0f
    var flinch = 0f
    var marked = false
    var fade = 1f
    var durMul = 1f
    val j = FloatArray(22)       // joints used for drawing and hit tests (world space)
    val anim = FloatArray(22)    // last animated pose, the blend source once physics takes over
    var rag: Ragdoll? = null

    val isBody: Boolean get() = !alive
    val headX: Float get() = j[0]
    val headY: Float get() = j[1]
}

/** Procedural animation: every pose is forward kinematics from a few angles, so there are no clips to ship. */
object PoseLib {
    private val l = FloatArray(22)

    private fun set(i: Int, x: Float, y: Float) { l[i * 2] = x; l[i * 2 + 1] = y }

    private fun arm(elbow: Int, hand: Int, a: Float, b: Float) {
        val nx = l[Skel.NECK * 2]; val ny = l[Skel.NECK * 2 + 1]
        val ex = nx + sin(a) * Skel.UA; val ey = ny + cos(a) * Skel.UA
        set(elbow, ex, ey)
        set(hand, ex + sin(a + b) * Skel.LA, ey + cos(a + b) * Skel.LA)
    }

    private fun leg(knee: Int, foot: Int, th: Float, kn: Float) {
        val hx = l[Skel.HIP * 2]; val hy = l[Skel.HIP * 2 + 1]
        val kx = hx + sin(th) * Skel.UL; val ky = hy + cos(th) * Skel.UL
        set(knee, kx, ky)
        set(foot, kx + sin(th - kn) * Skel.LL, ky + cos(th - kn) * Skel.LL)
    }

    private fun torso(lean: Float, nod: Float) {
        val hx = l[Skel.HIP * 2]; val hy = l[Skel.HIP * 2 + 1]
        val nx = hx + sin(lean) * Skel.TORSO; val ny = hy - cos(lean) * Skel.TORSO
        set(Skel.NECK, nx, ny)
        set(Skel.HEAD, nx + sin(lean + nod) * Skel.NECKLEN, ny - cos(lean + nod) * Skel.NECKLEN)
    }

    private fun jit(time: Float, i: Int, seed: Int): Float = (Noise.n1(time * 31f + i * 7.31f, seed) - 0.5f) * 2f

    fun compute(n: Npc, time: Float) {
        val p = n.walkPhase
        val pt = n.poseT
        var ground = true
        var squash = n.front
        set(Skel.HIP, 0f, 0f)
        when (n.pose) {
            Pose.WALK, Pose.RUN -> {
                val run = n.pose == Pose.RUN
                val a = if (run) 0.85f else 0.46f
                torso(if (run) 0.22f else 0.04f, 0f)
                leg(Skel.LKNEE, Skel.LFOOT, a * sin(p), (if (run) 0.25f else 0.08f) + (if (run) 1.1f else 0.65f) * max(0f, cos(p)))
                leg(Skel.RKNEE, Skel.RFOOT, -a * sin(p), (if (run) 0.25f else 0.08f) + (if (run) 1.1f else 0.65f) * max(0f, -cos(p)))
                val sw = if (run) 0.8f else 0.38f
                val eb = if (run) 1.4f else 0.3f
                arm(Skel.LELB, Skel.LHAND, -sw * sin(p), eb)
                arm(Skel.RELB, Skel.RHAND, sw * sin(p), eb)
            }
            Pose.LEAN -> {
                val s = 0.012f * sin(pt * 0.9f)
                set(Skel.LFOOT, -0.13f, 0f); set(Skel.RFOOT, 0.13f, 0f)
                set(Skel.LKNEE, -0.12f, -0.46f); set(Skel.RKNEE, 0.12f, -0.46f)
                set(Skel.HIP, 0f, -0.90f)
                set(Skel.NECK, s, -1.37f); set(Skel.HEAD, s * 1.6f, -1.52f)
                set(Skel.LELB, -0.25f, -1.18f); set(Skel.RELB, 0.25f, -1.18f)
                set(Skel.LHAND, -0.31f, -1.07f); set(Skel.RHAND, 0.31f, -1.07f)
                ground = false; squash = false
            }
            Pose.KNEEL, Pose.BURN -> {
                set(Skel.HIP, -0.05f, -0.50f)
                set(Skel.RKNEE, 0.40f, -0.48f); set(Skel.RFOOT, 0.40f, -0.02f)
                set(Skel.LKNEE, -0.12f, -0.05f); set(Skel.LFOOT, -0.56f, -0.05f)
                torso(0.5f, 0.2f)
                if (n.pose == Pose.BURN) arm(Skel.RELB, Skel.RHAND, 1.1f + 0.05f * sin(pt * 2.3f), 0.25f)
                else arm(Skel.RELB, Skel.RHAND, 0.85f, 0.35f + 0.1f * sin(pt * 1.7f))
                arm(Skel.LELB, Skel.LHAND, 0.35f, 0.6f)
                ground = false; squash = false
            }
            Pose.COWER -> {
                set(Skel.HIP, 0f, -0.55f)
                set(Skel.RKNEE, 0.30f, -0.42f); set(Skel.RFOOT, 0.08f, 0f)
                set(Skel.LKNEE, 0.22f, -0.38f); set(Skel.LFOOT, -0.12f, 0f)
                torso(0.75f, 0.5f)
                val hx = l[0]; val hy = l[1]
                val nx = l[2]; val ny = l[3]
                set(Skel.LELB, nx + 0.20f, ny + 0.10f); set(Skel.RELB, nx + 0.24f, ny + 0.14f)
                set(Skel.LHAND, hx + 0.02f, hy - 0.11f); set(Skel.RHAND, hx + 0.08f, hy - 0.08f)
                ground = false; squash = false
            }
            else -> {
                var lean = 0.02f + 0.006f * sin(pt * 1.6f)
                var nod = 0f
                var aL = 0.05f; var bL = 0.16f; var aR = -0.05f; var bR = 0.16f
                var thL = -0.06f; var thR = 0.07f; var knL = 0.04f; var knR = 0.04f
                when (n.pose) {
                    Pose.SMOKE -> {
                        val u = (pt % 5f) / 5f
                        val k = smooth(u / 0.08f) * (1f - smooth((u - 0.26f) / 0.08f))
                        aR = lerp(0.06f, 0.82f, k); bR = lerp(0.2f, 2.15f, k)
                    }
                    Pose.DRINK -> {
                        val u = (pt % 6f) / 6f
                        val k = smooth((u - 0.6f) / 0.08f) * (1f - smooth((u - 0.82f) / 0.08f))
                        aR = lerp(0.55f, 0.85f, k); bR = lerp(1.45f, 2.1f, k); nod = -0.2f * k
                    }
                    Pose.PHONE -> { aR = 0.9f; bR = 2.1f; lean = 0.03f + 0.03f * sin(pt * 0.7f); nod = 0.1f }
                    Pose.ARGUE -> {
                        aR = 0.9f + 0.35f * sin(pt * 6.1f); bR = 1.0f + 0.5f * sin(pt * 4.3f + 1f)
                        aL = 0.25f; bL = 1.9f; lean = 0.08f + 0.04f * sin(pt * 3f)
                    }
                    Pose.AIM -> {
                        lean = 0.12f; aR = 1.3f; bR = 0.25f; aL = 1.0f; bL = 0.75f
                        if (n.speed > 0.1f) {
                            thL = 0.4f * sin(p); thR = -0.4f * sin(p)
                            knL = 0.25f + 0.5f * max(0f, cos(p)); knR = 0.25f + 0.5f * max(0f, -cos(p))
                        } else { thL = -0.2f; thR = 0.26f; knL = 0.22f; knR = 0.3f }
                    }
                    Pose.CONVULSE -> {
                        aL = -2.1f + 0.6f * jit(time, 1, n.id); aR = 2.1f + 0.6f * jit(time, 2, n.id)
                        bL = 0.6f * jit(time, 3, n.id); bR = 0.6f * jit(time, 4, n.id)
                        lean = 0.3f * jit(time, 5, n.id); nod = 0.5f * jit(time, 6, n.id)
                        knL = 0.3f + 0.3f * jit(time, 7, n.id); knR = 0.3f + 0.3f * jit(time, 8, n.id)
                    }
                    Pose.TREMBLE -> { aL = 0.35f; bL = 1.7f; aR = 0.3f; bR = 1.75f; lean = 0.06f; nod = 0.25f }
                    Pose.CLIPBOARD -> { aL = 0.5f; bL = 1.45f; aR = 0.55f; bR = 1.3f + 0.08f * sin(pt * 9f); nod = 0.3f }
                    Pose.LOOK -> { aR = 0.75f; bR = 2.3f; nod = -0.1f + 0.1f * sin(pt * 2.2f) }
                    else -> {}
                }
                if (n.flinch > 0f) { lean += 0.5f * n.flinch; nod += 0.4f * n.flinch }
                torso(lean, nod)
                leg(Skel.LKNEE, Skel.LFOOT, thL, knL)
                leg(Skel.RKNEE, Skel.RFOOT, thR, knR)
                arm(Skel.LELB, Skel.LHAND, aL, bL)
                arm(Skel.RELB, Skel.RHAND, aR, bR)
            }
        }
        if (ground) {
            val low = max(l[Skel.LFOOT * 2 + 1], l[Skel.RFOOT * 2 + 1])
            for (i in 0 until Skel.N) l[i * 2 + 1] -= low
        }
        if (squash) {
            // Facing the camera: foreshorten the profile pose and spread the limbs a little.
            for (i in 0 until Skel.N) l[i * 2] *= 0.3f
            l[Skel.LKNEE * 2] -= 0.11f; l[Skel.LFOOT * 2] -= 0.13f
            l[Skel.RKNEE * 2] += 0.11f; l[Skel.RFOOT * 2] += 0.13f
            l[Skel.LELB * 2] -= 0.22f; l[Skel.LHAND * 2] -= 0.2f
            l[Skel.RELB * 2] += 0.22f; l[Skel.RHAND * 2] += 0.2f
        }
        val tremor = if (n.pose == Pose.TREMBLE) 0.012f else if (n.pose == Pose.CONVULSE) 0.05f else 0f
        val f = n.facing.toFloat()
        for (i in 0 until Skel.N) {
            var lx = l[i * 2]; var ly = l[i * 2 + 1]
            if (tremor > 0f) { lx += tremor * jit(time, i + 10, n.id); ly += tremor * jit(time, i + 30, n.id) }
            n.j[i * 2] = n.x + lx * f
            n.j[i * 2 + 1] = n.y + ly
        }
    }

    /** 0 miss, 1 limb, 2 torso, 3 head. Uses the live pose, so a crouch or a lean changes what can be hit. */
    fun hitPart(j: FloatArray, px: Float, py: Float): Int {
        if (hyp(px - j[0], py - j[1]) <= 0.15f) return 3
        if (distSeg(px, py, j[2], j[3], j[4], j[5]) <= 0.20f) return 2
        for (s in 2 until 10) {
            val a = Skel.stickA[s]; val b = Skel.stickB[s]
            if (distSeg(px, py, j[a * 2], j[a * 2 + 1], j[b * 2], j[b * 2 + 1]) <= 0.09f) return 1
        }
        return 0
    }
}

/**
 * Position-based ragdoll. It never snaps: for the first 0.20 s the joints are still pulled toward the last
 * animated pose with a drive that fades to zero, while the renderer cross-fades from that pose to the physics.
 * Because it solves positions and derives velocity, it stays stable when slow motion shrinks the timestep.
 */
class Ragdoll {
    val p = FloatArray(22)
    val v = FloatArray(22)
    private val q = FloatArray(22)
    private val grounded = BooleanArray(Skel.N)
    var age = 0f
    var blend = 0f
    var asleep = false
    private var still = 0f
    var passFloor = -1
    var fromAbove = false
    var inWater = false
    private var waterT = 0f
    private var waterBottom = 0f
    var hidden = false
    var gone = false
    var evSplash = false
    var evThud = 0f
    var splashX = 0f
    var splashY = 0f

    fun init(j: FloatArray, vx: Float, vy: Float) {
        for (i in 0 until Skel.N) { p[i * 2] = j[i * 2]; p[i * 2 + 1] = j[i * 2 + 1]; v[i * 2] = vx; v[i * 2 + 1] = vy }
    }

    /** Adds velocity to joints near (cx, cy); the falloff makes an off-centre hit spin the body. */
    fun impulse(cx: Float, cy: Float, ix: Float, iy: Float, radius: Float) {
        for (i in 0 until Skel.N) {
            val d = hyp(p[i * 2] - cx, p[i * 2 + 1] - cy)
            val w = 1f - d / radius
            if (w > 0f) { v[i * 2] += ix * w; v[i * 2 + 1] += iy * w }
        }
    }

    private fun minDist(a: Int, b: Int, m: Float) {
        val dx = p[b * 2] - p[a * 2]; val dy = p[b * 2 + 1] - p[a * 2 + 1]
        val d = hyp(dx, dy)
        if (d >= m || d < 1e-5f) return
        val k = (d - m) / d * 0.5f * 0.6f
        p[a * 2] += dx * k; p[a * 2 + 1] += dy * k
        p[b * 2] -= dx * k; p[b * 2 + 1] -= dy * k
    }

    private fun collide(i: Int, level: Level, interior: Boolean, ownFloor: Int) {
        val r = if (i == 0) 0.11f else 0.06f
        val x = p[i * 2]
        for (fI in level.floors.indices) { val f = level.floors[fI]
            if (f.interior != interior) continue
            if (interior && f.id != ownFloor) continue
            if (f.id == passFloor) continue
            if (x < f.x0 - 0.05f || x > f.x1 + 0.05f) continue
            if (fromAbove && !level.pavingAt(f, x)) continue
            if (q[i * 2 + 1] <= f.y + 0.12f && p[i * 2 + 1] + r > f.y) {
                val vy = v[i * 2 + 1]
                if (!grounded[i] && vy > 2.5f && vy > evThud) evThud = vy
                p[i * 2 + 1] = f.y - r
                grounded[i] = true
            }
        }
        if (inWater && p[i * 2 + 1] > waterBottom - 0.1f) { p[i * 2 + 1] = waterBottom - 0.1f; grounded[i] = true }
    }

    fun step(dt: Float, level: Level, drive: FloatArray?, interior: Boolean, ownFloor: Int) {
        if (asleep || gone || dt <= 0f) return
        age += dt
        blend = clamp01(age / 0.20f)
        val g = if (inWater) GRAVITY * 0.16f else GRAVITY
        val dk = max(0f, 1f - (if (inWater) 3.5f else 0.25f) * dt)
        for (i in 0 until Skel.N) {
            val ix = i * 2; val iy = ix + 1
            q[ix] = p[ix]; q[iy] = p[iy]
            v[iy] += g * dt
            v[ix] *= dk; v[iy] *= dk
            p[ix] += v[ix] * dt; p[iy] += v[iy] * dt
            grounded[i] = false
        }
        for (iter in 0 until 5) {
            for (s in 0 until 10) {
                val a = Skel.stickA[s]; val b = Skel.stickB[s]
                val dx = p[b * 2] - p[a * 2]; val dy = p[b * 2 + 1] - p[a * 2 + 1]
                val d = hyp(dx, dy)
                if (d < 1e-5f) continue
                val wa = Skel.invMass[a]; val wb = Skel.invMass[b]
                val k = (d - Skel.stickL[s]) / d / (wa + wb)
                p[a * 2] += dx * k * wa; p[a * 2 + 1] += dy * k * wa
                p[b * 2] -= dx * k * wb; p[b * 2 + 1] -= dy * k * wb
            }
            minDist(Skel.HEAD, Skel.HIP, 0.6f)
            minDist(Skel.HIP, Skel.LFOOT, 0.5f)
            minDist(Skel.HIP, Skel.RFOOT, 0.5f)
            for (i in 0 until Skel.N) collide(i, level, interior, ownFloor)
        }
        if (drive != null && blend < 1f) {
            val k = (1f - blend) * 0.7f
            for (i in 0 until 22) p[i] += (drive[i] - p[i]) * k
        }
        var maxSp = 0f
        var contact = false
        val fr = max(0f, 1f - 9f * dt)
        for (i in 0 until Skel.N) {
            val ix = i * 2; val iy = ix + 1
            v[ix] = (p[ix] - q[ix]) / dt; v[iy] = (p[iy] - q[iy]) / dt
            if (grounded[i]) { v[ix] *= fr; contact = true }
            val sp = abs(v[ix]) + abs(v[iy])
            if (sp > maxSp) maxSp = sp
        }
        val hx = p[Skel.HIP * 2]; val hy = p[Skel.HIP * 2 + 1]
        for (zI in level.zones.indices) { val z = level.zones[zI]
            when (z.kind) {
                ZoneKind.POOL, ZoneKind.SEA -> if (!inWater && z.contains(hx, hy)) {
                    inWater = true; waterBottom = z.y1
                    evSplash = true; splashX = hx; splashY = z.y0
                    for (i in 0 until 22) v[i] *= 0.3f
                }
                ZoneKind.HEDGE -> if (contact && z.contains(hx, hy)) hidden = true
                ZoneKind.RAVINE -> if (z.contains(hx, hy) && hy > z.y0 + 2.5f) hidden = true
            }
        }
        if (inWater) { waterT += dt; if (waterT > 1.1f) hidden = true }
        if (hy > level.h + 3f) { gone = true; hidden = true }
        if (contact && maxSp < 0.14f) { still += dt; if (still > 1.5f) asleep = true } else still = 0f
        if (age > 16f) asleep = true
    }
}

object PKind {
    const val DUST = 0
    const val CHIP = 1
    const val SHARD = 2
    const val SPARK = 3
    const val DROP = 4
    const val SMOKE = 5
    const val STEAM = 6
    const val EMBER = 7
    const val LEAF = 8
    const val RING = 9
    const val FLASH = 10
}

/** Pooled particles in flat arrays: nothing is allocated after start-up. */
class Particles(val cap: Int = 640) {
    val x = FloatArray(cap); val y = FloatArray(cap)
    val vx = FloatArray(cap); val vy = FloatArray(cap)
    val life = FloatArray(cap); val maxLife = FloatArray(cap)
    val size = FloatArray(cap); val grow = FloatArray(cap)
    val rot = FloatArray(cap); val vr = FloatArray(cap)
    val kind = IntArray(cap); val color = IntArray(cap)
    private var head = 0
    var live = 0
        private set

    fun spawn(k: Int, px: Float, py: Float, pvx: Float, pvy: Float, plife: Float, psize: Float, pcolor: Int, pgrow: Float = 0f, pvr: Float = 0f): Int {
        var i = head
        var tries = 0
        while (life[i] > 0f && tries < 24) { i = (i + 1) % cap; tries++ }
        head = (i + 1) % cap
        kind[i] = k; x[i] = px; y[i] = py; vx[i] = pvx; vy[i] = pvy
        life[i] = plife; maxLife[i] = plife; size[i] = psize; grow[i] = pgrow
        rot[i] = (px * 17.3f + py * 9.1f) % 6.28f; vr[i] = pvr; color[i] = pcolor
        return i
    }

    fun update(dt: Float, wind: Float) {
        var n = 0
        for (i in 0 until cap) {
            if (life[i] <= 0f) continue
            life[i] -= dt
            if (life[i] <= 0f) { life[i] = 0f; continue }
            n++
            when (kind[i]) {
                PKind.DUST, PKind.SMOKE, PKind.STEAM -> {
                    vx[i] = damp(vx[i], wind * 0.35f, 1.6f, dt)
                    vy[i] = damp(vy[i], if (kind[i] == PKind.DUST) -0.25f else -1.1f, 1.4f, dt)
                }
                PKind.CHIP, PKind.SHARD, PKind.DROP -> { vy[i] += GRAVITY * dt; vx[i] *= (1f - 0.4f * dt) }
                PKind.SPARK -> { vy[i] += GRAVITY * 0.55f * dt; vx[i] *= (1f - 1.5f * dt) }
                PKind.EMBER -> { vx[i] = damp(vx[i], wind * 0.5f, 1.2f, dt); vy[i] = damp(vy[i], -0.9f, 1f, dt) }
                PKind.LEAF -> {
                    vx[i] = damp(vx[i], wind * 0.8f, 0.9f, dt)
                    vy[i] = damp(vy[i], 0.5f, 0.8f, dt) + 0.6f * sin(rot[i]) * dt
                }
            }
            x[i] += vx[i] * dt; y[i] += vy[i] * dt
            size[i] += grow[i] * dt
            rot[i] += vr[i] * dt
        }
        live = n
    }
}

/** Ring buffer of impact marks. */
class Decals(val cap: Int = 40) {
    val x = FloatArray(cap); val y = FloatArray(cap)
    val size = FloatArray(cap); val rot = FloatArray(cap)
    val kind = IntArray(cap)          // 0 stone crater, 1 metal dent, 2 glass star, 3 scorch
    val front = BooleanArray(cap)
    var count = 0
        private set
    private var next = 0

    fun add(k: Int, px: Float, py: Float, s: Float, r: Float, f: Boolean) {
        x[next] = px; y[next] = py; size[next] = s; rot[next] = r; kind[next] = k; front[next] = f
        next = (next + 1) % cap
        if (count < cap) count++
    }
}
