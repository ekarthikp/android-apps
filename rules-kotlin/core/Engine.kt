package com.ekarthikp.glassclause.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/** Audio and haptic output, implemented by the Android layer (and by nothing at all in tests). */
interface FxSink {
    fun sound(id: Int, vol: Float, rate: Float)
    fun haptic(id: Int, amp: Float)
    fun loop(id: Int, vol: Float)
}

object NoFx : FxSink {
    override fun sound(id: Int, vol: Float, rate: Float) {}
    override fun haptic(id: Int, amp: Float) {}
    override fun loop(id: Int, vol: Float) {}
}

object Snd {
    const val SHOT = 0
    const val SHOT_LOUD = 1
    const val BOLT_OPEN = 2
    const val BOLT_CLOSE = 3
    const val CASING = 4
    const val CLICK = 5
    const val GLASS = 6
    const val IMPACT = 7
    const val IMPACT_METAL = 8
    const val SPLASH = 9
    const val ZAP = 10
    const val STEAM = 11
    const val ALARM = 12
    const val HORN = 13
    const val THUD = 14
    const val CRASH = 15
    const val RADIO = 16
    const val STING = 17
    const val WIN = 18
    const val LOSE = 19
    const val THUNDER = 20
    const val RELOAD = 21
    const val FLESH = 22
    const val DENY = 23
    const val COUNT = 24
    const val LOOP_HEART = 0
    const val LOOP_AMBIENT = 1
    const val LOOP_COUNT = 2
}

object Hap {
    const val TRIGGER = 0
    const val RECOIL = 1
    const val BOLT = 2
    const val TICK = 3
    const val CONFIRM = 4
    const val DENY = 5
}

object NoiseKind {
    const val BULLET = 0     // a round landing nearby: suspicion, and enough of them raises the alarm
    const val ACCIDENT = 1   // breaking glass, a falling load, a body dropping: investigate, never evacuate
}

object Phase {
    const val PLAY = 0
    const val ENDING = 1
    const val DONE = 2
}

object Fail {
    const val NONE = 0
    const val VOID = 1
    const val EVACUATED = 2
    const val EXPIRED = 3
    const val NO_ROUNDS = 4
    const val MARKED = 5
    const val BREACHED = 6
    const val ABORT = 7
}

class Cam {
    var aimX = 0f; var aimY = 0f          // where the player is pointing (m on the facade)
    var boreX = 0f; var boreY = 0f        // aim plus sway and recoil: where the round is actually sent
    var mag = 1f; var magTarget = 1f
    var cx = 0f; var cy = 0f; var ppm = 20f
    var viewW = 96f; var viewH = 54f
    var sw = 1920f; var sh = 1080f; var ppm0 = 20f
    var fovH = 0.4f
    var velX = 0f; var velY = 0f          // pan speed in px/s, drives motion blur
    var roll = 0f
    var scoped = 0f
}

class Shot {
    var active = false
    var t = 0f; var tof = 0f
    var ix = 0f; var iy = 0f              // predicted impact
    var sx = 0f; var sy = 0f              // where the bore pointed at the break
}

class KillCam {
    var active = false
    var stage = 0
    var t = 0f
    var hold = 0f
    var k = 0f
    var fx = 0f; var fy = 0f; var ox = 0f; var oy = 0f
    var roll = 0f
    var preset = 0
    var lastPreset = 0
    var last = -100f
    var sig = false
    var flightScale = 0.3f
}

class Caption(val who: String, val text: String, var t: Float)
class FeedLine(val text: String, val value: Int, var t: Float) {
    val amount: String = if (value == 0) "" else (if (value > 0) "+" else "") + value
}

class Tally {
    var shots = 0
    var fleshHits = 0
    var guardDirect = 0
    var guardFound = 0
    var accidentsGuard = 0
    var targetCause = Cause.NONE
    var targetHidden = false
    var clue = false
    var suspicions = 0
    var evac = false
    var mercy = false
    var ending = 0
    var kills = 0
    var headshots = 0
    var score = 0
    var wave = 0
    var sniperDown = false
}

class Result(val mode: Int, val act: Int) {
    var success = false
    var reason = Fail.NONE
    var payout = 0
    var grade = ""
    var status = ""
    val lines = ArrayList<FeedLine>()
    var ending = 0
    var clue = false
    var mercy = false
    var shots = 0
    var time = 0f
    var wave = 0
    var kills = 0
}

/**
 * The simulation. One instance per mission; the view calls [update] once per frame with real elapsed time.
 * Nothing here touches Android, so the same code runs in the desktop test harness.
 */
class Engine(val cfg: MissionConfig, val settings: Settings, private val fx: FxSink) {
    val level: Level = Levels.build(cfg)
    val atmos: Atmos = cfg.atmos
    val rifle: RifleConfig = cfg.rifle
    val arcade: Boolean = cfg.mode == Mode.ARCADE
    val act: Int = if (arcade) 0 else cfg.act
    val rng = Rng(cfg.seed * 6364136223846793005L + 1442695040888963407L)
    private val aimCfg = TouchAimConfig()
    val touch = TouchAim(aimCfg)
    val controls = Controls(touch, aimCfg)
    val gyro = GyroAim(aimCfg)
    val weapon = WeaponMotion(rifle, (cfg.seed and 0xFFFF).toInt() + 3)
    val npcs = ArrayList<Npc>()
    val parts = Particles()
    val decals = Decals()
    val cam = Cam()
    val shot = Shot()
    val kc = KillCam()
    val tally = Tally()
    val captions = ArrayList<Caption>()
    val feed = ArrayList<FeedLine>()
    var result: Result? = null
        private set

    var phase = Phase.PLAY
        private set
    var time = 0f; var real = 0f
    var timeScale = 1f
    var timeLeft = 0f
    val magCap: Int
    var ammo = 0
    var reserve = 0
    var reloadT = 0f
    var magIdx = 0
    var wind = 0f
    var gust = 0f
    var flash = 0f
    var flashSeed = 0
    var evac = false
    var alertLevel = 0
    var pauseRequested = false
    var muzzleT = 9f
    var shake = 0f
    var fade = 0f
    var hintX = 0f; var hintY = 0f
    var exposure = 0f
    var extractReady = false
    var wave = 0
    var breach = 0
    var streak = 0
    var lastImpactX = 0f; var lastImpactY = 0f; var lastImpactT = -9f
    var hudTime = "0:00"
        private set
    private var hudSec = -1

    private var windDir = 1f
    private var windBase = 0f
    private var gustAmp = 0f
    private var gustT = 8f
    private var gustPhase = 9f
    private var flashT = 5f
    private var flash2 = 0f
    private var thunderT = -1f
    private var lookVx = 0f; private var lookVy = 0f
    private var wantBreath = false
    private var prevBolt = 1f
    private var pendingEnd = 0
    private var endReason = Fail.NONE
    private var endDelay = 0f
    private var clueT = 0f
    private var lastShotT = -99f
    private var hitPart = 0
    private val tmp = FloatArray(4)
    private var frame = 0
    private var botFire = false
    var botBreath = false

    // script state
    private var spawnLeft = 0
    private var spawnT = 3f
    private var streakT = 0f
    private var mercyStage = 0
    private var mercyT = 0f
    private var lureForced = false
    private var hintT = 0f
    private var saidHold = false
    private var said1 = false
    private var said2 = false
    private var said3 = false

    init {
        val single = cfg.has(Rider.SINGLE)
        magCap = if (single) 1 else rifle.magSize
        ammo = magCap
        reserve = if (arcade) 45 else if (single) 5 else rifle.reserve
        timeLeft = if (arcade) 99999f else when (cfg.act) { 1 -> 360f; 2 -> 390f; 3 -> 420f; else -> 300f }
        cam.aimX = level.startX; cam.aimY = level.startY
        cam.mag = rifle.mags[0]; cam.magTarget = rifle.mags[0]
        cam.cx = level.startX; cam.cy = level.startY
        windDir = if (rng.chance(0.5f)) 1f else -1f
        val wm = if (cfg.has(Rider.HIGH_WIND)) 2f else 1f
        windBase = atmos.wind * wm * rng.range(0.75f, 1.1f)
        gustAmp = atmos.gust * wm
        gustT = rng.range(7f, 12f)
        flashT = rng.range(3f, 7f)
        for (pI in level.props.indices) { val p = level.props[pI]
            if ((p.kind == PK.FUSE_BOX || p.kind == PK.STEAM_VALVE) && p.link >= 0) {
                val h = level.props[p.link]; h.ax0 = p.cx; h.ay0 = p.cy
            }
        }
        for (i in 0 until level.npcs.size) {
            val d = level.npcs[i]
            val n = Npc(i, d)
            n.durMul = rng.range(0.82f, 1.22f)
            n.visT = 0.05f * i
            if (!d.static && d.escort < 0 && d.route.size > 1) {
                n.routeIdx = if (d.role == Role.TARGET && cfg.mode == Mode.CAMPAIGN) d.route.size - 1 else rng.int(d.route.size)
                val s = d.route[n.routeIdx]
                n.floor = s.floor; n.x = s.x; n.atStop = true
                n.stopT = s.dur * n.durMul * rng.range(0.4f, 1f)
                n.front = s.front; n.pose = s.pose
            }
            n.y = level.floors[n.floor].y
            n.facing = when (d.role) { Role.SNIPER -> 1; Role.HANDLER -> -1; else -> if (rng.chance(0.5f)) 1 else -1 }
            if (d.static) n.pose = d.route[0].pose
            PoseLib.compute(n, 0f)
            npcs.add(n)
        }
        scriptStart()
    }

    fun resize(w: Float, h: Float, density: Float, il: Float, it: Float, ir: Float, ib: Float) {
        cam.sw = w; cam.sh = h
        cam.ppm0 = max(w / level.w, h / level.h) * BASE_ZOOM
        cam.fovH = 2f * kotlin.math.atan((w / cam.ppm0) / (2f * level.dist))
        cam.ppm = cam.ppm0 * cam.mag
        cam.viewW = w / cam.ppm; cam.viewH = h / cam.ppm
        controls.lefty = settings.lefty
        controls.layout(w, h, density, il, it, ir, ib)
        controls.extract.visible = extractReady
    }

    // =====================================================================================  frame
    fun update(rdtIn: Float) {
        val rdt = clamp(rdtIn, 0f, 0.05f)
        if (phase == Phase.DONE) return
        real += rdt
        muzzleT += rdt
        handleControls(rdt)
        val tsTarget = when {
            kc.active && kc.stage == 0 -> kc.flightScale
            kc.active -> 0.14f
            weapon.holding && phase == Phase.PLAY -> 0.6f
            else -> 1f
        }
        timeScale = damp(timeScale, tsTarget, 14f, rdt)
        val dt = rdt * timeScale
        time += dt
        if (phase == Phase.PLAY && !kc.active && pendingEnd == 0) timeLeft -= dt
        updateWeather(dt, rdt)
        weapon.update(dt, rdt, cam.scoped, (wantBreath || botBreath) && phase == Phase.PLAY, lookVx, lookVy)
        weaponEvents(rdt)
        updateKillCam(rdt)
        updateCam(rdt)
        if (botFire) { botFire = false; tryFire() }
        updateShot(dt)
        updateProps(dt)
        for (i in 0 until npcs.size) updateNpc(npcs[i], dt)
        perception(dt)
        scriptUpdate(dt, rdt)
        updateClue(rdt)
        parts.update(dt, wind)
        updateCaptions(rdt)
        updateAlert()
        checkEnd(rdt)
        if ((frame and 3) == 0) { Ballistics.solve(rifle, level.dist, wind, tmp); hintX = tmp[0]; hintY = tmp[1] }
        val sec = max(0f, timeLeft).toInt()
        if (sec != hudSec) { hudSec = sec; hudTime = (sec / 60).toString() + ":" + (if (sec % 60 < 10) "0" else "") + (sec % 60).toString() }
        fx.loop(Snd.LOOP_HEART, if (weapon.holding) 0.9f else 0f)
        fx.loop(Snd.LOOP_AMBIENT, if (atmos.weather == Weather.CLEAR) 0.12f else if (weapon.holding) 0.12f else 0.4f)
        frame++
    }

    private fun handleControls(rdt: Float) {
        val c = controls
        touch.tick(rdt)
        val dxDp = touch.takeX(); val dyDp = touch.takeY()
        val yaw = gyro.takeYaw(); val pitch = gyro.takePitch()
        if (c.pauseTap && phase == Phase.PLAY) pauseRequested = true
        lookVx = 0f; lookVy = 0f
        if (kc.active) {
            if (c.anyDown && kc.t > 0.3f) endKillCam()
            c.clearFrame(); return
        }
        if (phase != Phase.PLAY) { c.clearFrame(); return }
        val last = rifle.mags.size - 1
        if (c.zoomSteps != 0) {
            val ni = clampI(magIdx + c.zoomSteps, 0, last)
            if (ni != magIdx) { fx.sound(Snd.CLICK, 0.5f, 1.25f); fx.haptic(Hap.TICK, 0.7f) }
            magIdx = ni; cam.magTarget = rifle.mags[magIdx]
        }
        if (c.pinch != 1f) {
            cam.magTarget = clamp(cam.magTarget * c.pinch, rifle.mags[0], rifle.mags[last])
            var best = 0
            for (i in 0..last) if (abs(rifle.mags[i] - cam.magTarget) < abs(rifle.mags[best] - cam.magTarget)) best = i
            if (best != magIdx) fx.haptic(Hap.TICK, 0.5f)
            magIdx = best
        }
        val mpd = Optics.metersPerDp(level.dist, cam.fovH, cam.mag, cam.sw / c.density) * settings.sens
        var mx = dxDp * mpd; var my = dyDp * mpd
        if (settings.gyro) {
            val g = level.dist / cam.mag * settings.gyroSens
            mx -= yaw * g * (if (settings.gyroInvX) -1f else 1f)
            my -= pitch * g * (if (settings.gyroInvY) -1f else 1f)
        }
        cam.aimX = clamp(cam.aimX + mx, 0.5f, level.w - 0.5f)
        cam.aimY = clamp(cam.aimY + my, 0.5f, level.h - 0.5f)
        val mradPerM = 1000f / level.dist
        val inv = 1f / max(rdt, 1e-3f)
        lookVx = mx * mradPerM * inv; lookVy = my * mradPerM * inv
        if (c.reloadTap) startReload(true)
        if (c.extractTap && extractReady && pendingEnd != 0) endDelay = 0f
        if (c.fireShot) tryFire()
        wantBreath = c.breathHeld
        c.clearFrame()
    }

    private fun updateWeather(dt: Float, rdt: Float) {
        gustT -= dt
        if (gustT <= 0f) {
            gustT = rng.range(15f, 22f); gustPhase = 0f
            if (atmos.lightning) lightning()
        }
        gustPhase += dt
        gust = when {
            gustPhase < 1.2f -> smooth(gustPhase / 1.2f)
            gustPhase < 4.4f -> 1f
            gustPhase < 6f -> 1f - smooth((gustPhase - 4.4f) / 1.6f)
            else -> 0f
        }
        wind = windDir * (windBase * (0.82f + 0.36f * Noise.n1(time * 0.21f, 91)) + gustAmp * gust)
        if (atmos.lightning && (arcade || act == 1)) {
            flashT -= dt
            if (flashT <= 0f) { flashT = if (arcade) rng.range(2.6f, 6f) else rng.range(6f, 13f); lightning() }
        }
        if (flash2 > 0f) { flash2 -= rdt; if (flash2 <= 0f) flash = max(flash, 0.75f) }
        flash = max(0f, flash - rdt * 2.6f)
        if (thunderT > 0f) { thunderT -= rdt; if (thunderT <= 0f) fx.sound(Snd.THUNDER, 0.9f, rng.range(0.85f, 1.1f)) }
    }

    private fun lightning() {
        flash = 1f; flash2 = 0.16f; flashSeed = rng.int(100000)
        thunderT = rng.range(0.35f, 1.3f)
    }

    private fun weaponEvents(rdt: Float) {
        val bp = weapon.boltPhase
        if (prevBolt < 0.22f && bp >= 0.22f) {
            fx.sound(Snd.BOLT_OPEN, 0.8f, 1f); fx.haptic(Hap.BOLT, 1f); fx.sound(Snd.CASING, 0.5f, rng.range(0.9f, 1.15f))
        }
        if (prevBolt < 0.68f && bp >= 0.68f) fx.sound(Snd.BOLT_CLOSE, 0.8f, 1f)
        prevBolt = bp
        if (reloadT > 0f) {
            reloadT -= rdt
            if (reloadT <= 0f) {
                val n = min(magCap - ammo, reserve)
                ammo += n; reserve -= n
                fx.sound(Snd.BOLT_CLOSE, 0.9f, 0.92f); fx.haptic(Hap.BOLT, 0.8f)
            }
        } else if (ammo == 0 && reserve > 0 && weapon.boltT <= 0f && phase == Phase.PLAY) startReload(false)
    }

    private fun startReload(manual: Boolean) {
        if (reloadT > 0f || ammo >= magCap || reserve <= 0 || weapon.boltT > 0f) {
            if (manual) fx.haptic(Hap.DENY, 0.5f)
            return
        }
        reloadT = rifle.reloadTime
        fx.sound(Snd.RELOAD, 0.8f, 1f)
    }

    private fun updateCam(rdt: Float) {
        val zt = cam.magTarget * (1f + 0.28f * kc.k)
        cam.mag = exp(damp(ln(cam.mag), ln(zt), 3.2f / rifle.adsTime, rdt))
        cam.scoped = damp(cam.scoped, if (cam.magTarget > 1.3f) 1f else 0f, 9f, rdt)
        cam.ppm = cam.ppm0 * cam.mag * (1f + 0.018f * weapon.kick)
        cam.viewW = cam.sw / cam.ppm; cam.viewH = cam.sh / cam.ppm
        val m = level.dist / 1000f
        cam.boreX = cam.aimX + (weapon.swayX + weapon.recoilX) * m
        cam.boreY = cam.aimY + (weapon.swayY - weapon.recoilY + weapon.boltDip) * m
        var cx = cam.boreX; var cy = cam.boreY
        if (kc.k > 0.001f) {
            val s = smooth(kc.k)
            cx = lerp(cx, kc.fx + kc.ox, s); cy = lerp(cy, kc.fy + kc.oy, s)
        }
        if (shake > 0f) {
            cx += (Noise.n1(real * 37f, 5) - 0.5f) * shake * 0.35f
            cy += (Noise.n1(real * 41f, 6) - 0.5f) * shake * 0.35f
            shake = max(0f, shake - rdt * 2.4f)
        }
        val hw = cam.viewW * 0.5f; val hh = cam.viewH * 0.5f
        cx = if (cam.viewW >= level.w) level.w * 0.5f else clamp(cx, hw, level.w - hw)
        cy = if (cam.viewH >= level.h) level.h * 0.5f else clamp(cy, hh, level.h - hh)
        val inv = 1f / max(rdt, 1e-3f)
        cam.velX = damp(cam.velX, (cx - cam.cx) * cam.ppm * inv, 16f, rdt)
        cam.velY = damp(cam.velY, (cy - cam.cy) * cam.ppm * inv, 16f, rdt)
        cam.cx = cx; cam.cy = cy
        cam.roll = kc.roll * smooth(kc.k)
    }

    // =====================================================================================  shooting
    /** Test and autoplay entry point: fire on the next update. */
    fun requestFire() { botFire = true }

    private fun tryFire() {
        if (phase != Phase.PLAY || kc.active || pendingEnd == 2) return
        if (reloadT > 0f || weapon.boltT > 0f) { fx.haptic(Hap.DENY, 0.4f); return }
        if (ammo <= 0) { fx.sound(Snd.CLICK, 0.7f, 0.8f); fx.haptic(Hap.DENY, 0.6f); startReload(false); return }
        ammo--
        tally.shots++
        lastShotT = real
        Ballistics.solve(rifle, level.dist, wind, tmp)
        shot.active = true; shot.t = 0f; shot.tof = tmp[2]
        shot.sx = cam.boreX; shot.sy = cam.boreY
        shot.ix = cam.boreX + tmp[0]; shot.iy = cam.boreY + tmp[1]
        weapon.fire(rng)
        prevBolt = 0f
        muzzleT = 0f
        fx.sound(if (rifle.loudness > 1.2f) Snd.SHOT_LOUD else Snd.SHOT, 1f, if (rifle.loudness < 0.6f) 0.8f else 1f)
        fx.haptic(Hap.TRIGGER, 1f)
        fx.haptic(Hap.RECOIL, clamp01(rifle.recoilPitch / 7f))
        if (act == 4 && !tally.sniperDown) exposure += 0.17f
        decideKillCam()
    }

    private fun updateShot(dt: Float) {
        if (!shot.active) return
        shot.t += dt
        if (shot.t >= shot.tof) { shot.active = false; impact(shot.ix, shot.iy) }
    }

    private fun leaningOn(n: Npc, rail: Prop): Boolean =
        n.alive && n.transit <= 0f && n.pose == Pose.LEAN && n.floor == rail.floor && n.x >= rail.x0 - 0.2f && n.x <= rail.x1 + 0.2f

    private fun inHazard(n: Npc, h: Prop): Boolean =
        n.alive && n.transit <= 0f && n.ai != Ai.GONE && n.floor == h.floor && n.x >= h.x0 && n.x <= h.x1

    private fun underLoad(n: Npc, p: Prop): Boolean =
        n.alive && n.transit <= 0f && n.ai != Ai.GONE && n.floor == p.floor && n.x >= p.x0 - 0.15f && n.x <= p.x1 + 0.15f

    private fun primary(n: Npc): Boolean = n.def.role == Role.TARGET || n.def.role == Role.CIVILIAN || n.def.role == Role.HANDLER

    private fun decideKillCam() {
        if (settings.killcam == 0) return
        val ix = shot.ix; val iy = shot.iy
        var sig = false; var kill = false
        for (pI in level.props.indices) { val p = level.props[pI]
            when (p.kind) {
                PK.GLASS_RAIL -> if (p.state == 0 && p.contains(ix, iy)) for (nI in npcs.indices) { val n = npcs[nI]; if (leaningOn(n, p)) { if (primary(n)) sig = true else kill = true } }
                PK.FUSE_BOX, PK.STEAM_VALVE -> if (p.cooldown <= 0f && p.contains(ix, iy, 0.05f)) {
                    val h = level.props[p.link]
                    for (nI in npcs.indices) { val n = npcs[nI]; if (inHazard(n, h)) { if (primary(n)) sig = true else kill = true } }
                }
                PK.LOAD -> if (p.state == 0 && p.anchorHit(ix, iy, 0.1f)) for (nI in npcs.indices) { val n = npcs[nI]; if (underLoad(n, p)) { if (primary(n)) sig = true else kill = true } }
                PK.MAST -> if (p.state == 0 && p.anchorHit(ix, iy, 0.12f) && gust >= GUST_SNAP) sig = true
                else -> {}
            }
        }
        if (!sig && !kill) {
            for (nI in npcs.indices) { val n = npcs[nI]
                if (!n.alive || n.transit > 0f || n.ai == Ai.GONE || level.floors[n.floor].interior) continue
                val lead = n.speed * n.facing * shot.tof
                if (PoseLib.hitPart(n.j, ix - lead, iy) >= 2) {
                    if (n.def.role == Role.CIVILIAN) sig = true
                    else if (n.def.role != Role.TARGET || arcade) kill = true
                }
            }
        }
        val since = real - kc.last
        val go = sig || (kill && (settings.killcam == 2 || (since > 16f && rng.chance(if (arcade) 0.2f else 0.35f))))
        if (!go) return
        kc.active = true; kc.stage = 0; kc.t = 0f; kc.sig = sig
        kc.fx = ix; kc.fy = iy
        kc.preset = (kc.lastPreset + 1 + rng.int(2)) % 3      // never the same angle twice running
        when (kc.preset) {
            0 -> { kc.ox = 0f; kc.oy = -0.5f; kc.roll = 0f }
            1 -> { kc.ox = -1.5f; kc.oy = -0.3f; kc.roll = -2.2f }
            else -> { kc.ox = 1.5f; kc.oy = -0.3f; kc.roll = 2.2f }
        }
        kc.flightScale = clamp(shot.tof / 1.0f, 0.12f, 0.6f)
    }

    private fun updateKillCam(rdt: Float) {
        kc.k = damp(kc.k, if (kc.active) 1f else 0f, if (kc.active) 7f else 5f, rdt)
        if (!kc.active) return
        kc.t += rdt
        if (kc.stage == 0 && !shot.active) { kc.stage = 1; kc.hold = if (kc.sig) 2.6f else 1.4f }
        if (kc.stage == 1) { kc.hold -= rdt; if (kc.hold <= 0f) endKillCam() }
        if (kc.t > 9f) endKillCam()
    }

    private fun endKillCam() {
        kc.active = false; kc.last = real; kc.lastPreset = kc.preset
    }

    private fun npcAt(px: Float, py: Float, interior: Boolean): Npc? {
        for (nI in npcs.indices) { val n = npcs[nI]
            if (!n.alive || n.transit > 0f || n.ai == Ai.GONE) continue
            if (level.floors[n.floor].interior != interior) continue
            val part = PoseLib.hitPart(n.j, px, py)
            if (part > 0) { hitPart = part; return n }
        }
        return null
    }

    fun npcVisible(n: Npc): Boolean {
        if (n.transit > 0f || n.ai == Ai.GONE) return false
        if (!level.floors[n.floor].interior) return true
        for (qI in level.panes.indices) { val q = level.panes[qI]; if (!q.mirrored && n.x >= q.x0 && n.x <= q.x1 && q.y0 < n.y - 0.3f && q.y1 > n.y - 1.7f) return true }
        return false
    }

    /** Resolves a round arriving at the facade: nearest layer first, exactly one thing stops it. */
    private fun impact(px: Float, py: Float) {
        lastImpactX = px; lastImpactY = py; lastImpactT = real
        for (pI in level.props.indices) { val p = level.props[pI]; if (p.front && hitProp(p, px, py)) return }
        for (sI in level.solids.indices) { val s = level.solids[sI]; if (s.kind == SolidKind.FRONT && s.contains(px, py)) { surfaceHit(px, py, s.mat, true); return } }
        val n = npcAt(px, py, false)
        if (n != null) { fleshHit(n, hitPart, px, py); return }
        for (pI in level.props.indices) { val p = level.props[pI]; if (!p.front && hitProp(p, px, py)) return }
        for (sI in level.solids.indices) { val s = level.solids[sI]; if ((s.kind == SolidKind.SLAB || s.kind == SolidKind.ROOF) && s.contains(px, py)) { surfaceHit(px, py, s.mat, false); return } }
        var pane: Pane? = null
        for (qI in level.panes.indices) { val q = level.panes[qI]; if (q.contains(px, py)) { pane = q; break } }
        var wall: Solid? = null
        for (sI in level.solids.indices) { val s = level.solids[sI]; if (s.kind == SolidKind.WALL && s.contains(px, py)) { wall = s; break } }
        var through = false
        if (pane != null) {
            if (!pane.broken) { breakPane(pane, px, py); through = rifle.pierce } else through = true
        } else if (wall != null) {
            if (wall.thin && rifle.pierce) { surfaceHit(px, py, wall.mat, false); through = true }
            else { surfaceHit(px, py, wall.mat, false); return }
        }
        if (through) {
            val m = npcAt(px, py, true)
            if (m != null) { fleshHit(m, hitPart, px, py); return }
            dust(px, py, rgb(120, 110, 100), 3)
            return
        }
        if (pane != null) return
        for (sI in level.solids.indices) { val s = level.solids[sI]; if (s.kind == SolidKind.TERRAIN && s.contains(px, py)) { surfaceHit(px, py, s.mat, false); return } }
        for (zI in level.zones.indices) { val z = level.zones[zI]; if (z.kind <= ZoneKind.SEA && z.contains(px, py)) { splash(px, z.y0, 0.6f); return } }
    }

    /** Returns true if the prop stopped the round. */
    private fun hitProp(p: Prop, px: Float, py: Float): Boolean {
        when (p.kind) {
            PK.GLASS_RAIL -> if (p.state == 0 && p.contains(px, py)) { breakRail(p, px, py); return false }
            PK.FUSE_BOX, PK.STEAM_VALVE -> if (p.contains(px, py, 0.05f)) { triggerSwitch(p); return true }
            PK.LOAD -> {
                if (p.state == 0 && p.anchorHit(px, py, 0.1f)) { dropLoad(p, px, py); return true }
                if (p.contains(px, py)) { surfaceHit(px, py, if (p.variant == 1) Mat.ICE else if (p.variant == 0) Mat.ROCK else Mat.METAL, true); return true }
            }
            PK.MAST -> {
                if (p.state == 0 && p.anchorHit(px, py, 0.12f)) { hitMast(p, px, py); return true }
                if (p.state == 0 && p.contains(px, py, 0.05f)) { surfaceHit(px, py, Mat.METAL, false); return true }
            }
            PK.DOME -> if (p.state == 0) {
                val dx = px - p.cx; val dy = py - p.y1
                val r = p.w * 0.5f
                if (dy <= 0f && dx * dx + dy * dy <= r * r) {
                    decals.add(2, px, py, 0.5f, rng.range(0f, 6.28f), false)
                    sparks(px, py, 5, rgb(220, 235, 255))
                    fx.sound(Snd.IMPACT_METAL, 0.8f, 1.3f)
                    if (!saidHold) { saidHold = true; say("", "[Mirrored and armoured. A rifle will not open that dome.]") }
                    return true
                }
            }
            PK.CAR, PK.GENERATOR -> if (p.contains(px, py)) {
                surfaceHit(px, py, Mat.METAL, p.front, false)
                if (p.state == 0) {
                    p.state = 1; p.timer = if (p.kind == PK.CAR) 26f else 34f; p.pulse = 0f
                }
                return true
            }
            PK.HORN -> if (p.contains(px, py, 0.1f)) { hornHit(p); return true }
            PK.LAMP -> if (p.state == 0 && p.contains(px, py, 0.08f) && p.variant == 0) {
                p.state = 1
                shards(px, py, 8, 0.9f)
                fx.sound(Snd.GLASS, 0.5f, 1.4f)
                noise(px, py, 7f * rifle.loudness, NoiseKind.BULLET)
                return true
            }
            PK.CRATE, PK.TABLE, PK.BOLLARD -> if ((p.solid || p.front) && p.contains(px, py)) { surfaceHit(px, py, Mat.WOOD, p.front); return true }
            else -> {}
        }
        return false
    }

    private fun matColor(m: Mat): Int = when (m) {
        Mat.STUCCO -> rgb(226, 214, 192)
        Mat.CONCRETE -> rgb(176, 174, 170)
        Mat.ROCK -> rgb(150, 132, 112)
        Mat.GRASS, Mat.DIRT -> rgb(120, 104, 76)
        Mat.WOOD -> rgb(150, 112, 78)
        Mat.MARBLE -> rgb(232, 228, 220)
        Mat.SNOW, Mat.ICE -> rgb(240, 246, 252)
        Mat.ROOF -> rgb(196, 116, 84)
        else -> rgb(170, 170, 176)
    }

    private fun surfaceHit(px: Float, py: Float, mat: Mat, front: Boolean, loud: Boolean = true) {
        val metal = mat == Mat.METAL || mat == Mat.CORRUGATED
        decals.add(if (metal) 1 else 0, px, py, if (metal) 0.3f else 0.36f, rng.range(0f, 6.28f), front)
        val c = matColor(mat)
        dust(px, py, c, if (metal) 2 else 6)
        if (metal) sparks(px, py, 9, rgb(255, 214, 150))
        else for (i in 0 until 7) parts.spawn(PKind.CHIP, px, py, rng.sym(2.6f), rng.range(-3.6f, -0.6f), rng.range(0.5f, 1.1f), rng.range(0.03f, 0.07f), shade(c, 0.8f), 0f, rng.sym(14f))
        fx.sound(if (metal) Snd.IMPACT_METAL else Snd.IMPACT, 0.7f, rng.range(0.9f, 1.15f))
        if (loud) noise(px, py, (if (metal) 11f else 7.5f) * rifle.loudness, NoiseKind.BULLET)
    }

    private fun dust(px: Float, py: Float, c: Int, n: Int) {
        for (i in 0 until n) parts.spawn(PKind.DUST, px + rng.sym(0.12f), py + rng.sym(0.12f), rng.sym(0.9f), rng.range(-1.1f, 0.1f), rng.range(0.9f, 1.9f), rng.range(0.18f, 0.34f), withA(c, 0.5f), rng.range(0.25f, 0.6f))
    }

    private fun sparks(px: Float, py: Float, n: Int, c: Int) {
        for (i in 0 until n) parts.spawn(PKind.SPARK, px, py, rng.sym(4.5f), rng.range(-4.5f, 0.5f), rng.range(0.18f, 0.5f), rng.range(0.03f, 0.06f), c)
    }

    private fun shards(px: Float, py: Float, n: Int, spread: Float) {
        for (i in 0 until n) parts.spawn(
            PKind.SHARD, px + rng.sym(spread), py + rng.sym(0.4f), rng.sym(2.4f), rng.range(-2.8f, 0.6f),
            rng.range(0.9f, 1.7f), rng.range(0.05f, 0.13f), rgb(206, 236, 246), 0f, rng.sym(16f)
        )
    }

    private fun splash(x: Float, y: Float, power: Float) {
        for (i in 0 until (16 * power).toInt() + 4) parts.spawn(PKind.DROP, x + rng.sym(0.4f), y, rng.sym(2.6f * power), rng.range(-5.2f, -1.2f) * power, rng.range(0.5f, 1.1f), rng.range(0.04f, 0.08f), rgb(214, 240, 250))
        parts.spawn(PKind.RING, x, y + 0.05f, 0f, 0f, 1.6f, 0.3f, rgb(230, 248, 255), 2.2f * power)
        parts.spawn(PKind.RING, x, y + 0.05f, 0f, 0f, 2.2f, 0.1f, rgb(230, 248, 255), 1.4f * power)
        fx.sound(Snd.SPLASH, clamp01(0.5f + power * 0.5f), 1f)
    }

    private fun breakPane(q: Pane, px: Float, py: Float) {
        q.broken = true; q.hitX = px; q.hitY = py
        shards(px, py, 26, 1.6f)
        fx.sound(Snd.GLASS, 0.9f, 1f)
        noise(px, py, 12f * rifle.loudness, NoiseKind.BULLET)
    }

    private fun breakRail(p: Prop, px: Float, py: Float) {
        p.state = 1
        val n = (p.w * 5f).toInt()
        for (i in 0 until n) {
            val sx = p.x0 + p.w * (i + rng.f()) / n
            parts.spawn(PKind.SHARD, sx, rng.range(p.y0, p.y1), rng.sym(1.2f) + (sx - px) * 0.25f, rng.range(-1.6f, 0.8f), rng.range(1.1f, 2.1f), rng.range(0.05f, 0.14f), rgb(206, 236, 246), 0f, rng.sym(15f))
        }
        fx.sound(Snd.GLASS, 1f, 1f)
        fx.haptic(Hap.CONFIRM, 0.6f)
        for (mI in npcs.indices) { val m = npcs[mI]; if (leaningOn(m, p)) kill(m, Cause.FALL, 0f, 0f) }
        noise(px, py, 11f * rifle.loudness, NoiseKind.ACCIDENT)
    }

    private fun triggerSwitch(p: Prop) {
        val h = level.props[p.link]
        sparks(p.cx, p.cy, 10, rgb(255, 230, 150))
        if (p.cooldown > 0f) { fx.sound(Snd.IMPACT_METAL, 0.6f, 1.1f); return }
        p.cooldown = 24f; p.state = 1
        if (h.variant == Haz.ELECTRIC) { h.timer = 5f; fx.sound(Snd.ZAP, 1f, 1f) } else { h.timer = 3.2f; fx.sound(Snd.STEAM, 1f, 1f) }
        decals.add(1, p.cx, p.cy, 0.28f, rng.range(0f, 6.28f), false)
        noise(p.cx, p.cy, 8f * rifle.loudness, NoiseKind.ACCIDENT)
    }

    private fun dropLoad(p: Prop, px: Float, py: Float) {
        p.state = 1; p.vy = 0f
        if (p.variant == 1) { dust(px, py, rgb(240, 246, 252), 10); fx.sound(Snd.IMPACT, 0.8f, 0.8f) }
        else { sparks(px, py, 8, rgb(255, 220, 160)); fx.sound(Snd.IMPACT_METAL, 0.9f, 0.9f) }
    }

    private fun loadFall(p: Prop, dt: Float) {
        p.vy += GRAVITY * dt
        val dy = p.vy * dt
        p.y0 += dy; p.y1 += dy
        if (p.y1 < p.landY) return
        val hgt = p.y1 - p.y0
        p.y1 = p.landY; p.y0 = p.landY - (if (p.variant == 1 || p.variant == 0) hgt * 0.6f else hgt)
        p.state = 2
        shake = 1f
        fx.sound(Snd.CRASH, 1f, if (p.variant == 2) 0.8f else 1f)
        fx.haptic(Hap.RECOIL, 1f)
        val c = if (p.variant == 1) rgb(240, 246, 252) else rgb(170, 160, 150)
        for (i in 0 until 22) parts.spawn(PKind.DUST, rng.range(p.x0, p.x1), p.landY - rng.f() * 0.5f, rng.sym(2.4f), rng.range(-1.8f, -0.2f), rng.range(1.2f, 2.6f), rng.range(0.3f, 0.6f), withA(c, 0.55f), rng.range(0.4f, 0.9f))
        for (i in 0 until 16) parts.spawn(PKind.CHIP, rng.range(p.x0, p.x1), p.landY - 0.2f, rng.sym(4f), rng.range(-5f, -1f), rng.range(0.7f, 1.4f), rng.range(0.05f, 0.12f), shade(c, 0.8f), 0f, rng.sym(12f))
        if (p.variant == 3) sparks(p.cx, p.landY - 0.4f, 22, rgb(255, 120, 200))
        for (nI in npcs.indices) { val n = npcs[nI]; if (underLoad(n, p)) {
            kill(n, Cause.CRUSH, 0f, 0f)
            if (p.variant == 1 || p.variant == 2) { n.bodyHidden = true; if (n.def.role == Role.TARGET) tally.targetHidden = true }
        } }
        noise(p.cx, p.landY, 18f, NoiseKind.ACCIDENT)
    }

    private fun hazardTick(h: Prop, dt: Float) {
        val fy = level.floors[h.floor].y
        if (h.variant == Haz.ELECTRIC) {
            if (rng.chance(dt * 46f)) {
                val x = rng.range(h.x0, h.x1)
                parts.spawn(PKind.SPARK, x, fy - 0.04f, rng.sym(2.2f), rng.range(-3.2f, -0.6f), rng.range(0.14f, 0.36f), rng.range(0.03f, 0.06f), rgb(170, 220, 255))
            }
            for (nI in npcs.indices) { val n = npcs[nI]; if (inHazard(n, h) && n.convulse <= 0f && !level.floors[n.floor].interior) n.convulse = 0.8f }
        } else {
            val dir = if (h.cx < h.ax0) -1f else 1f
            if (rng.chance(dt * 70f)) parts.spawn(PKind.STEAM, h.ax0, h.ay0, -dir * rng.range(2.5f, 6.5f) + rng.sym(1f), rng.range(0.4f, 2.6f), rng.range(0.8f, 1.6f), rng.range(0.3f, 0.5f), withA(rgb(244, 246, 250), 0.6f), rng.range(0.9f, 1.8f))
            for (nI in npcs.indices) { val n = npcs[nI]; if (inHazard(n, h)) kill(n, Cause.STEAM, -dir * 3.4f, -2.2f) }
        }
    }

    private fun hornHit(p: Prop) {
        fx.sound(Snd.HORN, 1f, 1f)
        p.timer = 1.3f
        p.hits = if (p.hitTimer > 0f) p.hits + 1 else 1
        p.hitTimer = 14f
        for (i in 0 until 8) parts.spawn(PKind.STEAM, p.cx, p.y0, rng.sym(0.8f), rng.range(-2.6f, -0.8f), rng.range(0.8f, 1.5f), rng.range(0.3f, 0.5f), withA(rgb(240, 240, 246), 0.5f), rng.range(0.6f, 1.2f))
        if (p.hits < 3) {
            addFeed("Horn " + p.hits + " of 3", 0)
            return
        }
        p.hits = 0; p.hitTimer = 0f
        addFeed("Quay muster signal", 0)
        say("", "[Three blasts. The quay musters under the gantry.]")
        var slot = 0
        for (nI in npcs.indices) { val n = npcs[nI]
            if (!n.alive || n.def.static || n.transit > 0f) continue
            if (n.def.role != Role.GUARD && n.def.role != Role.TARGET) continue
            if (n.ai != Ai.PATROL && n.ai != Ai.DISTRACTED && n.ai != Ai.SUSPICIOUS && n.ai != Ai.INVESTIGATING) continue
            if (!level.reachable(n.floor, level.musterFloor)) continue
            n.ai = Ai.MUSTER; n.atStop = false; n.front = false
            n.goalFloor = level.musterFloor
            n.goalX = if (n.def.role == Role.TARGET) level.musterX else level.musterX + MUSTER_SLOTS[slot++ % MUSTER_SLOTS.size]
        }
    }

    private fun hitMast(p: Prop, px: Float, py: Float) {
        sparks(px, py, 12, rgb(255, 226, 170))
        fx.sound(Snd.IMPACT_METAL, 1f, 0.8f)
        if (gust < GUST_SNAP) {
            decals.add(1, px, py, 0.3f, 0f, false)
            if (!saidHold) { saidHold = true; say("", "[The mast holds. It needs a gust behind it.]") }
            return
        }
        p.state = 1; p.vy = 0.25f; p.angle = 0.02f
        addFeed("Mast clamp sheared in the gust", 0)
    }

    private fun mastFall(p: Prop, dt: Float) {
        p.vy += (1.4f + p.angle * 3f) * dt
        p.angle += p.vy * dt
        val dome = level.props[p.link]
        if (dome.state == 0 && p.angle >= 0.74f) {
            dome.state = 1; dome.timer = 0f
            shake = 1.4f
            fx.sound(Snd.CRASH, 1f, 0.7f); fx.sound(Snd.GLASS, 1f, 0.7f); fx.haptic(Hap.RECOIL, 1f)
            for (i in 0 until 90) {
                val a = rng.range(3.3f, 6.1f)
                val r = dome.w * 0.5f * rng.range(0.5f, 1f)
                parts.spawn(PKind.SHARD, dome.cx + kotlin.math.cos(a) * r, dome.y1 + kotlin.math.sin(a) * r, rng.sym(4f), rng.range(-3f, 2f), rng.range(1.2f, 2.6f), rng.range(0.08f, 0.22f), rgb(206, 232, 246), 0f, rng.sym(12f))
            }
            for (i in 0 until 24) parts.spawn(PKind.DUST, rng.range(dome.x0, dome.x1), dome.y1 - rng.f() * 4f, rng.sym(2f), rng.range(-1f, 0.5f), rng.range(1.6f, 3f), rng.range(0.5f, 1f), withA(rgb(190, 196, 204), 0.5f), rng.range(0.5f, 1f))
            for (nI in npcs.indices) { val n = npcs[nI]; if (n.alive && (n.floor == dome.floor || (n.floor == level.nearestFloor(dome.cx, dome.y1, -1) && n.x > dome.x0 && n.x < dome.x1 && !level.floors[n.floor].interior))) kill(n, Cause.COLLAPSE, 0f, 0f) }
            noise(dome.cx, dome.y1, 26f, NoiseKind.ACCIDENT)
        }
        if (p.angle >= 1.25f) { p.angle = 1.25f; p.state = 2 }
    }

    private fun updateProps(dt: Float) {
        for (pI in level.props.indices) { val p = level.props[pI]
            when (p.kind) {
                PK.FUSE_BOX, PK.STEAM_VALVE -> if (p.cooldown > 0f) { p.cooldown -= dt; if (p.cooldown <= 0f) p.state = 0 }
                PK.HAZARD -> if (p.timer > 0f) { p.timer -= dt; hazardTick(p, dt) }
                PK.LOAD -> if (p.state == 1) loadFall(p, dt)
                PK.CAR, PK.GENERATOR -> if (p.state == 1) {
                    p.timer -= dt; p.pulse -= dt
                    if (p.pulse <= 0f) { p.pulse = 2f; lurePulse(p) }
                    if (p.kind == PK.GENERATOR && rng.chance(dt * 9f)) parts.spawn(PKind.SMOKE, p.cx + rng.sym(0.4f), p.y0, rng.sym(0.3f), -0.8f, rng.range(1.6f, 2.8f), 0.3f, withA(rgb(60, 60, 64), 0.55f), 0.5f)
                    if (p.timer <= 0f) p.state = 0
                }
                PK.HORN -> {
                    if (p.hitTimer > 0f) { p.hitTimer -= dt; if (p.hitTimer <= 0f) p.hits = 0 }
                    if (p.timer > 0f) p.timer -= dt
                }
                PK.MAST -> if (p.state == 1) mastFall(p, dt)
                PK.DOME -> if (p.state == 1) { p.timer += dt; if (p.timer > 1.4f) p.state = 2 }
                PK.BRAZIER -> if (rng.chance(dt * 5f)) parts.spawn(PKind.EMBER, p.cx + rng.sym(0.2f), p.y0 + 0.1f, rng.sym(0.2f), rng.range(-1.2f, -0.5f), rng.range(0.8f, 1.6f), rng.range(0.025f, 0.05f), rgb(255, 170, 70))
                PK.CHIMNEY -> if (rng.chance(dt * 6f)) parts.spawn(PKind.SMOKE, p.cx, p.y0, rng.sym(0.15f), -0.9f, rng.range(2.4f, 4f), 0.35f, withA(rgb(214, 216, 222), 0.4f), 0.45f)
                else -> {}
            }
        }
    }

    /** One alarm pulse: draws the nearest free guard to the lure, one guard per lure at a time. */
    private fun lurePulse(p: Prop) {
        if (p.kind == PK.CAR) fx.sound(Snd.ALARM, 0.8f, 1f)
        for (nI in npcs.indices) { val n = npcs[nI]; if (n.alive && n.ai == Ai.DISTRACTED && n.lureProp == p.id) return }
        var best: Npc? = null; var bestD = 46f
        for (nI in npcs.indices) { val n = npcs[nI]
            if (!n.alive || n.def.role != Role.GUARD || n.ai != Ai.PATROL || n.def.escort >= 0 || n.transit > 0f) continue
            if (!level.reachable(n.floor, p.floor)) continue
            val d = abs(n.x - p.lureX) + abs(n.y - level.floors[p.floor].y) * 2f
            if (d < bestD) { bestD = d; best = n }
        }
        if (best != null) distract(best, p)
    }

    private fun distract(n: Npc, p: Prop) {
        n.ai = Ai.DISTRACTED; n.lureProp = p.id; n.atStop = false; n.front = false
        n.goalFloor = p.floor; n.goalX = p.lureX
    }

    // =====================================================================================  people
    private fun setPose(n: Npc, pose: Pose) { if (n.pose != pose) { n.pose = pose; n.poseT = 0f } }

    private fun resume(n: Npc) {
        n.ai = Ai.PATROL; n.atStop = false; n.front = false; n.lureProp = -1; n.investigateBody = -1
    }

    /** Moves toward (goalFloor, goalX) through portals. True once there, or if there is no way. */
    private fun walk(n: Npc, dt: Float, sp: Float, movePose: Pose): Boolean {
        val f = level.floors[n.floor]
        var tx = n.goalX
        var via = -1
        if (n.floor != n.goalFloor) {
            via = level.nextPortal(n.floor, n.goalFloor)
            if (via < 0) return true
            val p = level.portals[via]
            tx = if (p.fa == n.floor) p.xa else p.xb
        }
        tx = clamp(tx, f.x0, f.x1)
        val dx = tx - n.x
        if (abs(dx) < 0.06f) {
            if (via >= 0) { beginTransit(n, via); return false }
            return true
        }
        n.facing = if (dx > 0f) 1 else -1
        val step = min(abs(dx), sp * dt)
        n.x += n.facing * step
        n.speed = sp
        n.walkPhase += step * (if (sp > 3f) TAU / 2.6f else TAU / 1.5f)
        n.front = false
        setPose(n, movePose)
        return false
    }

    private fun beginTransit(n: Npc, via: Int) {
        val p = level.portals[via]
        val dest = if (p.fa == n.floor) p.fb else p.fa
        if (dest < 0 || n.ai == Ai.FLEE) { leave(n); return }
        n.transit = p.travel / n.def.speedMul
        n.transitPortal = via; n.transitTo = dest
    }

    private fun endTransit(n: Npc) {
        val p = level.portals[n.transitPortal]
        n.floor = n.transitTo
        n.x = if (p.fa == n.floor) p.xa else p.xb
        n.y = level.floors[n.floor].y
        n.transit = 0f
    }

    private fun leave(n: Npc) {
        val was = n.ai
        n.ai = Ai.GONE
        if (n.def.role == Role.TARGET) {
            if (tally.mercy) setEnd(true, Fail.NONE, 1.6f)
            else if (was == Ai.EVACUATING) setEnd(false, Fail.EVACUATED, 1.2f)
        }
    }

    private fun updateNpc(n: Npc, dt: Float) {
        if (n.ai == Ai.GONE) return
        if (!n.alive) { updateBody(n, dt); return }
        if (n.transit > 0f) {
            n.transit -= dt
            if (n.transit <= 0f) endTransit(n)
            return
        }
        n.poseT += dt
        if (n.flinch > 0f) n.flinch = max(0f, n.flinch - dt * 2.5f)
        n.speed = 0f
        if (n.convulse > 0f) {
            n.convulse -= dt
            setPose(n, Pose.CONVULSE)
            if (rng.chance(dt * 30f)) parts.spawn(PKind.SPARK, n.x + rng.sym(0.3f), n.y - rng.f() * 1.6f, rng.sym(2f), rng.range(-2f, 0.5f), 0.25f, 0.04f, rgb(170, 220, 255))
            if (n.convulse <= 0f) { kill(n, Cause.ELECTRIC, 0f, 0f); return }
            PoseLib.compute(n, time)
            return
        }
        when (n.ai) {
            Ai.PATROL -> patrol(n, dt)
            Ai.DISTRACTED -> {
                val p = level.props[n.lureProp]
                if (!n.atStop) {
                    n.goalFloor = p.floor; n.goalX = p.lureX
                    if (walk(n, dt, 1.9f, Pose.WALK)) { n.atStop = true; n.stopT = if (lureForced) 15f else 5f }
                } else {
                    setPose(n, Pose.KNEEL); n.facing = if (p.cx > n.x) 1 else -1
                    n.stopT -= dt
                    if (n.stopT <= 0f) { if (p.kind == PK.CAR) p.state = 0; resume(n) }
                }
            }
            Ai.SUSPICIOUS -> {
                setPose(n, Pose.LOOK); n.front = false
                n.susT -= dt
                if (n.susT <= 0f) {
                    if (n.def.role == Role.GUARD) { n.ai = Ai.INVESTIGATING; n.atStop = false }
                    else {
                        if (!n.softSus && n.def.route.size > 1) n.routeIdx = (n.routeIdx + 1) % n.def.route.size
                        resume(n)
                    }
                }
            }
            Ai.INVESTIGATING -> {
                if (!n.atStop) {
                    n.goalFloor = n.susFloor; n.goalX = n.susX
                    if (walk(n, dt, 2.1f, Pose.WALK)) { n.atStop = true; n.stopT = if (n.investigateBody >= 0) 5.5f else 3.5f }
                } else {
                    setPose(n, if (n.investigateBody >= 0) Pose.KNEEL else Pose.LOOK)
                    n.stopT -= dt
                    if (n.stopT <= 0f) {
                        if (n.investigateBody >= 0) npcs[n.investigateBody].bodyReported = true
                        resume(n)
                    }
                }
            }
            Ai.ALERTED -> {
                var tgt: Npc? = null
                for (mI in npcs.indices) { val m = npcs[mI]; if (m.alive && m.def.role == Role.TARGET && m.ai != Ai.GONE && m.transit <= 0f) { tgt = m; break } }
                if (tgt != null && level.reachable(n.floor, tgt.floor)) {
                    val tf = level.floors[tgt.floor]
                    n.goalFloor = tgt.floor; n.goalX = clamp(tgt.x - 1.6f * tgt.facing, tf.x0, tf.x1)
                    if (n.floor == n.goalFloor && abs(n.x - n.goalX) < 1.2f) setPose(n, Pose.AIM)
                    else if (walk(n, dt, 3.2f, Pose.AIM)) setPose(n, Pose.AIM)
                } else setPose(n, Pose.AIM)
            }
            Ai.EVACUATING -> {
                n.goalFloor = -1
                if (walk(n, dt, 4.3f * n.def.speedMul, Pose.RUN)) setPose(n, Pose.COWER)
            }
            Ai.MUSTER -> {
                if (!n.atStop) { if (walk(n, dt, 1.9f, Pose.WALK)) { n.atStop = true; n.stopT = 9f } }
                else {
                    setPose(n, if (n.def.role == Role.TARGET) Pose.LOOK else Pose.IDLE)
                    n.stopT -= dt
                    if (n.stopT <= 0f) { if (mercyStage == 1 && n.def.role == Role.TARGET) n.stopT = 1f else resume(n) }
                }
            }
            Ai.COMBAT -> {
                n.goalFloor = level.breachFloor; n.goalX = level.breachX
                n.burstT -= dt
                if (n.burstT <= 0f) { n.atStop = !n.atStop; n.burstT = if (n.atStop) rng.range(0.7f, 1.5f) else rng.range(2.2f, 4.2f) }
                if (n.atStop) setPose(n, Pose.AIM)
                else if (walk(n, dt, 3.3f + wave * 0.12f, Pose.RUN)) {
                    n.ai = Ai.GONE
                    breach++
                    addFeed("Evidence room breached " + breach + "/3", 0)
                    fx.sound(Snd.STING, 0.8f, 1f)
                    if (breach >= 3) setEnd(false, Fail.BREACHED, 1.2f)
                }
            }
            Ai.FLEE -> {
                var best = -1; var bd = 999f
                for (pI in level.portals.indices) { val p = level.portals[pI]
                    val px = if (p.fa == n.floor) p.xa else if (p.fb == n.floor) p.xb else continue
                    val d = abs(px - n.x)
                    if (d < bd) { bd = d; best = p.id }
                }
                if (best < 0) setPose(n, Pose.COWER)
                else {
                    val p = level.portals[best]
                    n.goalFloor = n.floor; n.goalX = if (p.fa == n.floor) p.xa else p.xb
                    if (walk(n, dt, 4f, Pose.RUN)) leave(n)
                }
            }
            else -> {}
        }
        PoseLib.compute(n, time)
    }

    private fun patrol(n: Npc, dt: Float) {
        val d = n.def
        if (d.static) { setPose(n, d.route[0].pose); return }
        if (d.escort >= 0) {
            val pr = npcs[d.escort]
            if (pr.alive && pr.ai != Ai.GONE) { follow(n, pr, dt); return }
        }
        val s = d.route[n.routeIdx]
        if (!n.atStop) {
            n.goalFloor = s.floor; n.goalX = s.x
            if (walk(n, dt, 1.25f * d.speedMul, Pose.WALK)) { n.atStop = true; n.stopT = s.dur * n.durMul; n.poseT = 0f }
        } else {
            var pose = s.pose
            if (pose == Pose.LEAN) {
                val r = level.railAt(n.floor, n.x)
                if (r == null || r.state != 0) pose = Pose.IDLE
            }
            n.front = s.front
            setPose(n, pose)
            n.stopT -= dt
            if (n.stopT <= 0f && d.route.size > 1) { n.atStop = false; n.front = false; n.routeIdx = (n.routeIdx + 1) % d.route.size }
        }
    }

    private fun follow(n: Npc, pr: Npc, dt: Float) {
        if (pr.transit > 0f && pr.transitTo >= 0) {
            val p = level.portals[pr.transitPortal]
            n.goalFloor = pr.transitTo
            n.goalX = if (p.fa == pr.transitTo) p.xa else p.xb
        } else {
            val f = level.floors[pr.floor]
            n.goalFloor = pr.floor
            n.goalX = clamp(pr.x - 1.3f * pr.facing, f.x0, f.x1)
        }
        if (n.floor == n.goalFloor && abs(n.x - n.goalX) < 0.5f) { setPose(n, Pose.IDLE); n.facing = if (pr.x >= n.x) 1 else -1; n.front = false }
        else if (walk(n, dt, if (abs(n.x - n.goalX) > 4f || n.floor != n.goalFloor) 2.2f else 1.3f, Pose.WALK)) setPose(n, Pose.IDLE)
    }

    private fun updateBody(n: Npc, dt: Float) {
        val r = n.rag ?: return
        if (!r.asleep && !r.gone && dt > 1e-6f) {
            val steps = clampI(ceil(dt / 0.008f).toInt(), 1, 8)
            val h = dt / steps
            val interior = level.floors[n.floor].interior
            for (i in 0 until steps) r.step(h, level, if (r.blend < 1f) n.anim else null, interior, n.floor)
            if (r.evSplash) { r.evSplash = false; splash(r.splashX, r.splashY, 1.3f) }
            if (r.evThud > 0f) {
                fx.sound(Snd.THUD, clamp01(r.evThud / 9f), rng.range(0.9f, 1.1f))
                dust(r.p[Skel.HIP * 2], r.p[Skel.HIP * 2 + 1] + 0.1f, rgb(200, 192, 180), if (r.evThud > 6f) 7 else 3)
                r.evThud = 0f
            }
            if (r.hidden && !n.bodyHidden) {
                n.bodyHidden = true
                if (n.def.role == Role.TARGET) tally.targetHidden = true
            }
        }
        val w = smooth(r.blend)
        for (i in 0 until 22) n.j[i] = lerp(n.anim[i], r.p[i], w)
        if (n.bodyHidden) n.fade = max(if (r.inWater) 0.3f else 0f, n.fade - dt * 0.6f)
        if (arcade && r.age > 9f) n.fade = max(0f, n.fade - dt * 0.5f)
    }

    fun kill(n: Npc, cause: Int, px: Float, py: Float, head: Boolean = false) {
        if (!n.alive) return
        n.alive = false; n.ai = Ai.DEAD; n.cause = cause; n.headshot = head; n.convulse = 0f
        for (i in 0 until 22) n.anim[i] = n.j[i]
        val r = Ragdoll()
        r.init(n.j, n.speed * n.facing * 0.8f, 0f)
        val hx = n.j[Skel.HIP * 2]; val hy = n.j[Skel.HIP * 2 + 1]
        when (cause) {
            Cause.BULLET -> {
                r.impulse(px, py, if (px >= n.x) -1.7f else 1.7f, -0.4f, 0.55f)
                r.impulse(n.j[Skel.LKNEE * 2], n.j[Skel.LKNEE * 2 + 1], 0f, 1.3f, 0.45f)
            }
            Cause.FALL -> {
                r.passFloor = n.floor; r.fromAbove = true
                r.impulse(n.j[0], n.j[1], rng.sym(0.7f), 2.8f, 0.5f)
                r.impulse(hx, hy, 0f, 0.9f, 0.6f)
            }
            Cause.ELECTRIC -> r.impulse(hx, hy, rng.sym(1.3f), -1.3f, 0.9f)
            Cause.CRUSH, Cause.COLLAPSE -> r.impulse(hx, hy, rng.sym(0.9f), 4f, 1.7f)
            Cause.STEAM -> r.impulse(hx, hy - 0.4f, px, py, 1.9f)
        }
        n.rag = r
        if (arcade) { arcadeKill(n); return }
        val accident = cause != Cause.BULLET
        when (n.def.role) {
            Role.TARGET -> {
                if (accident) {
                    tally.targetCause = cause
                    addFeed("NATURAL CAUSES", 0)
                    fx.haptic(Hap.CONFIRM, 1f)
                    say("CLAIRE", "Natural causes. No fault. The claim clears.")
                    extractReady = true; controls.extract.visible = true
                    setEnd(true, Fail.NONE, 5f)
                } else setEnd(false, Fail.VOID, 2.4f)
            }
            Role.GUARD, Role.MERC -> {
                if (accident) { tally.accidentsGuard++; addFeed("Collateral, no fault", 1500) }
                else { tally.guardDirect++; addFeed(if (head) "Direct hit, head" else "Direct hit", -1500) }
            }
            Role.CIVILIAN -> if (act == 4) {
                tally.ending = 1
                say("CLAIRE", "Escrow settles at first light. Welcome to the chair, Nadia.")
                setEnd(true, Fail.NONE, 4.2f)
            }
            Role.HANDLER -> if (act == 4) {
                var auditorDead = false
                for (mI in npcs.indices) { val m = npcs[mI]; if (m.def.role == Role.CIVILIAN && !m.alive) auditorDead = true }
                if (!auditorDead) {
                    tally.ending = 2; tally.targetCause = cause
                    addFeed("FORCE MAJEURE", 0)
                    fx.haptic(Hap.CONFIRM, 1f)
                    setEnd(true, Fail.NONE, 5.5f)
                }
            }
            Role.SNIPER -> { tally.sniperDown = true; addFeed("Tower rifle silenced", 0) }
        }
        witness(n)
    }

    private fun fleshHit(n: Npc, part: Int, px: Float, py: Float) {
        tally.fleshHits++
        fx.sound(Snd.FLESH, 0.8f, 1f)
        for (i in 0 until 3) parts.spawn(PKind.DUST, px, py, rng.sym(0.8f), rng.range(-0.8f, 0f), 0.6f, 0.12f, withA(rgb(150, 70, 70), 0.45f), 0.4f)
        if (arcade) {
            if (part >= 2) kill(n, Cause.BULLET, px, py, part == 3)
            else { n.hp--; n.flinch = 1f; if (n.hp <= 0) kill(n, Cause.BULLET, px, py) }
            return
        }
        if (part >= 2) { kill(n, Cause.BULLET, px, py, part == 3); return }
        n.flinch = 1f
        if (n.def.role == Role.TARGET) { addFeed("Ballistic trauma on the insured", 0); setEnd(false, Fail.VOID, 2.4f) }
        alert(n)
    }

    private fun witness(v: Npc) {
        val vf = level.floors[v.floor]
        for (oI in npcs.indices) { val o = npcs[oI]
            if (o === v || !o.alive || o.transit > 0f || o.ai == Ai.GONE || o.def.static) continue
            val of = level.floors[o.floor]
            val dx = abs(o.x - v.x); val dy = abs(o.y - v.y)
            val sameSpace = of.interior == vf.interior && (!of.interior || o.floor == v.floor)
            if (v.cause == Cause.BULLET) {
                if (sameSpace && dy < 3.6f && dx < 13f * atmos.vision && (dx < 4f || (v.x - o.x) * o.facing > 0f)) alert(o)
                else if (sameSpace && dx < 6f && dy < 4f) react(o, NoiseKind.BULLET, v.x, v.y)
            } else if (dx < 16f && dy < 7f) react(o, NoiseKind.ACCIDENT, v.x, v.y)
        }
    }

    private fun noise(x: Float, y: Float, radius: Float, kind: Int) {
        for (nI in npcs.indices) { val n = npcs[nI]
            if (!n.alive || n.transit > 0f || n.def.static) continue
            val r = if (level.floors[n.floor].interior) radius * 0.6f else radius
            val dx = n.x - x; val dy = (n.y - 0.9f) - y
            if (dx * dx + dy * dy * 2.2f <= r * r) react(n, kind, x, y)
        }
    }

    private fun react(n: Npc, kind: Int, x: Float, y: Float) {
        if (!n.alive || n.transit > 0f || n.def.static || arcade) return
        when (n.ai) {
            Ai.ALERTED, Ai.EVACUATING, Ai.DEAD, Ai.GONE, Ai.COMBAT, Ai.FLEE -> return
            else -> {}
        }
        if (mercyStage > 0 && n.def.role == Role.TARGET) return
        n.facing = if (x >= n.x) 1 else -1
        if (kind == NoiseKind.BULLET) {
            n.scare++; tally.suspicions++
            if (n.def.role == Role.CIVILIAN) { n.ai = Ai.FLEE; return }
            if (n.scare >= n.def.scareLimit) { alert(n); return }
            n.softSus = false; n.susT = 1.5f
        } else {
            if (n.ai == Ai.INVESTIGATING || n.ai == Ai.SUSPICIOUS) return
            n.softSus = true; n.susT = 1f
        }
        n.ai = Ai.SUSPICIOUS
        n.susX = x; n.susFloor = level.nearestFloor(x, y, n.floor)
        if (!level.reachable(n.floor, n.susFloor)) { n.susFloor = n.floor }
        n.investigateBody = -1; n.atStop = false; n.front = false; n.lureProp = -1
    }

    private fun alert(n: Npc) {
        if (n.def.static || arcade) return
        if (n.ai == Ai.ALERTED || n.ai == Ai.EVACUATING || n.ai == Ai.FLEE) return
        n.atStop = false; n.front = false
        n.ai = when (n.def.role) { Role.TARGET -> Ai.EVACUATING; Role.CIVILIAN -> Ai.FLEE; else -> Ai.ALERTED }
        startEvac()
    }

    private fun startEvac() {
        if (evac) return
        evac = true; tally.evac = true
        fx.sound(Snd.STING, 1f, 1f)
        addFeed("EVACUATION", 0)
        if (act != 4) say("CLAIRE", "That's a confirmed alarm. The payout dies if the insured reaches the road.")
        for (mI in npcs.indices) { val m = npcs[mI]
            if (!m.alive || m.def.static || m.ai == Ai.GONE) continue
            if (mercyStage > 0 && m.def.role == Role.TARGET) continue
            m.atStop = false; m.front = false
            when (m.def.role) {
                Role.TARGET -> m.ai = Ai.EVACUATING
                Role.GUARD -> m.ai = Ai.ALERTED
                Role.CIVILIAN -> m.ai = Ai.FLEE
                else -> {}
            }
        }
    }

    /** Sight checks, five times a second per person and staggered so they never land on one frame. */
    private fun perception(dt: Float) {
        if (arcade) return
        val range = 11f * atmos.vision
        for (oI in npcs.indices) { val o = npcs[oI]
            if (!o.alive || o.transit > 0f || o.def.static) continue
            o.visT -= dt
            if (o.visT > 0f) continue
            o.visT = 0.2f
            if (o.ai == Ai.ALERTED || o.ai == Ai.EVACUATING || o.ai == Ai.GONE || o.ai == Ai.FLEE) continue
            val of = level.floors[o.floor]
            for (bI in npcs.indices) { val b = npcs[bI]
                if (b.alive || b.bodyHidden || b.bodyReported) continue
                val r = b.rag ?: continue
                if (r.age < 0.7f) continue
                val bf = level.floors[b.floor]
                if (bf.interior != of.interior || (of.interior && b.floor != o.floor)) continue
                val bx = r.p[Skel.HIP * 2]; val by = r.p[Skel.HIP * 2 + 1]
                val dx = bx - o.x
                val ahead = dx * o.facing >= 0f
                if (abs(dx) > range * (if (ahead) 1f else 0.3f) || abs(by - o.y) > 1.7f) continue
                if (b.cause == Cause.BULLET) {
                    if (!b.bodyFound) { b.bodyFound = true; tally.guardFound++; addFeed("Body found, gunshot", -1500) }
                    alert(o)
                    break
                } else if (o.def.role == Role.GUARD && o.ai != Ai.INVESTIGATING && o.ai != Ai.MUSTER) {
                    b.bodyFound = true
                    o.ai = Ai.INVESTIGATING; o.atStop = false; o.front = false
                    o.susX = bx; o.susFloor = o.floor; o.investigateBody = b.id
                    break
                }
            }
        }
    }

    private fun updateAlert() {
        var lv = 0
        if (evac) lv = 2
        else for (nI in npcs.indices) { val n = npcs[nI]; if (n.alive && (n.ai == Ai.SUSPICIOUS || n.ai == Ai.INVESTIGATING)) { lv = 1; break } }
        alertLevel = lv
    }

    // =====================================================================================  story
    fun say(who: String, text: String) {
        if (captions.size >= 4) captions.removeAt(1)
        captions.add(Caption(who, text, 2.4f + text.length * 0.055f))
        if (captions.size == 1 && who.isNotEmpty()) fx.sound(Snd.RADIO, 0.6f, 1f)
    }

    private fun updateCaptions(rdt: Float) {
        if (captions.isNotEmpty() && real > TITLE_TIME) {
            val c = captions[0]
            c.t -= rdt
            if (c.t <= 0f) {
                captions.removeAt(0)
                if (captions.isNotEmpty() && captions[0].who.isNotEmpty()) fx.sound(Snd.RADIO, 0.6f, 1f)
            }
        }
        var i = 0
        while (i < feed.size) { feed[i].t -= rdt; if (feed[i].t <= 0f) feed.removeAt(i) else i++ }
    }

    fun addFeed(text: String, value: Int) {
        if (feed.size >= 4) feed.removeAt(0)
        feed.add(FeedLine(text, value, 3.6f))
    }

    private fun updateClue(rdt: Float) {
        if (tally.clue || arcade || phase != Phase.PLAY) return
        var seen = false
        if (cam.mag >= 4.4f) {
            if (act == 4) {
                val sn = sniper()
                if (sn != null && sn.alive && abs(cam.cx - sn.x) < 2.4f && abs(cam.cy - (sn.y - 1.2f)) < 1.8f) seen = true
            } else {
                val t = npcs[0]
                if (t.alive && t.ai == Ai.PATROL && t.atStop && t.def.route[t.routeIdx].clue && npcVisible(t) &&
                    hyp(cam.cx - t.x, cam.cy - (t.y - 1f)) < 2.4f) seen = true
            }
        }
        clueT = if (seen) clueT + rdt else max(0f, clueT - rdt)
        if (clueT >= 1.8f) {
            tally.clue = true
            addFeed("Clue observed", 2500)
            say("", Story.clueText(act))
            fx.haptic(Hap.TICK, 1f)
            if (act == 4) { val sn = sniper(); if (sn != null) sn.marked = true }
        }
    }

    val clueProgress: Float get() = clamp01(clueT / 1.8f)

    fun sniper(): Npc? { for (nI in npcs.indices) { val n = npcs[nI]; if (n.def.role == Role.SNIPER) return n }; return null }
    fun target(): Npc? { for (nI in npcs.indices) { val n = npcs[nI]; if (n.def.role == Role.TARGET || n.def.role == Role.CIVILIAN) return n }; return null }

    private fun scriptStart() {
        if (arcade) {
            wave = 1; spawnLeft = 4; spawnT = 2.5f
            say("", "[Blackout. Cleanup crews are sweeping for the evidence room. Stop them at the door.]")
            return
        }
        val d = Story.dossier(act)
        say("CLAIRE", d.claire[0])
        say("CLAIRE", d.claire[1])
        if (cfg.mode == Mode.CAMPAIGN && act == 1) say("", "[Drag to aim. Pinch or + to zoom. Hold BREATH to steady. Release FIRE to shoot.]")
        if (act == 4 && cfg.mercy) {
            say("", "[Lindqvist's drive: the mast clamp is rated for one more storm, and there is a rifle in the west tower.]")
            val sn = sniper(); if (sn != null) sn.marked = true
            for (pI in level.props.indices) { val p = level.props[pI]; if (p.kind == PK.MAST) p.pulse = 1f }
        }
    }

    private fun scriptUpdate(dt: Float, rdt: Float) {
        if (phase != Phase.PLAY) return
        if (arcade) { arcadeUpdate(dt); return }
        hintT += dt
        when (act) {
            2 -> mercyUpdate(dt)
            4 -> {
                if (!tally.sniperDown && pendingEnd == 0) {
                    exposure += dt * (if (cfg.mercy) 0.006f else 0.011f)
                    if (exposure >= 1f) { flash = 1f; fx.sound(Snd.SHOT_LOUD, 1f, 0.9f); setEnd(false, Fail.MARKED, 0.5f) }
                }
                if (!said1 && hintT > 22f) { said1 = true; say("", "[The mirrored dome flashes. A scope. Claire is on site.]") }
                if (!said2 && hintT > 48f) { said2 = true; say("", "[The anemometer mast strains in every gust. One clamp is all that holds it.]") }
                if (!said3 && hintT > 80f) { said3 = true; say("CLAIRE", "Take the shot, Nadia. The window is closing.") }
            }
            else -> {}
        }
    }

    /** Act II hidden branch: both lures clear her guards, and Lindqvist stages her own fall instead. */
    private fun mercyUpdate(dt: Float) {
        val h = npcs[0]
        if (!h.alive || h.ai == Ai.GONE || evac) return
        if (mercyStage == 0) {
            var car: Prop? = null; var gen: Prop? = null
            for (pI in level.props.indices) { val p = level.props[pI]; if (p.kind == PK.CAR) car = p; if (p.kind == PK.GENERATOR) gen = p }
            if (car == null || gen == null) return
            if (car.state == 1 && gen.state == 1) {
                if (!lureForced) {
                    lureForced = true
                    var k = 0
                    for (nI in npcs.indices) { val n = npcs[nI]; if (n.alive && n.def.role == Role.GUARD && (n.ai == Ai.PATROL || n.ai == Ai.DISTRACTED) && n.transit <= 0f) {
                        val p = if (k++ % 2 == 0) car else gen
                        if (level.reachable(n.floor, p.floor)) distract(n, p)
                    } }
                    if (!said1) { said1 = true; say("", "[Generator and alarm together. Her guards peel away.]") }
                }
            } else if (car.state == 0 && gen.state == 0) lureForced = false
            if (!lureForced || level.floors[h.floor].interior || h.transit > 0f) { mercyT = 0f; return }
            var near = false
            for (nI in npcs.indices) { val n = npcs[nI]; if (n.alive && n.def.role == Role.GUARD && n.transit <= 0f && n.ai != Ai.GONE && !level.floors[n.floor].interior && abs(n.x - h.x) < 13f && abs(n.y - h.y) < 7f) near = true }
            mercyT = if (near) 0f else mercyT + dt
            if (mercyT > 3f) {
                mercyStage = 1
                h.ai = Ai.MUSTER; h.atStop = false; h.front = false
                h.goalFloor = 1; h.goalX = 70f
                say("", "[She sees the gap. She is not waiting for you.]")
            }
        } else if (mercyStage == 1) {
            if (h.ai != Ai.MUSTER) { h.ai = Ai.MUSTER; h.atStop = false; h.goalFloor = 1; h.goalX = 70f }
            if (h.atStop) {
                mercyStage = 2
                tally.mercy = true
                val d = NpcDef("Decoy", Role.MERC, h.floor, h.x + 0.6f, Levels.Look.LINDQVIST, arrayOf(Stop(h.floor, h.x + 0.6f, Pose.IDLE, 1f)))
                val decoy = Npc(npcs.size, d)
                decoy.y = h.y; decoy.x = h.x + 0.6f
                decoy.pose = Pose.COWER
                PoseLib.compute(decoy, time)
                npcs.add(decoy)
                decoy.alive = false; decoy.ai = Ai.DEAD; decoy.cause = Cause.FALL
                for (i in 0 until 22) decoy.anim[i] = decoy.j[i]
                val r = Ragdoll(); r.init(decoy.j, 1.2f, -2.2f); r.passFloor = h.floor; r.fromAbove = true
                decoy.rag = r
                addFeed("Decoy drop registered", 0)
                say("", "[A coat goes over the rail and into the ravine. The feed logs a fall.]")
                h.ai = Ai.EVACUATING
            }
        }
    }

    private fun arcadeUpdate(dt: Float) {
        if (streakT > 0f) { streakT -= dt; if (streakT <= 0f) streak = 0 }
        spawnT -= dt
        if (spawnLeft > 0 && spawnT <= 0f) {
            spawnLeft--
            spawnT = max(0.9f, 3.3f - wave * 0.22f) * rng.range(0.7f, 1.3f)
            val f = level.floors[level.breachFloor]
            val left = rng.chance(0.5f)
            val x = if (left) f.x0 + 0.4f else f.x1 - 0.4f
            val d = NpcDef("Cleanup crew", Role.MERC, f.id, x, Levels.Look.MERC, arrayOf(Stop(f.id, x, Pose.AIM, 1f)))
            val n = Npc(npcs.size, d)
            n.y = f.y; n.ai = Ai.COMBAT; n.burstT = rng.range(1.5f, 3.5f); n.facing = if (left) 1 else -1
            PoseLib.compute(n, time)
            npcs.add(n)
        }
        if (spawnLeft == 0) {
            var liveCount = 0
            for (nI in npcs.indices) { val n = npcs[nI]; if (n.alive && n.ai == Ai.COMBAT) liveCount++ }
            if (liveCount == 0) {
                wave++; tally.wave = wave
                spawnLeft = 3 + wave * 2; spawnT = 4f
                reserve += 6
                addFeed("WAVE $wave", 0)
                say("", "[Wave $wave. Six rounds resupplied.]")
            }
        }
        var i = 0
        while (i < npcs.size) {
            val n = npcs[i]
            if ((!n.alive && n.fade <= 0f) || (n.ai == Ai.GONE)) npcs.removeAt(i) else i++
        }
    }

    private fun arcadeKill(n: Npc) {
        streak++; streakT = 4f
        tally.kills++
        if (n.headshot) tally.headshots++
        val pts = (100 + (if (n.headshot) 50 else 0)) * min(streak, 8)
        tally.score += pts
        addFeed(if (n.headshot) "Headshot x" + min(streak, 8) else "Down x" + min(streak, 8), pts)
        fx.haptic(Hap.CONFIRM, 0.7f)
    }

    // =====================================================================================  ending
    private fun setEnd(success: Boolean, reason: Int, delay: Float) {
        if (pendingEnd != 0) {
            // A voided claim overrides a success that has not been filed yet.
            if (!(pendingEnd == 1 && !success && reason == Fail.VOID)) return
        }
        pendingEnd = if (success) 1 else 2
        endReason = reason; endDelay = delay
        if (!success) { extractReady = false; controls.extract.visible = false }
    }

    private fun checkEnd(rdt: Float) {
        if (phase == Phase.ENDING) {
            fade = min(1f, fade + rdt / 1.1f)
            if (fade >= 1f) { phase = Phase.DONE; result = buildResult() }
            return
        }
        if (pendingEnd != 0) {
            endDelay -= rdt
            if (endDelay <= 0f && !kc.active) {
                phase = Phase.ENDING
                fx.sound(if (pendingEnd == 1) Snd.WIN else Snd.LOSE, 0.9f, 1f)
                fx.loop(Snd.LOOP_HEART, 0f)
            }
            return
        }
        if (timeLeft <= 0f) setEnd(false, Fail.EXPIRED, 0.8f)
        else if (ammo == 0 && reserve == 0 && !shot.active && real - lastShotT > 7f) {
            var busy = false
            for (pI in level.props.indices) { val p = level.props[pI]; if ((p.kind == PK.LOAD || p.kind == PK.MAST) && p.state == 1) busy = true }
            for (pI in level.props.indices) { val p = level.props[pI]; if (p.kind == PK.HAZARD && p.timer > 0f) busy = true }
            for (nI in npcs.indices) { val n = npcs[nI]; if (n.ai == Ai.MUSTER) busy = true }
            if (!busy && mercyStage == 0) setEnd(false, Fail.NO_ROUNDS, 1f)
        }
    }

    /** Pause-menu abandon. */
    fun abort() {
        if (phase != Phase.PLAY) return
        pendingEnd = 2; endReason = Fail.ABORT
        phase = Phase.DONE
        result = buildResult()
    }

    private fun buildResult(): Result {
        val r = Result(cfg.mode, cfg.act)
        r.success = pendingEnd == 1
        r.reason = endReason
        r.shots = tally.shots; r.clue = tally.clue; r.mercy = tally.mercy; r.ending = tally.ending
        r.time = real; r.wave = wave; r.kills = tally.kills
        if (arcade) {
            r.payout = tally.score
            r.status = "WAVE $wave"
            r.grade = if (wave >= 8) "S" else if (wave >= 5) "A" else if (wave >= 3) "B" else "C"
            r.lines.add(FeedLine("Crews stopped", tally.kills, 0f))
            r.lines.add(FeedLine("Headshots", tally.headshots, 0f))
            return r
        }
        if (!r.success) {
            r.status = Story.failTitle(endReason); r.grade = "—"
            return r
        }
        var total = 0f
        fun line(text: String, v: Int) { r.lines.add(FeedLine(text, v, 0f)); total += v }
        line("Base escrow, Act " + Story.actNumeral(cfg.act), 12000 + 2000 * cfg.act)
        when {
            tally.mercy -> line("Decoy drop registered as a fall", 6000)
            tally.ending == 1 -> line("Auditor removed", 3000)
            else -> line(Story.causeName(tally.targetCause, tally.targetHidden), when (tally.targetCause) {
                Cause.FALL -> 4000; Cause.ELECTRIC -> 3000; Cause.CRUSH -> 3500; Cause.STEAM -> 3200; Cause.COLLAPSE -> 8000; else -> 0
            })
        }
        if (tally.targetHidden) line("Body concealed", 2500)
        if (tally.accidentsGuard > 0) line("Collateral accidents x" + tally.accidentsGuard, 1500 * tally.accidentsGuard)
        if (tally.clue) line("Clue observed", 2500)
        if (tally.suspicions == 0) line("Uncontested: no suspicion raised", 2000)
        if (tally.shots <= 2) line("Economy: two rounds or fewer", 2000) else if (tally.shots <= 4) line("Economy: four rounds or fewer", 1000)
        line("Window remaining", (max(0f, timeLeft) * 15f).toInt())
        if (tally.guardDirect > 0) line("Direct hits on guards x" + tally.guardDirect, -1500 * tally.guardDirect)
        if (tally.guardFound > 0) line("Gunshot bodies found x" + tally.guardFound, -1500 * tally.guardFound)
        var mult = 1f
        if (!tally.evac) { mult *= 1.4f; r.lines.add(FeedLine("No evacuation  x1.4", 0, 0f)) }
        for (rd in Rider.all) {
            if (!cfg.has(rd)) continue
            val ok = when (rd) {
                Rider.NO_FLESH -> tally.fleshHits == 0
                Rider.CONCEALED -> tally.targetHidden || tally.mercy
                else -> true
            }
            if (ok) { mult *= Rider.mult(rd); r.lines.add(FeedLine("Rider: " + Rider.name(rd) + "  x" + Rider.mult(rd), 0, 0f)) }
            else r.lines.add(FeedLine("Rider breached: " + Rider.name(rd), 0, 0f))
        }
        r.payout = max(0, (total * mult).toInt())
        r.grade = if (r.payout >= 36000) "S" else if (r.payout >= 27000) "A" else if (r.payout >= 19000) "B" else "C"
        r.status = when (r.grade) { "S" -> "PAID IN FULL"; "A" -> "PAID"; "B" -> "PARTIAL DISBURSEMENT"; else -> "CONTESTED" }
        return r
    }

    companion object {
        const val GUST_SNAP = 0.55f
        const val BASE_ZOOM = 1.25f
        const val TITLE_TIME = 3.4f
        val MUSTER_SLOTS = floatArrayOf(-2.4f, 1.6f, -1.2f, 2.6f, -3.2f, 3.4f)
    }
}
