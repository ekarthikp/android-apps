extends Node3D
# Pooled particle bursts and bullet marks.

const Mats = preload("res://scripts/mats.gd")
const Flora = preload("res://scripts/flora.gd")
const Kit = preload("res://scripts/kit.gd")

const MAX_DEBRIS := 64

var pools := {}
var next := {}
var holes: Array[MeshInstance3D] = []
var hole_i := 0
var debris: Array = []              # [body, seconds until it is frozen where it lies]
var chunk_meshes: Array[ArrayMesh] = []
var rebar_meshes: Array[ArrayMesh] = []
var shard_meshes: Array[ArrayMesh] = []
var mat_chunk: Material
var mat_rebar: Material
var mat_shard: Material
var trail: MeshInstance3D
var trail_mesh: ImmediateMesh
var rng := RandomNumberGenerator.new()
var wind := 0.0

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
	_pool("cloud", 3)
	rng.seed = 77123
	for k in 5:
		chunk_meshes.append(Flora.chunk(k + 1))
	for k in 3:
		rebar_meshes.append(Flora.rebar(k + 1))
	for k in 4:
		shard_meshes.append(Flora.shard(k + 1))
	mat_chunk = Mats.concrete(Color(0.74, 0.72, 0.68))
	mat_rebar = Mats.metal(Color(0.26, 0.18, 0.14), 0.75)
	mat_shard = Mats.glass(Color(0.3, 0.46, 0.5, 0.34))
	# the round's wake: a ribbon rebuilt every frame while it fades
	trail_mesh = ImmediateMesh.new()
	trail = MeshInstance3D.new()
	trail.mesh = trail_mesh
	trail.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	var tm := StandardMaterial3D.new()
	tm.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
	tm.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
	tm.vertex_color_use_as_albedo = true
	tm.cull_mode = BaseMaterial3D.CULL_DISABLED
	tm.disable_fog = true
	trail.material_override = tm
	add_child(trail)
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
				var b := Flora.shard(9 + i)
				var gm := StandardMaterial3D.new()
				gm.albedo_color = Color(0.75, 0.9, 0.95)
				gm.roughness = 0.1
				gm.metallic = 0.3
				gm.emission_enabled = true
				gm.emission = Color(0.5, 0.7, 0.8)
				gm.emission_energy_multiplier = 0.5
				gm.cull_mode = BaseMaterial3D.CULL_DISABLED
				b.surface_set_material(0, gm)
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
				p.scale_amount_min = 0.18
				p.scale_amount_max = 0.75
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
			"cloud":
				# pulverised concrete: a few big soft billboards that swell as they thin out
				var q := QuadMesh.new()
				q.size = Vector2(1.0, 1.0)
				q.material = Mats.sprite(false)
				p.mesh = q
				p.amount = 16
				p.lifetime = 3.4
				p.explosiveness = 1.0
				p.spread = 80.0
				p.direction = Vector3.UP
				p.initial_velocity_min = 0.5
				p.initial_velocity_max = 2.6
				p.gravity = Vector3(0.0, 0.1, 0.0)
				p.damping_min = 1.1
				p.damping_max = 2.0
				p.emission_shape = CPUParticles3D.EMISSION_SHAPE_BOX
				p.scale_amount_min = 2.2
				p.scale_amount_max = 4.2
				var grow := Curve.new()
				# it opens fast and then only drifts, so it reads even inside the slow-motion beat
				grow.add_point(Vector2(0.0, 0.4))
				grow.add_point(Vector2(0.08, 0.72))
				grow.add_point(Vector2(1.0, 1.0))
				p.scale_amount_curve = grow
				var fade := Gradient.new()
				fade.set_color(0, Color(1, 1, 1, 0))
				fade.set_color(1, Color(1, 1, 1, 0))
				fade.add_point(0.03, Color(1, 1, 1, 0.5))
				fade.add_point(0.4, Color(1, 1, 1, 0.3))
				p.color_ramp = fade
				p.color = Color(0.74, 0.7, 0.64, 1.0)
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


## An expanding, thinning cloud of dust filling the given box.
func cloud(center: Vector3, half: Vector3, power: float) -> void:
	var p := _take("cloud")
	p.global_position = center
	p.emission_box_extents = half
	p.gravity = Vector3(wind * 0.25, 0.1, 0.0)
	p.scale_amount_min = 1.6 + 1.2 * power
	p.scale_amount_max = 3.0 + 2.4 * power
	p.initial_velocity_max = 1.6 + 1.6 * power
	p.restart()
	p.emitting = true


func _spawn(mesh: Mesh, mat: Material, box: Vector3, at: Vector3, s: float, mass: float, vel: Vector3, spin: float) -> void:
	var body := RigidBody3D.new()
	body.collision_layer = Kit.DEBRIS
	body.collision_mask = Kit.WORLD
	body.mass = mass
	body.angular_damp = 0.4
	var pm := PhysicsMaterial.new()
	pm.bounce = 0.22
	pm.friction = 0.8
	body.physics_material_override = pm
	var cs := CollisionShape3D.new()
	var sh := BoxShape3D.new()
	sh.size = box * s
	cs.shape = sh
	body.add_child(cs)
	var mi := MeshInstance3D.new()
	mi.mesh = mesh
	mi.material_override = mat
	mi.scale = Vector3(s, s, s)
	body.add_child(mi)
	add_child(body)
	body.global_transform = Transform3D(Basis.from_euler(Vector3(rng.randf() * TAU, rng.randf() * TAU, rng.randf() * TAU)), at)
	body.linear_velocity = vel
	body.angular_velocity = Vector3(rng.randf_range(-1.0, 1.0), rng.randf_range(-1.0, 1.0), rng.randf_range(-1.0, 1.0)) * spin
	debris.append([body, 7.0])
	while debris.size() > MAX_DEBRIS:
		var old: Array = debris.pop_front()
		if is_instance_valid(old[0]):
			old[0].queue_free()


## Something built has come apart. What flies is what it was made of: broken concrete of every
## size, reinforcing bar bent where it tore out, and slivers of glass. No two pieces share a
## scale or a spin, each is a body the physics engine owns until it comes to rest, and a cloud
## of dust opens over the lot. `push` is the way the failure throws it.
func collapse(center: Vector3, half: Vector3, chunks: int, rebar: int, shards: int, push: Vector3, power: float) -> void:
	for k in chunks:
		var at := center + Vector3(rng.randf_range(-half.x, half.x), rng.randf_range(-half.y, half.y), rng.randf_range(-half.z, half.z))
		var s := rng.randf_range(0.14, 0.34) * (2.0 if rng.randf() < 0.14 else 1.0)
		var vel := push * rng.randf_range(0.5, 1.3) + Vector3(rng.randf_range(-1.6, 1.6), rng.randf_range(0.2, 2.6), rng.randf_range(-1.0, 1.0)) * power
		_spawn(chunk_meshes[rng.randi() % chunk_meshes.size()], mat_chunk, Vector3(0.75, 0.5, 0.7), at, s, 28.0 * s * s * s / 0.03, vel, 7.0)
	for k in rebar:
		var at := center + Vector3(rng.randf_range(-half.x, half.x), rng.randf_range(-half.y, half.y), rng.randf_range(-half.z, half.z))
		var vel := push * rng.randf_range(0.6, 1.4) + Vector3(rng.randf_range(-1.2, 1.2), rng.randf_range(0.5, 2.2), rng.randf_range(-0.6, 0.6)) * power
		_spawn(rebar_meshes[rng.randi() % rebar_meshes.size()], mat_rebar, Vector3(0.12, 0.8, 0.12), at, rng.randf_range(0.7, 1.4), 2.0, vel, 9.0)
	for k in shards:
		var at := center + Vector3(rng.randf_range(-half.x, half.x), rng.randf_range(-half.y, half.y), rng.randf_range(-half.z, half.z))
		var vel := push * rng.randf_range(0.3, 1.2) + Vector3(rng.randf_range(-1.4, 1.4), rng.randf_range(-0.4, 1.8), rng.randf_range(-0.8, 1.4)) * power
		_spawn(shard_meshes[rng.randi() % shard_meshes.size()], mat_shard, Vector3(0.28, 0.3, 0.03), at, rng.randf_range(0.35, 1.25), 0.6, vel, 14.0)
	if chunks > 0:
		cloud(center, half + Vector3(0.3, 0.2, 0.3), power)


## Debris that has had time to settle stops costing anything: it is frozen where it lies.
func tick(dt: float) -> void:
	for d: Array in debris:
		if d[1] > 0.0:
			d[1] -= dt
			if d[1] <= 0.0 and is_instance_valid(d[0]):
				(d[0] as RigidBody3D).freeze = true


## Draws the fading wakes of rounds in flight. Each trail is {"pts": PackedVector3Array,
## "born": PackedFloat32Array, "gain": float}; `now` is on the same clock as "born". The ribbon
## faces the eye, is a few pixels wide whatever the range, and thins from the muzzle end first.
func draw_trails(trails: Array, eye: Vector3, half_fov_tan: float, now: float, life: float) -> void:
	trail_mesh.clear_surfaces()
	var any := false
	for tr: Dictionary in trails:
		var born0: PackedFloat32Array = tr["born"]
		# the newest point is the last to fade: if it is still showing, there is something to draw
		if born0.size() >= 2 and now - born0[born0.size() - 1] < life:
			any = true
	if not any:
		return
	trail_mesh.surface_begin(Mesh.PRIMITIVE_TRIANGLES)
	for tr: Dictionary in trails:
		var pts: PackedVector3Array = tr["pts"]
		var born: PackedFloat32Array = tr["born"]
		var gain: float = tr["gain"]
		for i in pts.size() - 1:
			var a := pts[i]
			var b := pts[i + 1]
			var age_a := (now - born[i]) / life
			var age_b := (now - born[i + 1]) / life
			if age_a >= 1.0 and age_b >= 1.0:
				continue
			var al_a := gain * 0.42 * clampf(1.0 - age_a, 0.0, 1.0)
			var al_b := gain * 0.42 * clampf(1.0 - age_b, 0.0, 1.0)
			var side := (b - a).cross(a - eye).normalized()
			# about three pixels to either side, spreading as the wake ages
			var wa := eye.distance_to(a) * half_fov_tan * 0.0045 * (1.0 + 2.5 * clampf(age_a, 0.0, 1.0))
			var wb := eye.distance_to(b) * half_fov_tan * 0.0045 * (1.0 + 2.5 * clampf(age_b, 0.0, 1.0))
			var ca := Color(0.95, 0.96, 1.0, al_a)
			var cb := Color(0.95, 0.96, 1.0, al_b)
			var ea := Color(0.95, 0.96, 1.0, 0.0)
			for sgn: float in [-1.0, 1.0]:
				trail_mesh.surface_set_color(ca)
				trail_mesh.surface_add_vertex(a)
				trail_mesh.surface_set_color(cb)
				trail_mesh.surface_add_vertex(b)
				trail_mesh.surface_set_color(ea)
				trail_mesh.surface_add_vertex(a + side * wa * sgn)
				trail_mesh.surface_set_color(cb)
				trail_mesh.surface_add_vertex(b)
				trail_mesh.surface_set_color(ea)
				trail_mesh.surface_add_vertex(b + side * wb * sgn)
				trail_mesh.surface_set_color(ea)
				trail_mesh.surface_add_vertex(a + side * wa * sgn)
	trail_mesh.surface_end()
