extends Node3D
# One contract: the lit world, the rifle and scope, touch and gyro input, rounds in flight,
# the kill-cam, and the rules (sim.gd) that judge it all.

const Stage = preload("res://scripts/stage.gd")
const Sim = preload("res://scripts/sim.gd")
const Aim = preload("res://scripts/aim.gd")
const Weapon = preload("res://scripts/weapon.gd")
const Fx = preload("res://scripts/fx.gd")
const Sfx = preload("res://scripts/sfx.gd")
const Hud = preload("res://scripts/hud.gd")
const Kit = preload("res://scripts/kit.gd")
const Lv = preload("res://scripts/level.gd")
const Mats = preload("res://scripts/mats.gd")

signal finished(result: Dictionary)
signal pause_requested

const BASE_FOV := 0.3578            # 20.5 degrees across the frame at 1x
const SOUND_SPEED := 343.0
const TRAIL_LIFE := 0.7             # seconds a round's wake stays visible
const TRAIL_FROM := 104.0           # metres: nearer than this is inside the scope's near plane
# how far each kind of sound carries before it starts to fade, metres
const REF_DIST := {"glass": 30.0, "crash": 48.0, "alarm": 42.0, "zap": 24.0, "splash": 22.0, "impact": 13.0, "chip": 17.0,
	"impact_metal": 18.0, "thud": 11.0, "flesh": 8.0, "step": 4.0}

var settings := {"sens": 1.0, "gyro": false, "gyro_sens": 1.0, "haptics": true, "sound": true, "hint": true, "killcam": true, "fps": false, "low": false, "plain": false}
var riders := 0
var attract := false                # title backdrop: no input, slow pan
var headless := false               # tests: no audio or HUD
var no_sway := false                # tests: a perfectly still rifle
var seed_value := 20261228

var stage: Stage
var level: Lv.Level
var sim: Sim
var fx: Fx
var sfx: Sfx
var hud: Hud
var cam: Camera3D
var kill_cam: Camera3D
var rifle: Weapon.Rifle
var motion: Weapon.Motion
var touch := Aim.TouchAim.new()
var gyro := Aim.GyroAim.new()
var rng := RandomNumberGenerator.new()

var yaw := 0.0                      # aim, radians; positive is right
var pitch := 0.0                    # positive is up
var yaw_mid := 0.0
var pitch_mid := 0.0
var mag_idx := 0
var mag := 1.0
var scoped := 0.0
var aim_point := Vector3.ZERO
var aim_range := 212.0
var hint := Vector2.ZERO            # predicted impact from the cross-hair, mrad right and down
var bullets: Array = []
var shake_amt := 0.0
var fire_flash := 0.0
var blackout := 0.0                 # scope picture lost to recoil, 0..1
var glare := 0.0                    # veiling glare from the low sun, 0..1
var glare_dir := Vector2(-0.7, -0.5)
var beat_t := 0.0                   # seconds of slow motion still owed to a clean hit
var trails: Array = []              # wakes of rounds, fading
var play_t := 0.0
var ended := false

var kc_active := false
var kc_t := 0.0
var kc_dur := 4.2
var kc_victim: Sim.Npc = null
var kc_title := ""
var kc_offset := Vector3.ZERO

var buttons := {}
var pointers := {}
var breath_req := false
var key_breath := false
var pinch_d := 0.0
var units_per_dp := 1.0
var screen_w_dp := 900.0

var windsock: Node3D
var embers: CPUParticles3D
var motes: CPUParticles3D
var heart_t := 0.0
var bulb_on: Material
var bulb_off: Material


func _ready() -> void:
	rng.seed = seed_value
	stage = Stage.new()
	add_child(stage)
	stage.build()
	level = stage.level
	rifle = Weapon.adjuster()
	motion = Weapon.Motion.new(rifle, seed_value & 0xFFFF)

	cam = Camera3D.new()
	cam.keep_aspect = Camera3D.KEEP_WIDTH
	cam.near = 100.0
	cam.far = 3200.0
	cam.position = level.eye
	add_child(cam)
	cam.make_current()
	kill_cam = Camera3D.new()
	kill_cam.fov = 38.0
	kill_cam.near = 0.15
	kill_cam.far = 2500.0
	add_child(kill_cam)

	fx = Fx.new()
	add_child(fx)
	if sfx == null and not headless:
		sfx = Sfx.new()
		add_child(sfx)
	if sfx != null:
		sfx.haptics = settings["haptics"] and not attract
		sfx.set_enabled(settings["sound"])

	sim = Sim.new()
	sim.setup(level, self, stage, rifle, riders, seed_value)
	sim.endless = attract

	var to := level.look - level.eye
	yaw_mid = atan2(to.x, -to.z)
	pitch_mid = atan2(to.y, Vector2(to.x, to.z).length())
	yaw = yaw_mid
	pitch = pitch_mid
	_dress()
	if not headless and not attract:
		hud = Hud.new()
		hud.g = self
		var layer := CanvasLayer.new()
		layer.layer = 1
		add_child(layer)
		layer.add_child(hud)
	_layout()
	get_viewport().size_changed.connect(_layout)
	_apply_camera(0.0)


func _exit_tree() -> void:
	Engine.time_scale = 1.0


## Moving set dressing the rules do not care about.
func _dress() -> void:
	windsock = Node3D.new()
	windsock.position = Vector3(12.9, 12.3, -11.6)
	stage.add_child(windsock)
	Kit.cyl(windsock, 0.07, 0.2, 1.3, Vector3(0.75, 0.0, 0.0), Mats.cloth(Color(0.9, 0.35, 0.12)), {"rot": Vector3(0, 0, PI * 0.5), "segments": 8})
	var fade := Gradient.new()
	fade.set_color(0, Color(1, 1, 1, 0))
	fade.add_point(0.2, Color(1, 1, 1, 1))
	fade.add_point(0.8, Color(1, 1, 1, 1))
	fade.set_color(fade.get_point_count() - 1, Color(1, 1, 1, 0))
	embers = CPUParticles3D.new()
	var q := QuadMesh.new()
	q.size = Vector2(0.07, 0.07)
	q.material = Mats.sprite(true)
	embers.mesh = q
	embers.amount = 18
	embers.lifetime = 2.2
	embers.direction = Vector3.UP
	embers.spread = 18.0
	embers.initial_velocity_min = 0.5
	embers.initial_velocity_max = 1.3
	embers.color = Color(1.0, 0.55, 0.15)
	embers.color_ramp = fade
	embers.position = Vector3(-4.25, 0.9, 2.7)
	stage.add_child(embers)
	# dust and pollen hanging in the low sun over the terrace; it drifts with the wind and surges in gusts
	motes = CPUParticles3D.new()
	var mq := QuadMesh.new()
	mq.size = Vector2(0.055, 0.055)
	mq.material = Mats.sprite(true)
	motes.mesh = mq
	motes.amount = 50 if settings.get("low", false) else 150
	motes.lifetime = 9.0
	motes.preprocess = 9.0
	motes.emission_shape = CPUParticles3D.EMISSION_SHAPE_BOX
	motes.emission_box_extents = Vector3(38.0, 7.0, 9.0)
	motes.position = Vector3(1.0, 6.5, 2.0)
	motes.spread = 180.0
	motes.initial_velocity_min = 0.03
	motes.initial_velocity_max = 0.25
	motes.gravity = Vector3.ZERO
	motes.color = Color(1.0, 0.86, 0.6, 0.5)
	motes.color_ramp = fade
	motes.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	stage.add_child(motes)
	bulb_on = Mats.glow(Color(1.0, 0.7, 0.2), 4.0)
	bulb_off = Mats.solid(Color(0.9, 0.9, 0.85), 0.2)


func _layout() -> void:
	var vp := get_viewport().get_visible_rect().size
	var win := Vector2(DisplayServer.window_get_size())
	var px_per_unit := win.x / maxf(vp.x, 1.0)
	var density := 1.0
	if OS.has_feature("mobile"):
		density = maxf(1.0, float(DisplayServer.screen_get_dpi()) / 160.0)
	else:
		density = maxf(1.0, win.y / 420.0)
	units_per_dp = density / maxf(px_per_unit, 0.01)
	screen_w_dp = vp.x / units_per_dp
	# safe area, so nothing sits under a camera cut-out
	var safe := Rect2(Vector2.ZERO, vp)
	if OS.has_feature("mobile"):
		var sa := DisplayServer.get_display_safe_area()
		if sa.size.x > 0 and sa.size.y > 0:
			safe = Rect2(Vector2(sa.position) / px_per_unit, Vector2(sa.size) / px_per_unit).intersection(Rect2(Vector2.ZERO, vp))
	var l := safe.position.x + 22.0
	var r := safe.end.x - 22.0
	var b := safe.end.y - 18.0
	var t := safe.position.y + 14.0
	buttons = {
		"fire": {"pos": Vector2(r - 84.0, b - 92.0), "r": 66.0},
		"reload": {"pos": Vector2(r - 196.0, b - 46.0), "r": 34.0},
		"zin": {"pos": Vector2(r - 46.0, b - 352.0), "r": 38.0},
		"zout": {"pos": Vector2(r - 46.0, b - 262.0), "r": 38.0},
		"breath": {"pos": Vector2(l + 76.0, b - 86.0), "r": 60.0},
		"pause": {"pos": Vector2(r - 30.0, t + 28.0), "r": 30.0},
		"extract": {"pos": Vector2(vp.x * 0.5, b - 56.0), "r": 44.0},
	}
	for k: String in buttons:
		buttons[k]["down"] = false


# ---------------------------------------------------------------------------------------------- input

func _button_at(p: Vector2) -> String:
	for k: String in buttons:
		if k == "extract" and not sim.extract_ready:
			continue
		var bt: Dictionary = buttons[k]
		if p.distance_to(bt["pos"]) <= bt["r"] * 1.2:
			return k
	return ""


func _unhandled_input(ev: InputEvent) -> void:
	if attract or headless or ended or get_tree().paused:
		return
	if ev is InputEventScreenTouch:
		if ev.pressed:
			var role := _button_at(ev.position) if not kc_active else ""
			if role == "":
				role = "aim"
			pointers[ev.index] = {"role": role, "pos": ev.position, "slop": 0.0}
			match role:
				"aim":
					_recount_aim()
				"fire":
					buttons["fire"]["down"] = true
					touch.begin()
				"breath":
					breath_req = true
					buttons["breath"]["down"] = true
				"zin":
					zoom(1)
				"zout":
					zoom(-1)
				"reload":
					sim.start_reload()
				"pause":
					pause_requested.emit()
				"extract":
					sim.extract()
		elif pointers.has(ev.index):
			var role: String = pointers[ev.index]["role"]
			pointers.erase(ev.index)
			match role:
				"aim":
					_recount_aim()
				"fire":
					buttons["fire"]["down"] = false
					if _aimers() == 0:
						touch.end()
					fire()
				"breath":
					breath_req = false
					buttons["breath"]["down"] = false
	elif ev is InputEventScreenDrag and pointers.has(ev.index):
		var ptr: Dictionary = pointers[ev.index]
		var role: String = ptr["role"]
		if role != "aim" and role != "fire":
			return
		var d: Vector2 = ev.relative / units_per_dp
		ptr["pos"] = ev.position
		if role == "fire" and ptr["slop"] < Aim.FIRE_DEADZONE_DP:
			ptr["slop"] += d.length()
			return
		if role == "aim" and _aimers() >= 2:
			_pinch()
			return
		touch.move(d.x, d.y, maxf(_real_dt(get_process_delta_time()), 0.004))
	elif ev is InputEventMouseButton and ev.pressed:
		if ev.button_index == MOUSE_BUTTON_WHEEL_UP:
			zoom(1)
		elif ev.button_index == MOUSE_BUTTON_WHEEL_DOWN:
			zoom(-1)
	elif ev is InputEventKey and not ev.echo:
		match ev.keycode:
			KEY_SPACE:
				if ev.pressed:
					fire()
			KEY_SHIFT:
				key_breath = ev.pressed
			KEY_R:
				if ev.pressed:
					sim.start_reload()
			KEY_ESCAPE:
				if ev.pressed:
					pause_requested.emit()


func _aimers() -> int:
	var n := 0
	for k: int in pointers:
		if pointers[k]["role"] == "aim":
			n += 1
	return n


func _recount_aim() -> void:
	var n := _aimers()
	pinch_d = 0.0
	if n >= 1 and not touch.active:
		touch.begin()
	elif n == 0 and not buttons["fire"]["down"]:
		touch.end()


func _pinch() -> void:
	var pts: Array[Vector2] = []
	for k: int in pointers:
		if pointers[k]["role"] == "aim":
			pts.append(pointers[k]["pos"])
	if pts.size() < 2:
		return
	var d := pts[0].distance_to(pts[1])
	if pinch_d <= 0.0:
		pinch_d = d
		return
	if d > pinch_d * 1.22:
		zoom(1)
		pinch_d = d
	elif d < pinch_d / 1.22:
		zoom(-1)
		pinch_d = d


func zoom(step: int) -> void:
	var n := clampi(mag_idx + step, 0, rifle.mags.size() - 1)
	if n != mag_idx:
		mag_idx = n
		# working the zoom ring nudges the rifle
		motion.handling = maxf(motion.handling, 0.3)
		if sfx:
			sfx.play("click", 0.35, 1.4)
			sfx.buzz("tick")


func fire() -> void:
	if kc_active or ended:
		return
	var res := sim.try_fire(motion.bolt_t > 0.0)
	if res == 1:
		if sfx:
			sfx.buzz("deny")
		return
	if res == 2:
		if sfx:
			sfx.play("click", 0.7, 0.8)
			sfx.buzz("deny")
		return
	var dir := -cam.global_transform.basis.z
	var mv := Weapon.muzzle_velocity(rifle, dir)
	# a supersonic round drags a wake of condensed air behind it; a subsonic one barely marks the air
	var tr := {"pts": PackedVector3Array(), "born": PackedFloat32Array(), "gain": 1.0 if mv.length() > SOUND_SPEED * 1.05 else 0.3, "done": false}
	trails.append(tr)
	bullets.append({"pos": cam.global_position, "vel": mv, "t": 0.0, "acc": 0.0, "skip": [], "trail": tr})
	motion.fire(rng)
	fire_flash = 1.0
	if sfx:
		sfx.play("shot", 1.0, 1.0)
		sfx.play("bolt", 0.6, 1.0, 0.45)
		# what comes back off the far shore a moment later is only the low end
		sfx.play("shot", 0.12, 0.7, 1.25, true)
		sfx.buzz("trigger")
		sfx.buzz("recoil")


# ------------------------------------------------------------------------------- what the rules call

func listener() -> Vector3:
	return kill_cam.global_position if kc_active else level.eye


## Sounds out in the world: quieter with distance, late by the speed of sound, and dulled by
## the air when they come from far off. Each kind carries a different distance.
func fx_sound(name: String, pos: Vector3, vol: float) -> void:
	if sfx == null:
		return
	if pos == Vector3.INF:
		sfx.play(name, vol)
		return
	var d := maxf(listener().distance_to(pos), 1.0)
	var gain := clampf(pow(float(REF_DIST.get(name, 15.0)) / d, 0.6), 0.0, 1.0)
	sfx.play(name, vol * gain, 1.0, d / SOUND_SPEED, d > 45.0)


func fx_step(pos: Vector3, run: bool) -> void:
	fx_sound("step", pos, 0.5 if run else 0.28)
	if run:
		fx.puff(pos)


func fx_haptic(kind: String) -> void:
	if sfx:
		sfx.buzz(kind)


func fx_dust(pos: Vector3, normal: Vector3, surf: String) -> void:
	fx.dust(pos, normal, surf)


func fx_sparks(pos: Vector3, n: int, color: Color) -> void:
	fx.sparks(pos, n, color)


func fx_shards(center: Vector3, half: Vector3, n: int) -> void:
	fx.shards(center, half, n)


func fx_splash(pos: Vector3, power: float) -> void:
	fx.splash(pos, power)
	fx_sound("splash", pos, 0.9)


func fx_hole(pos: Vector3, normal: Vector3, metal: bool) -> void:
	fx.hole(pos, normal, metal)


## Something structural has failed: debris, dust, and a tremor that depends on how far off it was.
func fx_collapse(center: Vector3, half: Vector3, chunks: int, rebar: int, shards: int, push: Vector3, power: float) -> void:
	fx.collapse(center, half, chunks, rebar, shards, push, power)
	shake(0.9 * power, center)
	shake_amt = maxf(shake_amt, 0.07 * power)


## A short held moment after a shot that did exactly what it was meant to.
func fx_beat(seconds: float) -> void:
	if not attract:
		beat_t = maxf(beat_t, seconds)


## Shake falls off with distance from whichever camera is live. A pallet landing 200 m away does
## not move the scope; the same pallet ten metres from the kill-cam does.
func shake(amount: float, pos := Vector3.INF) -> void:
	var k := 1.0
	if pos != Vector3.INF:
		k = clampf(9.0 / maxf(listener().distance_to(pos), 1.0), 0.0, 1.0)
	shake_amt = maxf(shake_amt, amount * k)


func on_accident_begin(n: Sim.Npc) -> void:
	if n.def.role == Lv.R_TARGET:
		_start_killcam(n, "ELECTRICAL FAULT", 5.0)


func on_kill(n: Sim.Npc, cause: int) -> void:
	if n.def.role != Lv.R_TARGET or cause == Sim.C_BULLET:
		return
	_start_killcam(n, {Sim.C_FALL: "STRUCTURAL FAILURE", Sim.C_ELECTRIC: "ELECTRICAL FAULT", Sim.C_CRUSH: "FALLING LOAD"}[cause], 4.6)


func _start_killcam(n: Sim.Npc, title: String, dur: float) -> void:
	if kc_active or not settings["killcam"] or attract:
		return
	kc_active = true
	kc_t = 0.0
	kc_dur = dur
	kc_victim = n
	kc_title = title
	sim.busy_cam = true
	var side := 1.0 if n.pos.x < 6.0 else -1.0
	kc_offset = Vector3(5.5 * side, 1.2, 8.5)
	kill_cam.position = n.pos + kc_offset + Vector3(0, 1.0, 0)
	kill_cam.look_at(n.fig.chest_pos(), Vector3.UP)
	kill_cam.make_current()
	stage.set_shadow_range(true)
	breath_req = false
	pointers.clear()
	for k: String in buttons:
		buttons[k]["down"] = false
	touch.end()


func _end_killcam() -> void:
	kc_active = false
	sim.busy_cam = false
	cam.make_current()
	stage.set_shadow_range(false)


# --------------------------------------------------------------------------------------------- frames

func _real_dt(delta: float) -> float:
	return delta / maxf(Engine.time_scale, 0.05)


func aim_dir() -> Vector3:
	return Vector3(sin(yaw) * cos(pitch), sin(pitch), -cos(yaw) * cos(pitch))


## Points the rifle so that a round fired now lands on `world`, allowing for drop and wind.
func aim_at(world: Vector3) -> void:
	var to := world - level.eye
	var dist := to.length()
	var off := Weapon.solve(rifle, dist, sim.wind)
	var right := to.cross(Vector3.UP).normalized()
	var p := world + Vector3.UP * off[1] - right * off[0]
	to = p - level.eye
	yaw = atan2(to.x, -to.z)
	pitch = atan2(to.y, Vector2(to.x, to.z).length())
	_apply_camera(0.0)


func _apply_camera(rdt: float) -> void:
	var m_target: float = rifle.mags[mag_idx]
	if attract:
		m_target = 1.5
	if rdt > 0.0:
		var rate := log(8.0) / maxf(rifle.ads_time, 0.05) * 0.5
		mag = exp(move_toward(log(mag), log(m_target), rate * rdt))
	else:
		mag = m_target
	scoped = smoothstep(1.15, 2.2, mag)
	var punch := 1.0 + 0.035 * motion.kick
	cam.fov = rad_to_deg(Aim.zoomed_fov(BASE_FOV, mag / punch))
	var sx := 0.0
	var sy := 0.0
	if not no_sway and not attract:
		sx = (motion.sway_x + motion.recoil_x + motion.lag_x * 0.15) * 0.001
		sy = (motion.sway_y - motion.recoil_y + motion.bolt_dip + motion.lag_y * 0.15) * 0.001
	var sh := shake_amt * 0.0025
	cam.rotation = Vector3(pitch - sy + rng.randf_range(-sh, sh), -(yaw + sx) + rng.randf_range(-sh, sh), 0.0)


func _process(delta: float) -> void:
	var rdt := _real_dt(delta)
	play_t += rdt
	if attract:
		yaw = yaw_mid + 0.1 * sin(play_t * 0.07)
		pitch = pitch_mid + 0.012 * sin(play_t * 0.05)
	else:
		touch.tick(rdt)
		var k := Aim.rad_per_dp(BASE_FOV, mag, screen_w_dp) * float(settings["sens"])
		var dyaw := touch.take_x() * k
		var dpitch := -touch.take_y() * k
		if settings["gyro"] and not kc_active:
			var w := Input.get_gyroscope()
			gyro.feed(-w.y, w.x, rdt)
			var gk := 2.5 * float(settings["gyro_sens"]) / mag
			dyaw += gyro.take_yaw() * gk
			dpitch += gyro.take_pitch() * gk
		yaw = clampf(yaw + dyaw, yaw_mid - 0.34, yaw_mid + 0.34)
		pitch = clampf(pitch + dpitch, pitch_mid - 0.11, pitch_mid + 0.2)
		var hold := (breath_req or key_breath) and not kc_active
		motion.update(delta, rdt, scoped, hold, dyaw / maxf(rdt, 0.001) * 1000.0, dpitch / maxf(rdt, 0.001) * 1000.0)
	shake_amt = maxf(0.0, shake_amt - rdt * 2.2)
	fire_flash = maxf(0.0, fire_flash - rdt * 3.4)
	# the eye loses the picture at the shot and finds it again over about a quarter of a second
	blackout = smoothstep(0.0, 0.75, fire_flash) * scoped
	beat_t = maxf(0.0, beat_t - rdt)
	# low sun off to one side: the further the rifle swings towards it, the more it veils the glass
	var cb := cam.global_transform.basis
	var toward := -cb.z.dot(stage.sun_dir)
	glare = lerpf(glare, smoothstep(-0.56, -0.2, toward), 1.0 - exp(-6.0 * rdt))
	var gd := Vector2(cb.x.dot(stage.sun_dir), -cb.y.dot(stage.sun_dir))
	if gd.length() > 0.01:
		glare_dir = gd.normalized()
	_apply_camera(rdt)
	_update_aim_point()
	sim.watch(aim_point, mag, rdt)

	# slow time: the kill-cam, or a held breath
	var ts := 1.0
	if kc_active:
		ts = 0.28
	elif beat_t > 0.0:
		ts = 0.32
	elif motion.holding:
		# the higher the magnification, the deeper the focus: nothing at 1x, about half speed at 5x and up
		ts = lerpf(1.0, 0.55, smoothstep(1.5, 5.0, mag))
	Engine.time_scale = move_toward(Engine.time_scale, ts, rdt * (9.0 if ts < Engine.time_scale else 2.4))
	fx.wind = sim.wind
	fx.tick(delta)
	# wakes fade in real time, so the slow-motion beat does not leave one hanging in the air
	var ti := trails.size() - 1
	while ti >= 0:
		var born: PackedFloat32Array = trails[ti]["born"]
		if trails[ti]["done"] and (born.is_empty() or play_t - born[born.size() - 1] > TRAIL_LIFE):
			trails.remove_at(ti)
		ti -= 1
	fx.draw_trails(trails, cam.global_position, tan(deg_to_rad(cam.fov) * 0.5), play_t, TRAIL_LIFE)

	if kc_active:
		kc_t += rdt
		var v := kc_victim
		var focus: Vector3 = v.fig.chest_pos()
		var want := focus + kc_offset.rotated(Vector3.UP, 0.08 * kc_t)
		want.y = maxf(want.y, 1.0)
		kill_cam.position = kill_cam.position.lerp(want, 1.0 - exp(-2.0 * rdt))
		kill_cam.look_at(focus, Vector3.UP)
		kill_cam.rotation += Vector3(rng.randf_range(-1.0, 1.0), rng.randf_range(-1.0, 1.0), 0.0) * shake_amt * 0.02
		if kc_t >= kc_dur:
			_end_killcam()

	# the evening moves on: the sun sinks through the contract, and wind carries what hangs in the air
	var day := 0.3 if attract else clampf(1.0 - sim.time_left / level.time_limit, 0.0, 1.0)
	stage.set_time(day)
	embers.gravity = Vector3(sim.wind * 0.5, 0.5, 0.0)
	Mats.leaves().set_shader_parameter("wind", sim.wind)
	motes.gravity = Vector3(sim.wind * 0.1, 0.015, 0.0)
	if sfx:
		sfx.set_weather(sim.gust, day)
		heart_t -= rdt
		if motion.holding and not kc_active and heart_t <= 0.0:
			# with the breath held the loudest thing left is your own pulse, and it climbs as the air runs out
			var strain := 1.0 - motion.stamina
			heart_t = lerpf(0.95, 0.5, strain)
			sfx.play("heart", 0.32 + 0.5 * strain, lerpf(0.92, 1.08, strain))

	# set dressing
	windsock.rotation.y = (0.0 if sim.wind >= 0.0 else PI) + 0.12 * sin(play_t * 3.1)
	windsock.rotation.z = -0.9 + minf(absf(sim.wind) * 0.22, 0.85) + 0.05 * sin(play_t * 5.3)
	for p: Lv.Prop in level.props:
		if p.kind == Lv.K_CAR:
			var on := p.state == 1 and fmod(play_t, 0.5) < 0.25
			for lamp: MeshInstance3D in p.parts["lamps"]:
				lamp.material_override = bulb_on if on else bulb_off
	if hud:
		hud.queue_redraw()
	if sim.phase == Sim.DONE and not ended:
		ended = true
		Engine.time_scale = 1.0
		finished.emit(sim.result)


func _update_aim_point() -> void:
	var from := cam.global_position
	var dir := -cam.global_transform.basis.z
	var q := PhysicsRayQueryParameters3D.create(from, from + dir * 900.0, Kit.WORLD | Kit.GLASS | Kit.PROP | Kit.NPC | Kit.WATER)
	q.collide_with_areas = true
	var hit := get_world_3d().direct_space_state.intersect_ray(q)
	if hit.is_empty():
		aim_range = level.dist
		aim_point = from + dir * aim_range
	else:
		aim_point = hit["position"]
		aim_range = from.distance_to(aim_point)
	var off := Weapon.solve(rifle, aim_range, sim.wind)
	hint = Vector2(off[0], off[1]) / aim_range * 1000.0


func _physics_process(delta: float) -> void:
	var rdt := _real_dt(delta)
	sim.rounds_in_flight = bullets.size()
	sim.update(delta, rdt)
	if bullets.is_empty():
		return
	var space := get_world_3d().direct_space_state
	var wind := Vector3(sim.wind, 0.0, 0.0)
	var mask := Kit.WORLD | Kit.GLASS | Kit.PROP | Kit.NPC | Kit.WATER
	var i := 0
	while i < bullets.size():
		var b: Dictionary = bullets[i]
		b["acc"] += delta
		var done := false
		while b["acc"] >= Weapon.H and not done:
			b["acc"] -= Weapon.H
			b["t"] += Weapon.H
			var from: Vector3 = b["pos"]
			var s := Weapon.step3d(from, b["vel"], wind, rifle.drag_k)
			b["pos"] = s[0]
			b["vel"] = s[1]
			var guard := 0
			while guard < 6:
				guard += 1
				var q := PhysicsRayQueryParameters3D.create(from, b["pos"], mask, b["skip"])
				q.collide_with_areas = true
				var hit := space.intersect_ray(q)
				if hit.is_empty():
					break
				if sim.on_hit(hit["collider"], hit["position"], hit["normal"], (b["vel"] as Vector3).normalized()):
					done = true
					b["end"] = hit["position"]
					break
				b["skip"].append(hit["rid"])
				from = hit["position"]
			if b["t"] > 3.0 or (b["pos"] as Vector3).y < -40.0:
				done = true
		var tr: Dictionary = b["trail"]
		var tp: Vector3 = b["pos"]
		if done and b.has("end"):
			tp = b["end"]
		if tp.distance_to(level.eye) > TRAIL_FROM:
			var pts: PackedVector3Array = tr["pts"]
			var born: PackedFloat32Array = tr["born"]
			pts.append(tp)
			born.append(play_t)
			tr["pts"] = pts
			tr["born"] = born
		if done:
			tr["done"] = true
			bullets.remove_at(i)
		else:
			i += 1
