extends SceneTree
# Drives the real app (menus, HUD, touch input, kill-cam, result) and saves frames to look at.
# Run under a display with --fixed-fps 60: see tools/shots.sh

const Sim = preload("res://scripts/sim.gd")

var out_dir := "/tmp/gc-smoke"
var main: Node
var errors := 0


func _initialize() -> void:
	var args := OS.get_cmdline_user_args()
	if args.size() > 0:
		out_dir = args[0]
	DirAccess.make_dir_recursive_absolute(out_dir)
	main = (load("res://main.tscn") as PackedScene).instantiate()
	root.add_child(main)
	_run()


func note(cond: bool, what: String) -> void:
	if not cond:
		errors += 1
	print(("ok    " if cond else "FAIL  ") + what)


## Undrawn frames are nearly free on a software renderer, so drawing is only switched on for a shot.
## This needs --fixed-fps and must go if the game ever uses GPU particles.
func shot(name: String) -> void:
	RenderingServer.render_loop_enabled = true
	for i in 5:
		await process_frame
	root.get_texture().get_image().save_png("%s/%s.png" % [out_dir, name])
	RenderingServer.render_loop_enabled = false
	print("saved ", name)


func frames(n: int) -> void:
	for i in n:
		await physics_frame


func touch(index: int, pos: Vector2, pressed: bool) -> void:
	var ev := InputEventScreenTouch.new()
	ev.index = index
	ev.position = pos
	ev.pressed = pressed
	Input.parse_input_event(ev)


func drag(index: int, from: Vector2, to: Vector2, steps: int) -> void:
	var prev := from
	for i in steps:
		var p := from.lerp(to, float(i + 1) / steps)
		var ev := InputEventScreenDrag.new()
		ev.index = index
		ev.position = p
		ev.relative = p - prev
		Input.parse_input_event(ev)
		prev = p
		await process_frame


func _run() -> void:
	RenderingServer.render_loop_enabled = false
	await frames(30)
	await shot("1_title")
	main._settings()
	await frames(5)
	await shot("1b_settings")
	main._title()
	await frames(5)
	# the low-graphics switch rebuilds the world without the costlier layers, and back again
	main.settings["low"] = true
	main._graphics()
	main._start(true)
	await frames(20)
	note(main.game != null and root.scaling_3d_scale < 1.0, "low graphics rebuilds the scene at reduced resolution")
	await shot("1c_low")
	main.settings["low"] = false
	main._graphics()
	main._start(true)
	await frames(20)
	note(is_equal_approx(root.scaling_3d_scale, 1.0), "and switches back")
	main._dossier()
	await frames(5)
	await shot("2_dossier")
	main._begin()
	await frames(20)
	var g = main.game
	note(g != null and not g.attract and g.hud != null, "a contract starts with its HUD")
	await shot("3_overview")

	# touch: drag to aim, tap + to zoom, hold breath, press and release fire
	var yaw0: float = g.yaw
	touch(0, Vector2(400, 300), true)
	await drag(0, Vector2(400, 300), Vector2(520, 300), 20)
	touch(0, Vector2(520, 300), false)
	await frames(20)
	note(g.yaw > yaw0 + 0.01, "dragging right swings the rifle right")
	var zin: Vector2 = g.buttons["zin"]["pos"]
	touch(0, zin, true)
	touch(0, zin, false)
	await frames(2)
	touch(0, zin, true)
	touch(0, zin, false)
	await frames(40)
	note(g.mag_idx == 2 and absf(g.mag - 5.0) < 0.1, "two taps on + reach 5x")
	var br: Vector2 = g.buttons["breath"]["pos"]
	touch(1, br, true)
	await frames(50)
	note(g.motion.holding and Engine.time_scale < 0.8, "holding BREATH stills the scope and slows time")
	touch(1, br, false)
	await frames(30)
	var tg = g.sim.target()
	g.aim_at(tg.fig.chest_pos() + Vector3(3.5, 0.6, 0))
	await frames(2)
	await shot("4_scope_5x")
	var fire: Vector2 = g.buttons["fire"]["pos"]
	var shots0: int = g.sim.tally.shots
	g.aim_at(Vector3(70.0, 30.0, -90.0))
	touch(0, fire, true)
	await frames(6)
	touch(0, fire, false)
	await frames(3)
	note(g.blackout > 0.5, "the shot takes the scope picture away for a moment")
	await frames(9)
	await shot("4b_recoil")
	await frames(8)
	note(not g.trails.is_empty() and g.trails[0]["pts"].size() >= 2, "the round leaves a wake in the air")
	await shot("4c_trail")
	await frames(90)
	note(g.blackout < 0.02 and g.trails.is_empty(), "the picture comes back and the wake is gone inside a second")
	note(g.sim.tally.shots == shots0 + 1 and g.sim.ammo == 4, "pressing and releasing FIRE sends one round")
	note(g.sim.tally.suspicions == 0, "a round into the far hillside disturbs nobody")

	# people, close up
	var dg = null
	for n in g.sim.npcs:
		if n.def.name == "Driveway guard":
			dg = n
	g.mag_idx = 3
	g.aim_at(dg.fig.chest_pos())
	await frames(40)
	g.aim_at(dg.fig.chest_pos())
	await shot("5_guard_8x")

	# wait for him to lean on the rail, then take the shot and watch the kill-cam
	g.no_sway = true
	var waited := 0
	while not (tg.pose == "lean" and tg.at_stop and tg.front_k > 0.99) and waited < 60 * 160:
		await physics_frame
		waited += 1
	note(tg.pose == "lean", "the insured comes to the rail")
	g.mag_idx = 2
	g.aim_at(tg.fig.chest_pos() + Vector3(1.5, 0.3, 0))
	await frames(40)
	g.aim_at(tg.fig.chest_pos() + Vector3(1.5, 0.3, 0))
	await shot("6_lean_5x")
	g.aim_at(Vector3(tg.x + 3.0, 5.3, 4.97))
	await frames(2)
	g.fire()
	await frames(34)
	note(not tg.alive and g.kc_active, "the rail goes and the slow-motion camera cuts in")
	await shot("7_killcam_a")
	await frames(40)
	await shot("8_killcam_b")
	var guard := 0
	while not g.ended and guard < 60 * 40:
		await physics_frame
		guard += 1
	await frames(10)
	note(g.ended and g.sim.result.get("success", false), "the contract pays out")
	await shot("9_result")
	main._title()
	await frames(20)
	note(main.game != null and main.game.attract, "back to the title")
	print("smoke: %d failed" % errors)
	quit(1 if errors > 0 else 0)
