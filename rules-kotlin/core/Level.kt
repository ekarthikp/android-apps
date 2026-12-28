package com.ekarthikp.glassclause.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class Mat { STUCCO, CONCRETE, ROCK, GRASS, WOOD, METAL, CORRUGATED, MARBLE, SNOW, ROOF, GLASS, DIRT, ICE, DARK }

object SolidKind {
    const val TERRAIN = 0   // ground and cliff mass, behind everything
    const val WALL = 1      // building facade; hides interior floors except through panes
    const val SLAB = 2      // protruding slabs, roofs, containers; behind people, casts shadows
    const val FRONT = 3     // parapets and crates in front of people; stops bullets
    const val ROOF = 4
}

object ZoneKind {
    const val POOL = 0
    const val SEA = 1
    const val HEDGE = 2
    const val RAVINE = 3
}

object Backdrop {
    const val COAST = 0
    const val ALPS = 1
    const val PORT = 2
    const val OCEAN = 3
}

object Haz {
    const val ELECTRIC = 0
    const val STEAM = 1
}

/** A walkable horizontal surface. Interior floors are only visible (and hittable) through panes. */
class Floor(val id: Int, val x0: Float, val x1: Float, val y: Float, val interior: Boolean, val mat: Mat)

/** A door, stair or lift between two floors. fb == -1 leaves the map (the evacuation route). */
class Portal(val id: Int, val fa: Int, val xa: Float, val fb: Int, val xb: Float, val travel: Float)

class Solid(
    val kind: Int, val mat: Mat, val tint: Int,
    val x0: Float, val y0: Float, val x1: Float, val y1: Float,
    val depth: Float, val thin: Boolean, val pts: FloatArray?
) {
    fun contains(px: Float, py: Float): Boolean {
        if (px < x0 || px > x1 || py < y0 || py > y1) return false
        return pts == null || pointInPoly(pts, px, py)
    }
}

class Pane(val x0: Float, val y0: Float, val x1: Float, val y1: Float) {
    var broken = false
    var mirrored = false
    var hitX = 0f
    var hitY = 0f
    fun contains(px: Float, py: Float): Boolean = px >= x0 && px <= x1 && py >= y0 && py <= y1
}

class Zone(val kind: Int, val x0: Float, val y0: Float, val x1: Float, val y1: Float) {
    fun contains(px: Float, py: Float): Boolean = px >= x0 && px <= x1 && py >= y0 && py <= y1
}

/** Prop kinds. The first block are gameplay triggers; the rest are set dressing. */
enum class PK {
    GLASS_RAIL, FUSE_BOX, STEAM_VALVE, HAZARD, LOAD, MAST, DOME, CAR, HORN, GENERATOR,
    TREE, LAMP, BRAZIER, TABLE, LOUNGER, UMBRELLA, CRATE, DOOR, PIPE, COLUMN, PERGOLA, CRANE, SHIP,
    HOIST, ANTENNA, HEDGE, BOLLARD, STRUT, WINDSOCK, CHIMNEY, SIGN
}

/**
 * One class for every prop keeps the level data compact; which fields matter depends on [kind].
 * state: rails 0 intact / 1 broken; loads and masts 0 up / 1 falling / 2 down; lures and switches 0 idle / 1 active.
 */
class Prop(val id: Int, val kind: PK, var x0: Float, var y0: Float, var x1: Float, var y1: Float) {
    var front = false       // drawn and hit in front of people
    var solid = false       // set dressing that stops a round
    var state = 0
    var timer = 0f
    var cooldown = 0f
    var hits = 0
    var hitTimer = 0f
    var floor = -1          // floor it stands on, lands on, or affects
    var link = -1           // id of the linked prop (switch -> hazard, mast -> dome)
    var ax0 = 0f; var ay0 = 0f; var ax1 = 0f; var ay1 = 0f   // the part you shoot: chain, strap, clamp
    var lureX = 0f
    var landY = 0f
    var vy = 0f
    var variant = 0
    var angle = 0f
    var pulse = 0f

    val cx: Float get() = (x0 + x1) * 0.5f
    val cy: Float get() = (y0 + y1) * 0.5f
    val w: Float get() = x1 - x0
    val h: Float get() = y1 - y0
    fun contains(px: Float, py: Float, pad: Float = 0f): Boolean =
        px >= x0 - pad && px <= x1 + pad && py >= y0 - pad && py <= y1 + pad

    fun anchorHit(px: Float, py: Float, pad: Float): Boolean =
        px >= ax0 - pad && px <= ax1 + pad && py >= ay0 - pad && py <= ay1 + pad
}

enum class Role { TARGET, GUARD, CIVILIAN, HANDLER, MERC, SNIPER }
enum class Pose { WALK, RUN, IDLE, LEAN, SMOKE, PHONE, DRINK, KNEEL, ARGUE, BURN, COWER, AIM, CONVULSE, TREMBLE, CLIPBOARD, LOOK }

/** One stop on a routine: where, what the person does there, and for how long. */
class Stop(val floor: Int, val x: Float, val pose: Pose, val dur: Float, val clue: Boolean = false, val front: Boolean = false)

class NpcDef(val name: String, val role: Role, val floor: Int, val x: Float, val look: Int, val route: Array<out Stop>) {
    var escort = -1          // index of the person this guard shadows
    var scareLimit = 3       // bullet scares before raising the alarm
    var speedMul = 1f
    var static = false
}

class Level(val act: Int, val name: String, val place: String, val w: Float, val h: Float, val dist: Float, val backdrop: Int) {
    val floors = ArrayList<Floor>()
    val portals = ArrayList<Portal>()
    val solids = ArrayList<Solid>()
    val panes = ArrayList<Pane>()
    val zones = ArrayList<Zone>()
    val props = ArrayList<Prop>()
    val npcs = ArrayList<NpcDef>()
    var musterFloor = -1
    var musterX = 0f
    var breachFloor = -1
    var breachX = 0f
    var startX = 48f
    var startY = 34f

    // ---------- builders ----------
    fun floor(x0: Float, x1: Float, y: Float, interior: Boolean, mat: Mat): Int {
        floors.add(Floor(floors.size, x0, x1, y, interior, mat)); return floors.size - 1
    }

    fun portal(fa: Int, xa: Float, fb: Int, xb: Float, travel: Float): Int {
        portals.add(Portal(portals.size, fa, xa, fb, xb, travel)); return portals.size - 1
    }

    fun exit(fa: Int, xa: Float): Int = portal(fa, xa, -1, xa, 0.5f)

    fun rect(kind: Int, mat: Mat, tint: Int, x0: Float, y0: Float, x1: Float, y1: Float, depth: Float = 0f, thin: Boolean = false) {
        solids.add(Solid(kind, mat, tint, x0, y0, x1, y1, depth, thin, null))
    }

    fun poly(kind: Int, mat: Mat, tint: Int, depth: Float, vararg p: Float) {
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        var i = 0
        while (i < p.size) {
            x0 = min(x0, p[i]); x1 = max(x1, p[i]); y0 = min(y0, p[i + 1]); y1 = max(y1, p[i + 1]); i += 2
        }
        solids.add(Solid(kind, mat, tint, x0, y0, x1, y1, depth, false, p.copyOf()))
    }

    fun pane(x0: Float, y0: Float, x1: Float, y1: Float): Pane { val q = Pane(x0, y0, x1, y1); panes.add(q); return q }
    fun zone(kind: Int, x0: Float, y0: Float, x1: Float, y1: Float) { zones.add(Zone(kind, x0, y0, x1, y1)) }

    fun prop(kind: PK, x0: Float, y0: Float, x1: Float, y1: Float): Prop {
        val p = Prop(props.size, kind, x0, y0, x1, y1); props.add(p); return p
    }

    fun rail(floor: Int, x0: Float, x1: Float): Prop {
        val f = floors[floor]
        val p = prop(PK.GLASS_RAIL, x0, f.y - 1.1f, x1, f.y)
        p.front = true; p.floor = floor
        return p
    }

    fun hazard(floor: Int, x0: Float, x1: Float, kind: Int): Prop {
        val f = floors[floor]
        val p = prop(PK.HAZARD, x0, f.y - 2.3f, x1, f.y)
        p.floor = floor; p.variant = kind
        return p
    }

    fun switch(kind: PK, cx: Float, cy: Float, hazard: Prop): Prop {
        val p = prop(kind, cx - 0.45f, cy - 0.55f, cx + 0.45f, cy + 0.55f)
        p.link = hazard.id
        return p
    }

    /** A hanging or perched mass. Shoot the anchor rectangle and it falls onto [landFloor]. */
    fun load(variant: Int, x0: Float, y0: Float, x1: Float, y1: Float, landFloor: Int, ax0: Float, ay0: Float, ax1: Float, ay1: Float): Prop {
        val p = prop(PK.LOAD, x0, y0, x1, y1)
        p.variant = variant; p.floor = landFloor; p.landY = floors[landFloor].y; p.front = true
        p.ax0 = ax0; p.ay0 = ay0; p.ax1 = ax1; p.ay1 = ay1
        return p
    }

    fun lure(kind: PK, x0: Float, y0: Float, x1: Float, y1: Float, floor: Int, lureX: Float, front: Boolean): Prop {
        val p = prop(kind, x0, y0, x1, y1)
        p.floor = floor; p.lureX = lureX; p.front = front
        return p
    }

    /** Set dressing placed by its bottom-centre. */
    fun decor(kind: PK, x: Float, y: Float, w: Float, h: Float, variant: Int = 0, front: Boolean = false): Prop {
        val p = prop(kind, x - w * 0.5f, y - h, x + w * 0.5f, y)
        p.variant = variant; p.front = front
        return p
    }

    fun npc(name: String, role: Role, look: Int, vararg route: Stop): NpcDef {
        val first = route[0]
        val d = NpcDef(name, role, first.floor, first.x, look, route)
        npcs.add(d)
        return d
    }

    /** Height of the terrain surface at [x] (smallest y of any terrain polygon edge crossing it). */
    fun terrainTop(x: Float): Float {
        var best = h
        for (sI in solids.indices) { val s = solids[sI]
            if (s.kind != SolidKind.TERRAIN || s.pts == null) continue
            val p = s.pts
            val n = p.size / 2
            var j = n - 1
            for (i in 0 until n) {
                val xi = p[i * 2]; val yi = p[i * 2 + 1]; val xj = p[j * 2]; val yj = p[j * 2 + 1]
                if ((xi <= x && x <= xj) || (xj <= x && x <= xi)) {
                    val y = if (abs(xj - xi) < 1e-4f) min(yi, yj) else yi + (yj - yi) * (x - xi) / (xj - xi)
                    if (y < best) best = y
                }
                j = i
            }
        }
        return best
    }

    // ---------- navigation ----------
    private val bfsPrev = IntArray(24)
    private val bfsVia = IntArray(24)
    private val bfsQ = IntArray(24)

    /** First portal to take from floor [from] toward floor [to] (-1 means the exit). Returns -1 if none is needed or none exists. */
    fun nextPortal(from: Int, to: Int): Int {
        val exitNode = floors.size
        val goal = if (to < 0) exitNode else to
        if (from == goal) return -1
        val n = floors.size + 1
        for (i in 0 until n) bfsPrev[i] = -2
        var qh = 0; var qt = 0
        bfsQ[qt++] = from; bfsPrev[from] = -1
        while (qh < qt) {
            val cur = bfsQ[qh++]
            if (cur == goal) break
            if (cur == exitNode) continue
            for (pI in portals.indices) { val p = portals[pI]
                var other = -2
                if (p.fa == cur) other = if (p.fb < 0) exitNode else p.fb
                else if (p.fb == cur) other = p.fa
                if (other >= 0 && bfsPrev[other] == -2) { bfsPrev[other] = cur; bfsVia[other] = p.id; bfsQ[qt++] = other }
            }
        }
        if (bfsPrev[goal] == -2) return -1
        var node = goal
        while (bfsPrev[node] != from) node = bfsPrev[node]
        return bfsVia[node]
    }

    fun reachable(from: Int, to: Int): Boolean = from == to || nextPortal(from, to) >= 0

    /** The exterior floor a noise at (x, y) would draw someone to. */
    fun nearestFloor(x: Float, y: Float, fallback: Int): Int {
        var best = fallback; var bestD = Float.MAX_VALUE
        for (fI in floors.indices) { val f = floors[fI]
            if (f.interior) continue
            if (x < f.x0 - 1.5f || x > f.x1 + 1.5f) continue
            var d = abs(f.y - y)
            if (f.y < y - 0.6f) d += 3f
            if (d < bestD) { bestD = d; best = f.id }
        }
        return best
    }

    /** False where a pool takes the place of the paving, so a falling body goes into the water. */
    fun pavingAt(f: Floor, x: Float): Boolean {
        for (zI in zones.indices) { val z = zones[zI]; if (z.kind == ZoneKind.POOL && x >= z.x0 && x <= z.x1 && abs(z.y0 - f.y) < 0.6f) return false }
        return true
    }

    fun railAt(floor: Int, x: Float): Prop? {
        for (pI in props.indices) { val p = props[pI]; if (p.kind == PK.GLASS_RAIL && p.floor == floor && x >= p.x0 - 0.1f && x <= p.x1 + 0.1f) return p }
        return null
    }
}
