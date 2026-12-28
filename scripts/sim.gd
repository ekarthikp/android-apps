extends RefCounted
# The rules of a contract: routines, senses, suspicion, accidents, alarms and the payout.
# Routines, trigger rules and scores come from rules-kotlin/core/Engine.kt. The senses do not: here
# people see through a cone with real sight lines, take a moment to react, startle at noise, and the
# alarm spreads by shout and radio instead of reaching everyone at once.

const Lv = preload("res://scripts/level.gd")
const Figure = preload("res://scripts/figure.gd")

const AI_PATROL := 0
const AI_DISTRACTED := 1
const AI_SUSPICIOUS := 2
const AI_INVESTIGATING := 3
const AI_ALERTED := 4
const AI_EVACUATING := 5
const AI_DEAD := 6
const AI_GONE := 7

const C_BULLET := 0
const C_FALL := 1
const C_ELECTRIC := 2
const C_CRUSH := 3

const N_BULLET := 0      # a round landing nearby: suspicion, and enough of them raises the alarm
const N_ACCIDENT := 1    # breaking glass, a falling load, a body dropping: investigate, never evacuate

const F_NONE := 0
const F_VOID := 1
const F_EVACUATED := 2
const F_EXPIRED := 3
const F_NO_ROUNDS := 4
const F_ABORT := 7

const RIDER_NO_FLESH := 1
const RIDER_CONCEALED := 2
const RIDER_SINGLE := 4
const RIDERS := [RIDER_NO_FLESH, RIDER_CONCEALED, RIDER_SINGLE]

const PLAY := 0
const ENDING := 1
const DONE := 2

const P_BULLET := 0      # delayed reactions waiting out a reaction time
const P_ACCIDENT := 1
const P_ALERT := 2
const P_RADIO := 3
const P_SHOCK := 4       # he has watched, or heard, someone die in an accident

const CLOSE_IMPACT := 0.45   # share of a round's noise radius inside which it is plainly gunfire

const DUTY_NONE := 0
const DUTY_COVER := 1
const DUTY_ESCORT := 2

const VIEW_RANGE := 16.0
const VIEW_COS := 0.47   # cosine of the half-angle of sight, about 62 degrees
const NEAR_SENSE := 2.5
const ACCEL_WALK := 2.2  # m/s^2
const DECEL_WALK := 3.2
const ACCEL_RUN := 5.5
const DECEL_RUN := 7.0


class Npc:
	var id := 0
	var def: Lv.NpcDef
	var fig: Figure
	var ai := 0
	var floor := 0
	var x := 0.0
	var facing := 1
	var pose := "idle"
	var alive := true
	var route_idx := 0
	var at_stop := false
	var stop_t := 0.0
	var front := false
	var front_k := 0.0
	var goal_floor := 0
	var goal_x := 0.0
	var transit := 0.0
	var transit_total := 1.0
	var transit_portal: Lv.Portal = null
	var transit_to := 0
	var speed := 0.0
	var walk_phase := 0.0
	var flinch := 0.0
	var convulse := 0.0
	var sus_t := 0.0
	var sus_x := 0.0
	var sus_floor := 0
	var soft_sus := false
	var investigate_body := -1
	var lure_prop: Lv.Prop = null
	var scare := 0
	var vis_t := 0.0
	var cause := -1
	var headshot := false
	var body_hidden := false
	var body_reported := false
	var body_found := false
	var dead_t := 0.0
	var in_water := false
	var last_vy := 0.0
	var pos := Vector3.ZERO
	var yaw := 0.0
	var vel := 0.0            # speed along the floor right now, m/s
	var lean := 0.0
	var step_i := 0
	var react := 0.8          # this person's reaction time, seconds
	var notice := 0.0         # how long he has had something odd in view
	var notice_id := -1
	var gaze := Vector3.ZERO
	var startle := 0.0
	var back_t := 0.0
	var back_dir := 1
	var pending: Array = []   # [seconds left, kind, x, y]
	var duty := 0
	var cover_floor := 0
	var cover_x := 0.0
	var in_cover := false
	var aim_err := 0.7        # radians off the true bearing to the rifle
	var rush := false         # running to the scene of an accident, shaken


class Tally:
	var shots := 0
	var flesh_hits := 0
	var suspicions := 0
	var shocked := 0
	var accidents_guard := 0
	var guard_direct := 0
	var guard_found := 0
	var target_cause := -1
	var target_hidden := false
	var clue := false
	var evac := false


var level: Lv.Level
var host: Object                 # the game: sounds, particles, haptics
var world: Node3D
var rifle: Object
var riders := 0
var rng := RandomNumberGenerator.new()
var npcs: Array[Npc] = []
var tally := Tally.new()

var phase := PLAY
var time := 0.0
var real := 0.0
var time_left := 360.0
var wind := 0.0
var wind_dir := 1.0
var gust := 0.0
var gust_t := 9.0
var gust_phase := 9.0
var evac := false
var alert_level := 0
var pending_end := 0             # 1 success, 2 failure
var end_reason := 0
var end_delay := 0.0
var fade := 0.0
var extract_ready := false
var result := {}
var feed: Array = []             # [text, value, seconds left]
var caption := ["", "", 0.0]     # who, text, seconds left
var clue_t := 0.0
var ammo := 5
var reserve := 15
var reload_t := 0.0
var last_shot_t := -99.0
var rounds_in_flight := 0
var busy_cam := false            # the kill-cam is running; the ending waits for it
var script_t := 0.0
var script_step := 0
var endless := false            # title backdrop: routines only, no clock and no ending


func has_rider(r: int) -> bool:
	return (riders & r) != 0


func setup(lv: Lv.Level, game: Object, world_node: Node3D, rifle_cfg: Object, rider_mask: int, seed: int) -> void:
	level = lv
	host = game
	world = world_node
	rifle = rifle_cfg
	riders = rider_mask
	rng.seed = seed
	time_left = lv.time_limit
	wind_dir = 1.0 if rng.randf() < 0.5 else -1.0
	gust_t = rng.randf_range(7.0, 12.0)
	ammo = 1 if has_rider(RIDER_SINGLE) else rifle.mag_size
	reserve = 5 if has_rider(RIDER_SINGLE) else rifle.reserve
	for i in lv.npcs.size():
		var d: Lv.NpcDef = lv.npcs[i]
		var n := Npc.new()
		n.id = i
		n.def = d
		n.route_idx = d.start
		var s: Lv.Stop = d.route[d.start]
		n.floor = s.floor
		n.x = s.x
		n.at_stop = true
		n.stop_t = s.dur * rng.randf_range(0.6, 1.0)
		n.front = s.front
		n.front_k = 1.0 if s.front else 0.0
		n.pose = s.pose
		n.vis_t = 0.2 * float(i) / float(lv.npcs.size())
		n.facing = 1 if i % 2 == 0 else -1
		n.react = rng.randf_range(0.55, 1.05)
		n.aim_err = rng.randf_range(0.5, 0.9)
		n.fig = Figure.new()
		world.add_child(n.fig)
		n.fig.setup(d.look, n, i)
		npcs.append(n)
		_place(n, 0.0)
		n.fig.rotation.y = n.yaw


func target() -> Npc:
	for n in npcs:
		if n.def.role == Lv.R_TARGET:
			return n
	return null


func update(dt: float, rdt: float) -> void:
	time += dt
	real += rdt
	if phase == PLAY and pending_end == 0 and not endless:
		time_left -= dt
	_weather(dt)
	_props(dt)
	for n in npcs:
		_update_npc(n, dt)
	_perception(dt)
	_update_alert()
	if not endless:
		_script(rdt)
	if reload_t > 0.0:
		reload_t -= rdt
		if reload_t <= 0.0:
			var cap: int = 1 if has_rider(RIDER_SINGLE) else rifle.mag_size
			var take := mini(cap - ammo, reserve)
			ammo += take
			reserve -= take
	for f: Array in feed:
		f[2] -= rdt
	while not feed.is_empty() and feed[feed.size() - 1][2] <= 0.0:
		feed.pop_back()
	if caption[2] > 0.0:
		caption[2] -= rdt
	if not endless:
		_check_end(rdt)


# ------------------------------------------------------------------------------------------ weather

func _weather(dt: float) -> void:
	gust_t -= dt
	if gust_t <= 0.0:
		gust_t = rng.randf_range(15.0, 22.0)
		gust_phase = 0.0
	gust_phase += dt
	gust = smoothstep(0.0, 1.5, gust_phase) * (1.0 - smoothstep(4.0, 7.0, gust_phase))
	var n := 0.5 + 0.5 * sin(time * 0.21 * TAU * 0.5 + 1.7) * sin(time * 0.083 + 0.4)
	wind = wind_dir * (level.wind_base * (0.82 + 0.36 * n) + level.wind_gust * gust)


# -------------------------------------------------------------------------------------------- shots

## 0 fired, 1 not ready, 2 empty.
func try_fire(bolt_busy: bool) -> int:
	if phase != PLAY or pending_end == 2 or busy_cam:
		return 1
	if reload_t > 0.0 or bolt_busy:
		return 1
	if ammo <= 0:
		start_reload()
		return 2
	ammo -= 1
	tally.shots += 1
	last_shot_t = real
	return 0


func start_reload() -> void:
	var cap: int = 1 if has_rider(RIDER_SINGLE) else rifle.mag_size
	if reload_t > 0.0 or ammo >= cap or reserve <= 0:
		return
	reload_t = rifle.reload_time
	host.fx_sound("reload", Vector3.INF, 0.7)


## A round has struck something. Returns true if it stops there.
func on_hit(col: Object, pos: Vector3, normal: Vector3, dir: Vector3) -> bool:
	var kind: String = col.get_meta("kind", "solid")
	var surf: String = col.get_meta("surf", "stone")
	var ref: Variant = col.get_meta("ref") if col.has_meta("ref") else null
	match kind:
		"npc":
			var n: Npc = ref
			if n == null or not n.alive:
				return false
			_flesh_hit(n, int(col.get_meta("part", 0)), pos, dir)
			return true
		Lv.K_RAIL:
			if ref.state == 0:
				_break_rail(ref, pos)
			return false
		Lv.K_PANE:
			if ref.state != 0:
				return false
			_break_pane(ref, pos)
			return not rifle.pierce
		Lv.K_FUSE:
			_trigger_switch(ref, pos, normal)
			return true
		"rope":
			if ref.state == 0:
				_drop_load(ref, pos)
			return true
		Lv.K_LOAD:
			_surface_hit(pos, normal, surf, true)
			_shove(col, pos, dir)
			return true
		Lv.K_CAR:
			_surface_hit(pos, normal, "metal", false)
			if ref.state == 0:
				ref.state = 1
				ref.timer = 26.0
				ref.pulse = 0.0
			return true
		Lv.K_LAMP:
			if ref.state == 0:
				ref.state = 1
				ref.parts["bulb"].visible = false
				ref.parts["bulb"].get_meta("body").collision_layer = 0
				host.fx_shards(pos, Vector3(0.15, 0.15, 0.1), 8)
				host.fx_sound("glass", pos, 0.5)
				_noise(pos, 7.0 * rifle.loudness, N_BULLET)
			return true
		"breakable":
			col.get_parent().visible = false
			col.collision_layer = 0
			host.fx_shards(pos, Vector3(0.08, 0.1, 0.08), 6)
			host.fx_sound("glass", pos, 0.45)
			_noise(pos, 6.0 * rifle.loudness, N_BULLET)
			return true
		"water":
			host.fx_splash(pos, 0.6)
			return true
	_surface_hit(pos, normal, surf, true)
	_shove(col, pos, dir)
	return true


func _surface_hit(pos: Vector3, normal: Vector3, surf: String, loud: bool) -> void:
	var metal := surf == "metal"
	host.fx_hole(pos, normal, metal)
	host.fx_dust(pos, normal, surf)
	if metal:
		host.fx_sparks(pos, 9, Color(1.0, 0.84, 0.6))
		host.fx_sound("impact_metal", pos, 0.7)
	elif surf == "stone":
		host.fx_sound("chip", pos, 0.75)
	else:
		host.fx_sound("impact", pos, 0.7)
	if loud:
		_noise(pos, (11.0 if metal else 7.5) * rifle.loudness, N_BULLET)


## A round carries a little momentum into anything free to move.
func _shove(col: Object, pos: Vector3, dir: Vector3) -> void:
	var body := col as RigidBody3D
	if body != null and not body.freeze:
		body.apply_impulse(dir * 9.0, pos - body.global_position)


func _break_pane(p: Lv.Prop, pos: Vector3) -> void:
	p.state = 1
	p.node.visible = false
	p.node.get_meta("body").collision_layer = 0
	var size: Vector3 = (p.node.mesh as BoxMesh).size
	host.fx_shards(p.pos, size * 0.5, 26)
	host.fx_collapse(p.pos, size * 0.5, 0, 0, clampi(int(size.x * size.y * 1.2), 4, 12), Vector3(0.0, -0.5, -1.2), 0.6)
	host.fx_sound("glass", pos, 0.9)
	_noise(pos, 12.0 * rifle.loudness, N_BULLET)


func _leaning_on(n: Npc, rail: Lv.Prop) -> bool:
	return n.alive and n.transit <= 0.0 and n.pose == "lean" and n.floor == rail.floor and n.x >= rail.x0 - 0.2 and n.x <= rail.x1 + 0.2


func _in_hazard(n: Npc, h: Lv.Prop) -> bool:
	return n.alive and n.transit <= 0.0 and n.ai != AI_GONE and n.floor == h.floor and n.x >= h.x0 and n.x <= h.x1


func _under_load(n: Npc, p: Lv.Prop) -> bool:
	return n.alive and n.transit <= 0.0 and n.ai != AI_GONE and n.floor == p.floor and n.x >= p.x0 - 0.15 and n.x <= p.x1 + 0.15


func _break_rail(p: Lv.Prop, pos: Vector3) -> void:
	p.state = 1
	var glass: MeshInstance3D = p.parts["glass"]
	glass.visible = false
	glass.get_meta("body").collision_layer = 0
	p.parts["bar"].visible = false
	var span: float = p.x1 - p.x0
	host.fx_shards(p.pos, Vector3(span * 0.5, 0.5, 0.05), int(span * 5.0))
	# The pane goes, and the edge it was bolted into goes with it: glass first, then the concrete
	# of the upstand and the bar that was holding the fixings.
	host.fx_collapse(p.pos, Vector3(span * 0.5, 0.45, 0.04), 0, 0, clampi(int(span * 2.2), 6, 18), Vector3(0.0, 0.2, 2.2), 1.0)
	host.fx_collapse(p.pos + Vector3(0.0, -0.62, 0.05), Vector3(span * 0.4, 0.08, 0.1), clampi(int(span * 1.1), 4, 9), clampi(int(span * 0.5), 2, 4), 0, Vector3(0.0, 0.3, 1.5), 0.8)
	host.fx_sound("glass", pos, 1.0)
	host.fx_haptic("confirm")
	var took := false
	for m in npcs:
		if _leaning_on(m, p):
			kill(m, C_FALL, pos, Vector3.ZERO, 0)
			took = true
	if took:
		host.fx_beat(0.7)
	_noise(pos, 11.0 * rifle.loudness, N_ACCIDENT)


func _trigger_switch(p: Lv.Prop, pos: Vector3, normal: Vector3) -> void:
	var h: Lv.Prop = p.link
	host.fx_sparks(pos, 10, Color(1.0, 0.9, 0.6))
	if p.cooldown > 0.0:
		host.fx_sound("impact_metal", pos, 0.6)
		return
	p.cooldown = 24.0
	p.state = 1
	h.timer = 5.0
	host.fx_hole(pos, normal, true)
	host.fx_sound("zap", pos, 1.0)
	host.fx_beat(0.55)
	_noise(pos, 8.0 * rifle.loudness, N_ACCIDENT)


func _drop_load(p: Lv.Prop, pos: Vector3) -> void:
	p.state = 1
	p.vy = 0.0
	p.parts["struck"] = false
	p.parts["rope"].visible = false
	for c in p.parts["rope"].get_children():
		if c is StaticBody3D:
			c.collision_layer = 0
	# from here it is the physics engine's: a pallet and five loose slabs
	for b: RigidBody3D in p.parts["bodies"]:
		b.freeze = false
		b.sleeping = false
		b.angular_velocity = Vector3(rng.randf_range(-0.5, 0.5), 0.0, rng.randf_range(-0.5, 0.5))
	host.fx_sparks(pos, 8, Color(1.0, 0.86, 0.62))
	host.fx_sound("impact_metal", pos, 0.9)
	host.fx_beat(0.55)


# -------------------------------------------------------------------------------------------- props

func _props(dt: float) -> void:
	for p: Lv.Prop in level.props:
		match p.kind:
			Lv.K_FUSE:
				if p.cooldown > 0.0:
					p.cooldown -= dt
					if p.cooldown <= 0.0:
						p.state = 0
			Lv.K_HAZARD:
				if p.timer > 0.0:
					p.timer -= dt
					if rng.randf() < dt * 30.0:
						host.fx_sparks(Vector3(rng.randf_range(p.x0, p.x1), 0.05, p.pos.z + rng.randf_range(-1.6, 1.6)), 3, Color(0.66, 0.86, 1.0))
					for n in npcs:
						if _in_hazard(n, p) and n.convulse <= 0.0 and not level.floors[n.floor].interior:
							n.convulse = 0.8
							host.on_accident_begin(n)
			Lv.K_LOAD:
				if p.state == 1:
					_load_fall(p, dt)
			Lv.K_CAR:
				if p.state == 1:
					p.timer -= dt
					p.pulse -= dt
					if p.pulse <= 0.0:
						p.pulse = 2.0
						_lure_pulse(p)
					if p.timer <= 0.0:
						p.state = 0


func _load_fall(p: Lv.Prop, _dt: float) -> void:
	var body: RigidBody3D = p.node
	var y := body.global_position.y
	var vy := body.linear_velocity.y
	if not p.parts["struck"] and y <= 2.05:
		p.parts["struck"] = true
		for n in npcs:
			if _under_load(n, p):
				kill(n, C_CRUSH, body.global_position, Vector3.DOWN, 2)
	# first contact with the ground: the fall speed collapses. Everything scales with that speed.
	if (p.vy < -2.0 and vy > p.vy * 0.5) or y < 0.2:
		var hit := clampf(-p.vy / 7.0, 0.3, 1.2)
		p.state = 2
		var at := Vector3(body.global_position.x, p.land_y, body.global_position.z)
		host.shake(hit * 1.2, at)
		host.fx_sound("crash", at, hit)
		host.fx_haptic("recoil")
		for k in int(1.0 + hit * 3.0):
			host.fx_dust(at + Vector3(rng.randf_range(-0.8, 0.8), 0.25, rng.randf_range(-0.5, 0.5)), Vector3.UP, "stone")
		# the paving under it breaks up
		host.fx_collapse(at + Vector3(0.0, 0.2, 0.0), Vector3(0.9, 0.12, 0.7), int(4.0 + hit * 5.0), 0, 0, Vector3(0.0, 1.6, 0.0), hit)
		_noise(at, 18.0, N_ACCIDENT)
	p.vy = vy


func _lure_pulse(p: Lv.Prop) -> void:
	host.fx_sound("alarm", p.pos, 0.8)
	for n in npcs:
		if n.alive and n.ai == AI_DISTRACTED and n.lure_prop == p:
			return
	var best: Npc = null
	var bd := 46.0
	for n in npcs:
		if not n.alive or n.def.role != Lv.R_GUARD or n.ai != AI_PATROL or n.transit > 0.0:
			continue
		if not level.reachable(n.floor, p.floor):
			continue
		var d: float = absf(n.x - p.lure_x) + absf(level.floors[n.floor].y - level.floors[p.floor].y) * 2.0
		if d < bd:
			bd = d
			best = n
	if best != null:
		best.ai = AI_DISTRACTED
		best.lure_prop = p
		best.at_stop = false
		best.front = false
		best.goal_floor = p.floor
		best.goal_x = p.lure_x


# ------------------------------------------------------------------------------------------- people

func _floor_y(n: Npc) -> float:
	return level.floors[n.floor].y


func _resume(n: Npc) -> void:
	n.ai = AI_PATROL
	n.at_stop = false
	n.front = false
	n.lure_prop = null
	n.investigate_body = -1
	n.rush = false


## Moves toward (goal_floor, goal_x) through portals. True once there, or if there is no way.
## A goal floor of -1 is the road out. People have weight: they build up speed, brake to stop on
## their mark, and have to kill their momentum before turning round.
func _walk(n: Npc, dt: float, sp: float, move_pose: String) -> bool:
	var f: Lv.Floor = level.floors[n.floor]
	var gf := n.goal_floor
	var tx := n.goal_x
	if gf < 0:
		gf = level.exit_floor
		tx = level.exit_x
	var via: Lv.Portal = null
	if n.floor != gf:
		via = level.next_portal(n.floor, gf)
		if via == null:
			return true
		tx = via.xa if via.fa == n.floor else via.xb
	tx = clampf(tx, f.x0, f.x1)
	var dx := tx - n.x
	var dist := absf(dx)
	var through := via != null or n.goal_floor < 0     # a door, stairs or the gate: no need to stop
	if dist < 0.06 and (through or n.vel < 0.5):
		n.x = tx
		if via != null:
			n.transit_total = via.travel / n.def.speed_mul * (1.25 / maxf(sp, 1.25))
			n.transit = n.transit_total
			n.transit_portal = via
			n.transit_to = via.fb if via.fa == n.floor else via.fa
			return false
		if n.goal_floor < 0:
			_leave(n)
			return false
		n.vel = 0.0
		return true
	var running := sp > 3.0
	var acc := ACCEL_RUN if running else ACCEL_WALK
	var dec := DECEL_RUN if running else DECEL_WALK
	var dir := 1 if dx > 0.0 else -1
	var step := 0.0
	if dir != n.facing and n.vel > 0.4:
		n.vel = move_toward(n.vel, 0.0, dec * dt)
		step = n.vel * dt
		n.x = clampf(n.x + n.facing * step, f.x0, f.x1)
	else:
		n.facing = dir
		var cap := sp
		if not through:
			cap = minf(sp, sqrt(2.0 * dec * dist) + 0.12)
		n.vel = move_toward(n.vel, cap, (acc if cap > n.vel else dec) * dt)
		step = minf(dist, n.vel * dt)
		n.x += dir * step
	n.speed = maxf(n.vel, 0.05)
	n.walk_phase += step * (TAU / 2.6 if running else TAU / 1.5)
	n.front = false
	n.pose = move_pose
	return false


func _leave(n: Npc) -> void:
	var was := n.ai
	n.ai = AI_GONE
	n.fig.visible = false
	for a in n.fig.areas:
		a.collision_layer = 0
	if n.def.role == Lv.R_TARGET and was == AI_EVACUATING:
		_set_end(false, F_EVACUATED, 1.2)


func _place(n: Npc, dt: float) -> void:
	var want_yaw := n.yaw
	if n.transit > 0.0 and n.transit_portal != null:
		var p: Lv.Portal = n.transit_portal
		var u := 1.0 - n.transit / n.transit_total
		var pts: Array[Vector3] = p.path.duplicate()
		if p.fa != n.floor:
			pts.reverse()
		var total := 0.0
		for i in pts.size() - 1:
			total += pts[i].distance_to(pts[i + 1])
		var want := u * total
		var prev := n.pos
		for i in pts.size() - 1:
			var seg := pts[i].distance_to(pts[i + 1])
			if want <= seg or i == pts.size() - 2:
				n.pos = pts[i].lerp(pts[i + 1], clampf(want / maxf(seg, 0.001), 0.0, 1.0))
				var d := pts[i + 1] - pts[i]
				want_yaw = atan2(d.x, d.z)
				break
			want -= seg
		n.walk_phase += prev.distance_to(n.pos) * TAU / 1.5
	else:
		n.front_k = move_toward(n.front_k, 1.0 if n.front else 0.0, dt * 1.6)
		n.pos = level.pos3(n.floor, n.x, n.front_k)
		if n.startle > 0.0 or n.notice > 0.0:
			want_yaw = atan2(n.gaze.x - n.pos.x, n.gaze.z - n.pos.z)
		elif n.ai == AI_ALERTED and n.in_cover:
			# he faces the bay, hunting for the muzzle; the guess tightens with every round he hears
			want_yaw = n.aim_err * sin(time * 0.7 + n.id * 1.9)
		elif n.front or n.front_k > 0.5:
			want_yaw = 0.0
		elif n.speed > 0.0:
			want_yaw = PI * 0.5 * n.facing
		else:
			want_yaw = PI * 0.3 * n.facing
	if dt > 0.0:
		# turning has inertia: eased, with a capped rate
		var diff := angle_difference(n.yaw, want_yaw)
		var turn := clampf(diff * 7.0, -5.5, 5.5) * dt
		n.yaw = want_yaw if absf(turn) >= absf(diff) else n.yaw + turn
	else:
		n.yaw = want_yaw
	n.fig.position = n.pos
	n.fig.rotation.y = n.yaw


func _update_npc(n: Npc, dt: float) -> void:
	if n.ai == AI_GONE:
		return
	if not n.alive:
		_update_body(n, dt)
		return
	_run_pending(n, dt)
	if n.ai == AI_GONE:
		return
	if n.transit > 0.0:
		n.transit -= dt
		n.pose = "run" if n.ai == AI_EVACUATING or n.ai == AI_ALERTED else "walk"
		_place(n, dt)
		if n.transit <= 0.0:
			var p: Lv.Portal = n.transit_portal
			n.floor = n.transit_to
			n.x = p.xa if p.fa == n.floor else p.xb
			n.transit = 0.0
		_steps(n)
		n.fig.animate(n.pose, dt, n.walk_phase, 0.0)
		return
	if n.flinch > 0.0:
		n.flinch = maxf(0.0, n.flinch - dt * 2.5)
	var prev_vel := n.vel
	n.speed = 0.0
	if n.convulse > 0.0:
		n.convulse -= dt
		n.pose = "convulse"
		if rng.randf() < dt * 30.0:
			host.fx_sparks(n.pos + Vector3(rng.randf_range(-0.3, 0.3), rng.randf_range(0.2, 1.6), 0.0), 2, Color(0.66, 0.86, 1.0))
		if n.convulse <= 0.0:
			kill(n, C_ELECTRIC, n.pos, Vector3.ZERO, 0)
			return
		_finish(n, dt, prev_vel)
		return
	if n.startle > 0.0:
		# a loud noise: he ducks and turns to it before he decides anything
		n.startle -= dt
		n.pose = "flinch"
		n.front = false
		_finish(n, dt, prev_vel)
		return
	if n.back_t > 0.0:
		# too close to something heavy coming down: get clear first
		n.back_t -= dt
		var f: Lv.Floor = level.floors[n.floor]
		n.vel = move_toward(n.vel, 3.2, ACCEL_RUN * dt)
		var step := n.vel * dt
		n.x = clampf(n.x + n.back_dir * step, f.x0, f.x1)
		n.facing = n.back_dir
		n.speed = n.vel
		n.walk_phase += step * TAU / 2.6
		n.pose = "run"
		n.front = false
		n.at_stop = false
		_finish(n, dt, prev_vel)
		return
	if n.notice > 0.0 and (n.ai == AI_PATROL or n.ai == AI_DISTRACTED):
		# the double-take: he has seen something and has not yet worked out what
		n.pose = "idle"
		n.front = false
		_finish(n, dt, prev_vel)
		return
	match n.ai:
		AI_PATROL:
			_patrol(n, dt)
		AI_DISTRACTED:
			var p: Lv.Prop = n.lure_prop
			if not n.at_stop:
				n.goal_floor = p.floor
				n.goal_x = p.lure_x
				if _walk(n, dt, 1.9, "walk"):
					n.at_stop = true
					n.stop_t = 5.0
			else:
				n.pose = "kneel"
				n.facing = 1 if p.pos.x > n.x else -1
				n.stop_t -= dt
				if n.stop_t <= 0.0:
					p.state = 0
					_resume(n)
		AI_SUSPICIOUS:
			n.pose = "shock" if n.rush else "look"
			n.front = false
			n.sus_t -= dt
			if n.sus_t <= 0.0:
				if n.def.role == Lv.R_GUARD:
					n.ai = AI_INVESTIGATING
					n.at_stop = false
				else:
					if not n.soft_sus and n.def.route.size() > 1:
						n.route_idx = (n.route_idx + 1) % n.def.route.size()
					_resume(n)
		AI_INVESTIGATING:
			if not n.at_stop:
				n.goal_floor = n.sus_floor
				n.goal_x = n.sus_x
				# to an accident he runs; to an odd noise he walks
				if _walk(n, dt, 3.9 if n.rush else 2.1, "run" if n.rush else "walk"):
					n.at_stop = true
					n.stop_t = 5.5 if n.investigate_body >= 0 else (6.5 if n.rush else 3.5)
			else:
				if n.investigate_body >= 0:
					n.pose = "kneel"
				elif n.rush:
					# stands over it for a moment before he can make himself look properly
					n.pose = "shock" if n.stop_t > 3.6 else "look"
				else:
					n.pose = "look"
				n.stop_t -= dt
				if n.stop_t <= 0.0:
					if n.investigate_body >= 0:
						npcs[n.investigate_body].body_reported = true
					_resume(n)
		AI_ALERTED:
			var tg := target()
			if n.duty == DUTY_ESCORT and (tg == null or not tg.alive):
				n.duty = DUTY_COVER
				_pick_cover(n)
			if n.duty == DUTY_ESCORT:
				# stay on the principal's shoulder and leave with him
				if tg.ai == AI_GONE:
					n.goal_floor = -1
					_walk(n, dt, 4.6, "run")
				else:
					var tf: Lv.Floor = level.floors[tg.floor]
					n.goal_floor = tg.floor
					n.goal_x = clampf(tg.x - 1.5 * tg.facing, tf.x0, tf.x1)
					if n.floor == tg.floor and absf(n.x - n.goal_x) < 0.5 and tg.vel < 0.3:
						n.pose = "aim"
					elif _walk(n, dt, 4.6, "run"):
						n.pose = "aim"
			elif not n.in_cover:
				n.goal_floor = n.cover_floor
				n.goal_x = n.cover_x
				if _walk(n, dt, 3.8, "run"):
					n.in_cover = true
			else:
				n.pose = "cover"
		AI_EVACUATING:
			n.goal_floor = -1
			if _walk(n, dt, 4.3 * n.def.speed_mul, "run"):
				n.pose = "cower"
	if n.ai == AI_GONE:
		return
	_finish(n, dt, prev_vel)


## Settles speed, lean and footfalls for this frame, then poses the figure.
func _finish(n: Npc, dt: float, prev_vel: float) -> void:
	if n.speed <= 0.0:
		n.vel = move_toward(n.vel, 0.0, DECEL_RUN * dt)
	var a := (n.vel - prev_vel) / maxf(dt, 0.001)
	n.lean = lerpf(n.lean, clampf(a / 5.0, -1.0, 1.0), 1.0 - exp(-8.0 * dt))
	_steps(n)
	_place(n, dt)
	var gait := 1.0
	if n.pose == "run":
		gait = clampf(n.vel / 4.3, 0.35, 1.2)
	elif n.pose == "walk":
		gait = clampf(n.vel / 1.25, 0.3, 1.25)
	n.fig.animate(n.pose, dt, n.walk_phase, n.flinch, n.lean, gait)


func _steps(n: Npc) -> void:
	var i := int(floor(n.walk_phase / PI))
	if i != n.step_i:
		n.step_i = i
		host.fx_step(n.pos, n.pose == "run")


func _queue(n: Npc, kind: int, at: Vector3, delay: float) -> void:
	n.pending.append([delay, kind, at.x, at.y])


## Nobody reacts the instant something happens. Each stimulus waits out a reaction time first.
func _run_pending(n: Npc, dt: float) -> void:
	var i := n.pending.size() - 1
	while i >= 0:
		var p: Array = n.pending[i]
		p[0] -= dt
		if p[0] <= 0.0 and n.transit <= 0.0:
			n.pending.remove_at(i)
			match int(p[1]):
				P_ALERT, P_RADIO:
					_alert(n)
				P_BULLET:
					_react(n, N_BULLET, p[2], p[3])
				P_ACCIDENT:
					_react(n, N_ACCIDENT, p[2], p[3])
				P_SHOCK:
					_shock(n, p[2], p[3])
		i -= 1


func _look_yaw(n: Npc) -> float:
	return n.yaw + n.fig.bones["spine"].rotation.y + n.fig.bones["neck"].rotation.y


## True if nothing solid stands between two points. Glass does not count.
func _clear(a: Vector3, b: Vector3) -> bool:
	var q := PhysicsRayQueryParameters3D.create(a, b, 1 | 4)
	var hit := world.get_world_3d().direct_space_state.intersect_ray(q)
	return hit.is_empty() or (hit["position"] as Vector3).distance_to(b) < 0.35


## Sight: a cone about 125 degrees wide that follows the head, 16 m deep, blocked by walls.
## Inside arm's reach he does not need to be facing it.
func can_see(n: Npc, p: Vector3) -> bool:
	var eye := n.pos + Vector3(0.0, 1.62, 0.0)
	var d := p - eye
	var dist := d.length()
	if dist > VIEW_RANGE:
		return false
	if dist > NEAR_SENSE:
		var flat := Vector2(d.x, d.z)
		if absf(d.y) > flat.length() * 1.4:
			return false
		var yaw := _look_yaw(n)
		if flat.normalized().dot(Vector2(sin(yaw), cos(yaw))) < VIEW_COS:
			return false
	return _clear(eye, p)


func _patrol(n: Npc, dt: float) -> void:
	var d := n.def
	var s: Lv.Stop = d.route[n.route_idx]
	if not n.at_stop:
		n.goal_floor = s.floor
		n.goal_x = s.x
		if _walk(n, dt, 1.25 * d.speed_mul, "walk"):
			n.at_stop = true
			n.stop_t = s.dur
	else:
		var pose := s.pose
		if pose == "lean":
			var r := level.rail_at(n.floor, n.x)
			# he only settles onto the rail once he has reached it
			if r == null or r.state != 0:
				pose = "idle"
			elif n.front_k < 0.95:
				pose = "idle"
		n.front = s.front
		n.pose = pose
		n.stop_t -= dt
		if n.stop_t <= 0.0 and d.route.size() > 1:
			n.at_stop = false
			n.front = false
			n.route_idx = (n.route_idx + 1) % d.route.size()


func _update_body(n: Npc, dt: float) -> void:
	n.dead_t += dt
	var p: Vector3 = n.fig.pelvis_pos()
	n.pos = p
	var vy: float = n.fig.rag["pelvis"].linear_velocity.y if n.fig.rag.has("pelvis") else 0.0
	if n.last_vy < -3.0 and vy > -1.0 and not n.in_water:
		# he hits the ground: everything scales with how hard
		var hit := clampf(-n.last_vy / 9.0, 0.3, 1.0)
		host.fx_sound("thud", p, hit)
		host.fx_dust(p, Vector3.UP, "stone")
		host.shake(hit * 0.7, p)
		_noise(p, 4.5 * hit, N_ACCIDENT)
	n.last_vy = vy
	var hide := false
	if not n.in_water:
		var in_pool := level.pool.grow(0.1).has_point(p)
		if in_pool or p.y < level.sea_y + 0.3:
			n.in_water = true
			n.fig.set_submerged(true)
			host.fx_splash(Vector3(p.x, -0.1 if in_pool else level.sea_y, p.z), clampf(-n.last_vy / 6.0, 0.6, 1.6))
			hide = true
	if not n.body_hidden and n.dead_t > 1.5:
		if p.y < -5.0:
			hide = true
		for h in level.hedges:
			if h.has_point(p) and n.fig.rag_speed() < 0.4:
				hide = true
	if hide and not n.body_hidden:
		n.body_hidden = true
		if n.def.role == Lv.R_TARGET:
			tally.target_hidden = true


## cause decides what the world makes of it: a bullet is a crime scene, anything else is an accident.
func kill(n: Npc, cause: int, at: Vector3, dir: Vector3, part: int) -> void:
	if not n.alive:
		return
	n.alive = false
	n.ai = AI_DEAD
	n.cause = cause
	n.headshot = part == Figure.PART_HEAD
	n.convulse = 0.0
	var walk_v := Vector3(n.vel * n.facing * 0.8, 0.0, 0.0)
	match cause:
		C_BULLET:
			var hit_part := "neck" if part == Figure.PART_HEAD else "spine"
			n.fig.ragdoll(world, walk_v, Vector3.ZERO, hit_part, dir * 70.0)
		C_FALL:
			n.fig.ragdoll(world, Vector3(rng.randf_range(-0.3, 0.3), 0.3, 2.8), Vector3(3.4, 0.0, rng.randf_range(-0.5, 0.5)))
		C_ELECTRIC:
			n.fig.ragdoll(world, Vector3(rng.randf_range(-0.6, 0.6), 0.8, rng.randf_range(-0.3, 0.6)), Vector3(rng.randf_range(-2.0, 2.0), 0.0, rng.randf_range(-2.0, 2.0)))
		_:
			n.fig.ragdoll(world, Vector3(rng.randf_range(-0.9, 0.9), -3.0, 0.4), Vector3(rng.randf_range(-3.0, 3.0), 0.0, 1.0))
	host.on_kill(n, cause)
	var accident := cause != C_BULLET
	if n.def.role == Lv.R_TARGET:
		if accident:
			tally.target_cause = cause
			add_feed("NATURAL CAUSES", 0)
			host.fx_haptic("confirm")
			host.fx_sound("confirm", Vector3.INF, 0.5)
			say("CLAIRE", "Natural causes. No fault. The claim clears.")
			extract_ready = true
			_set_end(true, F_NONE, 5.0)
		else:
			_set_end(false, F_VOID, 2.4)
	else:
		if accident:
			tally.accidents_guard += 1
			add_feed("Collateral, no fault", 1500)
		else:
			tally.guard_direct += 1
			add_feed("Direct hit, head" if n.headshot else "Direct hit", -1500)
			host.fx_beat(0.6)
	_witness(n)


func _flesh_hit(n: Npc, part: int, pos: Vector3, dir: Vector3) -> void:
	tally.flesh_hits += 1
	host.fx_sound("flesh", pos, 0.8)
	host.fx_dust(pos, -dir, "flesh")
	if part >= Figure.PART_BODY:
		kill(n, C_BULLET, pos, dir, part)
		return
	n.flinch = 1.0
	if n.def.role == Lv.R_TARGET:
		add_feed("Ballistic trauma on the insured", 0)
		_set_end(false, F_VOID, 2.4)
	_alert(n)


## Who noticed a death. Seeing it takes a clear line of sight inside the cone; hearing it takes
## being close. Either way the reaction comes a beat later. What they make of it depends on what
## it was: a man shot in front of them is a shooting, and they know it. A man who went over a
## rail or under a load is an accident: they run to him, shaken, with no idea anyone is watching.
func _witness(v: Npc) -> void:
	var p: Vector3 = v.fig.chest_pos()
	var scene := v.pos
	if v.cause == C_FALL:
		scene = Vector3(v.pos.x, 0.0, v.pos.z)     # where he came down, not where he went over
	for o in npcs:
		if o == v or not o.alive or o.ai == AI_GONE:
			continue
		var d := o.pos.distance_to(v.pos)
		var sees := o.transit <= 0.0 and can_see(o, p)
		if sees:
			o.gaze = p
			o.notice = maxf(o.notice, 0.2)
		if v.cause == C_BULLET:
			if sees:
				_queue(o, P_ALERT, v.pos, rng.randf_range(0.35, 0.8))
			elif d < 7.0:
				_queue(o, P_BULLET, v.pos, rng.randf_range(0.3, 0.7))
		else:
			# a rail giving way or a load coming down carries; a man dropping in a puddle does not
			var earshot := 9.0 if v.cause == C_ELECTRIC else 15.0
			if level.floors[o.floor].interior:
				earshot *= 0.6
			if sees or d < earshot:
				_queue(o, P_SHOCK, scene, o.react * rng.randf_range(0.6, 1.0) + (0.0 if sees else 0.4))


## He has seen or heard someone die in what looks like an accident. He freezes, hands coming up,
## and then a guard runs to the place. Nothing in this tells him about a rifle across the bay.
func _shock(n: Npc, x: float, y: float) -> void:
	if not n.alive or n.transit > 0.0:
		return
	if n.ai == AI_ALERTED or n.ai == AI_EVACUATING or n.ai == AI_DEAD or n.ai == AI_GONE:
		return
	n.facing = 1 if x >= n.x else -1
	n.rush = true
	n.soft_sus = true
	n.sus_t = 0.9 if n.def.role == Lv.R_GUARD else 3.2
	n.ai = AI_SUSPICIOUS
	n.sus_x = x
	n.sus_floor = level.nearest_floor(x, y, n.floor)
	if not level.reachable(n.floor, n.sus_floor):
		n.sus_floor = n.floor
	var sf: Lv.Floor = level.floors[n.sus_floor]
	n.sus_x = clampf(n.sus_x, sf.x0, sf.x1)
	n.investigate_body = -1
	n.at_stop = false
	n.front = false
	n.lure_prop = null
	tally.shocked += 1


## A sound at a point. Anyone in earshot startles at once, harder the closer it is, turns to it,
## and only then decides what it was. Walls halve it.
func _noise(at: Vector3, radius: float, kind: int) -> void:
	for n in npcs:
		if not n.alive or n.ai == AI_GONE:
			continue
		var r := radius * 0.6 if level.floors[n.floor].interior else radius
		var d := (n.pos + Vector3(0.0, 0.9, 0.0)).distance_to(at)
		if d > r:
			continue
		if n.ai == AI_ALERTED:
			n.aim_err = maxf(0.06, n.aim_err * 0.6)
			continue
		if n.ai == AI_EVACUATING or n.transit > 0.0:
			continue
		var close := 1.0 - d / r
		n.startle = maxf(n.startle, 0.25 + 0.45 * close)
		n.gaze = at
		if kind == N_ACCIDENT and radius >= 15.0 and d < 6.5:
			n.back_t = 0.8
			n.back_dir = 1 if n.x >= at.x else -1
		var what := P_ACCIDENT
		if kind == N_BULLET:
			# Far enough off, a crack and a puff of dust could be anything, and it takes several to
			# add up. Close enough to feel the grit, it is a round, and he is being shot at.
			what = P_ALERT if d <= radius * CLOSE_IMPACT else P_BULLET
		_queue(n, what, at, n.startle + n.react * rng.randf_range(0.2, 0.5))


func _react(n: Npc, kind: int, x: float, y: float) -> void:
	if not n.alive or n.transit > 0.0:
		return
	if n.ai == AI_ALERTED or n.ai == AI_EVACUATING or n.ai == AI_DEAD or n.ai == AI_GONE:
		return
	n.facing = 1 if x >= n.x else -1
	if kind == N_BULLET:
		n.scare += 1
		tally.suspicions += 1
		if n.scare >= n.def.scare_limit:
			_alert(n)
			return
		n.soft_sus = false
		n.sus_t = 1.5
	else:
		if n.ai == AI_INVESTIGATING or n.ai == AI_SUSPICIOUS:
			return
		n.soft_sus = true
		n.sus_t = 1.0
	n.ai = AI_SUSPICIOUS
	n.sus_x = x
	n.sus_floor = level.nearest_floor(x, y, n.floor)
	if not level.reachable(n.floor, n.sus_floor):
		n.sus_floor = n.floor
	n.investigate_body = -1
	n.at_stop = false
	n.front = false
	n.lure_prop = null


## This person now knows there is a shooter. He acts on it, and the word starts to spread.
func _alert(n: Npc) -> void:
	if not n.alive or n.ai == AI_ALERTED or n.ai == AI_EVACUATING or n.ai == AI_GONE:
		return
	n.at_stop = false
	n.front = false
	n.lure_prop = null
	n.investigate_body = -1
	n.notice = 0.0
	n.startle = 0.0
	n.back_t = 0.0
	n.rush = false
	if n.def.role == Lv.R_TARGET:
		n.ai = AI_EVACUATING
	else:
		n.ai = AI_ALERTED
		n.duty = DUTY_NONE
		n.in_cover = false
	_raise_alarm(n)
	_duties()


## The alarm is not telepathy. People near enough hear the shout; the rest get it over the radio
## a second or three later, and the insured hears last.
func _raise_alarm(src: Npc) -> void:
	if not evac:
		evac = true
		tally.evac = true
		host.fx_sound("sting", Vector3.INF, 1.0)
		add_feed("EVACUATION", 0)
		say("CLAIRE", "That's a confirmed alarm. The payout dies if the insured reaches the road.")
	for m in npcs:
		if m == src or not m.alive or m.ai == AI_GONE or m.ai == AI_ALERTED or m.ai == AI_EVACUATING:
			continue
		var told := false
		for p: Array in m.pending:
			if int(p[1]) == P_RADIO:
				told = true
		if told:
			continue
		var d := m.pos.distance_to(src.pos)
		var delay := rng.randf_range(1.4, 3.0)
		if d < 12.0:
			delay = 0.4 + d / 18.0
		elif m.def.role == Lv.R_TARGET:
			delay = rng.randf_range(2.2, 3.6)
		_queue(m, P_RADIO, src.pos, delay)


## One guard goes to the insured and leaves with him. The rest get something solid between
## themselves and the bay.
func _duties() -> void:
	var tg := target()
	var want_escort := tg != null and tg.alive and tg.ai != AI_GONE
	var have := false
	for n in npcs:
		if n.alive and n.ai == AI_ALERTED and n.duty == DUTY_ESCORT:
			have = true
	var nearest := -1
	if want_escort and not have:
		var best := 1e9
		for n in npcs:
			if not n.alive or n.def.role != Lv.R_GUARD or n.ai == AI_GONE or not level.reachable(n.floor, tg.floor):
				continue
			var c := _path_cost(n.floor, n.x, tg.floor, tg.x)
			if c < best:
				best = c
				nearest = n.id
	for n in npcs:
		if not n.alive or n.ai != AI_ALERTED or n.duty != DUTY_NONE:
			continue
		if n.id == nearest:
			n.duty = DUTY_ESCORT
		else:
			n.duty = DUTY_COVER
			_pick_cover(n)


func _path_cost(fa: int, xa: float, fb: int, xb: float) -> float:
	var cost := 0.0
	var guard := 0
	while fa != fb and guard < 6:
		guard += 1
		var via := level.next_portal(fa, fb)
		if via == null:
			return 1e6
		var here := via.xa if via.fa == fa else via.xb
		cost += absf(xa - here) + via.travel * 2.0
		xa = via.xb if via.fa == fa else via.xa
		fa = via.fb if via.fa == fa else via.fa
	return cost + absf(xa - xb)


func _pick_cover(n: Npc) -> void:
	var best := 1e9
	n.cover_floor = n.floor
	n.cover_x = n.x
	for c: Array in level.cover:
		if not level.reachable(n.floor, c[0]):
			continue
		var cost := _path_cost(n.floor, n.x, c[0], c[1])
		for m in npcs:
			if m != n and m.alive and m.ai == AI_ALERTED and m.duty == DUTY_COVER and m.cover_floor == c[0] and absf(m.cover_x - c[1]) < 0.5:
				cost += 8.0
		if cost < best:
			best = cost
			n.cover_floor = c[0]
			n.cover_x = c[1]


## Finding bodies. A guard has to actually see one, hold it in view for his reaction time, and
## only then does he know what he is looking at.
func _perception(dt: float) -> void:
	for o in npcs:
		if not o.alive or o.transit > 0.0:
			continue
		o.vis_t -= dt
		if o.vis_t > 0.0:
			continue
		o.vis_t = 0.2
		if o.ai == AI_ALERTED or o.ai == AI_EVACUATING or o.ai == AI_GONE or o.startle > 0.0:
			continue
		var seen: Npc = null
		for b in npcs:
			if b.alive or b.body_hidden or b.body_reported or b.ai == AI_GONE or b.dead_t < 0.7:
				continue
			if b.cause != C_BULLET and (o.def.role != Lv.R_GUARD or o.ai == AI_INVESTIGATING):
				continue
			if can_see(o, b.pos + Vector3(0.0, 0.25, 0.0)):
				seen = b
				break
		if seen == null:
			o.notice = maxf(0.0, o.notice - 0.3)
			if o.notice <= 0.0:
				o.notice_id = -1
			continue
		if o.notice_id != seen.id:
			o.notice_id = seen.id
			o.notice = 0.0
		o.notice += 0.2
		o.gaze = seen.pos
		if o.notice < o.react:
			continue
		o.notice = 0.0
		o.notice_id = -1
		if seen.cause == C_BULLET:
			if not seen.body_found:
				seen.body_found = true
				tally.guard_found += 1
				add_feed("Body found, gunshot", -1500)
			_alert(o)
		else:
			var of: Lv.Floor = level.floors[o.floor]
			seen.body_found = true
			o.ai = AI_INVESTIGATING
			o.at_stop = false
			o.front = false
			o.sus_x = clampf(seen.pos.x, of.x0, of.x1)
			o.sus_floor = o.floor
			o.investigate_body = seen.id


func _update_alert() -> void:
	var lv := 0
	if evac:
		lv = 2
	else:
		for n in npcs:
			if n.alive and (n.ai == AI_SUSPICIOUS or n.ai == AI_INVESTIGATING or n.startle > 0.0 or n.notice > 0.0 or not n.pending.is_empty()):
				lv = 1
				break
	alert_level = lv


# ------------------------------------------------------------------------------------------- script

func say(who: String, text: String) -> void:
	caption = [who, text, 6.0]


func add_feed(text: String, value: int) -> void:
	feed.push_front([text, value, 5.0])
	if feed.size() > 5:
		feed.pop_back()


func _script(rdt: float) -> void:
	script_t += rdt
	if script_step == 0 and script_t > 1.2:
		script_step = 1
		say("", "[Drag to aim. Tap + for the scope. Hold BREATH, press FIRE, release to shoot.]")
	elif script_step == 1 and script_t > 8.5:
		script_step = 2
		say("CLAIRE", "He's raising champagne over a pool paid for by drowned people, Nadia.")
	elif script_step == 2 and script_t > 17.0:
		script_step = 3
		say("CLAIRE", "No blood on the marble. Let the balcony keep its reputation.")


## The clue is seen by watching: hold the scope on him while he burns the sheets.
func watch(aim_point: Vector3, mag: float, rdt: float) -> void:
	if tally.clue or phase != PLAY:
		return
	var tg := target()
	if tg == null or not tg.alive or not tg.at_stop or tg.ai != AI_PATROL:
		return
	var s: Lv.Stop = tg.def.route[tg.route_idx]
	if not s.clue:
		return
	if mag >= 2.4 and aim_point.distance_to(tg.fig.chest_pos()) < 2.6:
		clue_t += rdt
	else:
		clue_t = maxf(0.0, clue_t - rdt * 0.5)
	if clue_t >= 2.0:
		tally.clue = true
		add_feed("Clue: the calibration sheets", 2500)
		say("", "[Bielski trembles at the water, then burns seismic calibration sheets. Claire said he kept no records.]")
		host.fx_haptic("tick")


# ------------------------------------------------------------------------------------------- ending

func _set_end(success: bool, reason: int, delay: float) -> void:
	if pending_end != 0:
		# a voided claim overrides a success that has not been filed yet
		if not (pending_end == 1 and not success and reason == F_VOID):
			return
	pending_end = 1 if success else 2
	end_reason = reason
	end_delay = delay
	if not success:
		extract_ready = false


func extract() -> void:
	if extract_ready and pending_end == 1:
		end_delay = 0.0


func abort() -> void:
	if phase != PLAY:
		return
	pending_end = 2
	end_reason = F_ABORT
	phase = DONE
	result = _build_result()


func _check_end(rdt: float) -> void:
	if phase == ENDING:
		fade = minf(1.0, fade + rdt / 1.1)
		if fade >= 1.0:
			phase = DONE
			result = _build_result()
		return
	if phase == DONE:
		return
	if pending_end != 0:
		end_delay -= rdt
		if end_delay <= 0.0 and not busy_cam:
			phase = ENDING
			host.fx_sound("win" if pending_end == 1 else "lose", Vector3.INF, 0.9)
		return
	if time_left <= 0.0:
		_set_end(false, F_EXPIRED, 0.8)
	elif ammo == 0 and reserve == 0 and rounds_in_flight == 0 and real - last_shot_t > 7.0:
		var busy := false
		for p: Lv.Prop in level.props:
			if (p.kind == Lv.K_LOAD and p.state == 1) or (p.kind == Lv.K_HAZARD and p.timer > 0.0):
				busy = true
		for n in npcs:
			if n.alive and n.convulse > 0.0:
				busy = true
		if not busy:
			_set_end(false, F_NO_ROUNDS, 1.0)


static func fail_title(reason: int) -> String:
	match reason:
		F_VOID: return "CLAIM VOID"
		F_EVACUATED: return "INSURED EVACUATED"
		F_EXPIRED: return "WINDOW CLOSED"
		F_NO_ROUNDS: return "OUT OF ROUNDS"
	return "CONTRACT ABANDONED"


static func fail_body(reason: int) -> String:
	match reason:
		F_VOID: return "Confirmed ballistic trauma on the insured. The escrow freezes and the victims get nothing."
		F_EVACUATED: return "The compound locked down and the insured left by road. The policy stays in force."
		F_EXPIRED: return "The audit window closed with the policy still in force."
		F_NO_ROUNDS: return "Nothing left to chamber. The insured finishes the evening."
	return "You broke down the rifle and left the perch."


static func cause_name(cause: int, hidden: bool) -> String:
	match cause:
		C_FALL: return "Structural failure, body not recovered" if hidden else "Structural failure"
		C_ELECTRIC: return "Electrical fault"
		C_CRUSH: return "Falling load, body under the debris" if hidden else "Falling load"
	return "Ballistic trauma"


static func rider_name(r: int) -> String:
	match r:
		RIDER_NO_FLESH: return "No Direct Flesh Hits"
		RIDER_CONCEALED: return "Body Concealed"
	return "Single Chambered Round"


static func rider_desc(r: int) -> String:
	match r:
		RIDER_NO_FLESH: return "No round may touch a body, guard or insured."
		RIDER_CONCEALED: return "The insured's body must end up out of sight: water, ravine or rubble."
	return "One round in the chamber. Reload after every shot, six rounds total."


static func rider_mult(r: int) -> float:
	match r:
		RIDER_NO_FLESH: return 1.25
		RIDER_CONCEALED: return 1.25
	return 1.5


func _build_result() -> Dictionary:
	var r := {"success": pending_end == 1, "reason": end_reason, "shots": tally.shots, "clue": tally.clue,
		"time": real, "lines": [], "payout": 0, "grade": "-", "status": "", "body": ""}
	if not r["success"]:
		r["status"] = fail_title(end_reason)
		r["body"] = fail_body(end_reason)
		return r
	var lines: Array = r["lines"]
	var total := 0.0
	var add := func(text: String, v: int) -> void:
		lines.append([text, v])
	var items: Array = []
	items.append(["Base escrow, Act I", 12000 + 2000 * level.act])
	var cause_pay := 0
	match tally.target_cause:
		C_FALL: cause_pay = 4000
		C_ELECTRIC: cause_pay = 3000
		C_CRUSH: cause_pay = 3500
	items.append([cause_name(tally.target_cause, tally.target_hidden), cause_pay])
	if tally.target_hidden:
		items.append(["Body concealed", 2500])
	if tally.accidents_guard > 0:
		items.append(["Collateral accidents x%d" % tally.accidents_guard, 1500 * tally.accidents_guard])
	if tally.clue:
		items.append(["Clue observed", 2500])
	if tally.suspicions == 0:
		items.append(["Uncontested: no suspicion raised", 2000])
	if tally.shots <= 2:
		items.append(["Economy: two rounds or fewer", 2000])
	elif tally.shots <= 4:
		items.append(["Economy: four rounds or fewer", 1000])
	items.append(["Window remaining", int(maxf(0.0, time_left) * 15.0)])
	if tally.guard_direct > 0:
		items.append(["Direct hits on guards x%d" % tally.guard_direct, -1500 * tally.guard_direct])
	if tally.guard_found > 0:
		items.append(["Gunshot bodies found x%d" % tally.guard_found, -1500 * tally.guard_found])
	for it: Array in items:
		add.call(it[0], it[1])
		total += it[1]
	var mult := 1.0
	if not tally.evac:
		mult *= 1.4
		lines.append(["No evacuation  x1.4", 0])
	for rd: int in RIDERS:
		if not has_rider(rd):
			continue
		var ok := true
		if rd == RIDER_NO_FLESH:
			ok = tally.flesh_hits == 0
		elif rd == RIDER_CONCEALED:
			ok = tally.target_hidden
		if ok:
			mult *= rider_mult(rd)
			lines.append(["Rider: %s  x%s" % [rider_name(rd), rider_mult(rd)], 0])
		else:
			lines.append(["Rider breached: %s" % rider_name(rd), 0])
	var payout := maxi(0, int(total * mult))
	r["payout"] = payout
	var grade := "C"
	if payout >= 36000:
		grade = "S"
	elif payout >= 27000:
		grade = "A"
	elif payout >= 19000:
		grade = "B"
	r["grade"] = grade
	r["status"] = {"S": "PAID IN FULL", "A": "PAID", "B": "PARTIAL DISBURSEMENT", "C": "CONTESTED"}[grade]
	return r
