extends SceneTree
# Plays the contract through the real game node with a scripted marksman and checks the rules.
# Run: godot --headless --fixed-fps 60 --path . -s res://tests/play.gd

const Game = preload("res://scripts/game.gd")
const Sim = preload("res://scripts/sim.gd")
const Lv = preload("res://scripts/level.gd")

var game: Game
var checks := 0
var failures := 0


func ok(cond: bool, what: String, detail: String = "") -> void:
	checks += 1
	if not cond:
		failures += 1
	if not cond or OS.get_cmdline_user_args().has("--verbose-checks"):
		print("  %s  %s%s" % ["ok  " if cond else "FAIL", what, ("   [" + detail + "]") if detail != "" else ""])


func _initialize() -> void:
	_run()


func fresh(riders := 0, killcam := false, seed := 11) -> void:
	if game != null:
		game.queue_free()
		await process_frame
	game = Game.new()
	game.headless = true
	game.no_sway = true
	game.riders = riders
	game.seed_value = seed
	game.settings["killcam"] = killcam
	root.add_child(game)
	await physics_frame
	await physics_frame


func until(cond: Callable, max_s: float) -> bool:
	var frames := int(max_s * 60.0)
	for i in frames:
		if cond.call():
			return true
		await physics_frame
	return cond.call()


func secs(s: float) -> void:
	for i in int(s * 60.0):
		await physics_frame


func npc(name: String) -> Sim.Npc:
	for n in game.sim.npcs:
		if n.def.name == name:
			return n
	return null


func prop(kind: String, index := 0) -> Lv.Prop:
	var k := 0
	for p: Lv.Prop in game.level.props:
		if p.kind == kind:
			if k == index:
				return p
			k += 1
	return null


func shoot(at: Vector3) -> void:
	game.aim_at(at)
	await process_frame
	game.aim_at(at)
	game.fire()
	await secs(0.7)


func _run() -> void:
	await rail()
	await void_claim()
	await alarm()
	await fuse()
	await load_drop()
	await car_lure()
	await quiet_guard()
	await window()
	print("\n%d checks, %d failed" % [checks, failures])
	quit(1 if failures > 0 else 0)


func rail() -> void:
	await fresh(Sim.RIDER_CONCEALED | Sim.RIDER_NO_FLESH, true)
	var t := game.sim.target()
	ok(await until(func() -> bool: return t.pose == "lean" and t.at_stop and t.front_k > 0.99, 150.0), "the insured walks up and leans on the balcony rail", "t=%.0f s" % game.sim.time)
	ok(game.sim.alert_level == 0, "nobody is suspicious while he walks his routine")
	var r := game.level.rail_at(t.floor, t.x)
	# shoot the pane well clear of him: a round through the glass carries on into whatever is behind it
	await shoot(Vector3(t.x + 3.0, 5.3, 4.97))
	ok(r.state == 1, "the rail shatters")
	ok(not t.alive and t.cause == Sim.C_FALL, "he goes over with it: a fall, not a shooting")
	ok(game.sim.tally.flesh_hits == 0, "no round touched a body")
	ok(game.kc_active, "the slow-motion camera takes over")
	ok(await until(func() -> bool: return t.in_water, 12.0), "he lands in the pool", "pelvis %s" % str(t.fig.pelvis_pos()))
	ok(t.body_hidden and game.sim.tally.target_hidden, "the body is out of sight")
	ok(await until(func() -> bool: return game.ended, 30.0), "the contract closes")
	var res: Dictionary = game.sim.result
	ok(res.get("success", false), "it pays out", str(res.get("status", "")))
	ok(not game.sim.evac, "there was no evacuation")
	ok(res.get("payout", 0) >= 27000, "an unseen fall into the pool with both riders grades A or better", "$%d grade %s" % [res.get("payout", 0), res.get("grade", "?")])
	var p := t.fig.pelvis_pos()
	ok(is_finite(p.x) and is_finite(p.y) and is_finite(p.z) and p.y > -3.0 and p.y < 1.0, "the ragdoll came to rest in the pool basin", str(p))
	# the balcony guard saw an accident: he looks into it and goes back to work
	var bg := npc("Balcony guard")
	ok(bg.alive and bg.ai != Sim.AI_ALERTED, "the balcony guard treats it as an accident")


func void_claim() -> void:
	await fresh()
	var t := game.sim.target()
	await secs(1.0)
	await shoot(t.fig.chest_pos())
	ok(not t.alive and t.cause == Sim.C_BULLET, "a round in the chest kills the insured")
	ok(await until(func() -> bool: return game.ended, 20.0), "the contract closes")
	ok(not game.sim.result["success"] and game.sim.result["reason"] == Sim.F_VOID, "a bullet in the insured voids the claim", game.sim.result["status"])
	await fresh()
	t = game.sim.target()
	await secs(1.0)
	await shoot(t.fig.bones["shin_l"].global_position + Vector3(0, -0.25, 0))
	ok(t.alive and game.sim.tally.flesh_hits == 1, "a leg wound does not kill him")
	ok(game.sim.pending_end == 2 and game.sim.end_reason == Sim.F_VOID, "but it still voids the claim")
	ok(game.sim.evac and t.ai == Sim.AI_EVACUATING, "and it raises the alarm")


func alarm() -> void:
	await fresh()
	var cg := npc("Courtyard guard")
	var t := game.sim.target()
	for i in 3:
		await shoot(Vector3(cg.x + 1.5, 1.2, -2.0) if cg.x > 24.2 else Vector3(cg.x + 1.5, 0.0, 0.3))
		await secs(1.0)
		if i == 0:
			ok(not game.sim.evac and game.sim.tally.suspicions >= 1, "one round landing nearby raises suspicion, not the alarm")
	ok(game.sim.evac, "three rounds landing by the same guard raise the alarm")
	ok(t.ai == Sim.AI_EVACUATING or t.ai == Sim.AI_GONE, "the insured runs for the road")
	ok(await until(func() -> bool: return game.ended, 60.0), "the contract closes")
	ok(game.sim.result["reason"] == Sim.F_EVACUATED, "he gets away: insured evacuated", game.sim.result["status"])


func fuse() -> void:
	await fresh()
	var t := game.sim.target()
	ok(await until(func() -> bool: return t.pose == "phone" and t.at_stop, 220.0), "he takes his call on the wet patio", "t=%.0f s" % game.sim.time)
	var f := prop(Lv.K_FUSE)
	await shoot(f.pos + Vector3(0, 0, 0.1))
	ok(f.state == 1 and f.link.timer > 0.0, "the fuse box blows and the patio goes live")
	ok(await until(func() -> bool: return not t.alive, 4.0) and t.cause == Sim.C_ELECTRIC, "he is electrocuted")
	ok(await until(func() -> bool: return game.ended, 30.0) and game.sim.result["success"], "electrical fault pays out", str(game.sim.result.get("status", "")))


func load_drop() -> void:
	await fresh()
	var dg := npc("Driveway guard")
	ok(await until(func() -> bool: return dg.pose == "smoke" and dg.at_stop, 90.0), "the driveway guard stops for a cigarette under the hoist")
	var l := prop(Lv.K_LOAD)
	await shoot(Vector3(-15.2, 5.6, 1.5))
	ok(l.state >= 1, "the chain parts")
	ok(await until(func() -> bool: return l.state == 2, 4.0), "the pallet comes down")
	ok(not dg.alive and dg.cause == Sim.C_CRUSH, "the guard is under it")
	ok(game.sim.tally.accidents_guard == 1 and not game.sim.evac, "collateral accident, no alarm")
	await secs(3.0)
	var p := dg.fig.pelvis_pos()
	ok(is_finite(p.y) and p.y > -1.0 and p.y < 2.5, "his ragdoll stays on the terrace", str(p))


func car_lure() -> void:
	await fresh()
	var car := prop(Lv.K_CAR)
	await shoot(car.pos)
	ok(car.state == 1, "a round in the car sets off the alarm")
	ok(game.sim.tally.suspicions == 0, "nobody takes a hit on bodywork for gunfire")
	var who: Array = [null]
	ok(await until(func() -> bool:
		for n in game.sim.npcs:
			if n.ai == Sim.AI_DISTRACTED:
				who[0] = n
				return true
		return false, 6.0), "the nearest guard leaves his post for it")
	var n: Sim.Npc = who[0]
	if n != null:
		ok(n.def.role == Lv.R_GUARD, "it is a guard, not the insured", n.def.name)
		ok(await until(func() -> bool: return n.ai == Sim.AI_PATROL, 60.0), "he checks the car and goes back", "x=%.1f" % n.x)
		ok(car.state == 0, "the alarm is off again")


func quiet_guard() -> void:
	await fresh()
	var rg := npc("Roof guard")
	await secs(2.0)
	await shoot(rg.fig.head_pos())
	ok(not rg.alive and rg.headshot, "the roof guard drops to a head shot")
	await secs(8.0)
	ok(not game.sim.evac, "nobody saw it, so no alarm yet")
	ok(game.sim.tally.guard_direct == 1, "it is counted as a direct hit")


func window() -> void:
	await fresh()
	var n0 := game.sim.npcs.size()
	ok(n0 == 6, "six people on site")
	# everyone can walk their whole routine: no one gets stuck for the length of the window
	var stops := {}
	for n in game.sim.npcs:
		stops[n.id] = {}
	for i in int(game.level.time_limit * 60.0) + 600:
		if game.ended:
			break
		for n in game.sim.npcs:
			if n.at_stop and n.ai == Sim.AI_PATROL:
				stops[n.id][n.route_idx] = true
		await physics_frame
	for n in game.sim.npcs:
		ok(stops[n.id].size() == n.def.route.size(), "%s reaches every stop of the routine" % n.def.name, "%d of %d" % [stops[n.id].size(), n.def.route.size()])
	ok(game.ended and game.sim.result["reason"] == Sim.F_EXPIRED, "doing nothing lets the window close", str(game.sim.result.get("status", "")))
	ok(game.sim.tally.suspicions == 0 and not game.sim.evac, "an untouched evening stays calm")
