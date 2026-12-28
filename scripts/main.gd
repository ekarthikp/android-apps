extends Node
# Title, dossier, settings, pause and result screens around a running contract.

const Game = preload("res://scripts/game.gd")
const Sim = preload("res://scripts/sim.gd")
const Sfx = preload("res://scripts/sfx.gd")
const Mats = preload("res://scripts/mats.gd")

const SAVE := "user://glass_clause.cfg"
const INK := Color(0.93, 0.92, 0.88)
const DIM := Color(0.93, 0.92, 0.88, 0.6)
const AMBER := Color(0.96, 0.72, 0.26)
const RED := Color(0.92, 0.3, 0.26)
const GREEN := Color(0.5, 0.86, 0.6)

const HOW_TO := [
	"Drag anywhere to aim. Slow drags are exact; fast swipes cover ground.",
	"Pinch, or use + and −, to change magnification.",
	"Hold BREATH to still the scope and slow time. It runs out.",
	"Press FIRE, keep sliding to fine-tune, release to shoot.",
	"The small chevron shows where wind and drop will put the round.",
	"A bullet in the insured voids the claim. Shoot the glass, the fuse box, the chain.",
]

var game: Game
var sfx: Sfx                     # built once: synthesising the sounds takes a moment
var ui: CanvasLayer
var screen: Control
var settings := {"sens": 1.0, "gyro": false, "gyro_sens": 1.0, "haptics": true, "sound": true, "hint": true, "killcam": true, "fps": false, "low": false, "plain": false}
var riders := 0
var best := 0
var in_contract := false


func _ready() -> void:
	process_mode = Node.PROCESS_MODE_ALWAYS
	get_tree().set_auto_accept_quit(true)
	_load()
	ui = CanvasLayer.new()
	ui.layer = 10
	add_child(ui)
	sfx = Sfx.new()
	add_child(sfx)
	if settings["low"]:
		_graphics()
	_start(true)
	_title()


func _notification(what: int) -> void:
	if what == NOTIFICATION_WM_GO_BACK_REQUEST:
		if in_contract and not get_tree().paused and screen == null:
			_pause()
		elif get_tree().paused:
			_resume()
		elif not in_contract and screen != null and screen.name != "Title":
			_title()
		else:
			get_tree().quit()


func _load() -> void:
	var cf := ConfigFile.new()
	if cf.load(SAVE) != OK:
		return
	for k: String in settings:
		settings[k] = cf.get_value("settings", k, settings[k])
	best = cf.get_value("progress", "best", 0)
	riders = cf.get_value("progress", "riders", 0)


func _save() -> void:
	var cf := ConfigFile.new()
	for k: String in settings:
		cf.set_value("settings", k, settings[k])
	cf.set_value("progress", "best", best)
	cf.set_value("progress", "riders", riders)
	cf.save(SAVE)


func _start(attract: bool) -> void:
	get_tree().paused = false
	if game != null:
		game.queue_free()
		game = null
	game = Game.new()
	game.process_mode = Node.PROCESS_MODE_PAUSABLE
	game.settings = settings.duplicate()
	game.riders = 0 if attract else riders
	game.attract = attract
	game.seed_value = int(Time.get_ticks_usec() & 0x7FFFFFFF) + 17
	game.sfx = sfx
	add_child(game)
	move_child(game, 0)
	game.finished.connect(_result)
	game.pause_requested.connect(_pause)
	in_contract = not attract


# ------------------------------------------------------------------------------------------ widgets

func _clear() -> void:
	if screen != null:
		screen.queue_free()
		screen = null


func _box(color: Color, pad := 0.0) -> StyleBoxFlat:
	var sb := StyleBoxFlat.new()
	sb.bg_color = color
	sb.set_content_margin_all(pad)
	sb.set_corner_radius_all(4)
	return sb


## A dimmed full-screen layer with one centred column. Returns the column.
func _open(name: String, width: float, dim := 0.55) -> VBoxContainer:
	_clear()
	screen = Control.new()
	screen.name = name
	screen.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	ui.add_child(screen)
	var shade := ColorRect.new()
	shade.color = Color(0.02, 0.025, 0.035, dim)
	shade.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	screen.add_child(shade)
	var centre := CenterContainer.new()
	centre.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	screen.add_child(centre)
	var panel := PanelContainer.new()
	panel.add_theme_stylebox_override("panel", _box(Color(0.04, 0.05, 0.065, 0.86), 26.0))
	panel.custom_minimum_size = Vector2(width, 0)
	centre.add_child(panel)
	var col := VBoxContainer.new()
	col.add_theme_constant_override("separation", 10)
	panel.add_child(col)
	return col


func _label(parent: Node, text: String, px: int, color := INK, centre := false, wrap := true) -> Label:
	var l := Label.new()
	l.text = text
	l.add_theme_font_size_override("font_size", px)
	l.add_theme_color_override("font_color", color)
	if wrap:
		l.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	if centre:
		l.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	parent.add_child(l)
	return l


func _btn(parent: Node, text: String, cb: Callable, strong := false) -> Button:
	var b := Button.new()
	b.text = text
	b.custom_minimum_size = Vector2(0, 64)
	b.add_theme_font_size_override("font_size", 23)
	b.add_theme_color_override("font_color", Color(0.05, 0.05, 0.05) if strong else INK)
	b.add_theme_color_override("font_pressed_color", Color(0.05, 0.05, 0.05) if strong else INK)
	b.add_theme_color_override("font_hover_color", Color(0.05, 0.05, 0.05) if strong else INK)
	var base := AMBER if strong else Color(0.16, 0.18, 0.21, 0.95)
	b.add_theme_stylebox_override("normal", _box(base, 10.0))
	b.add_theme_stylebox_override("hover", _box(base.lightened(0.08), 10.0))
	b.add_theme_stylebox_override("pressed", _box(base.darkened(0.15), 10.0))
	b.add_theme_stylebox_override("focus", _box(Color(0, 0, 0, 0), 10.0))
	b.pressed.connect(cb)
	parent.add_child(b)
	return b


func _toggle(parent: Node, text: String, on: bool, cb: Callable) -> Button:
	var b := _btn(parent, "", func() -> void: pass)
	var state := [on]
	var refresh := func() -> void:
		b.text = ("ON    " if state[0] else "OFF   ") + text
		b.add_theme_color_override("font_color", AMBER if state[0] else DIM)
	refresh.call()
	b.alignment = HORIZONTAL_ALIGNMENT_LEFT
	b.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	b.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	b.pressed.connect(func() -> void:
		state[0] = not state[0]
		refresh.call()
		cb.call(state[0]))
	return b


func _gap(parent: Node, h: float) -> void:
	var s := Control.new()
	s.custom_minimum_size = Vector2(0, h)
	parent.add_child(s)


# ------------------------------------------------------------------------------------------ screens

func _title() -> void:
	if game == null or not game.attract:
		_start(true)
	in_contract = false
	var col := _open("Title", 520.0, 0.35)
	_label(col, "THE GLASS CLAUSE", 44, INK, true)
	_label(col, "Every death an uncontested accident", 18, AMBER, true)
	_gap(col, 14)
	_label(col, "ACT I  ·  VILLA AURELIA", 16, DIM, true)
	_btn(col, "OPEN THE DOSSIER", _dossier, true)
	_btn(col, "HOW IT WORKS", _howto)
	_btn(col, "SETTINGS", _settings)
	if best > 0:
		_gap(col, 4)
		_label(col, "Best disbursement  $%s" % _money(best), 16, DIM, true)


func _dossier() -> void:
	var col := _open("Dossier", 760.0, 0.6)
	_label(col, "POLICY #VR-0041", 16, AMBER)
	_label(col, "Tomasz Bielski, “The Actuary”", 30)
	_label(col, "Villa Aurelia, Montenegro  ·  Sovereign Catastrophe Bond (Structural Failure / Natural Causes)", 16, DIM)
	_label(col, "Confirmed ballistic trauma voids disbursement.", 18, RED)
	_gap(col, 4)
	_label(col, "He leans on the glass rail above the infinity pool. Glass shatters.\nThe fuse box on the generator shed makes the wet patio live for five seconds.\nA car alarm pulls the nearest guard off his post.", 17)
	_gap(col, 4)
	_label(col, "RIDERS  ·  optional, each multiplies the payout", 14, DIM)
	for rd: int in Sim.RIDERS:
		_toggle(col, "%s  x%s   %s" % [Sim.rider_name(rd), Sim.rider_mult(rd), Sim.rider_desc(rd)], (riders & rd) != 0,
			func(on: bool) -> void:
				riders = (riders | rd) if on else (riders & ~rd)
				_save())
	_gap(col, 4)
	var row := HBoxContainer.new()
	row.add_theme_constant_override("separation", 10)
	col.add_child(row)
	_btn(row, "BACK", _title).size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_btn(row, "BEGIN CONTRACT", _begin, true).size_flags_horizontal = Control.SIZE_EXPAND_FILL


func _begin() -> void:
	_clear()
	_start(false)


func _howto() -> void:
	var col := _open("HowTo", 760.0, 0.6)
	_label(col, "HOW IT WORKS", 26)
	for line: String in HOW_TO:
		_label(col, "·  " + line, 18)
	_gap(col, 6)
	_btn(col, "BACK", _title)


func _settings() -> void:
	var col := _open("Settings", 960.0, 0.6)
	_label(col, "SETTINGS", 26)
	var sl := _label(col, "", 17, DIM)
	var slider := HSlider.new()
	slider.min_value = 0.4
	slider.max_value = 2.2
	slider.step = 0.05
	slider.value = settings["sens"]
	slider.custom_minimum_size = Vector2(0, 44)
	col.add_child(slider)
	var show := func(v: float) -> void:
		sl.text = "Aim sensitivity  %.2f" % v
	show.call(slider.value)
	slider.value_changed.connect(func(v: float) -> void:
		settings["sens"] = v
		show.call(v))
	var grid := GridContainer.new()
	grid.columns = 2
	grid.add_theme_constant_override("h_separation", 10)
	grid.add_theme_constant_override("v_separation", 10)
	col.add_child(grid)
	var was_low: bool = settings["low"]
	_toggle(grid, "Gyroscope fine aim", settings["gyro"], func(on: bool) -> void: settings["gyro"] = on)
	_toggle(grid, "Haptics", settings["haptics"], func(on: bool) -> void: settings["haptics"] = on)
	_toggle(grid, "Sound", settings["sound"], func(on: bool) -> void: settings["sound"] = on)
	_toggle(grid, "Impact chevron in the scope", settings["hint"], func(on: bool) -> void: settings["hint"] = on)
	_toggle(grid, "Slow-motion camera on accidents", settings["killcam"], func(on: bool) -> void: settings["killcam"] = on)
	_toggle(grid, "Plain HUD: no score pop-ups or name tag", settings["plain"], func(on: bool) -> void: settings["plain"] = on)
	_toggle(grid, "Low graphics, for a smoother frame rate", settings["low"], func(on: bool) -> void: settings["low"] = on)
	_toggle(grid, "Show frame rate", settings["fps"], func(on: bool) -> void: settings["fps"] = on)
	_gap(col, 6)
	_btn(col, "DONE", func() -> void:
		_save()
		sfx.set_enabled(settings["sound"])
		if settings["low"] != was_low:
			_graphics()
			_start(true)
		elif game != null:
			game.settings = settings.duplicate()
		_title())


## Low graphics drops the stain and roughness layers, anti-aliasing and a quarter of the 3D resolution.
func _graphics() -> void:
	var low: bool = settings["low"]
	Mats.detail = not low
	Mats.clear()
	var vp := get_viewport()
	vp.scaling_3d_scale = 0.75 if low else 1.0
	if low:
		vp.msaa_3d = Viewport.MSAA_DISABLED
	else:
		vp.msaa_3d = Viewport.MSAA_2X if OS.has_feature("mobile") else Viewport.MSAA_4X


func _pause() -> void:
	if not in_contract or get_tree().paused or screen != null:
		return
	get_tree().paused = true
	var col := _open("Pause", 460.0, 0.6)
	_label(col, "PAUSED", 28, INK, true)
	_btn(col, "RESUME", _resume, true)
	_btn(col, "RESTART", _begin)
	_btn(col, "ABANDON CONTRACT", func() -> void:
		get_tree().paused = false
		in_contract = false
		_title())


func _resume() -> void:
	_clear()
	get_tree().paused = false


func _money(v: int) -> String:
	var s := str(absi(v))
	var out := ""
	while s.length() > 3:
		out = "," + s.substr(s.length() - 3) + out
		s = s.substr(0, s.length() - 3)
	return ("-" if v < 0 else "") + s + out


func _result(r: Dictionary) -> void:
	in_contract = false
	var col := _open("Result", 720.0, 0.72)
	if r["success"]:
		_label(col, r["status"], 34, GREEN)
		for line: Array in r["lines"]:
			var row := HBoxContainer.new()
			col.add_child(row)
			_label(row, line[0], 17, INK if line[1] >= 0 else RED).size_flags_horizontal = Control.SIZE_EXPAND_FILL
			if line[1] != 0:
				_label(row, "%s$%s" % ["-" if line[1] < 0 else "", _money(absi(line[1]))], 17, INK if line[1] >= 0 else RED, false, false)
		_gap(col, 4)
		var total := HBoxContainer.new()
		col.add_child(total)
		_label(total, "DISBURSEMENT  ·  GRADE %s" % r["grade"], 22, AMBER).size_flags_horizontal = Control.SIZE_EXPAND_FILL
		_label(total, "$%s" % _money(r["payout"]), 26, AMBER, false, false)
		if r["payout"] > best:
			best = r["payout"]
			_save()
			_label(col, "New best.", 16, GREEN)
	else:
		_label(col, r["status"], 34, RED)
		_label(col, r["body"], 19)
		_label(col, "Rounds fired: %d" % r["shots"], 16, DIM)
	_gap(col, 6)
	var row2 := HBoxContainer.new()
	row2.add_theme_constant_override("separation", 10)
	col.add_child(row2)
	_btn(row2, "MENU", _title).size_flags_horizontal = Control.SIZE_EXPAND_FILL
	_btn(row2, "RUN IT AGAIN", _begin, true).size_flags_horizontal = Control.SIZE_EXPAND_FILL
