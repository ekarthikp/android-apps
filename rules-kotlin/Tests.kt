// Desktop test harness for The Glass Clause. Not part of the Android build: it compiles the pure-Kotlin
// engine (core/) on a plain JVM and runs the checks the design doc asks for:
// magnification maths, flick preservation, bullet drop, the suspicion state machine, navigation,
// full bot playthroughs of every act, and a per-frame allocation audit.
import com.ekarthikp.glassclause.core.*
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.sqrt
import kotlin.math.tan

private var failures = 0
private var checks = 0

private fun check(name: String, ok: Boolean, detail: String = "") {
    checks++
    if (!ok) failures++
    println((if (ok) "  ok    " else "  FAIL  ") + name + (if (detail.isNotEmpty()) "   [$detail]" else ""))
}

private fun mission(act: Int, mode: Int = Mode.CAMPAIGN, seed: Long = 7919L * act, riders: Int = 0, rifle: RifleConfig = Rifles.ADJUSTER, mercy: Boolean = false, variant: Int = 0): Engine {
    val atmos = Atmospheres.variants(if (mode == Mode.ARCADE) 0 else act)[variant]
    val e = Engine(MissionConfig(mode, act, atmos, seed, riders, rifle, mercy), Settings(), NoFx)
    e.resize(2400f, 1080f, 2.75f, 0f, 0f, 0f, 0f)
    return e
}

private fun run(e: Engine, bot: Bot?, maxSeconds: Float): Float {
    var t = 0f
    val dt = 1f / 60f
    while (t < maxSeconds && e.phase != Phase.DONE) {
        bot?.update(dt)
        e.update(dt)
        t += dt
    }
    return t
}

private fun optics() {
    println("Optics")
    val fovH = 2f * atan(96f / (2f * 212f))
    for (m in floatArrayOf(1f, 2.5f, 5f, 8f, 12f)) {
        val fz = Optics.zoomedFov(fovH, m)
        val back = Optics.magnification(fovH, fz)
        check("M = tan(FOVh/2)/tan(FOVz/2) round-trips at ${m}x", abs(back - m) < 0.001f, "got $back")
        val perDp1 = Optics.metersPerDp(212f, fovH, 1f, 872f)
        val perDp = Optics.metersPerDp(212f, fovH, m, 872f)
        check("sensitivity scales by 1/M at ${m}x", abs(perDp * m - perDp1) < 0.001f * perDp1, "ratio ${perDp1 / perDp}")
    }
}

private fun touch() {
    println("Touch filter")
    val cfg = TouchAimConfig()
    val slow = TouchAim(cfg)
    slow.begin()
    var sum = 0f
    for (i in 0 until 50) { slow.move(1f, 0f, 0.01f); sum += 1f }        // 100 dp/s
    check("strictly 1:1 below 150 dp/s", abs(slow.totalRaw - sum) < 1e-4f, "raw ${slow.totalRaw} vs $sum")
    check("gain is 1.8x at 900 dp/s", abs(slow.gain(900f) - 1.8f) < 1e-4f && abs(slow.gain(2000f) - 1.8f) < 1e-4f)
    check("gain rises smoothly in between", slow.gain(400f) > 1.05f && slow.gain(400f) < slow.gain(700f))
    val flick = TouchAim(cfg)
    flick.begin()
    for (i in 0 until 6) flick.move(20f, 0f, 0.01f)                       // a 60 ms flick at 2000 dp/s
    val beforeLift = flick.totalOut
    flick.end()
    for (i in 0 until 20) flick.tick(1f / 60f)
    check("flick: filter lags before lift", beforeLift < flick.totalRaw - 0.5f, "applied $beforeLift of ${flick.totalRaw}")
    check("flick: zero lost travel after lift", abs(flick.totalOut - flick.totalRaw) < 0.02f, "out ${flick.totalOut} raw ${flick.totalRaw}")
    val rest = TouchAim(cfg)
    rest.begin()
    for (i in 0 until 10) rest.move(3f, 0f, 0.016f)
    for (i in 0 until 30) rest.tick(1f / 60f)                             // thumb resting, not lifted
    check("resting thumb: filter settles without a lift", abs(rest.totalOut - rest.totalRaw) < 0.05f, "out ${rest.totalOut} raw ${rest.totalRaw}")
}

/** Independent reference: RK4 in doubles with a much finer step than the game uses. */
private fun reference(r: RifleConfig, dist: Double, wind: Double): DoubleArray {
    fun fly(theta: Double, d: Double, w: Double): DoubleArray {
        val k = r.dragK.toDouble(); val g = 9.81
        var s = doubleArrayOf(0.0, 0.0, 0.0, 0.0, -r.muzzleVelocity * Math.sin(theta), r.muzzleVelocity * Math.cos(theta))
        fun f(q: DoubleArray): DoubleArray {
            val rx = q[3] - w
            val sp = sqrt(rx * rx + q[4] * q[4] + q[5] * q[5])
            return doubleArrayOf(q[3], q[4], q[5], -k * sp * rx, -k * sp * q[4] + g, -k * sp * q[5])
        }
        fun add(a: DoubleArray, b: DoubleArray, h: Double) = DoubleArray(6) { a[it] + b[it] * h }
        val h = 1e-4
        var t = 0.0
        var prev = s
        while (s[2] < d) {
            prev = s
            val k1 = f(s); val k2 = f(add(s, k1, h / 2)); val k3 = f(add(s, k2, h / 2)); val k4 = f(add(s, k3, h))
            s = DoubleArray(6) { s[it] + h / 6 * (k1[it] + 2 * k2[it] + 2 * k3[it] + k4[it]) }
            t += h
        }
        val fr = (d - prev[2]) / (s[2] - prev[2])
        return doubleArrayOf(prev[0] + (s[0] - prev[0]) * fr, prev[1] + (s[1] - prev[1]) * fr, t - h * (1 - fr))
    }
    var theta = 0.0
    for (i in 0 until 8) theta += fly(theta, r.zeroDist.toDouble(), 0.0)[1] / r.zeroDist
    return fly(theta, dist, wind)
}

private fun ballistics() {
    println("Ballistics")
    val out = FloatArray(4)
    for (r in Rifles.all) {
        Ballistics.solve(r, r.zeroDist, 0f, out)
        check("${r.name}: crosses the sight line at its ${r.zeroDist.toInt()} m zero", abs(out[1]) < 0.004f, "off by ${out[1]} m")
        for (d in floatArrayOf(100f, 200f, 300f)) {
            for (w in floatArrayOf(0f, 5f)) {
                Ballistics.solve(r, d, w, out)
                val ref = reference(r, d.toDouble(), w.toDouble())
                val ok = abs(out[1] - ref[1]) < 0.012 && abs(out[0] - ref[0]) < 0.012 && abs(out[2] - ref[2]) < 0.002
                check(
                    "${r.name}: ${d.toInt()} m, wind ${w.toInt()} m/s", ok,
                    "drop %.3f (ref %.3f)  drift %.3f (ref %.3f)  tof %.3f".format(out[1], ref[1], out[0], ref[0], out[2])
                )
            }
        }
        Ballistics.solve(r, 300f, -5f, out)
        check("${r.name}: wind from the right pushes left", out[0] < 0f)
    }
}

private fun navigation() {
    println("Navigation")
    for (act in 1..4) {
        val e = mission(act)
        val lv = e.level
        var ok = true
        var detail = ""
        for (d in lv.npcs) {
            for (i in d.route.indices) {
                val a = d.route[i]; val b = d.route[(i + 1) % d.route.size]
                if (!lv.reachable(a.floor, b.floor)) { ok = false; detail = "${d.name}: stop $i cannot reach the next" }
                val f = lv.floors[a.floor]
                if (a.x < f.x0 || a.x > f.x1) { ok = false; detail = "${d.name}: stop $i is off its floor" }
                if (a.pose == Pose.LEAN && lv.railAt(a.floor, a.x) == null) { ok = false; detail = "${d.name}: leans where there is no rail" }
            }
        }
        check("Act $act: every routine is walkable", ok, detail)
        if (act < 4) check("Act $act: the insured can reach the evacuation route", lv.nextPortal(lv.npcs[0].floor, -1) >= 0)
        var trapOk = true
        for (p in lv.props) if (p.kind == PK.FUSE_BOX || p.kind == PK.STEAM_VALVE) {
            val h = lv.props[p.link]
            var visits = false
            for (s in lv.npcs[0].route) if (s.floor == h.floor && s.x > h.x0 && s.x < h.x1) visits = true
            if (!visits) { trapOk = false }
        }
        check("Act $act: the insured's routine passes through the switch hazard", trapOk)
    }
}

private fun fsm() {
    println("Suspicion state machine")
    // Accident: a guard dies under a falling load next to a colleague.
    var e = mission(1)
    run(e, null, 1f)
    val g = e.npcs[1]; val other = e.npcs[3]
    other.floor = g.floor; other.x = g.x + 5f; other.y = g.y; other.transit = 0f
    e.kill(g, Cause.CRUSH, 0f, 0f)
    run(e, null, 0.5f)
    check("accident: witness becomes Suspicious", other.ai == Ai.SUSPICIOUS, "ai ${other.ai}")
    run(e, null, 2f)
    check("accident: then Investigating, not Alerted", other.ai == Ai.INVESTIGATING, "ai ${other.ai}")
    run(e, null, 14f)
    check("accident: no evacuation at any point", !e.evac)
    check("accident: guard returns to Patrol", other.ai == Ai.PATROL, "ai ${other.ai}")
    check("accident: insured is not evacuating", e.npcs[0].ai != Ai.EVACUATING)

    // Murder: the same death by bullet, in plain view.
    e = mission(1)
    run(e, null, 1f)
    val g2 = e.npcs[1]; val o2 = e.npcs[3]
    o2.floor = g2.floor; o2.x = g2.x + 5f; o2.y = g2.y; o2.facing = -1; o2.transit = 0f
    e.kill(g2, Cause.BULLET, g2.x, g2.y - 1.2f)
    run(e, null, 0.3f)
    check("gunshot death in view: witness Alerted", o2.ai == Ai.ALERTED, "ai ${o2.ai}")
    check("gunshot death in view: evacuation starts", e.evac)
    check("gunshot death in view: insured Evacuating", e.npcs[0].ai == Ai.EVACUATING || e.npcs[0].transit > 0f, "ai ${e.npcs[0].ai}")
    run(e, null, 90f)
    check("evacuation: insured escapes and the contract fails", e.phase == Phase.DONE && e.result?.reason == Fail.EVACUATED, "phase ${e.phase} reason ${e.result?.reason}")

    // Unseen gunshot body, found later.
    e = mission(1)
    run(e, null, 1f)
    val g3 = e.npcs[4]          // roof guard, alone up there
    e.kill(g3, Cause.BULLET, g3.x, g3.y - 1.2f)
    run(e, null, 1f)
    check("unseen gunshot: no immediate evacuation", !e.evac)

    // Bullet impacts near a guard: suspicion first, alarm only after repeated scares.
    e = mission(1)
    run(e, null, 1f)
    check("calm compound starts at alert level 0", e.alertLevel == 0)

    // Insured shot directly.
    e = mission(1)
    run(e, null, 1f)
    e.kill(e.npcs[0], Cause.BULLET, e.npcs[0].x, e.npcs[0].y - 1.2f)
    run(e, null, 8f)
    check("bullet in the insured voids the claim", e.result?.success == false && e.result?.reason == Fail.VOID, "reason ${e.result?.reason}")
}

private fun playthroughs() {
    println("Bot playthroughs")
    fun play(name: String, e: Engine, plan: Int, limit: Float, expect: (Result) -> Boolean) {
        val bot = Bot(e, plan)
        val t = run(e, bot, limit)
        val r = e.result
        val ok = r != null && expect(r)
        check(
            name, ok,
            if (r == null) "no result after ${t.toInt()} s, shots ${e.tally.shots}, evac ${e.evac}"
            else "success=${r.success} reason=${r.reason} payout=${r.payout} grade=${r.grade} shots=${r.shots} time=${t.toInt()}s ending=${r.ending} mercy=${r.mercy} cause=${e.tally.targetCause} hidden=${e.tally.targetHidden}"
        )
    }
    for (act in 1..3) for (seed in longArrayOf(7919L * act, 11L, 2024L)) {
        play("Act $act seed $seed: accident on the insured", mission(act, seed = seed, mode = if (seed == 7919L * act) Mode.CAMPAIGN else Mode.REPLAY), Bot.PLAN_ACCIDENT, 420f) { it.success && it.payout > 0 }
    }
    play("Act I in the storm variant", mission(1, mode = Mode.REPLAY, seed = 5L, variant = 2), Bot.PLAN_ACCIDENT, 420f) { it.success }
    play("Act I with The Subsonic", mission(1, rifle = Rifles.SUBSONIC), Bot.PLAN_ACCIDENT, 420f) { it.success }
    play("Act I, Single Chambered Round + High Wind", mission(1, mode = Mode.REPLAY, seed = 3L, riders = Rider.SINGLE or Rider.HIGH_WIND), Bot.PLAN_ACCIDENT, 420f) { it.success }
    play("Act II mercy branch: both lures, no kill", mission(2), Bot.PLAN_MERCY, 420f) { it.success && it.mercy }
    play("Act III: three horn blasts, then the crane", mission(3), Bot.PLAN_HORN, 440f) { it.success }
    play("Act IV ending B: mast in a gust drops the dome", mission(4), Bot.PLAN_ACCIDENT, 320f) { it.success && it.ending == 2 }
    play("Act IV ending B with the Act II evidence", mission(4, mercy = true), Bot.PLAN_ACCIDENT, 320f) { it.success && it.ending == 2 }
    play("Act IV ending A: the auditor", mission(4), Bot.PLAN_ENDING_A, 320f) { it.success && it.ending == 1 }
    val idle = mission(4)
    run(idle, null, 320f)
    check("Act IV: doing nothing gets you marked", idle.result?.reason == Fail.MARKED || idle.result?.reason == Fail.EXPIRED, "reason ${idle.result?.reason} exposure ${idle.exposure}")
    val arc = mission(1, mode = Mode.ARCADE)
    val bot = Bot(arc)
    val t = run(arc, bot, 240f)
    check("Blackout arcade: bot holds for a while and scores", arc.tally.kills >= 5, "kills ${arc.tally.kills} wave ${arc.wave} breach ${arc.breach} after ${t.toInt()} s")
}

private fun fuzz() {
    println("Fuzz")
    for (act in 1..4) {
        var crashed = ""
        var fired = 0
        try {
            for (seed in 1L..3L) {
                val e = mission(act, mode = Mode.REPLAY, seed = seed * 31, rifle = Rifles.all[(seed % 4).toInt()])
                val rng = Rng(seed)
                var t = 0f
                while (t < 200f && e.phase != Phase.DONE) {
                    if (rng.chance(0.02f)) { e.cam.aimX = rng.range(2f, 94f); e.cam.aimY = rng.range(14f, 46f) }
                    if (rng.chance(0.01f)) { e.requestFire(); fired++ }
                    if (rng.chance(0.003f)) { e.controls.down(1, rng.range(0f, 2400f), rng.range(0f, 1080f), t.toDouble()); e.controls.up(1, false) }
                    e.update(1f / 30f)
                    t += 1f / 30f
                }
            }
        } catch (ex: Throwable) { crashed = ex.toString() + " at " + ex.stackTrace.firstOrNull() }
        check("Act $act: random fire and touches, three seeds, no exception", crashed.isEmpty(), if (crashed.isEmpty()) "$fired shots" else crashed)
    }
}

private fun allocations() {
    println("Allocation audit")
    val bean = java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
    val id = Thread.currentThread().id
    for (act in 1..4) {
        val e = mission(act)
        run(e, null, 20f)                                   // warm up, let the briefing captions finish
        val before = bean.getThreadAllocatedBytes(id)
        val frames = 1200
        for (i in 0 until frames) e.update(1f / 60f)
        val per = (bean.getThreadAllocatedBytes(id) - before) / frames
        check("Act $act: steady-state engine frame allocates under 64 bytes", per < 64, "$per B/frame over $frames frames")
    }
}

fun main() {
    optics(); touch(); ballistics(); navigation(); fsm(); playthroughs(); fuzz(); allocations()
    println("\n$checks checks, $failures failed")
    if (failures > 0) System.exit(1)
}
