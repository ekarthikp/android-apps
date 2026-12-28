package com.ekarthikp.glassclause.core

import kotlin.math.abs

/**
 * A scripted marksman used by the automated playtests and by the screenshot run. It only uses what a
 * player could see: who is leaning where, who is standing in a hazard, what the wind is doing.
 */
class Bot(private val e: Engine, private val plan: Int = PLAN_ACCIDENT) {
    private var settle = 0f
    private val out = FloatArray(4)
    private var tx = 0f
    private var ty = 0f
    var shotsWanted = 0
        private set

    private fun primary(n: Npc): Boolean =
        if (e.act == 4) (if (plan == PLAN_ENDING_A) n.def.role == Role.CIVILIAN else false) else n.def.role == Role.TARGET

    private fun clearLine(x: Float, y: Float): Boolean {
        for (n in e.npcs) {
            if (!n.alive || n.transit > 0f || n.ai == Ai.GONE || e.level.floors[n.floor].interior) continue
            if (PoseLib.hitPart(n.j, x, y) > 0) return false
            if (abs(n.x - x) < 0.7f && y > n.y - 2f && y < n.y + 0.1f) return false
        }
        return true
    }

    private fun find(): Boolean {
        val lv = e.level
        if (e.arcade) {
            var best: Npc? = null
            for (n in e.npcs) if (n.alive && n.ai == Ai.COMBAT && n.transit <= 0f) {
                if (best == null || abs(n.x - lv.breachX) < abs(best.x - lv.breachX)) best = n
            }
            if (best == null) return false
            Ballistics.solve(e.rifle, lv.dist, e.wind, out)
            tx = (best.j[2] + best.j[4]) * 0.5f + best.speed * best.facing * out[2]
            ty = (best.j[3] + best.j[5]) * 0.5f
            return true
        }
        if (plan == PLAN_MERCY) {
            val h = e.npcs[0]
            if (!h.alive || h.floor != 1 || h.transit > 0f || !h.atStop || h.ai != Ai.PATROL) return false
            for (p in lv.props) if ((p.kind == PK.GENERATOR || p.kind == PK.CAR) && p.state == 0) {
                tx = p.cx; ty = p.cy
                if (clearLine(tx, ty)) return true
            }
            return false
        }
        for (p in lv.props) {
            when (p.kind) {
                PK.GLASS_RAIL -> if (p.state == 0) {
                    for (n in e.npcs) {
                        if (!primary(n) || !n.alive || n.pose != Pose.LEAN || n.floor != p.floor || n.x < p.x0 || n.x > p.x1 || n.stopT < 1.5f) continue
                        var x = clamp(n.x + 2.6f, p.x0 + 0.3f, p.x1 - 0.3f)
                        if (abs(x - n.x) < 1.2f) x = clamp(n.x - 2.6f, p.x0 + 0.3f, p.x1 - 0.3f)
                        tx = x; ty = p.cy
                        if (clearLine(tx, ty)) return true
                    }
                }
                PK.FUSE_BOX, PK.STEAM_VALVE -> if (p.cooldown <= 0f) {
                    val h = lv.props[p.link]
                    for (n in e.npcs) {
                        if (!primary(n) || !n.alive || n.transit > 0f || n.floor != h.floor || n.x < h.x0 + 0.3f || n.x > h.x1 - 0.3f) continue
                        tx = p.cx; ty = p.cy
                        if (clearLine(tx, ty)) return true
                    }
                }
                PK.LOAD -> if (p.state == 0) {
                    for (n in e.npcs) {
                        if (!primary(n) || !n.alive || n.transit > 0f || n.floor != p.floor || n.x < p.x0 + 0.4f || n.x > p.x1 - 0.4f || n.speed > 0.1f) continue
                        tx = (p.ax0 + p.ax1) * 0.5f; ty = (p.ay0 + p.ay1) * 0.5f
                        return true
                    }
                }
                PK.MAST -> if (p.state == 0 && plan != PLAN_ENDING_A && e.gust >= 0.9f) {
                    tx = (p.ax0 + p.ax1) * 0.5f; ty = (p.ay0 + p.ay1) * 0.5f
                    if (clearLine(tx, ty)) return true
                }
                PK.HORN -> if (plan == PLAN_HORN && e.npcs[0].ai != Ai.MUSTER && e.npcs[0].alive) {
                    tx = p.cx; ty = p.cy
                    return true
                }
                else -> {}
            }
        }
        if (e.act == 4 && plan == PLAN_ENDING_A) {
            for (n in e.npcs) if (n.def.role == Role.CIVILIAN && n.alive && n.transit <= 0f && n.speed < 0.1f) {
                tx = (n.j[2] + n.j[4]) * 0.5f; ty = (n.j[3] + n.j[5]) * 0.5f
                return true
            }
        }
        return false
    }

    fun update(rdt: Float) {
        if (e.phase != Phase.PLAY || e.kc.active) { e.botBreath = false; return }
        val found = find()
        e.botBreath = found
        if (!found) { settle = 0f; return }
        val last = e.rifle.mags.size - 1
        e.magIdx = last; e.cam.magTarget = e.rifle.mags[last]
        Ballistics.solve(e.rifle, e.level.dist, e.wind, out)
        val m = e.level.dist / 1000f
        val w = e.weapon
        e.cam.aimX = tx - out[0] - (w.swayX + w.recoilX) * m
        e.cam.aimY = ty - out[1] - (w.swayY - w.recoilY + w.boltDip) * m
        settle += rdt
        if (settle > 0.45f && w.boltT <= 0f && e.reloadT <= 0f && e.ammo > 0 && !e.shot.active) {
            e.requestFire()
            shotsWanted++
            settle = 0.1f
        }
    }

    companion object {
        const val PLAN_ACCIDENT = 0
        const val PLAN_MERCY = 1
        const val PLAN_HORN = 2
        const val PLAN_ENDING_A = 3
    }
}
