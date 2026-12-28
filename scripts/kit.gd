extends RefCounted
# Small builders for level geometry: a mesh plus, where wanted, a static collider tagged with what it is.

const Mats = preload("res://scripts/mats.gd")

const WORLD := 1    # walls, floors, terrain
const GLASS := 2    # panes and rails
const PROP := 4     # things a round can set off
const NPC := 8      # hit boxes on living people
const RAG := 16     # ragdoll parts
const WATER := 32
const DEBRIS := 64     # loose rubble: lands on the world, is in nobody's way


static func _tag(body: CollisionObject3D, layer: int, kind: String, surf: String, ref: Variant) -> void:
	body.collision_layer = layer
	body.collision_mask = 0
	body.set_meta("kind", kind)
	body.set_meta("surf", surf)
	if ref != null:
		body.set_meta("ref", ref)


## Box centred at `pos`. opts: collide, layer, kind, surf, ref, shadow, rot (Vector3 radians).
static func box(parent: Node, size: Vector3, pos: Vector3, mat: Material, opts := {}) -> MeshInstance3D:
	var mi := MeshInstance3D.new()
	var bm := BoxMesh.new()
	bm.size = size
	mi.mesh = bm
	mi.material_override = mat
	mi.position = pos
	if opts.has("rot"):
		mi.rotation = opts["rot"]
	if not opts.get("shadow", true):
		mi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	parent.add_child(mi)
	if opts.get("collide", true):
		var body := StaticBody3D.new()
		var cs := CollisionShape3D.new()
		var sh := BoxShape3D.new()
		sh.size = size
		cs.shape = sh
		body.add_child(cs)
		_tag(body, opts.get("layer", WORLD), opts.get("kind", "solid"), opts.get("surf", "stone"), opts.get("ref"))
		mi.add_child(body)
		mi.set_meta("body", body)
	return mi


## Box given by its two corners.
static func slab(parent: Node, a: Vector3, b: Vector3, mat: Material, opts := {}) -> MeshInstance3D:
	var size := (b - a).abs()
	return box(parent, size, (a + b) * 0.5, mat, opts)


## Upright cylinder (or cone if the radii differ) centred at `pos`.
static func cyl(parent: Node, r_top: float, r_bottom: float, height: float, pos: Vector3, mat: Material, opts := {}) -> MeshInstance3D:
	var mi := MeshInstance3D.new()
	var cm := CylinderMesh.new()
	cm.top_radius = r_top
	cm.bottom_radius = r_bottom
	cm.height = height
	cm.radial_segments = opts.get("segments", 16)
	cm.rings = 1
	mi.mesh = cm
	mi.material_override = mat
	mi.position = pos
	if opts.has("rot"):
		mi.rotation = opts["rot"]
	if not opts.get("shadow", true):
		mi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	parent.add_child(mi)
	if opts.get("collide", false):
		var body := StaticBody3D.new()
		var cs := CollisionShape3D.new()
		var sh := CylinderShape3D.new()
		sh.radius = maxf(r_top, r_bottom)
		sh.height = height
		cs.shape = sh
		body.add_child(cs)
		_tag(body, opts.get("layer", WORLD), opts.get("kind", "solid"), opts.get("surf", "stone"), opts.get("ref"))
		mi.add_child(body)
		mi.set_meta("body", body)
	return mi


static func ball(parent: Node, radius: float, pos: Vector3, mat: Material, squash := Vector3.ONE) -> MeshInstance3D:
	var mi := MeshInstance3D.new()
	var sm := SphereMesh.new()
	sm.radius = radius
	sm.height = radius * 2.0
	sm.radial_segments = 14
	sm.rings = 8
	mi.mesh = sm
	mi.material_override = mat
	mi.position = pos
	mi.scale = squash
	parent.add_child(mi)
	return mi


## Collider with no mesh, for trigger boxes such as a rope's generous hit volume.
static func hitbox(parent: Node, size: Vector3, pos: Vector3, layer: int, kind: String, surf: String, ref: Variant = null) -> StaticBody3D:
	var body := StaticBody3D.new()
	var cs := CollisionShape3D.new()
	var sh := BoxShape3D.new()
	sh.size = size
	cs.shape = sh
	body.add_child(cs)
	body.position = pos
	_tag(body, layer, kind, surf, ref)
	parent.add_child(body)
	return body


static func omni(parent: Node, pos: Vector3, color: Color, energy: float, rng: float) -> OmniLight3D:
	var l := OmniLight3D.new()
	l.position = pos
	l.light_color = color
	l.light_energy = energy
	l.omni_range = rng
	l.omni_attenuation = 1.2
	l.shadow_enabled = false
	parent.add_child(l)
	return l


## A free-standing box the physics engine owns. It starts frozen in place.
static func rigid_box(parent: Node, size: Vector3, pos: Vector3, mat: Material, mass: float, kind: String, surf: String, ref: Variant) -> RigidBody3D:
	var body := RigidBody3D.new()
	body.mass = mass
	body.freeze = true
	body.position = pos
	body.collision_layer = PROP
	body.collision_mask = WORLD | RAG | PROP
	body.continuous_cd = true
	var pm := PhysicsMaterial.new()
	pm.bounce = 0.16
	pm.friction = 0.75
	body.physics_material_override = pm
	body.set_meta("kind", kind)
	body.set_meta("surf", surf)
	body.set_meta("ref", ref)
	var mi := MeshInstance3D.new()
	var bm := BoxMesh.new()
	bm.size = size
	mi.mesh = bm
	mi.material_override = mat
	body.add_child(mi)
	var cs := CollisionShape3D.new()
	var sh := BoxShape3D.new()
	sh.size = size
	cs.shape = sh
	body.add_child(cs)
	parent.add_child(body)
	return body


## Soft dark patch lying on the ground under something: a stand-in contact shadow.
static func blob(parent: Node, pos: Vector3, size: Vector2, strength := 0.5) -> MeshInstance3D:
	var mi := MeshInstance3D.new()
	var pm := PlaneMesh.new()
	pm.size = size
	mi.mesh = pm
	mi.material_override = Mats.blob(strength)
	mi.position = pos
	mi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	parent.add_child(mi)
	return mi


## Darkening where a wall meets the ground. The wall is on the -Z edge of the strip.
static func ao_strip(parent: Node, x0: float, x1: float, y: float, z_wall: float, depth := 1.0, strength := 0.5) -> MeshInstance3D:
	var mi := MeshInstance3D.new()
	var pm := PlaneMesh.new()
	pm.size = Vector2(x1 - x0, depth)
	mi.mesh = pm
	mi.material_override = Mats.ao_edge(strength)
	mi.position = Vector3((x0 + x1) * 0.5, y, z_wall + depth * 0.5)
	mi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	parent.add_child(mi)
	return mi
