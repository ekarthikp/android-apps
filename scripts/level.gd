extends RefCounted
# The data a level hands to the rules: walkable floors, the portals between them, routines,
# and the props that can be set off. Positions along a floor are world X in metres.

const R_TARGET := 0
const R_GUARD := 1

const K_RAIL := "rail"
const K_HAZARD := "hazard"
const K_FUSE := "fuse"
const K_CAR := "car"
const K_LOAD := "load"
const K_LAMP := "lamp"
const K_PANE := "pane"


class Floor:
	var id := 0
	var x0 := 0.0
	var x1 := 0.0
	var y := 0.0
	var interior := false
	var lane_z := 0.0     # where people walk
	var front_z := 0.0    # where they stand when a stop faces the view (rail or pool edge)


class Portal:
	var id := 0
	var fa := 0
	var xa := 0.0
	var fb := 0
	var xb := 0.0
	var travel := 3.0
	var path: Array[Vector3] = []   # walked from a to b


class Stop:
	var floor := 0
	var x := 0.0
	var pose := "idle"
	var dur := 5.0
	var clue := false
	var front := false


class NpcDef:
	var name := ""
	var role := 1
	var look := "guard"
	var route: Array = []
	var start := 0
	var scare_limit := 3
	var speed_mul := 1.0


class Prop:
	var id := 0
	var kind := ""
	var floor := -1
	var x0 := 0.0
	var x1 := 0.0
	var state := 0
	var timer := 0.0
	var pulse := 0.0
	var cooldown := 0.0
	var link: Prop = null
	var lure_x := 0.0
	var pos := Vector3.ZERO
	var node: Node3D = null
	var parts := {}        # named nodes the game animates or hides
	var vy := 0.0
	var land_y := 0.0


class Level:
	var name := ""
	var place := ""
	var act := 1
	var floors: Array = []
	var portals: Array = []
	var props: Array = []
	var npcs: Array = []
	var exit_floor := 0
	var exit_x := 0.0
	var eye := Vector3.ZERO        # the perch
	var look := Vector3.ZERO       # where the scope starts
	var dist := 200.0
	var pool := AABB()
	var hedges: Array[AABB] = []
	var cover: Array = []          # [floor, x] spots with something solid between them and the rifle
	var sea_y := -13.5
	var time_limit := 360.0
	var wind_base := 2.2
	var wind_gust := 1.2

	func add_floor(x0: float, x1: float, y: float, interior: bool, lane_z: float, front_z: float) -> int:
		var f := Floor.new()
		f.id = floors.size()
		f.x0 = x0
		f.x1 = x1
		f.y = y
		f.interior = interior
		f.lane_z = lane_z
		f.front_z = front_z
		floors.append(f)
		return f.id

	func add_portal(fa: int, xa: float, fb: int, xb: float, travel: float, mid: Array[Vector3] = []) -> Portal:
		var p := Portal.new()
		p.id = portals.size()
		p.fa = fa
		p.xa = xa
		p.fb = fb
		p.xb = xb
		p.travel = travel
		p.path.append(pos3(fa, xa, 0.0))
		p.path.append_array(mid)
		p.path.append(pos3(fb, xb, 0.0))
		portals.append(p)
		return p

	func add_prop(kind: String, floor: int, x0: float, x1: float, pos: Vector3, node: Node3D = null) -> Prop:
		var p := Prop.new()
		p.id = props.size()
		p.kind = kind
		p.floor = floor
		p.x0 = x0
		p.x1 = x1
		p.pos = pos
		p.node = node
		props.append(p)
		return p

	static func stop(floor: int, x: float, pose: String, dur: float, clue := false, front := false) -> Stop:
		var s := Stop.new()
		s.floor = floor
		s.x = x
		s.pose = pose
		s.dur = dur
		s.clue = clue
		s.front = front
		return s

	func add_npc(name: String, role: int, look: String, route: Array, start := 0) -> NpcDef:
		var d := NpcDef.new()
		d.name = name
		d.role = role
		d.look = look
		d.route = route
		d.start = start
		npcs.append(d)
		return d

	## World position of a point on a floor. front 0..1 blends from the walking lane to the edge.
	func pos3(floor: int, x: float, front: float) -> Vector3:
		var f: Floor = floors[floor]
		return Vector3(x, f.y, lerpf(f.lane_z, f.front_z, front))

	## Breadth-first search over portals. Returns the first portal to take, or null.
	func next_portal(from: int, to: int) -> Portal:
		if from == to:
			return null
		var first := {}
		var queue: Array[int] = [from]
		var seen := {from: true}
		while not queue.is_empty():
			var cur: int = queue.pop_front()
			for p: Portal in portals:
				var other := -1
				if p.fa == cur:
					other = p.fb
				elif p.fb == cur:
					other = p.fa
				if other < 0 or seen.has(other):
					continue
				seen[other] = true
				first[other] = p if cur == from else first[cur]
				if other == to:
					return first[other]
				queue.append(other)
		return null

	func reachable(from: int, to: int) -> bool:
		return from == to or next_portal(from, to) != null

	func rail_at(floor: int, x: float) -> Prop:
		for p: Prop in props:
			if p.kind == K_RAIL and p.floor == floor and x >= p.x0 - 0.2 and x <= p.x1 + 0.2:
				return p
		return null

	## The floor a disturbance at (x, y) belongs to, preferring the listener's own floor on a tie.
	func nearest_floor(x: float, y: float, prefer: int) -> int:
		var best := prefer
		var bd := 1e9
		for f: Floor in floors:
			if x < f.x0 - 1.0 or x > f.x1 + 1.0:
				continue
			var d := absf(f.y - y) + (0.0 if f.id == prefer else 0.4) + (1.5 if f.interior else 0.0)
			if y < f.y - 0.5:
				d += 3.0
			if d < bd:
				bd = d
				best = f.id
		return best
