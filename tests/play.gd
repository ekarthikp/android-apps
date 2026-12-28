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


func senses() -> void:
	await fresh()
	var hg := npc("House guard")
	var sim: Sim = game.sim
	await secs(0.5)
	var eye := hg.pos + Vector3(0, 1.62, 0)
	var terrace := Vector3(hg.pos.x, 1.0, 3.0)
	hg.yaw = 0.0
	hg.fig.bones["neck"].rotation = Vector3.ZERO
	hg.fig.bones["spine"].rotation = Vector3.ZERO
	ok(sim.can_see(hg, terrace), "a guard indoors sees the terrace through the window glass")
	hg.yaw = PI
	ok(not sim.can_see(hg, terrace), "but not with his back to it")
	var garage := Vector3(-27.0, 1.2, -6.0)
	hg.yaw = atan2(garage.x - hg.pos.x, garage.z - hg.pos.z)
	ok(not sim.can_see(hg, garage), "walls block his view", "dist %.1f" % eye.distance_to(garage))
	hg.yaw = 0.0
	ok(not sim.can_see(hg, hg.pos + Vector3(0, 1.0, 30.0)), "sight runs out past sixteen metres")
	ok(sim.can_see(hg, hg.pos + Vector3(0.5, 0.3, -1.5)), "something at his feet needs no turning round")


func weight() -> void:
	await fresh()
	var dg := npc("Driveway guard")
	ok(await until(func() -> bool: return dg.vel > 0.05, 30.0), "the driveway guard sets off")
	await secs(0.1)
	ok(dg.vel < 0.7, "he builds up speed rather than snapping to it", "%.2f m/s after a tenth of a second" % dg.vel)
	ok(await until(func() -> bool: return dg.vel > 1.2, 3.0), "and reaches walking pace within a couple of steps", "%.2f m/s" % dg.vel)
	var peak := dg.vel
	ok(await until(func() -> bool: return dg.at_stop, 40.0), "he arrives at his next mark")
	ok(dg.vel < 0.5 and peak > 1.2, "having braked into it", "%.2f m/s on arrival" % dg.vel)


func _run() -> void:
	await senses()
	await weight()
	await rail()
	await void_claim()
	await alarm()
	await fuse()
	await load_drop()
	await car_lure()
	await quiet_guard()
	await window()
	await focus()
	print("\n%d checks, %d failed" % [checks, failures])
	quit(1 if failures > 0 else 0)


func focus() -> void:
	await fresh()
	game.key_breath = true
	await secs(0.8)
	ok(game.motion.holding and Engine.time_scale > 0.97, "holding breath with the naked eye does not slow the world", "x%.2f" % Engine.time_scale)
	game.key_breath = false
	await secs(0.6)
	for i in 3:
		game.zoom(1)
	await secs(2.0)
	game.key_breath = true
	await secs(0.6)
	ok(game.mag > 4.9 and Engine.time_scale < 0.62, "at high magnification it does", "%.1fx, time x%.2f" % [game.mag, Engine.time_scale])
	game.key_breath = false
	await secs(1.0)
	ok(Engine.time_scale > 0.95, "and it comes back when the breath goes", "x%.2f" % Engine.time_scale)
	# a clean lethal hit buys a short held moment
	var dg := npc("Driveway guard")
	await secs(0.3)
	game.aim_at(dg.fig.head_pos())
	await process_frame
	game.aim_at(dg.fig.head_pos())
	game.fire()
	ok(await until(func() -> bool: return not dg.alive, 1.5), "a round to the head drops the driveway guard")
	ok(game.beat_t > 0.0 or Engine.time_scale < 0.9, "and time slows for a beat", "beat %.2f s, time x%.2f" % [game.beat_t, Engine.time_scale])
	ok(await until(func() -> bool: return game.beat_t <= 0.0 and Engine.time_scale > 0.95, 4.0), "then runs on")


func rail() -> void:
	await fresh(Sim.RIDER_CONCEALED | Sim.RIDER_NO_FLESH, true)
	var t := game.sim.target()
	ok(await until(func() -> bool: return t.pose == "lean" and t.at_stop and t.front_k > 0.99, 150.0), "the insured walks up and leans on the balcony rail", "t=%.0f s" % game.sim.time)
	ok(game.sim.alert_level == 0, "nobody is suspicious while he walks his routine")
	var r := game.level.rail_at(t.floor, t.x)
	# shoot the pane well clear of him: a round through the glass carries on into whatever is behind it
	var bg0 := npc("Balcony guard")
	await shoot(Vector3(t.x + 3.0, 5.3, 4.97))
	ok(r.state == 1, "the rail shatters")
	ok(bg0.ai != Sim.AI_INVESTIGATING and (bg0.startle > 0.0 or not bg0.pending.is_empty() or bg0.notice > 0.0 or bg0.ai == Sim.AI_SUSPICIOUS), "the guard on the balcony flinches before he understands", "ai %d" % bg0.ai)
	ok(not t.alive and t.cause == Sim.C_FALL, "he goes over with it: a fall, not a shooting")
	ok(game.sim.tally.flesh_hits == 0, "no round touched a body")
	ok(game.kc_active, "the slow-motion camera takes over")
	ok(await until(func() -> bool: return bg0.rush and bg0.ai == Sim.AI_INVESTIGATING and bg0.pose == "run", 6.0), "the balcony guard runs to where he fell", "ai %d pose %s rush %s" % [bg0.ai, bg0.pose, str(bg0.rush)])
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
	ok(bg.alive and bg.ai != Sim.AI_ALERTED and bg.scare == 0, "the balcony guard treats it as an accident")
	ok(game.sim.tally.shocked >= 1, "those in earshot are shaken, and none of them is alerted", "%d shaken" % game.sim.tally.shocked)
	ok(game.fx.debris.size() >= 10, "the rail left glass, concrete and bar behind", "%d pieces" % game.fx.debris.size())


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
	# a round into the paving well away from him: he hears it, he does not know what it was
	var far_x := cg.x + 5.2 if cg.x < 28.0 else cg.x - 5.2
	await shoot(Vector3(far_x, 0.0, 0.4))
	ok(cg.startle > 0.0 or not cg.pending.is_empty() or cg.ai == Sim.AI_SUSPICIOUS, "a round landing in earshot makes him flinch and look")
	await secs(1.2)
	ok(not game.sim.evac and game.sim.tally.suspicions >= 1, "at that distance it raises suspicion, not the alarm", "ai %d, suspicions %d" % [cg.ai, game.sim.tally.suspicions])
	ok(cg.ai != Sim.AI_ALERTED, "he does not know there is a rifle")
	# and one that kicks grit over his shoes
	await shoot(Vector3(cg.x + 1.2, 0.0, 0.4))
	ok(await until(func() -> bool: return game.sim.evac, 3.0), "a round landing right beside him raises the alarm")
	ok(cg.ai == Sim.AI_ALERTED, "and he is the one who raised it")
	var late := 0
	for n in game.sim.npcs:
		if n.alive and n.def.role == Lv.R_GUARD and n.ai != Sim.AI_ALERTED:
			late += 1
	ok(late >= 2, "the alarm is not instant: most guards have not heard yet", "%d still unaware" % late)
	ok(t.ai != Sim.AI_EVACUATING, "nor has the insured")
	ok(await until(func() -> bool:
		for n in game.sim.npcs:
			if n.alive and n.def.role == Lv.R_GUARD and n.ai != Sim.AI_ALERTED and n.ai != Sim.AI_GONE:
				return false
		return true, 6.0), "within a few seconds the word has reached every guard")
	ok(await until(func() -> bool: return t.ai == Sim.AI_EVACUATING or t.ai == Sim.AI_GONE, 6.0), "and the insured runs for the road")
	var escorts := 0
	var covering := 0
	for n in game.sim.npcs:
		if n.def.role == Lv.R_GUARD and n.alive:
			if n.duty == Sim.DUTY_ESCORT:
				escorts += 1
			elif n.duty == Sim.DUTY_COVER:
				covering += 1
	ok(escorts == 1 and covering == 4, "one guard escorts him, the other four head for cover", "%d escort, %d cover" % [escorts, covering])
	ok(await until(func() -> bool: return game.ended, 60.0), "the contract closes")
	ok(game.sim.result["reason"] == Sim.F_EVACUATED, "he gets away: insured evacuated", game.sim.result["status"])
	var hidden := 0
	for n in game.sim.npcs:
		if n.def.role == Lv.R_GUARD and n.alive and n.duty == Sim.DUTY_COVER and n.in_cover and n.pose == "cover":
			for c: Array in game.level.cover:
				if c[0] == n.floor and absf(c[1] - n.x) < 0.3:
					hidden += 1
	ok(hidden >= 3, "guards end up crouched behind columns and walls", "%d in cover" % hidden)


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
	await secs(3.5)
	var p := dg.fig.pelvis_pos()
	ok(is_finite(p.y) and p.y > -1.0 and p.y < 2.5, "his ragdoll stays on the terrace", str(p))
	var spread := 0.0
	var settled := true
	for b: RigidBody3D in l.parts["bodies"]:
		var bp := b.global_position
		spread = maxf(spread, Vector2(bp.x + 15.2, bp.z - 1.5).length())
		if not (is_finite(bp.y) and bp.y > -0.2 and bp.y < 1.6 and b.linear_velocity.length() < 1.0):
			settled = false
	ok(settled, "the pallet and slabs come to rest on the terrace")
	ok(spread > 0.25, "the slabs scatter instead of landing as one block", "%.2f m" % spread)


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
