extends Node3D
# Pooled particle bursts and bullet marks.

const Mats = preload("res://scripts/mats.gd")

var pools := {}
var next := {}
var holes: Array[MeshInstance3D] = []
var hole_i := 0

const SURF_COLOR := {
	"stone": Color(0.78, 0.74, 0.68, 0.7), "dirt": Color(0.5, 0.42, 0.33, 0.7), "wood": Color(0.5, 0.38, 0.26, 0.7),
	"metal": Color(0.5, 0.5, 0.5, 0.5), "leaf": Color(0.3, 0.4, 0.2, 0.7), "flesh": Color(0.45, 0.1, 0.1, 0.75),
	"glass": Color(0.8, 0.9, 0.95, 0.6), "water": Color(0.9, 0.95, 1.0, 0.8)}


func _ready() -> void:
	_pool("dust", 8)
	_pool("sparks", 8)
	_pool("shards", 4)
	_pool("splash", 4)
	_pool("puff", 6)
	var hm := StandardMaterial3D.new()
	hm.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
	hm.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
	hm.albedo_texture = Mats.tex("soft")
	hm.albedo_color = Color(0.02, 0.02, 0.02, 0.92)
	var hm2 := hm.duplicate() as StandardMaterial3D
	hm2.albedo_color = Color(0.75, 0.75, 0.78, 0.95)
	for i in 24:
		var mi := MeshInstance3D.new()
		var q := QuadMesh.new()
		q.size = Vector2(0.16, 0.16)
		mi.mesh = q
		mi.material_override = hm
		mi.set_meta("dark", hm)
		mi.set_meta("bright", hm2)
		mi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
		mi.visible = false
		add_child(mi)
		holes.append(mi)


func _pool(kind: String, count: int) -> void:
	var list: Array[CPUParticles3D] = []
	for i in count:
		var p := CPUParticles3D.new()
		p.emitting = false
		p.one_shot = true
		p.explosiveness = 0.96
		p.local_coords = false
		p.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
		var ramp := Gradient.new()
		ramp.set_color(0, Color(1, 1, 1, 1))
		ramp.set_color(1, Color(1, 1, 1, 0))
		match kind:
			"dust":
				var q := QuadMesh.new()
				q.size = Vector2(0.7, 0.7)
				q.material = Mats.sprite(false)
				p.mesh = q
				p.amount = 9
				p.lifetime = 1.6
				p.spread = 55.0
				p.initial_velocity_min = 0.5
				p.initial_velocity_max = 2.2
				p.gravity = Vector3(0, -0.5, 0)
				p.damping_min = 1.0
				p.damping_max = 2.0
				p.scale_amount_min = 0.5
				p.scale_amount_max = 1.5
				p.color_ramp = ramp
			"sparks":
				var q := QuadMesh.new()
				q.size = Vector2(0.09, 0.09)
				q.material = Mats.sprite(true)
				p.mesh = q
				p.amount = 12
				p.lifetime = 0.4
				p.spread = 75.0
				p.initial_velocity_min = 2.0
				p.initial_velocity_max = 6.5
				p.gravity = Vector3(0, -9.8, 0)
				p.color_ramp = ramp
			"shards":
				var b := BoxMesh.new()
				b.size = Vector3(0.1, 0.1, 0.012)
				var gm := StandardMaterial3D.new()
				gm.albedo_color = Color(0.75, 0.9, 0.95)
				gm.roughness = 0.1
				gm.metallic = 0.3
				gm.emission_enabled = true
				gm.emission = Color(0.5, 0.7, 0.8)
				gm.emission_energy_multiplier = 0.5
				b.material = gm
				p.mesh = b
				p.amount = 46
				p.lifetime = 1.7
				p.spread = 180.0
				p.initial_velocity_min = 0.4
				p.initial_velocity_max = 2.6
				p.gravity = Vector3(0, -9.8, 0)
				p.emission_shape = CPUParticles3D.EMISSION_SHAPE_BOX
				p.angular_velocity_min = -400.0
				p.angular_velocity_max = 400.0
				p.scale_amount_min = 0.5
				p.scale_amount_max = 1.6
				p.particle_flag_rotate_y = true
			"puff":
				var q := QuadMesh.new()
				q.size = Vector2(0.4, 0.4)
				q.material = Mats.sprite(false)
				p.mesh = q
				p.amount = 3
				p.lifetime = 0.8
				p.spread = 60.0
				p.direction = Vector3.UP
				p.initial_velocity_min = 0.2
				p.initial_velocity_max = 0.7
				p.gravity = Vector3(0, -0.3, 0)
				p.color_ramp = ramp
				p.color = Color(0.8, 0.76, 0.7, 0.4)
			"splash":
				var q := QuadMesh.new()
				q.size = Vector2(0.2, 0.2)
				q.material = Mats.sprite(false)
				p.mesh = q
				p.amount = 30
				p.lifetime = 1.1
				p.spread = 28.0
				p.direction = Vector3.UP
				p.initial_velocity_min = 2.5
				p.initial_velocity_max = 6.5
				p.gravity = Vector3(0, -9.8, 0)
				p.scale_amount_min = 0.6
				p.scale_amount_max = 1.6
				p.color_ramp = ramp
				p.color = Color(0.92, 0.97, 1.0, 0.85)
		add_child(p)
		list.append(p)
	pools[kind] = list
	next[kind] = 0


func _take(kind: String) -> CPUParticles3D:
	var list: Array = pools[kind]
	var i: int = next[kind]
	next[kind] = (i + 1) % list.size()
	return list[i]


func dust(pos: Vector3, normal: Vector3, surf: String) -> void:
	var p := _take("dust")
	p.global_position = pos + normal * 0.05
	p.direction = normal if normal.length() > 0.1 else Vector3.UP
	p.color = SURF_COLOR.get(surf, SURF_COLOR["stone"])
	p.restart()
	p.emitting = true


func sparks(pos: Vector3, _n: int, color: Color) -> void:
	var p := _take("sparks")
	p.global_position = pos
	p.direction = Vector3.UP
	p.color = color
	p.restart()
	p.emitting = true


func shards(center: Vector3, half: Vector3, _n: int) -> void:
	var p := _take("shards")
	p.global_position = center
	p.emission_box_extents = half
	p.restart()
	p.emitting = true


func splash(pos: Vector3, power: float) -> void:
	var p := _take("splash")
	p.global_position = pos
	p.initial_velocity_max = 4.0 + 2.5 * power
	p.restart()
	p.emitting = true


func puff(pos: Vector3) -> void:
	var p := _take("puff")
	p.global_position = pos + Vector3(0.0, 0.05, 0.0)
	p.restart()
	p.emitting = true


func hole(pos: Vector3, normal: Vector3, metal: bool) -> void:
	var mi := holes[hole_i]
	hole_i = (hole_i + 1) % holes.size()
	var n := normal.normalized() if normal.length() > 0.1 else Vector3.BACK
	var up := Vector3.UP if absf(n.y) < 0.95 else Vector3.RIGHT
	mi.global_transform = Transform3D(Basis.looking_at(-n, up), pos + n * 0.012)
	mi.material_override = mi.get_meta("bright") if metal else mi.get_meta("dark")
	mi.visible = true
