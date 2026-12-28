extends SceneTree
# Rule checks that need no scene: optics, touch feel and ballistics.
# Run: godot --headless --path . -s res://tests/unit.gd

const Aim = preload("res://scripts/aim.gd")
const Weapon = preload("res://scripts/weapon.gd")

var checks := 0
var failures := 0


func ok(cond: bool, what: String, detail: String = "") -> void:
	checks += 1
	if not cond:
		failures += 1
	if not cond or OS.get_cmdline_user_args().has("--verbose-checks"):
		print("  %s  %s%s" % ["ok  " if cond else "FAIL", what, ("   [" + detail + "]") if detail != "" else ""])


func _init() -> void:
	optics()
	touch()
	ballistics()
	motion()
	print("\n%d checks, %d failed" % [checks, failures])
	quit(1 if failures > 0 else 0)


func optics() -> void:
	var fov := deg_to_rad(20.5)
	for m: float in [1.0, 2.5, 5.0, 8.0, 12.0]:
		var z := Aim.zoomed_fov(fov, m)
		ok(absf(Aim.magnification(fov, z) - m) < 1e-4, "optics round trip at %sx" % m)
	var base := Aim.rad_per_dp(fov, 1.0, 900.0)
	for m: float in [2.5, 5.0, 8.0]:
		var r := Aim.rad_per_dp(fov, m, 900.0)
		ok(absf(r * m / base - 1.0) < 1e-3, "sensitivity is 1/M at %sx" % m, "%.5f" % (r * m / base))


func touch() -> void:
	var a := Aim.TouchAim.new()
	ok(a.gain(40.0) == 1.0 and a.gain(149.0) == 1.0, "touch is 1:1 below 150 dp/s")
	ok(absf(a.gain(900.0) - 1.8) < 1e-5 and absf(a.gain(2000.0) - 1.8) < 1e-5, "touch gain is 1.8x at 900 dp/s and above")
	ok(a.gain(500.0) > 1.0 and a.gain(500.0) < 1.8, "touch gain eases between")

	# A fast flick: 12 samples of 20 dp at 120 Hz (2400 dp/s), then lift. No travel may be lost.
	a = Aim.TouchAim.new()
	a.begin()
	var got := 0.0
	for i in 12:
		a.move(20.0, 0.0, 1.0 / 120.0)
		a.tick(1.0 / 120.0)
		got += a.take_x()
	a.end()
	for i in 60:
		a.tick(1.0 / 120.0)
		got += a.take_x()
	ok(absf(got - a.total_raw) < 0.05, "flick loses no travel after lift", "%.2f of %.2f dp" % [got, a.total_raw])
	ok(absf(a.total_raw - 12.0 * 20.0 * 1.8) < 0.01, "flick is accelerated 1.8x")

	# A slow drag is exact.
	a = Aim.TouchAim.new()
	a.begin()
	got = 0.0
	for i in 120:
		a.move(0.5, 0.0, 1.0 / 120.0)   # 60 dp/s
		a.tick(1.0 / 120.0)
		got += a.take_x()
	for i in 120:
		a.tick(1.0 / 120.0)             # resting thumb: the filter settles
		got += a.take_x()
	ok(absf(got - 60.0) < 0.1, "slow drag settles on the exact distance under a resting thumb", "%.2f dp" % got)


func ballistics() -> void:
	for r: Weapon.Rifle in [Weapon.adjuster(), Weapon.subsonic(), Weapon.barometer(), Weapon.loophole()]:
		var z := Weapon.solve(r, r.zero_dist, 0.0)
		ok(absf(z[1]) < 0.01, "%s is zeroed at %d m" % [r.name, int(r.zero_dist)], "%.4f m" % z[1])
		for dist: float in [100.0, 212.0, 300.0]:
			for wind: float in [0.0, 5.0]:
				var s := Weapon.solve(r, dist, wind)
				var ref := rk4(r, dist, wind)
				var e := Vector2(s[0] - ref[0], s[1] - ref[1]).length()
				ok(e < 0.02, "%s agrees with RK4 at %d m, wind %d" % [r.name, int(dist), int(wind)], "%.4f m" % e)
				# the 3D flight used in the game against the flat-range solve
				var f := fly3d(r, dist, wind)
				var e3 := Vector2(f.x - s[0], f.y - s[1]).length()
				ok(e3 < 0.02, "%s 3D flight matches the solve at %d m, wind %d" % [r.name, int(dist), int(wind)], "%.4f m" % e3)
	var sub := Weapon.solve(Weapon.subsonic(), 300.0, 0.0)
	var adj := Weapon.solve(Weapon.adjuster(), 300.0, 0.0)
	ok(sub[1] > adj[1] * 4.0, "the subsonic round drops far more at 300 m", "%.2f vs %.2f m" % [sub[1], adj[1]])


## Flies the world-space stepper along -Z and reports (right, down) at the target plane.
func fly3d(r: Weapon.Rifle, dist: float, wind: float) -> Vector2:
	var pos := Vector3.ZERO
	var vel := Weapon.muzzle_velocity(r, Vector3(0, 0, -1))
	var w := Vector3(wind, 0, 0)
	var prev := pos
	for i in 4000:
		prev = pos
		var s := Weapon.step3d(pos, vel, w, r.drag_k)
		pos = s[0]
		vel = s[1]
		if -pos.z >= dist:
			break
	var f := clampf((dist + prev.z) / (prev.z - pos.z), 0.0, 1.0)
	var p := prev.lerp(pos, f)
	return Vector2(p.x, -p.y)


## Independent reference: classic RK4 at a fine step. Returns [right, down].
func rk4(r: Weapon.Rifle, dist: float, wind: float) -> Array[float]:
	var theta := Weapon.bore_angle(r)
	var s := [0.0, 0.0, 0.0, 0.0, -r.muzzle_velocity * sin(theta), r.muzzle_velocity * cos(theta)]
	var h := 1.0 / 4000.0
	var prev := s.duplicate()
	for i in 40000:
		prev = s.duplicate()
		var k1 := deriv(s, r.drag_k, wind)
		var k2 := deriv(add(s, k1, h * 0.5), r.drag_k, wind)
		var k3 := deriv(add(s, k2, h * 0.5), r.drag_k, wind)
		var k4 := deriv(add(s, k3, h), r.drag_k, wind)
		for j in 6:
			s[j] += h / 6.0 * (k1[j] + 2.0 * k2[j] + 2.0 * k3[j] + k4[j])
		if s[2] >= dist:
			break
	var f: float = (dist - prev[2]) / (s[2] - prev[2])
	return [lerpf(prev[0], s[0], f), lerpf(prev[1], s[1], f)]


func deriv(s: Array, k: float, wind: float) -> Array:
	var rx: float = s[3] - wind
	var sp := sqrt(rx * rx + s[4] * s[4] + s[5] * s[5])
	return [s[3], s[4], s[5], -k * sp * rx, -k * sp * s[4] + Weapon.GRAVITY, -k * sp * s[5]]


func add(s: Array, d: Array, h: float) -> Array:
	var o := []
	for j in 6:
		o.append(s[j] + d[j] * h)
	return o


func motion() -> void:
	var rifle := Weapon.adjuster()
	var m := Weapon.Motion.new(rifle, 7)
	var peak := 0.0
	for i in 600:
		m.update(1.0 / 60.0, 1.0 / 60.0, 1.0, false, 0.0, 0.0)
		peak = maxf(peak, absf(m.sway_y))
	ok(peak > 0.3 and peak < 1.5, "scoped breathing sway is under 1.5 mrad", "%.2f mrad" % peak)
	# a figure of eight: the cross-hair goes side to side twice for every rise and fall
	var m8 := Weapon.Motion.new(rifle, 3)
	var cross_x := 0
	var cross_y := 0
	var px := 0.0
	var py := 0.0
	var span_x := 0.0
	for i in 60 * 16:
		m8.update(1.0 / 60.0, 1.0 / 60.0, 1.0, false, 0.0, 0.0)
		if i > 0:
			if signf(m8.sway_x) != signf(px):
				cross_x += 1
			if signf(m8.sway_y) != signf(py):
				cross_y += 1
		px = m8.sway_x
		py = m8.sway_y
		span_x = maxf(span_x, absf(m8.sway_x))
	ok(cross_x >= cross_y + 3 and span_x > 0.12, "breathing traces a figure of eight, not a bob", "%d side-to-side against %d up-and-down in 16 s" % [cross_x, cross_y])
	var held := 0.0
	var first := true
	for i in 600:
		m.update(1.0 / 60.0, 1.0 / 60.0, 1.0, true, 0.0, 0.0)
		if m.holding and first:
			held += 1.0 / 60.0
		elif i > 0:
			first = false
		if i == 60:
			ok(absf(m.sway_y) < 0.05, "hold breath stills the scope within a second", "%.3f mrad" % m.sway_y)
	ok(absf(held - rifle.breath_stamina) < 0.1, "hold breath lasts the rifle's stamina", "%.2f s" % held)
	ok(m.fatigue > 0.0 or m.exhausted, "running out of breath leaves a tremor")

	# The rifle has mass: a fast swing leaves it unsettled, and it takes a moment to calm down.
	var h := Weapon.Motion.new(rifle, 11)
	for i in 18:
		h.update(1.0 / 60.0, 1.0 / 60.0, 1.0, false, 420.0, 0.0)
	ok(h.handling > 0.5, "a fast swing unsettles the rifle", "%.2f" % h.handling)
	var calm := 0.0
	for i in 150:
		h.update(1.0 / 60.0, 1.0 / 60.0, 1.0, false, 0.0, 0.0)
		if i == 30:
			ok(h.handling > 0.1, "it is still settling half a second later", "%.2f" % h.handling)
	ok(h.handling < 0.02, "and steady again within a few seconds", "%.3f" % h.handling)
	var slow := Weapon.Motion.new(rifle, 11)
	for i in 60:
		slow.update(1.0 / 60.0, 1.0 / 60.0, 1.0, false, 30.0, 0.0)
	ok(slow.handling == 0.0, "a slow, careful track does not disturb it")

	# Recoil comes from elapsed time, so it is the same at any frame rate.
	var peaks: Array[float] = []
	for fps: float in [30.0, 60.0, 120.0]:
		var w := Weapon.Motion.new(rifle, 3)
		var rng := RandomNumberGenerator.new()
		rng.seed = 5
		w.fire(rng)
		var pk := 0.0
		for i in int(fps):
			w.update(1.0 / fps, 1.0 / fps, 1.0, false, 0.0, 0.0)
			pk = maxf(pk, w.recoil_y)
		peaks.append(pk)
	ok(absf(peaks[0] - peaks[2]) < 0.25 and absf(peaks[1] - peaks[2]) < 0.15, "recoil peak is the same at 30, 60 and 120 FPS", "%.2f %.2f %.2f" % peaks)
