extends RefCounted
# Small builders for level geometry: a mesh plus, where wanted, a static collider tagged with what it is.

const WORLD := 1    # walls, floors, terrain
const GLASS := 2    # panes and rails
const PROP := 4     # things a round can set off
const NPC := 8      # hit boxes on living people
const RAG := 16     # ragdoll parts
const WATER := 32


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
