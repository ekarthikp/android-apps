extends Control
# Scope overlay, reticle and on-screen controls, all drawn directly.

var g: Node = null                 # the game
var mask: ColorRect
var font: Font
var leaf: Texture2D

# out-of-focus leaves at the edge of the perch: [x, y as a fraction of the screen, radius, depth]
const LEAVES := [[-0.03, 1.04, 300.0, 1.0], [0.1, 1.1, 240.0, 0.8], [1.03, -0.06, 280.0, 1.0], [0.9, -0.1, 220.0, 0.75], [-0.07, 0.5, 200.0, 1.2], [1.06, 0.62, 190.0, 1.15]]

const INK := Color(0.93, 0.92, 0.88)
const DIM := Color(0.93, 0.92, 0.88, 0.55)
const AMBER := Color(0.96, 0.72, 0.26)
const RED := Color(0.92, 0.3, 0.26)
const GREEN := Color(0.5, 0.86, 0.6)

# Low graphics: the scope is a black mask with an eye-relief shadow, nothing read back from the frame.
const MASK_SHADER := """
shader_type canvas_item;
uniform float amount = 0.0;
uniform float aspect = 1.777;
uniform float radius = 0.47;
uniform vec2 drift = vec2(0.0);
uniform float blackout = 0.0;
uniform float glare = 0.0;
uniform vec2 glare_dir = vec2(-0.7, -0.5);
void fragment() {
	vec2 p = (UV - vec2(0.5)) * vec2(aspect, 1.0);
	float d = length(p);
	float ring = smoothstep(radius - 0.01, radius + 0.003, d);
	float relief = smoothstep(radius * 0.74, radius * 1.03, length(p - drift));
	float scope = max(ring, relief * 0.9);
	float vignette = smoothstep(0.55, 1.05, d) * 0.45;
	float a = mix(vignette, scope, amount);
	COLOR = vec4(vec3(0.0), max(a, blackout * amount * 0.96));
}
"""

# The scope as a piece of glass. The frame behind is read back and re-drawn through the lens:
# straight lines bow slightly towards the edge, colours part company out there, the image dims
# towards the tube wall, low sun veils it from one side, and recoil takes the picture away for
# a moment while the eye finds the exit pupil again.
const LENS_SHADER := """
shader_type canvas_item;
uniform sampler2D screen : hint_screen_texture, repeat_disable, filter_linear;
uniform float amount = 0.0;
uniform float aspect = 1.777;
uniform float radius = 0.47;
uniform vec2 drift = vec2(0.0);
uniform float blackout = 0.0;
uniform float glare = 0.0;
uniform vec2 glare_dir = vec2(-0.7, -0.5);

vec3 through(vec2 q, float spread) {
	vec2 inv = vec2(1.0 / aspect, 1.0);
	float r = texture(screen, vec2(0.5) + q * (1.0 + spread) * inv).r;
	float g = texture(screen, vec2(0.5) + q * inv).g;
	float b = texture(screen, vec2(0.5) + q * (1.0 - spread) * inv).b;
	return vec3(r, g, b);
}

void fragment() {
	vec2 p = (SCREEN_UV - vec2(0.5)) * vec2(aspect, 1.0);
	float d = length(p);
	float rn = d / radius;
	float r2 = rn * rn;
	// barrel distortion, held at zero on the axis so the cross-hair still means what it says
	vec2 q = p * (1.0 + 0.045 * amount * r2);
	// lateral colour: nothing at the centre, about two pixels at the edge of the field
	vec3 col = through(q, 0.0035 * amount * r2);
	// the image falls off towards the tube wall
	col *= 1.0 - amount * 0.42 * smoothstep(0.55, 1.0, rn);
	// veiling glare: a warm wash from the sun's side, and a faint ghost of the aperture opposite
	vec2 gd = normalize(glare_dir);
	float wash = smoothstep(1.5, 0.0, length(p / radius - gd * 0.95));
	float ghost = smoothstep(0.06, 0.0, abs(length(p / radius + gd * 0.42) - 0.16));
	col += vec3(1.0, 0.82, 0.56) * glare * amount * (0.3 * wash * wash + 0.06 * ghost);
	// the tube, the eye-relief shadow that swings when the rifle moves, and the unscoped vignette
	float ring = smoothstep(radius - 0.012, radius + 0.002, d);
	float relief = smoothstep(radius * 0.86, radius * 1.04, length(p - drift));
	float tube = max(ring, relief * 0.92);
	float vignette = smoothstep(0.55, 1.05, d) * 0.45;
	float dark = mix(vignette, tube, amount);
	// recoil: the picture goes, then comes back from the middle outwards
	float lost = blackout * amount;
	float seen = (1.0 - lost) * 1.35;
	dark = max(dark, smoothstep(seen - 0.35, seen + 0.02, rn) * step(0.001, lost));
	dark = max(dark, lost * lost * lost);
	COLOR = vec4(col * (1.0 - dark), 1.0);
}
"""


func _ready() -> void:
	set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	mouse_filter = Control.MOUSE_FILTER_IGNORE
	font = ThemeDB.fallback_font
	leaf = preload("res://scripts/mats.gd").tex("soft")
	mask = ColorRect.new()
	mask.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	mask.mouse_filter = Control.MOUSE_FILTER_IGNORE
	mask.show_behind_parent = true
	var sh := Shader.new()
	sh.code = LENS_SHADER if preload("res://scripts/mats.gd").detail else MASK_SHADER
	var sm := ShaderMaterial.new()
	sm.shader = sh
	mask.material = sm
	add_child(mask)


func _text(pos: Vector2, s: String, px: int, col: Color, align := HORIZONTAL_ALIGNMENT_LEFT, width := -1.0) -> void:
	draw_string(font, pos + Vector2(1, 1), s, align, width, px, Color(0, 0, 0, 0.6))
	draw_string(font, pos, s, align, width, px, col)


func _button(name: String, label: String, fill := 0.0, tint := INK) -> void:
	var b: Dictionary = g.buttons[name]
	var p: Vector2 = b["pos"]
	var r: float = b["r"]
	var down: bool = b["down"]
	draw_circle(p, r, Color(0.05, 0.06, 0.07, 0.5 if not down else 0.75))
	draw_arc(p, r, 0.0, TAU, 48, Color(tint, 0.85 if down else 0.5), 2.0, true)
	if fill > 0.0:
		draw_arc(p, r - 5.0, -PI * 0.5, -PI * 0.5 + TAU * fill, 48, Color(tint, 0.9), 4.0, true)
	var px := int(clampf(r * 0.36, 13.0, 22.0)) if label.length() > 2 else int(r * 0.95)
	_text(p + Vector2(-r, px * 0.36), label, px, tint, HORIZONTAL_ALIGNMENT_CENTER, r * 2.0)


func _draw() -> void:
	if g == null:
		return
	var sim = g.sim
	var vp := size
	var c := vp * 0.5
	var sm := mask.material as ShaderMaterial
	sm.set_shader_parameter("aspect", vp.x / maxf(vp.y, 1.0))
	sm.set_shader_parameter("amount", 0.0 if g.kc_active else g.scoped)
	sm.set_shader_parameter("blackout", g.blackout)
	sm.set_shader_parameter("glare", g.glare)
	sm.set_shader_parameter("glare_dir", g.glare_dir)
	sm.set_shader_parameter("drift", Vector2(-g.motion.lag_x, g.motion.lag_y) * 0.006)

	if g.kc_active:
		var bar := vp.y * 0.11
		draw_rect(Rect2(0, 0, vp.x, bar), Color.BLACK)
		draw_rect(Rect2(0, vp.y - bar, vp.x, bar), Color.BLACK)
		_text(Vector2(0, vp.y - bar * 0.38), g.kc_title, 26, INK, HORIZONTAL_ALIGNMENT_CENTER, vp.x)
		_caption(sim, vp, bar + 30.0)
		_fade(sim, vp)
		return

	# ---- the perch: blurred leaves close to the lens. They slide much faster than the far shore
	# when the rifle pans, which is the only parallax a fixed position can have, and they stir in the wind.
	var open_eye: float = 1.0 - g.scoped
	if open_eye > 0.02:
		var pan: Vector2 = Vector2(-(g.yaw - g.yaw_mid), g.pitch - g.pitch_mid) * vp.x * 2.4
		for lf: Array in LEAVES:
			var r: float = lf[2]
			var stir: Vector2 = Vector2(sin(g.play_t * 0.8 + float(lf[0]) * 9.0), cos(g.play_t * 0.6 + float(lf[1]) * 7.0)) * (4.0 + absf(sim.wind) * 3.0)
			var at: Vector2 = Vector2(lf[0] * vp.x, lf[1] * vp.y) + pan * float(lf[3]) + stir
			draw_texture_rect(leaf, Rect2(at - Vector2(r, r), Vector2(r, r) * 2.0), false, Color(0.04, 0.075, 0.035, 0.92 * open_eye))

	# ---- reticle, first focal plane: marks keep their mil value at every magnification
	var px_per_mrad := (vp.x * 0.5) / tan(deg_to_rad(g.cam.fov) * 0.5) * 0.001
	var a: float = g.scoped
	if a > 0.02:
		var ink := Color(0.02, 0.02, 0.02, 0.9 * a)
		var reach := vp.y * 0.47
		var gap := maxf(px_per_mrad * 0.35, 4.0)
		draw_line(c + Vector2(-reach, 0), c + Vector2(-gap, 0), ink, 1.5, true)
		draw_line(c + Vector2(gap, 0), c + Vector2(reach, 0), ink, 1.5, true)
		draw_line(c + Vector2(0, -reach), c + Vector2(0, -gap), ink, 1.5, true)
		draw_line(c + Vector2(0, gap), c + Vector2(0, reach), ink, 1.5, true)
		draw_line(c + Vector2(-reach, 0), c + Vector2(-reach * 0.55, 0), ink, 4.0, true)
		draw_line(c + Vector2(reach * 0.55, 0), c + Vector2(reach, 0), ink, 4.0, true)
		draw_line(c + Vector2(0, reach * 0.55), c + Vector2(0, reach), ink, 4.0, true)
		draw_circle(c, 1.6, Color(0.85, 0.1, 0.08, a))
		for k in range(1, 9):
			var o := k * px_per_mrad
			if o > reach * 0.5:
				break
			var rr := 2.2 if k % 5 != 0 else 3.4
			draw_circle(c + Vector2(o, 0), rr, ink)
			draw_circle(c + Vector2(-o, 0), rr, ink)
			draw_circle(c + Vector2(0, o), rr, ink)
			draw_circle(c + Vector2(0, -o), rr, ink)
		if g.settings["hint"]:
			var h: Vector2 = g.hint * px_per_mrad
			var hp := c + h
			var col := Color(AMBER, 0.95 * a)
			draw_line(hp + Vector2(-7, 7), hp, col, 2.0, true)
			draw_line(hp + Vector2(7, 7), hp, col, 2.0, true)
	else:
		draw_arc(c, 9.0, 0.0, TAU, 24, Color(INK, 0.6), 1.5, true)
		draw_circle(c, 1.5, Color(INK, 0.8))

	# ---- the insured, named when the scope is on him
	var tg = sim.target()
	var plain: bool = g.settings.get("plain", false)
	if not plain and tg != null and tg.alive and tg.ai != 7 and a > 0.5 and not g.cam.is_position_behind(tg.fig.head_pos()):
		var sp: Vector2 = g.cam.unproject_position(tg.fig.head_pos() + Vector3(0, 0.3, 0))
		if sp.distance_to(c) < vp.y * 0.3:
			_text(sp + Vector2(-110, -6), "BIELSKI · INSURED", 14, AMBER, HORIZONTAL_ALIGNMENT_CENTER, 220)

	# ---- top left: window, alert, rounds
	var x0: float = g.buttons["breath"]["pos"].x - g.buttons["breath"]["r"]
	var y0: float = g.buttons["pause"]["pos"].y - 8.0
	var tl := maxf(0.0, sim.time_left)
	_text(Vector2(x0, y0 + 6), "WINDOW  %d:%02d" % [int(tl) / 60, int(tl) % 60], 20, INK if tl > 60.0 else RED)
	var alert: String = ["CALM", "SUSPICION", "EVACUATION"][sim.alert_level]
	var acol: Color = [GREEN, AMBER, RED][sim.alert_level]
	draw_rect(Rect2(x0, y0 + 18, 150, 26), Color(acol, 0.18))
	draw_rect(Rect2(x0, y0 + 18, 4, 26), acol)
	_text(Vector2(x0 + 12, y0 + 37), alert, 16, acol)
	for i in sim.ammo + (1 if sim.reload_t > 0.0 else 0):
		draw_rect(Rect2(x0 + i * 13.0, y0 + 56, 8, 20), Color(AMBER, 0.9 if sim.reload_t <= 0.0 else 0.3))
	_text(Vector2(x0 + maxf(sim.ammo, 1) * 13.0 + 10.0, y0 + 72), "+%d" % sim.reserve, 16, DIM)
	if sim.reload_t > 0.0:
		_text(Vector2(x0, y0 + 98), "RELOADING", 14, AMBER)
	elif g.motion.bolt_t > 0.0:
		_text(Vector2(x0, y0 + 98), "BOLT", 14, DIM)

	# ---- top centre: wind, range, magnification
	var wy := y0 + 6.0
	var wind: float = sim.wind
	var wl := clampf(absf(wind) * 9.0, 6.0, 60.0) * signf(wind)
	draw_line(Vector2(c.x - wl, wy + 12), Vector2(c.x + wl, wy + 12), INK, 2.0, true)
	draw_line(Vector2(c.x + wl, wy + 12), Vector2(c.x + wl - 8.0 * signf(wind), wy + 6), INK, 2.0, true)
	draw_line(Vector2(c.x + wl, wy + 12), Vector2(c.x + wl - 8.0 * signf(wind), wy + 18), INK, 2.0, true)
	_text(Vector2(c.x - 220, wy + 42), "WIND %.1f m/s     %d m     %.1fx" % [absf(wind), int(g.aim_range), g.mag], 18, INK, HORIZONTAL_ALIGNMENT_CENTER, 440)

	# ---- feed, under the pause button
	var fy := y0 + 64.0
	var rx: float = g.buttons["pause"]["pos"].x + g.buttons["pause"]["r"]
	for f: Array in sim.feed:
		var txt: String = f[0]
		if f[1] != 0 and not plain:
			txt += "  %+d" % f[1]
		var col := INK
		if f[1] < 0:
			col = RED
		elif f[1] > 0:
			col = GREEN
		_text(Vector2(rx - 420, fy), txt, 16, Color(col, clampf(f[2], 0.0, 1.0)), HORIZONTAL_ALIGNMENT_RIGHT, 420)
		fy += 24.0

	# ---- controls
	_button("fire", "FIRE", 1.0 - g.motion.bolt_phase() if g.motion.bolt_t > 0.0 else 0.0, INK if sim.ammo > 0 else RED)
	_button("reload", "LOAD")
	_button("zin", "+")
	_button("zout", "-")
	_button("breath", "BREATH", g.motion.stamina, AMBER if g.motion.exhausted else INK)
	_button("pause", "II")
	if sim.extract_ready:
		_button("extract", "EXTRACT", 0.0, GREEN)

	if g.settings.get("fps", false):
		_text(Vector2(c.x - 60, vp.y - 12.0), "%d fps" % int(Engine.get_frames_per_second()), 14, DIM, HORIZONTAL_ALIGNMENT_CENTER, 120)
	_caption(sim, vp, vp.y - 150.0)
	_fade(sim, vp)


func _caption(sim, vp: Vector2, y: float) -> void:
	if sim.caption[2] <= 0.0:
		return
	var who: String = sim.caption[0]
	var txt: String = sim.caption[1]
	var a := clampf(sim.caption[2], 0.0, 1.0)
	var w := minf(vp.x * 0.62, 820.0)
	var x := (vp.x - w) * 0.5
	var lines := font.get_multiline_string_size(txt, HORIZONTAL_ALIGNMENT_CENTER, w - 40.0, 18).y
	draw_rect(Rect2(x, y - 26.0, w, lines + 44.0 if who != "" else lines + 22.0), Color(0, 0, 0, 0.5 * a))
	var ty := y
	if who != "":
		_text(Vector2(x, ty), who, 13, Color(AMBER, a), HORIZONTAL_ALIGNMENT_CENTER, w)
		ty += 22.0
	draw_multiline_string(font, Vector2(x + 20.0, ty), txt, HORIZONTAL_ALIGNMENT_CENTER, w - 40.0, 18, -1, Color(INK, a))


func _fade(sim, vp: Vector2) -> void:
	if sim.fade > 0.0:
		draw_rect(Rect2(Vector2.ZERO, vp), Color(0, 0, 0, sim.fade))
