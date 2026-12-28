extends RefCounted
# Scope optics and the touch and gyro aiming pipeline.
# Ported from rules-kotlin/core/Aim.kt; the constants are the tested values.

const ACCEL_START_DPS := 150.0   # strictly 1:1 below this thumb speed
const ACCEL_MAX_DPS := 900.0
const ACCEL_MAX_GAIN := 1.8
const ONE_EURO_FCMIN := 4.0
const ONE_EURO_BETA := 0.05
const GYRO_DEADZONE := 0.012     # rad/s
const GYRO_LOWPASS_HZ := 18.0
const FIRE_DEADZONE_DP := 5.0


## FOV_z = 2 * atan(tan(FOV_h / 2) / M)
static func zoomed_fov(fov_h: float, m: float) -> float:
	return 2.0 * atan(tan(fov_h * 0.5) / m)


## M = tan(FOV_h / 2) / tan(FOV_z / 2)
static func magnification(fov_h: float, fov_z: float) -> float:
	return tan(fov_h * 0.5) / tan(fov_z * 0.5)


## Radians of aim per dp of thumb travel: a drag across the screen pans one view width at any zoom.
static func rad_per_dp(fov_h: float, m: float, screen_width_dp: float) -> float:
	return 2.0 * tan(zoomed_fov(fov_h, m) * 0.5) / screen_width_dp


static func smooth(t: float) -> float:
	t = clampf(t, 0.0, 1.0)
	return t * t * (3.0 - 2.0 * t)


## One Euro filter: heavy smoothing when the thumb is nearly still, almost none during a flick.
class OneEuro:
	var fc_min: float
	var beta: float
	var d_cutoff := 1.0
	var has := false
	var x_prev := 0.0
	var dx_prev := 0.0
	var value := 0.0

	func _init(fc: float, b: float) -> void:
		fc_min = fc
		beta = b

	func reset(x: float) -> void:
		has = true
		x_prev = x
		dx_prev = 0.0
		value = x

	func filter(x: float, dt: float) -> float:
		if not has:
			reset(x)
			return x
		var d := maxf(dt, 1e-4)
		var dx := (x - x_prev) / d
		var edx := dx_prev + (dx - dx_prev) * _alpha(d_cutoff, d)
		var cutoff := fc_min + beta * absf(edx)
		value += (x - value) * _alpha(cutoff, d)
		x_prev = x
		dx_prev = edx
		return value

	func _alpha(cutoff: float, dt: float) -> float:
		var tau := 1.0 / (TAU * cutoff)
		return 1.0 / (1.0 + tau / dt)


## Touch aiming: velocity-based gain, then One Euro smoothing, with the unapplied remainder
## paid out when the finger lifts so a fast flick never loses travel. Works in dp.
class TouchAim:
	var fx := OneEuro.new(ONE_EURO_FCMIN, ONE_EURO_BETA)
	var fy := OneEuro.new(ONE_EURO_FCMIN, ONE_EURO_BETA)
	var tx := 0.0
	var ty := 0.0
	var ox := 0.0
	var oy := 0.0
	var res_x := 0.0
	var res_y := 0.0
	var out_x := 0.0
	var out_y := 0.0
	var active := false
	var moved := false
	var total_raw := 0.0
	var total_out := 0.0

	func begin() -> void:
		tx = 0.0
		ty = 0.0
		ox = 0.0
		oy = 0.0
		fx.reset(0.0)
		fy.reset(0.0)
		active = true
		moved = false

	## Strictly 1:1 below ACCEL_START_DPS, easing to ACCEL_MAX_GAIN at ACCEL_MAX_DPS.
	func gain(speed_dps: float) -> float:
		if speed_dps <= ACCEL_START_DPS:
			return 1.0
		var t := clampf((speed_dps - ACCEL_START_DPS) / (ACCEL_MAX_DPS - ACCEL_START_DPS), 0.0, 1.0)
		t = t * t * (3.0 - 2.0 * t)
		return 1.0 + (ACCEL_MAX_GAIN - 1.0) * t

	func move(dx_dp: float, dy_dp: float, dt: float) -> void:
		if not active:
			return
		var d := maxf(dt, 0.001)
		var g := gain(sqrt(dx_dp * dx_dp + dy_dp * dy_dp) / d)
		tx += dx_dp * g
		ty += dy_dp * g
		total_raw += dx_dp * g
		_step(d)
		moved = true

	func _step(dt: float) -> void:
		var nx := fx.filter(tx, dt)
		var ny := fy.filter(ty, dt)
		out_x += nx - ox
		out_y += ny - oy
		total_out += nx - ox
		ox = nx
		oy = ny

	func end() -> void:
		if not active:
			return
		res_x += tx - ox
		res_y += ty - oy
		active = false

	## Once per frame: lets the filter settle under a resting thumb and drains any residue from a lift.
	func tick(dt: float) -> void:
		if active and not moved:
			_step(maxf(dt, 0.001))
		moved = false
		if res_x != 0.0 or res_y != 0.0:
			var k := 1.0 - exp(-dt / 0.025)
			var px := res_x * k
			var py := res_y * k
			res_x -= px
			res_y -= py
			if absf(res_x) + absf(res_y) < 0.02:
				px += res_x
				py += res_y
				res_x = 0.0
				res_y = 0.0
			out_x += px
			out_y += py
			total_out += px

	func take_x() -> float:
		var v := out_x
		out_x = 0.0
		return v

	func take_y() -> float:
		var v := out_y
		out_y = 0.0
		return v


## Gyroscope micro-aim: low-pass, dead zone, then integrate angular velocity into small aim nudges.
class GyroAim:
	var f_yaw := 0.0
	var f_pitch := 0.0
	var yaw := 0.0
	var pitch := 0.0

	func feed(w_yaw: float, w_pitch: float, dt: float) -> void:
		if dt <= 0.0 or dt > 0.2:
			return
		var a := 1.0 - exp(-TAU * GYRO_LOWPASS_HZ * dt)
		f_yaw += (w_yaw - f_yaw) * a
		f_pitch += (w_pitch - f_pitch) * a
		yaw += _dead(f_yaw) * dt
		pitch += _dead(f_pitch) * dt

	func _dead(v: float) -> float:
		if v > GYRO_DEADZONE:
			return v - GYRO_DEADZONE
		if v < -GYRO_DEADZONE:
			return v + GYRO_DEADZONE
		return 0.0

	func take_yaw() -> float:
		var v := yaw
		yaw = 0.0
		return v

	func take_pitch() -> float:
		var v := pitch
		pitch = 0.0
		return v
