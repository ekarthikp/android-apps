extends Node3D
# A person: a jointed figure built from capsules and spheres, posed procedurally, with hit boxes
# on the limbs, body and head. On death it hands its parts to the physics engine as a ragdoll.
# The figure faces +Z at zero yaw.

const Mats = preload("res://scripts/mats.gd")
const Kit = preload("res://scripts/kit.gd")

const PART_LIMB := 0
const PART_BODY := 2
const PART_HEAD := 3

var ref: Variant = null             # the rules-side person this figure belongs to
var pose := "idle"
var t := 0.0
var seed_f := 0.0
var bones := {}                     # name -> Node3D pivot
var goal := {}                      # name -> Vector3 euler
var pelvis_y := 0.95
var areas: Array[Area3D] = []
var prop_nodes := {}                # pistol, phone, glass shown by pose
var rag := {}                       # name -> RigidBody3D once dead
var dead := false

const ORDER := ["pelvis", "spine", "neck", "arm_l", "fore_l", "arm_r", "fore_r", "leg_l", "shin_l", "leg_r", "shin_r"]
const PARENT := {"spine": "pelvis", "neck": "spine", "arm_l": "spine", "fore_l": "arm_l", "arm_r": "spine",
	"fore_r": "arm_r", "leg_l": "pelvis", "shin_l": "leg_l", "leg_r": "pelvis", "shin_r": "leg_r"}
const REST := {"pelvis": Vector3(0, 0.95, 0), "spine": Vector3(0, 0.1, 0), "neck": Vector3(0, 0.5, 0),
	"arm_l": Vector3(-0.215, 0.44, 0), "fore_l": Vector3(0, -0.3, 0), "arm_r": Vector3(0.215, 0.44, 0), "fore_r": Vector3(0, -0.3, 0),
	"leg_l": Vector3(-0.095, 0.0, 0), "shin_l": Vector3(0, -0.45, 0), "leg_r": Vector3(0.095, 0.0, 0), "shin_r": Vector3(0, -0.45, 0)}
const MASS := {"pelvis": 12.0, "spine": 24.0, "neck": 5.0, "arm_l": 2.2, "fore_l": 1.8, "arm_r": 2.2, "fore_r": 1.8,
	"leg_l": 8.0, "shin_l": 5.0, "leg_r": 8.0, "shin_r": 5.0}


func setup(look: String, owner_ref: Variant, variant: int) -> void:
	ref = owner_ref
	seed_f = float(variant) * 1.713
	var skin_c: Color = [Color(0.78, 0.6, 0.48), Color(0.62, 0.45, 0.34), Color(0.84, 0.68, 0.56), Color(0.5, 0.36, 0.27)][variant % 4]
	var jacket := Color(0.07, 0.075, 0.09)
	var trousers := Color(0.06, 0.065, 0.08)
	var shirt := Color(0.82, 0.82, 0.8)
	var hair := Color(0.08, 0.06, 0.05)
	var girth := 1.0
	if look == "bielski":
		jacket = Color(0.8, 0.74, 0.62)
		trousers = Color(0.74, 0.68, 0.57)
		shirt = Color(0.35, 0.12, 0.14)
		hair = Color(0.62, 0.62, 0.62)
		skin_c = Color(0.82, 0.64, 0.52)
		girth = 1.18
	var m_jacket := Mats.cloth(jacket)
	var m_tr := Mats.cloth(trousers)
	var m_skin := Mats.skin(skin_c)
	var m_shoe := Mats.solid(Color(0.04, 0.04, 0.04), 0.4)

	for name: String in ORDER:
		var b := Node3D.new()
		b.name = name
		b.position = REST[name]
		(bones[PARENT[name]] if PARENT.has(name) else self).add_child(b)
		bones[name] = b
		goal[name] = Vector3.ZERO

	# a soft patch under the feet, where the renderer has no contact shadow to give
	Kit.blob(self, Vector3(0.0, 0.02, 0.0), Vector2(1.15, 1.15), 0.42)
	# pelvis and jacket skirt
	_cyl(bones["pelvis"], 0.165, 0.15, 0.2, Vector3(0, 0.0, 0), m_tr, Vector3(1.0, 1.0, 0.68 * girth))
	_cyl(bones["pelvis"], 0.185 * girth, 0.2 * girth, 0.2, Vector3(0, 0.06, 0), m_jacket, Vector3(1.0, 1.0, 0.7))
	# chest, shirt front, shoulders
	_cyl(bones["spine"], 0.2, 0.175 * girth, 0.46, Vector3(0, 0.23, 0), m_jacket, Vector3(1.0, 1.0, 0.64 * girth))
	Kit.box(bones["spine"], Vector3(0.09, 0.3, 0.02), Vector3(0, 0.3, 0.125 * girth), Mats.cloth(shirt), {"collide": false})
	Kit.ball(bones["spine"], 0.078, Vector3(-0.2, 0.44, 0), m_jacket)
	Kit.ball(bones["spine"], 0.078, Vector3(0.2, 0.44, 0), m_jacket)
	_cyl(bones["spine"], 0.05, 0.055, 0.1, Vector3(0, 0.5, 0), m_skin, Vector3.ONE)
	# head
	Kit.ball(bones["neck"], 0.105, Vector3(0, 0.14, 0.01), m_skin, Vector3(0.9, 1.1, 1.0))
	Kit.ball(bones["neck"], 0.108, Vector3(0, 0.17, -0.02), Mats.solid(hair, 0.7), Vector3(0.93, 0.95, 1.0))
	Kit.box(bones["neck"], Vector3(0.025, 0.03, 0.03), Vector3(0, 0.13, 0.11), m_skin, {"collide": false})
	for side: String in ["l", "r"]:
		var sx := -1.0 if side == "l" else 1.0
		_cap(bones["arm_" + side], 0.052, 0.34, Vector3(0, -0.15, 0), m_jacket)
		_cap(bones["fore_" + side], 0.044, 0.3, Vector3(0, -0.13, 0), m_jacket)
		Kit.ball(bones["fore_" + side], 0.046, Vector3(0, -0.3, 0), m_skin)
		_cap(bones["leg_" + side], 0.078, 0.5, Vector3(0, -0.22, 0), m_tr)
		_cap(bones["shin_" + side], 0.06, 0.48, Vector3(0, -0.22, 0), m_tr)
		Kit.box(bones["shin_" + side], Vector3(0.095, 0.07, 0.25), Vector3(0, -0.465, 0.055), m_shoe, {"collide": false})
		_area(bones["arm_" + side], PART_LIMB, 0.075, 0.36, Vector3(0, -0.15, 0))
		_area(bones["fore_" + side], PART_LIMB, 0.07, 0.36, Vector3(0, -0.16, 0))
		_area(bones["leg_" + side], PART_LIMB, 0.1, 0.5, Vector3(0, -0.22, 0))
		_area(bones["shin_" + side], PART_LIMB, 0.085, 0.52, Vector3(0, -0.24, 0))
		if sx > 0.0:
			# things the right hand can hold
			prop_nodes["pistol"] = Kit.box(bones["fore_r"], Vector3(0.035, 0.11, 0.2), Vector3(0, -0.34, 0.07), Mats.metal(Color(0.08, 0.08, 0.09), 0.4), {"collide": false})
			prop_nodes["phone"] = Kit.box(bones["fore_r"], Vector3(0.07, 0.14, 0.012), Vector3(0, -0.33, 0.04), Mats.solid(Color(0.05, 0.05, 0.06), 0.2), {"collide": false})
			prop_nodes["glass"] = Kit.cyl(bones["fore_r"], 0.035, 0.022, 0.11, Vector3(0, -0.33, 0.06), Mats.glass(Color(0.9, 0.82, 0.5, 0.55)), {"rot": Vector3(PI * 0.5, 0, 0)})
			prop_nodes["smoke"] = Kit.cyl(bones["fore_r"], 0.007, 0.007, 0.08, Vector3(0, -0.33, 0.07), Mats.glow(Color(1.0, 0.6, 0.3), 0.6), {"rot": Vector3(PI * 0.5, 0, 0)})
	for k: String in prop_nodes:
		prop_nodes[k].visible = false
	_area(bones["spine"], PART_BODY, 0.2, 0.62, Vector3(0, 0.22, 0))
	_area(bones["pelvis"], PART_BODY, 0.18, 0.36, Vector3(0, 0.0, 0))
	_area(bones["neck"], PART_HEAD, 0.125, 0.25, Vector3(0, 0.13, 0))


func _cyl(parent: Node3D, r_top: float, r_bot: float, h: float, pos: Vector3, mat: Material, squash: Vector3) -> void:
	var mi := Kit.cyl(parent, r_top, r_bot, h, pos, mat, {"segments": 10})
	mi.scale = squash


func _cap(parent: Node3D, r: float, h: float, pos: Vector3, mat: Material) -> void:
	var mi := MeshInstance3D.new()
	var cm := CapsuleMesh.new()
	cm.radius = r
	cm.height = h
	cm.radial_segments = 8
	cm.rings = 3
	mi.mesh = cm
	mi.material_override = mat
	mi.position = pos
	parent.add_child(mi)


func _area(parent: Node3D, part: int, r: float, h: float, pos: Vector3) -> void:
	var a := Area3D.new()
	var cs := CollisionShape3D.new()
	var sh := CapsuleShape3D.new()
	sh.radius = r
	sh.height = maxf(h, r * 2.0)
	cs.shape = sh
	a.add_child(cs)
	a.position = pos
	a.collision_layer = Kit.NPC
	a.collision_mask = 0
	a.monitoring = false
	a.set_meta("kind", "npc")
	a.set_meta("surf", "flesh")
	a.set_meta("ref", ref)
	a.set_meta("part", part)
	parent.add_child(a)
	areas.append(a)


func _j(name: String, x: float, y := 0.0, z := 0.0) -> void:
	goal[name] = Vector3(x, y, z)


func _pulse(period: float, hold: float, phase := 0.0) -> float:
	# 0..1 bump that rises, holds and falls once per period
	var u := fposmod(t + phase, period)
	return smoothstep(0.0, 0.5, u) * (1.0 - smoothstep(hold + 0.5, hold + 1.0, u))


## 0..1 pseudo-random value that stays put for one time slot, so each figure makes its own choices.
func _slot(period: float, salt: float) -> float:
	var k := floorf((t + seed_f * 3.1) / period)
	return fposmod(sin(k * 12.9898 + salt + seed_f) * 43758.5453, 1.0)


## Where the head wants to be: mostly ahead, and every few seconds a glance to one side that is
## held for a moment. Nobody stands with his head locked forward.
func _glance(period: float, reach: float) -> float:
	var pick := _slot(period, 1.7)
	if pick < 0.45:
		return 0.08 * sin((t + seed_f) * 0.6)
	var side := (_slot(period, 5.3) - 0.5) * 2.0
	var u := fposmod(t + seed_f * 3.1, period) / period
	return side * reach * smoothstep(0.0, 0.18, u) * (1.0 - smoothstep(0.7, 0.95, u))


## Standing people carry their weight on one leg and change over now and then. `k` is -1..1,
## which hip the weight is on; the pelvis drops to that side and the spine stays upright over it.
func _settle(k: float, amount := 1.0) -> void:
	var roll := 0.045 * k * amount
	goal["pelvis"] += Vector3(0.0, 0.0, roll)
	goal["spine"] += Vector3(0.0, 0.0, -roll * 1.3)
	goal["leg_l"] += Vector3(-0.07 * maxf(0.0, k) * amount, 0.0, -roll)
	goal["leg_r"] += Vector3(-0.07 * maxf(0.0, -k) * amount, 0.0, -roll)
	goal["shin_l"] += Vector3(0.16 * maxf(0.0, k) * amount, 0.0, 0.0)
	goal["shin_r"] += Vector3(0.16 * maxf(0.0, -k) * amount, 0.0, 0.0)
	goal["neck"] += Vector3(0.0, 0.0, roll * 0.4)


## Sets joint goals for the named pose and eases the figure towards them.
## lean is -1..1 (braking..accelerating) and tips the body into changes of speed; gait scales the
## stride, so a slow start is a short step rather than a full-speed walk cycle sliding on the spot.
func animate(new_pose: String, dt: float, walk_phase: float, flinch: float, lean := 0.0, gait := 1.0) -> void:
	if dead:
		return
	pose = new_pose
	t += dt
	var tt := t + seed_f
	for name: String in ORDER:
		goal[name] = Vector3.ZERO
	var py := 0.95
	var rate := 9.0
	var held := ""
	_j("arm_l", 0.05, 0.0, -0.06)
	_j("arm_r", 0.05, 0.0, 0.06)
	_j("fore_l", -0.18)
	_j("fore_r", -0.18)
	match pose:
		"walk", "run":
			var run := pose == "run"
			var amp := (0.75 if run else 0.48) * gait
			var s := sin(walk_phase)
			var c := cos(walk_phase)
			var sa := sin(walk_phase - 0.3)      # the arms trail the legs by a fraction of a step
			_j("leg_l", -amp * s)
			_j("leg_r", amp * s)
			_j("shin_l", 0.12 + (1.1 if run else 0.7) * gait * maxf(0.0, c))
			_j("shin_r", 0.12 + (1.1 if run else 0.7) * gait * maxf(0.0, -c))
			_j("arm_l", amp * 0.8 * sa, 0.0, -0.07)
			_j("arm_r", -amp * 0.8 * sa, 0.0, 0.07)
			_j("fore_l", -1.3 if run else -0.22 - 0.38 * gait * maxf(0.0, -sa))
			_j("fore_r", -1.3 if run else -0.22 - 0.38 * gait * maxf(0.0, sa))
			_j("pelvis", 0.0, -0.06 * s * gait, 0.035 * c * gait)
			_j("spine", (0.3 if run else 0.05) + 0.2 * lean, 0.12 * s * gait, -0.03 * c * gait)
			_j("neck", -0.12 * lean, -0.06 * s * gait + (0.0 if run else _glance(5.3, 0.55)))
			py = 0.95 - 0.025 * absf(c) * gait - (0.04 if run else 0.0)
			rate = 14.0
		"lean":
			_j("spine", 0.5)
			_j("neck", -0.3, 0.25 * sin(tt * 0.35))
			_j("arm_l", -0.95, 0.0, 0.1)
			_j("arm_r", -0.95, 0.0, -0.1)
			_j("fore_l", -0.75)
			_j("fore_r", -0.75)
			_j("leg_l", -0.12)
			_j("shin_l", 0.2)
			_j("leg_r", 0.16)
			py = 0.93
		"smoke":
			var k := _pulse(5.0, 1.2)
			_j("arm_r", -0.75 * k, 0.0, 0.1)
			_j("fore_r", -0.2 - 1.9 * k)
			_j("neck", 0.0, _glance(6.1, 0.6))
			_settle(sin(tt * 0.19 + 1.0))
			held = "smoke"
		"drink":
			var k := _pulse(4.2, 1.0)
			_j("arm_r", -0.5 - 0.4 * k, 0.0, 0.12)
			_j("fore_r", -0.9 - 1.2 * k)
			_j("neck", -0.25 * k, _glance(5.7, 0.5) * (1.0 - k))
			_j("arm_l", 0.05, 0.0, -0.1)
			_settle(sin(tt * 0.17 + 2.0))
			held = "glass"
		"phone":
			_j("arm_r", -0.45, 0.0, 0.5)
			_j("fore_r", -2.35, 0.0, -0.3)
			_j("neck", 0.05, 0.3 * sin(tt * 0.45), 0.12)
			_j("arm_l", 0.2 * sin(tt * 0.9), 0.0, -0.12)
			_j("fore_l", -0.5 - 0.3 * sin(tt * 0.9))
			_j("spine", 0.02, 0.2 * sin(tt * 0.3))
			_settle(sin(tt * 0.23))
			held = "phone"
		"burn":
			_j("spine", 0.55)
			_j("neck", 0.2)
			_j("leg_l", -0.75)
			_j("shin_l", 1.25)
			_j("leg_r", -0.6)
			_j("shin_r", 1.2)
			_j("arm_r", -1.15 + 0.2 * sin(tt * 2.2), 0.0, 0.05)
			_j("fore_r", -0.35)
			_j("arm_l", -0.6, 0.0, -0.1)
			_j("fore_l", -1.2)
			py = 0.78
		"tremble":
			var j := sin(tt * 33.0) * 0.025
			_j("spine", 0.18 + j, j)
			_j("neck", 0.4 + j)
			_j("arm_l", -0.35 + j, 0.0, 0.25)
			_j("arm_r", -0.35 - j, 0.0, -0.25)
			_j("fore_l", -1.7)
			_j("fore_r", -1.7)
			rate = 20.0
		"look":
			_j("neck", -0.05, 0.75 * sin(tt * 2.1))
			_j("spine", 0.0, 0.3 * sin(tt * 1.05))
			_j("arm_r", -0.3, 0.0, 0.45)
			_j("fore_r", -2.2, 0.0, -0.3)
		"shock":
			# he has just watched someone die: a half step back, hands coming up to the face, eyes on it
			var j := sin(tt * 19.0) * 0.012
			_j("spine", 0.2 + j, 0.0, j)
			_j("neck", 0.34, 0.1 * sin(tt * 0.9))
			_j("arm_l", -1.05, 0.0, 0.5)
			_j("arm_r", -1.2, 0.0, -0.5)
			_j("fore_l", -2.15)
			_j("fore_r", -2.05)
			_j("leg_l", -0.2)
			_j("shin_l", 0.32)
			_j("leg_r", 0.22)
			_j("shin_r", 0.08)
			py = 0.92
			rate = 11.0
		"kneel":
			_j("leg_l", -1.45)
			_j("shin_l", 1.55)
			_j("leg_r", 0.25)
			_j("shin_r", 1.5)
			_j("spine", 0.4)
			_j("neck", 0.3)
			_j("arm_r", -0.9)
			_j("fore_r", -0.5)
			py = 0.52
		"aim":
			_j("arm_l", -1.42, 0.0, 0.32)
			_j("arm_r", -1.42, 0.0, -0.32)
			_j("fore_l", -0.12)
			_j("fore_r", -0.12)
			_j("spine", 0.06)
			_j("leg_l", -0.15)
			_j("leg_r", 0.15)
			held = "pistol"
		"cover":
			# down on one knee behind something solid, pistol low, head up and searching
			_j("leg_l", -1.45)
			_j("shin_l", 1.55)
			_j("leg_r", 0.25)
			_j("shin_r", 1.5)
			_j("spine", 0.28)
			_j("neck", -0.22, 0.2 * sin(tt * 1.3))
			_j("arm_l", -0.95, 0.0, 0.3)
			_j("arm_r", -0.95, 0.0, -0.3)
			_j("fore_l", -0.55)
			_j("fore_r", -0.55)
			py = 0.52
			held = "pistol"
		"flinch":
			# the startle: knees give, shoulders come up, hands go to the head
			_j("leg_l", -0.55)
			_j("shin_l", 0.95)
			_j("leg_r", -0.45)
			_j("shin_r", 0.85)
			_j("spine", 0.45)
			_j("neck", 0.3)
			_j("arm_l", -2.1, 0.0, 0.35)
			_j("arm_r", -2.1, 0.0, -0.35)
			_j("fore_l", -1.9)
			_j("fore_r", -1.9)
			py = 0.8
			rate = 24.0
		"cower":
			_j("leg_l", -1.2)
			_j("shin_l", 2.0)
			_j("leg_r", -1.2)
			_j("shin_r", 2.0)
			_j("spine", 0.7)
			_j("neck", 0.5)
			_j("arm_l", -2.6, 0.0, 0.3)
			_j("arm_r", -2.6, 0.0, -0.3)
			_j("fore_l", -1.8)
			_j("fore_r", -1.8)
			py = 0.5
		"convulse":
			for name: String in ORDER:
				goal[name] = Vector3(sin(tt * 47.0 + name.hash() % 7) * 0.5, 0.0, cos(tt * 39.0 + name.hash() % 5) * 0.3)
			_j("spine", -0.3 + 0.2 * sin(tt * 51.0))
			rate = 40.0
		_:
			# standing: weight settles after a stop, so a hard brake rocks him back on his heels
			# He breathes, shifts from one hip to the other every several seconds, lets his arms hang
			# and move with it, and looks about.
			var hip := sin(tt * 0.21) + 0.35 * sin(tt * 0.53 + 1.0)
			var breath := sin(tt * 1.1)
			_j("spine", 0.03 + 0.014 * breath + 0.14 * lean, 0.05 * sin(tt * 0.16))
			_j("neck", 0.02 * breath, _glance(4.7, 0.7))
			_j("leg_l", 0.0, 0.0, -0.04)
			_j("leg_r", 0.0, 0.0, 0.04)
			_j("arm_l", 0.05 + 0.03 * hip, 0.0, -0.06 - 0.01 * breath)
			_j("arm_r", 0.05 - 0.03 * hip, 0.0, 0.06 + 0.01 * breath)
			_settle(clampf(hip, -1.0, 1.0))
	if flinch > 0.0:
		# a hit travels through the whole body: the trunk twists away, the arm on that side is
		# thrown out, the head snaps and a knee gives
		goal["spine"] += Vector3(-0.5 * flinch, 0.25 * flinch, 0.3 * flinch)
		goal["neck"] += Vector3(0.35 * flinch, -0.2 * flinch, -0.25 * flinch)
		goal["arm_l"] += Vector3(-0.9 * flinch, 0.0, -0.7 * flinch)
		goal["fore_l"] += Vector3(-0.8 * flinch, 0.0, 0.0)
		goal["arm_r"] += Vector3(0.4 * flinch, 0.0, 0.3 * flinch)
		goal["leg_r"] += Vector3(-0.35 * flinch, 0.0, 0.0)
		goal["shin_r"] += Vector3(0.7 * flinch, 0.0, 0.0)
		py -= 0.06 * flinch
	var w := 1.0 - exp(-rate * dt)
	for name: String in ORDER:
		var b: Node3D = bones[name]
		b.rotation = b.rotation.lerp(goal[name], w)
	pelvis_y = lerpf(pelvis_y, py, 1.0 - exp(-7.0 * dt))
	bones["pelvis"].position.y = pelvis_y
	for k: String in prop_nodes:
		prop_nodes[k].visible = k == held


func chest_pos() -> Vector3:
	if dead and rag.has("spine"):
		return rag["spine"].global_position
	return bones["spine"].global_position + Vector3(0, 0.25, 0)


func head_pos() -> Vector3:
	if dead and rag.has("neck"):
		return rag["neck"].global_position
	return bones["neck"].global_position + Vector3(0, 0.14, 0)


func pelvis_pos() -> Vector3:
	if dead and rag.has("pelvis"):
		return rag["pelvis"].global_position
	return bones["pelvis"].global_position


## Hands every body part to the physics engine. `vel` is the starting velocity of the whole body,
## `spin` an angular velocity, and the optional hit adds a local shove where a round or blow landed.
func ragdoll(world: Node3D, vel: Vector3, spin: Vector3, hit_part: String = "", hit_impulse := Vector3.ZERO) -> void:
	if dead:
		return
	dead = true
	for a in areas:
		a.collision_layer = 0
		a.queue_free()
	areas.clear()
	for k: String in prop_nodes:
		prop_nodes[k].visible = false
	var holder := Node3D.new()
	holder.name = "Ragdoll"
	world.add_child(holder)
	for name: String in ORDER:
		var b: Node3D = bones[name]
		var body := RigidBody3D.new()
		body.name = name
		body.mass = MASS[name]
		body.collision_layer = Kit.RAG
		body.collision_mask = Kit.WORLD | Kit.GLASS | Kit.PROP
		body.linear_damp = 0.15
		body.angular_damp = 1.2
		body.continuous_cd = name == "pelvis" or name == "spine"
		var cs := CollisionShape3D.new()
		var sh := CapsuleShape3D.new()
		match name:
			"pelvis":
				sh.radius = 0.15
				sh.height = 0.32
			"spine":
				sh.radius = 0.17
				sh.height = 0.5
				cs.position = Vector3(0, 0.24, 0)
			"neck":
				sh.radius = 0.11
				sh.height = 0.24
				cs.position = Vector3(0, 0.13, 0)
			"arm_l", "arm_r":
				sh.radius = 0.05
				sh.height = 0.32
				cs.position = Vector3(0, -0.15, 0)
			"fore_l", "fore_r":
				sh.radius = 0.045
				sh.height = 0.34
				cs.position = Vector3(0, -0.16, 0)
			"leg_l", "leg_r":
				sh.radius = 0.075
				sh.height = 0.48
				cs.position = Vector3(0, -0.22, 0)
			_:
				sh.radius = 0.06
				sh.height = 0.5
				cs.position = Vector3(0, -0.24, 0)
		cs.shape = sh
		body.add_child(cs)
		holder.add_child(body)
		body.global_transform = b.global_transform.orthonormalized()
		rag[name] = body
	# move the visible meshes across, keeping them where they are
	for name: String in ORDER:
		var b: Node3D = bones[name]
		for child in b.get_children():
			if child is MeshInstance3D:
				var gt: Transform3D = child.global_transform
				b.remove_child(child)
				rag[name].add_child(child)
				child.global_transform = gt
	for name: String in ORDER:
		if not PARENT.has(name):
			continue
		var b: Node3D = bones[name]
		var parent_body: RigidBody3D = rag[PARENT[name]]
		var body: RigidBody3D = rag[name]
		var gb := b.global_transform.basis.orthonormalized()
		var joint: Joint3D
		if name.begins_with("shin") or name.begins_with("fore"):
			var h := HingeJoint3D.new()
			h.set_flag(HingeJoint3D.FLAG_USE_LIMIT, true)
			# the hinge turns about the joint's Z, which is laid along the figure's side-to-side axis
			if name.begins_with("shin"):
				h.set_param(HingeJoint3D.PARAM_LIMIT_LOWER, -0.05)
				h.set_param(HingeJoint3D.PARAM_LIMIT_UPPER, 2.3)
			else:
				h.set_param(HingeJoint3D.PARAM_LIMIT_LOWER, -2.4)
				h.set_param(HingeJoint3D.PARAM_LIMIT_UPPER, 0.05)
			joint = h
			holder.add_child(joint)
			joint.global_transform = Transform3D(gb * Basis(Vector3.UP, PI * 0.5), b.global_position)
		else:
			var c := ConeTwistJoint3D.new()
			var swing := 0.9
			var twist := 0.5
			match name:
				"spine":
					swing = 0.45
					twist = 0.3
				"neck":
					swing = 0.6
					twist = 0.6
				"arm_l", "arm_r":
					swing = 1.5
					twist = 1.0
				"leg_l", "leg_r":
					swing = 1.1
					twist = 0.3
			c.swing_span = swing
			c.twist_span = twist
			joint = c
			holder.add_child(joint)
			# twist axis is the joint's X: along the limb for arms and legs, up the back for spine and neck
			var up := name == "spine" or name == "neck"
			joint.global_transform = Transform3D(gb * Basis(Vector3(0, 0, 1), PI * 0.5 if up else -PI * 0.5), b.global_position)
		joint.node_a = joint.get_path_to(parent_body)
		joint.node_b = joint.get_path_to(body)
	for name: String in ORDER:
		var body: RigidBody3D = rag[name]
		var lever: Vector3 = body.global_position - rag["pelvis"].global_position
		body.linear_velocity = vel + spin.cross(lever)
		body.angular_velocity = spin
		if name != "pelvis" and name != "spine":
			var flail := 0.5 + 0.25 * vel.length()
			body.angular_velocity += Vector3(sin(seed_f * 7.0 + lever.x * 9.0), cos(seed_f * 5.0 + lever.y * 7.0), sin(seed_f * 3.0 + lever.z * 11.0)) * flail
	if hit_part != "" and rag.has(hit_part):
		rag[hit_part].apply_central_impulse(hit_impulse)
	visible = false


## Thick water: the body slows, drifts down and is lost to view.
func set_submerged(on: bool) -> void:
	for name: String in rag:
		var body: RigidBody3D = rag[name]
		body.gravity_scale = 0.12 if on else 1.0
		body.linear_damp = 5.0 if on else 0.15
		body.angular_damp = 5.0 if on else 1.2


func rag_speed() -> float:
	return rag["pelvis"].linear_velocity.length() if rag.has("pelvis") else 0.0
