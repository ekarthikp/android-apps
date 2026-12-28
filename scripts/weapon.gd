extends RefCounted
# Rifle data, procedural scope motion and stepped ballistics.
# Ported from rules-kotlin/core/Weapon.kt and Config.kt; the numbers are the tested values.

const GRAVITY := 9.81
const H := 1.0 / 480.0   # ballistic step, seconds


class Rifle:
	var id := 0
	var name := ""
	var tagline := ""
	var mags: Array[float] = []
	var mag_size := 5
	var reserve := 15
	var bolt_cycle := 1.25
	var reload_time := 2.4
	var ads_time := 0.33
	var breath_stamina := 4.5
	var sway_mul := 1.0
	var recoil_pitch := 4.5    # mrad
	var recoil_yaw := 0.9      # mrad, symmetric
	var muzzle_velocity := 820.0
	var drag_k := 0.00055      # quadratic drag, 1/m
	var zero_dist := 200.0
	var loudness := 1.0
	var pierce := false
	var _bore := NAN


static func adjuster() -> Rifle:
	var r := Rifle.new()
	r.id = 0
	r.name = "The Adjuster"
	r.tagline = "Standard calibration instrument"
	r.mags = [1.0, 2.5, 5.0, 8.0]
	return r


static func subsonic() -> Rifle:
	var r := Rifle.new()
	r.id = 1
	r.name = "The Subsonic"
	r.tagline = "Quieter shots tailored for glass shatters"
	r.mags = [1.0, 2.5, 5.0, 8.0]
	r.bolt_cycle = 1.15
	r.reload_time = 2.2
	r.ads_time = 0.30
	r.recoil_pitch = 3.0
	r.recoil_yaw = 0.6
	r.muzzle_velocity = 325.0
	r.drag_k = 0.00022
	r.loudness = 0.45
	return r


static func barometer() -> Rifle:
	var r := Rifle.new()
	r.id = 2
	r.name = "The Barometer"
	r.tagline = "Extended Hold Breath for storm gusts"
	r.mags = [1.0, 3.0, 6.0, 10.0]
	r.bolt_cycle = 1.3
	r.ads_time = 0.36
	r.breath_stamina = 9.5
	r.sway_mul = 0.65
	r.muzzle_velocity = 850.0
	r.drag_k = 0.0005
	return r


static func loophole() -> Rifle:
	var r := Rifle.new()
	r.id = 3
	r.name = "The Loophole"
	r.tagline = "Wall-piercing rounds for obscured sightlines"
	r.mags = [1.0, 2.5, 5.0, 8.0, 12.0]
	r.mag_size = 4
	r.reserve = 12
	r.bolt_cycle = 1.6
	r.reload_time = 2.8
	r.ads_time = 0.42
	r.breath_stamina = 4.0
	r.sway_mul = 1.1
	r.recoil_pitch = 7.0
	r.recoil_yaw = 1.4
	r.muzzle_velocity = 910.0
	r.drag_k = 0.00045
	r.loudness = 1.5
	r.pierce = true
	return r


static func _hash(i: int, s: int) -> float:
	var h := (i * 374761393 + s * 668265263) & 0xFFFFFFFF
	h = ((h ^ (h >> 13)) * 1274126177) & 0xFFFFFFFF
	h = h ^ (h >> 16)
	return float(h & 0xFFFFFF) / 16777216.0


## Smooth 1D value noise in 0..1.
static func n1(x: float, s: int) -> float:
	var i := floori(x)
	var f := x - float(i)
	var u := f * f * (3.0 - 2.0 * f)
	return lerpf(_hash(i, s), _hash(i + 1, s), u)


static func _smooth(t: float) -> float:
	t = clampf(t, 0.0, 1.0)
	return t * t * (3.0 - 2.0 * t)


## Procedural rifle presence, all in milliradians of scope movement: breathing (sine base plus slow
## drift), Hold Breath with finite stamina and a fatigue tremor, look inertia, and curve-driven recoil.
## Recoil is evaluated from elapsed time, so it is identical at 30, 60 or 120 FPS.
class Motion:
	var rifle: Rifle
	var seed := 0
	var t := 0.0
	var phase := 0.0
	var breath_amp := 1.0
	var stamina := 1.0
	var fatigue := 0.0
	var holding := false
	var exhausted := false
	var rebound := 0.0
	var sway_x := 0.0
	var sway_y := 0.0
	var recoil_x := 0.0
	var recoil_y := 0.0     # positive is the upward kick
	var kick := 0.0         # 0..1, drives the scope shadow and zoom punch
	var lag_x := 0.0
	var lag_y := 0.0
	var bolt_t := 0.0
	var bolt_dip := 0.0
	var recoil_t := 10.0
	var rec_amp_x := 0.0
	var rec_amp_y := 0.0
	var handling := 0.0     # 0..1, how unsettled the rifle is after being swung

	func _init(r: Rifle, s: int) -> void:
		rifle = r
		seed = s

	static func _h(i: int, s: int) -> float:
		var h := (i * 374761393 + s * 668265263) & 0xFFFFFFFF
		h = ((h ^ (h >> 13)) * 1274126177) & 0xFFFFFFFF
		h = h ^ (h >> 16)
		return float(h & 0xFFFFFF) / 16777216.0

	static func _n(x: float, s: int) -> float:
		var i := floori(x)
		var f := x - float(i)
		return lerpf(_h(i, s), _h(i + 1, s), f * f * (3.0 - 2.0 * f))

	func bolt_phase() -> float:
		return 1.0 if bolt_t <= 0.0 else 1.0 - bolt_t / rifle.bolt_cycle

	func fire(rng: RandomNumberGenerator) -> void:
		recoil_t = 0.0
		rec_amp_y = rifle.recoil_pitch * rng.randf_range(0.9, 1.1)
		rec_amp_x = rng.randf_range(-rifle.recoil_yaw, rifle.recoil_yaw)
		bolt_t = rifle.bolt_cycle

	## dt is game time (slows in focus); rdt is real time, so handling stays crisp in slow motion.
	func update(dt: float, rdt: float, scoped: float, hold_req: bool, look_vx: float, look_vy: float) -> void:
		t += dt
		var can_hold := hold_req and not exhausted and stamina > 0.0
		if can_hold:
			if not holding:
				rebound = 0.0
			holding = true
			stamina -= rdt / rifle.breath_stamina
			if stamina <= 0.0:
				stamina = 0.0
				exhausted = true
				fatigue = 1.0
				holding = false
		else:
			if holding:
				rebound = (1.0 - stamina) * 0.6
			holding = false
			stamina = clampf(stamina + rdt / 6.0, 0.0, 1.0)
			if exhausted and stamina > 0.35:
				exhausted = false
		var amp_target := 0.0 if holding else 1.0 + rebound
		# the hold settles like a breath let half out: fast at first, then easing to still
		breath_amp = lerpf(breath_amp, amp_target, 1.0 - exp(-rdt * (5.5 if holding else 1.9)))
		rebound = maxf(0.0, rebound - rdt * 0.35)
		fatigue = maxf(0.0, fatigue - rdt / 2.6)

		# breathing: 0.25 Hz sine base blended with low-frequency drift
		phase += TAU * 0.25 * dt
		var scoped_mul := lerpf(1.0, 0.35, scoped)   # sway damped about 65% when scoped
		var a := 1.9 * rifle.sway_mul * scoped_mul * breath_amp
		var drift_x: float = (_n(t * 0.31, seed) - 0.5) * 2.0
		var drift_y: float = (_n(t * 0.27, seed + 77) - 0.5) * 2.0
		# one breath traces an upright figure of eight: the chest lifts the muzzle once while the
		# support hand carries it left and right twice. Slow drift keeps any two loops from matching.
		var sx := a * (0.5 * sin(phase * 2.0) + 0.3 * drift_x)
		var sy := a * (1.0 * sin(phase) + 0.3 * drift_y)
		# a swung rifle does not stop dead: it wobbles, and takes most of a second to settle
		var swing := sqrt(look_vx * look_vx + look_vy * look_vy)
		handling = maxf(handling * exp(-rdt / 0.5), clampf((swing - 60.0) / 500.0, 0.0, 1.0))
		if handling > 0.01:
			var hk := handling * 1.5 * rifle.sway_mul * lerpf(1.0, 0.65, scoped)
			sx += hk * (_n(t * 2.9, seed + 21) - 0.5) * 2.0
			sy += hk * (_n(t * 3.3, seed + 33) - 0.5) * 2.0
		if fatigue > 0.0:
			var f := fatigue * 1.1 * rifle.sway_mul
			sx += f * (_n(t * 7.3, seed + 5) - 0.5) * 2.0
			sy += f * (_n(t * 9.1, seed + 9) - 0.5) * 2.0
		sway_x = sx
		sway_y = sy

		# look inertia, yaw weighted strongest, damped when scoped
		var k := lerpf(1.0, 0.35, scoped)
		var w := 1.0 - exp(-9.0 * rdt)
		lag_x = lerpf(lag_x, clampf(look_vx * 0.016, -6.0, 6.0) * k, w)
		lag_y = lerpf(lag_y, clampf(look_vy * 0.010, -4.0, 4.0) * k, w)

		# recoil curves
		recoil_t += rdt
		var c := _curve(recoil_t / 0.6)
		recoil_y = rec_amp_y * c
		recoil_x = rec_amp_x * c
		kick = _curve(recoil_t / 0.32)

		# bolt cycle
		if bolt_t > 0.0:
			bolt_t = maxf(0.0, bolt_t - rdt)
			var p := bolt_phase()
			bolt_dip = sin(PI * p / 0.8) * 1.4 * lerpf(1.0, 0.5, scoped) if p < 0.8 else 0.0
		else:
			bolt_dip = 0.0

	func _curve(u: float) -> float:
		if u >= 1.0 or u < 0.0:
			return 0.0
		if u < 0.1:
			var x := u / 0.1
			return x * x * (3.0 - 2.0 * x)
		var y := clampf((u - 0.1) / 0.9, 0.0, 1.0)
		var d := 1.0 - y * y * (3.0 - 2.0 * y)
		return d * d


## Flat-range solve in sight-line coordinates, the reference the 3D flight is checked against.
## Returns [offset right m, offset down m, time of flight s, impact speed m/s].
## Positive wind pushes the round to the right.
static func solve(r: Rifle, dist: float, wind_x: float) -> Array[float]:
	return _integrate(r, bore_angle(r), dist, wind_x)


## Launch elevation that makes the round cross the sight line at the rifle's zero distance.
static func bore_angle(r: Rifle) -> float:
	if not is_nan(r._bore):
		return r._bore
	var theta := 0.0
	for i in 6:
		var tmp := _integrate(r, theta, r.zero_dist, 0.0)
		theta += tmp[1] / r.zero_dist
	r._bore = theta
	return theta


static func _integrate(r: Rifle, theta: float, dist: float, wind_x: float) -> Array[float]:
	var x := 0.0
	var y := 0.0
	var z := 0.0
	var vx := 0.0
	var vy := -r.muzzle_velocity * sin(theta)
	var vz := r.muzzle_velocity * cos(theta)
	var t := 0.0
	var px := 0.0
	var py := 0.0
	var pz := 0.0
	var k := r.drag_k
	while z < dist and t < 4.0:
		var rx := vx - wind_x
		var sp := sqrt(rx * rx + vy * vy + vz * vz)
		vx += -k * sp * rx * H
		vy += (-k * sp * vy + GRAVITY) * H
		vz += -k * sp * vz * H
		px = x
		py = y
		pz = z
		x += vx * H
		y += vy * H
		z += vz * H
		t += H
	var f := clampf((dist - pz) / (z - pz), 0.0, 1.0) if z > pz else 1.0
	return [px + (x - px) * f, py + (y - py) * f, t - H * (1.0 - f), sqrt(vx * vx + vy * vy + vz * vz)]


## One step of the same integrator in world space. wind is a world-space vector in m/s.
static func step3d(pos: Vector3, vel: Vector3, wind: Vector3, k: float) -> Array[Vector3]:
	var rel := vel - wind
	var sp := rel.length()
	vel += (-k * sp * rel + Vector3(0.0, -GRAVITY, 0.0)) * H
	pos += vel * H
	return [pos, vel]


## Muzzle velocity vector for a shot along `dir`, raised by the bore angle so the round meets the
## sight line at the zero distance.
static func muzzle_velocity(r: Rifle, dir: Vector3) -> Vector3:
	var right := dir.cross(Vector3.UP)
	if right.length() < 1e-5:
		return dir * r.muzzle_velocity
	right = right.normalized()
	return dir.rotated(right, bore_angle(r)) * r.muzzle_velocity
