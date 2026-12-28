extends RefCounted
# Act I: Villa Aurelia, Montenegro coast. Everything is built in code from boxes, cylinders and a
# generated terrain mesh. Layout follows the tested 2D level (rules-kotlin/core/Levels.kt, villa),
# given depth: X runs along the facade, Y is up, +Z points across the bay at the rifle.

const Mats = preload("res://scripts/mats.gd")
const Kit = preload("res://scripts/kit.gd")
const Lv = preload("res://scripts/level.gd")
const Flora = preload("res://scripts/flora.gd")

const CREAM := Color(0.8, 0.71, 0.58)
const CREAM_DARK := Color(0.66, 0.57, 0.46)
const WHITE := Color(0.8, 0.78, 0.74)
const TERRACOTTA := Color(0.66, 0.3, 0.19)
const MARBLE := Color(0.7, 0.67, 0.62)
const CONCRETE := Color(0.52, 0.51, 0.49)
const WOOD := Color(0.56, 0.4, 0.27)
const STEEL := Color(0.32, 0.33, 0.35)
const POOL_Z0 := 4.2
const POOL_Z1 := 10.8
const POOL_X0 := -4.0
const POOL_X1 := 16.0


static func build(root: Node3D) -> Lv.Level:
	var lv := Lv.Level.new()
	lv.name = "Villa Aurelia"
	lv.place = "Montenegro coast"
	lv.act = 1
	lv.eye = Vector3(6.0, 27.0, 212.0)
	lv.look = Vector3(4.0, 4.2, 0.0)
	lv.dist = 212.0
	lv.pool = AABB(Vector3(POOL_X0, -2.0, POOL_Z0), Vector3(POOL_X1 - POOL_X0, 1.88, POOL_Z1 - POOL_Z0))

	var geo := Node3D.new()
	geo.name = "Villa"
	root.add_child(geo)

	_terrain(root, lv)
	_ledges(root)
	_deck_and_pool(geo, lv)
	_house(geo)
	_outbuildings(geo)
	_dressing(geo, lv)
	_contact(geo)

	# ---- walkable floors -------------------------------------------------------------------
	var f0 := lv.add_floor(-34.0, 36.0, 0.0, false, 1.5, 3.7)       # terrace
	var f1 := lv.add_floor(-8.0, 18.0, 4.8, false, 2.0, 4.5)        # balcony over the pool
	var f2 := lv.add_floor(-10.0, 14.0, 9.4, false, -4.5, -2.3)     # roof terrace
	var i0 := lv.add_floor(-19.4, 13.4, 0.0, true, -6.0, -6.0)      # ground floor rooms
	var i1 := lv.add_floor(-9.4, 13.4, 4.8, true, -6.0, -6.0)       # upper rooms
	lv.add_portal(f0, -12.0, i0, -12.0, 4.0)
	lv.add_portal(i0, 5.5, i1, 11.5, 6.5, [Vector3(5.5, 0.0, -8.0), Vector3(11.5, 4.8, -8.0)])
	lv.add_portal(i1, 4.0, f1, 4.0, 4.0)
	lv.add_portal(i1, -9.0, f2, -3.5, 6.5, [Vector3(-9.0, 4.8, -8.0), Vector3(-3.5, 9.4, -8.0)])
	lv.exit_floor = f0
	lv.exit_x = -33.6
	# behind a column, or behind a wall between the windows
	lv.cover = [[f0, -7.7], [f0, 5.0], [f0, 17.7], [i0, -8.5], [i0, -6.0], [i0, 13.0], [i1, -8.0], [i1, 13.0]]

	_props(geo, lv, f0, f1)

	# ---- people ----------------------------------------------------------------------------
	var S := Lv.Level
	lv.add_npc("Tomasz Bielski", Lv.R_TARGET, "bielski", [
		S.stop(f1, -1.0, "lean", 13.0, false, true),
		S.stop(f0, -5.15, "burn", 9.0, true),
		S.stop(f0, -1.6, "tremble", 5.0, false, true),
		S.stop(f0, 19.5, "phone", 11.0),
		S.stop(f0, -10.4, "drink", 8.0),
	], 4)
	lv.add_npc("Driveway guard", Lv.R_GUARD, "guard", [
		S.stop(f0, -15.2, "smoke", 9.0), S.stop(f0, -30.0, "idle", 6.0), S.stop(f0, -21.0, "idle", 4.0)])
	lv.add_npc("Balcony guard", Lv.R_GUARD, "guard", [
		S.stop(f1, 14.0, "idle", 8.0), S.stop(f1, 9.5, "lean", 7.0, false, true), S.stop(f1, -5.0, "idle", 5.0)])
	lv.add_npc("Courtyard guard", Lv.R_GUARD, "guard", [
		S.stop(f0, 27.0, "idle", 6.0), S.stop(f0, 21.0, "idle", 4.0), S.stop(f0, 33.0, "idle", 7.0)])
	lv.add_npc("Roof guard", Lv.R_GUARD, "guard", [
		S.stop(f2, -7.0, "idle", 6.0), S.stop(f2, 10.0, "idle", 6.0)])
	lv.add_npc("House guard", Lv.R_GUARD, "guard", [
		S.stop(i0, -16.0, "idle", 7.0), S.stop(i0, 4.0, "idle", 7.0)])
	return lv


# ------------------------------------------------------------------------------------------ terrain

static func _sd_rect(x: float, z: float, cx: float, cz: float, hx: float, hz: float, r: float) -> float:
	var dx := absf(x - cx) - hx + r
	var dz := absf(z - cz) - hz + r
	return Vector2(maxf(dx, 0.0), maxf(dz, 0.0)).length() + minf(maxf(dx, dz), 0.0) - r


## Ground height. A flat promontory under the villa, sea cliffs in front and to the right,
## a shoulder of hill on the left and the coast range climbing away behind.
static func height(x: float, z: float, n: FastNoiseLite) -> float:
	var coast := -24.0 - 13.0 * sin(x * 0.017 + 1.1) - maxf(0.0, x - 37.0) * 0.55 + maxf(0.0, -x - 60.0) * 0.5
	var d_main := z - coast
	var d_prom := _sd_rect(x, z, -4.0, -3.0, 44.0, 15.5, 7.0)
	var d := minf(d_prom, d_main)
	var rough := n.get_noise_2d(x * 1.7, z * 1.7)
	var sea := smoothstep(-1.0, 7.0, d + rough * 2.2)
	var inland := maxf(0.0, -d_main)
	var ridge := 0.6 + 0.7 * (n.get_noise_2d(x * 0.35, z * 0.35) * 0.5 + 0.5)
	var hills := smoothstep(2.0, 70.0, inland) * 30.0 * ridge + smoothstep(60.0, 520.0, inland) * 150.0 * ridge
	var shoulder := 10.5 * smoothstep(-36.5, -47.0, x) * smoothstep(13.0, 4.0, z)
	var land := maxf(hills, shoulder) + rough * 0.8 * smoothstep(0.0, 6.0, absf(d_prom))
	var flat := 1.0 - smoothstep(0.0, 2.5, _sd_rect(x, z, 1.0, -1.5, 35.6, 12.8, 0.5))
	land = lerpf(land, -0.06, flat)
	var bed := -19.0 + n.get_noise_2d(x * 0.6, z * 0.6) * 1.5
	return lerpf(land, bed, sea)


static func _axis(center: float, lo: float, hi: float) -> PackedFloat32Array:
	var up: Array[float] = []
	var v := center
	while v < hi:
		up.append(v)
		v += minf(1.6 * (1.0 + pow(absf(v - center) / 42.0, 2.0)), 46.0)
	up.append(hi)
	var down: Array[float] = []
	v = center
	while v > lo:
		v -= minf(1.6 * (1.0 + pow(absf(v - center) / 42.0, 2.0)), 46.0)
		down.append(maxf(v, lo))
	down.reverse()
	var out := PackedFloat32Array()
	for a in down:
		out.append(a)
	for a in up:
		out.append(a)
	return out


static func _terrain(root: Node3D, lv: Lv.Level) -> void:
	var n := FastNoiseLite.new()
	n.seed = 7
	n.noise_type = FastNoiseLite.TYPE_SIMPLEX_SMOOTH
	n.frequency = 0.02
	n.fractal_octaves = 4
	var xs := _axis(0.0, -760.0, 760.0)
	var zs := _axis(-2.0, -900.0, 170.0)
	var w := xs.size()
	var h := zs.size()
	var verts := PackedVector3Array()
	var cols := PackedColorArray()
	var norms := PackedVector3Array()
	verts.resize(w * h)
	cols.resize(w * h)
	norms.resize(w * h)
	for j in h:
		for i in w:
			var x := xs[i]
			var z := zs[j]
			var y := height(x, z, n)
			var e := 0.7
			var nx := height(x - e, z, n) - height(x + e, z, n)
			var nz := height(x, z - e, n) - height(x, z + e, n)
			var nrm := Vector3(nx, 2.0 * e, nz).normalized()
			verts[j * w + i] = Vector3(x, y, z)
			norms[j * w + i] = nrm
			var slope := 1.0 - nrm.y
			var v := n.get_noise_2d(x * 3.0, z * 3.0) * 0.5 + 0.5
			var rock := Color(0.5, 0.42, 0.33).lerp(Color(0.34, 0.3, 0.27), v)
			var scrub := Color(0.2, 0.27, 0.12).lerp(Color(0.36, 0.36, 0.17), v)
			var c := scrub.lerp(rock, smoothstep(0.08, 0.3, slope))
			c = c * (0.82 + 0.36 * (n.get_noise_2d(y * 9.0 + x * 0.3, z * 0.3) * 0.5 + 0.5) * smoothstep(0.15, 0.4, slope) + 0.18 * (1.0 - smoothstep(0.15, 0.4, slope)))
			c = c.lerp(Color(0.24, 0.22, 0.2), smoothstep(-9.0, -13.5, y))   # wet rock at the waterline
			c = c.lerp(Color(0.33, 0.38, 0.24), smoothstep(40.0, 120.0, y) * 0.5)
			cols[j * w + i] = c
	var idx := PackedInt32Array()
	for j in h - 1:
		for i in w - 1:
			var a := j * w + i
			# leave the ground open under the pool, which is cut into the terrace
			var qx := (xs[i] + xs[i + 1]) * 0.5
			var qz := (zs[j] + zs[j + 1]) * 0.5
			if qx > POOL_X0 - 2.2 and qx < POOL_X1 + 2.2 and qz > POOL_Z0 - 2.2 and qz < POOL_Z1 + 2.4:
				continue
			idx.append_array([a, a + 1, a + w, a + 1, a + w + 1, a + w])
	var arrays := []
	arrays.resize(Mesh.ARRAY_MAX)
	arrays[Mesh.ARRAY_VERTEX] = verts
	arrays[Mesh.ARRAY_NORMAL] = norms
	arrays[Mesh.ARRAY_COLOR] = cols
	arrays[Mesh.ARRAY_INDEX] = idx
	var mesh := ArrayMesh.new()
	mesh.add_surface_from_arrays(Mesh.PRIMITIVE_TRIANGLES, arrays)
	var mi := MeshInstance3D.new()
	mi.name = "Terrain"
	mi.mesh = mesh
	mi.material_override = Mats.rock()
	root.add_child(mi)
	var body := StaticBody3D.new()
	var cs := CollisionShape3D.new()
	cs.shape = mesh.create_trimesh_shape()
	body.add_child(cs)
	body.collision_layer = Kit.WORLD
	body.collision_mask = 0
	body.set_meta("kind", "solid")
	body.set_meta("surf", "dirt")
	mi.add_child(body)

	# the sea
	var sea := MeshInstance3D.new()
	sea.name = "Sea"
	var pm := PlaneMesh.new()
	pm.size = Vector2(4200.0, 4200.0)
	sea.mesh = pm
	sea.material_override = Mats.water(Color(0.015, 0.07, 0.11), Color(0.05, 0.22, 0.27), 0.035, 0.012, 0.09, 1.0)
	sea.position = Vector3(0.0, lv.sea_y, -300.0)
	sea.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	root.add_child(sea)
	Kit.hitbox(root, Vector3(4200.0, 1.0, 4200.0), Vector3(0.0, lv.sea_y - 0.5, -300.0), Kit.WATER, "water", "water")

	# Trees. Each is a trunk going into the ground under a cluster of noise-deformed lobes: olives
	# low and silvery, stone pines flat-crowned and dark, cypresses stacked and tapering. Those near
	# the villa get a finer mesh; the far slopes get the coarse one.
	var rng := RandomNumberGenerator.new()
	rng.seed = 99
	var groups := {}
	for k in 2600:
		var x := rng.randf_range(-420.0, 420.0)
		var z := rng.randf_range(-520.0, 16.0)
		var y := height(x, z, n)
		if y < 1.5 or y > 150.0:
			continue
		if absf(x - 1.0) < 39.0 and z > -17.0:
			continue
		var steep := absf(height(x + 1.0, z, n) - y) + absf(height(x, z + 1.0, n) - y)
		if steep > 2.4:
			continue
		var roll := rng.randf()
		var kind := "cypress" if roll < 0.3 else ("pine" if roll < 0.58 else "olive")
		_plant(groups, rng, kind, Vector3(x, y, z), Vector2(x - 1.0, z + 2.0).length() < 80.0)
	# the four cypresses the 2D level names, by the garage and behind the patio
	for p: Vector3 in [Vector3(-44.5, 0, -2.5), Vector3(-40.4, 0, 0.5), Vector3(-37.4, 0, -4.5), Vector3(20.8, 0, -8.5)]:
		_plant(groups, rng, "cypress", Vector3(p.x, maxf(height(p.x, p.z, n), 0.0), p.z), true)
	for key: String in groups:
		var parts := key.split(":")
		var detail := int(parts[2])
		var tree_mesh: ArrayMesh
		if parts[0] == "cypress":
			tree_mesh = Flora.cypress(int(parts[1]), detail)
		else:
			tree_mesh = Flora.tree(int(parts[1]), parts[0] == "pine", detail)
		_multimesh(root, tree_mesh, groups[key], Mats.leaves())


static func _plant(groups: Dictionary, rng: RandomNumberGenerator, kind: String, at: Vector3, near: bool) -> void:
	var key := "%s:%d:%d" % [kind, rng.randi() % 3, 1 if near else 0]
	var basis := Basis(Vector3.UP, rng.randf() * TAU)
	var sink := 0.2
	if kind == "cypress":
		var hgt := rng.randf_range(7.0, 11.5)
		var wd := hgt * rng.randf_range(0.95, 1.3)
		basis = basis * Basis.from_scale(Vector3(wd, hgt, wd))
	elif kind == "pine":
		var s := rng.randf_range(6.5, 10.5)
		basis = basis * Basis.from_scale(Vector3(s * 1.15, s, s * 1.15))
	else:
		var s := rng.randf_range(4.2, 6.8)
		basis = basis * Basis.from_scale(Vector3(s * 1.2, s * rng.randf_range(0.8, 1.0), s * 1.2))
	var tint := Color(rng.randf_range(0.84, 1.1), rng.randf_range(0.88, 1.08), rng.randf_range(0.8, 1.04))
	if not groups.has(key):
		groups[key] = []
	groups[key].append([Transform3D(basis, at - Vector3(0.0, sink, 0.0)), tint])


## The terrace no longer ends in a ruled line. Broken rock crowds the lip and spills down the face,
## and the slab is carried on a ring beam and battered concrete piers that run down into the cliff.
static func _ledges(root: Node3D) -> void:
	var rng := RandomNumberGenerator.new()
	rng.seed = 4711
	var n := FastNoiseLite.new()
	n.seed = 7
	n.noise_type = FastNoiseLite.TYPE_SIMPLEX_SMOOTH
	n.frequency = 0.02
	n.fractal_octaves = 4
	var groups := {0: [], 1: [], 2: []}
	# along the front lip, then down the face below it
	for k in 150:
		var x := rng.randf_range(-38.0, 40.0)
		var depth := rng.randf()
		var z := 11.6 + depth * 5.5
		var over_pool := x > POOL_X0 - 5.0 and x < POOL_X1 + 5.0
		var y := lerpf(-0.55, -9.0, depth * depth) + rng.randf_range(-0.5, 0.3)
		if over_pool:
			y -= 1.2
		var s := rng.randf_range(1.1, 3.4) * (1.0 + depth)
		var basis := Basis.from_euler(Vector3(rng.randf_range(-0.4, 0.4), rng.randf() * TAU, rng.randf_range(-0.4, 0.4))) * Basis.from_scale(Vector3(s, s * rng.randf_range(0.6, 1.1), s))
		var tone := rng.randf_range(0.8, 1.1)
		groups[k % 3].append([Transform3D(basis, Vector3(x, y, z)), Color(tone, tone * 0.98, tone * 0.95)])
	# the east end, above the ravine
	for k in 40:
		var z := rng.randf_range(-14.0, 11.5)
		var depth := rng.randf()
		var s := rng.randf_range(1.2, 3.0) * (1.0 + depth)
		var basis := Basis.from_euler(Vector3(rng.randf_range(-0.4, 0.4), rng.randf() * TAU, rng.randf_range(-0.4, 0.4))) * Basis.from_scale(Vector3(s, s * rng.randf_range(0.6, 1.1), s))
		var tone := rng.randf_range(0.8, 1.1)
		groups[k % 3].append([Transform3D(basis, Vector3(37.0 + depth * 4.5, lerpf(-0.6, -8.0, depth * depth), z)), Color(tone, tone * 0.98, tone * 0.95)])
	for g: int in groups:
		_multimesh(root, Flora.rock(g + 1, 1), groups[g], Mats.rock())
	var conc := Mats.concrete(Color(0.5, 0.48, 0.45))
	Kit.slab(root, Vector3(-34.5, -1.25, 11.3), Vector3(36.6, -0.6, 11.75), conc, {"collide": false})
	var px := -32.0
	while px < 36.0:
		var foot := minf(height(px, 13.2, n), -4.0) - 2.0
		var hgt := -0.6 - foot
		Kit.box(root, Vector3(0.9, hgt, 1.7), Vector3(px, foot + hgt * 0.5, 12.1), conc, {"collide": false, "rot": Vector3(-0.07, 0.0, 0.0)})
		Kit.box(root, Vector3(1.3, 0.5, 2.0), Vector3(px, -0.95, 12.0), conc, {"collide": false})
		px += 6.4


static func _multimesh(root: Node3D, mesh: Mesh, items: Array, mat: Material) -> void:
	var mm := MultiMesh.new()
	mm.transform_format = MultiMesh.TRANSFORM_3D
	mm.use_colors = true
	mm.mesh = mesh
	mm.instance_count = items.size()
	for i in items.size():
		mm.set_instance_transform(i, items[i][0])
		mm.set_instance_color(i, items[i][1])
	var mmi := MultiMeshInstance3D.new()
	mmi.multimesh = mm
	mmi.material_override = mat
	root.add_child(mmi)


# ------------------------------------------------------------------------------------- deck and pool

static func _deck_and_pool(geo: Node3D, lv: Lv.Level) -> void:
	var stone := Mats.paving(MARBLE)
	var o := {"surf": "stone"}
	Kit.slab(geo, Vector3(-34.5, -0.6, -14.0), Vector3(36.6, 0.0, POOL_Z0), stone, o)
	Kit.slab(geo, Vector3(-34.5, -0.6, POOL_Z0), Vector3(POOL_X0, 0.0, 11.3), stone, o)
	Kit.slab(geo, Vector3(POOL_X1, -0.6, POOL_Z0), Vector3(36.6, 0.0, 11.3), stone, o)
	Kit.slab(geo, Vector3(POOL_X0 - 0.3, -2.2, POOL_Z1), Vector3(POOL_X1 + 0.3, 0.0, 11.3), stone, o)     # infinity edge
	Kit.slab(geo, Vector3(POOL_X0 - 4.5, -9.0, 11.3), Vector3(POOL_X1 + 4.5, -0.75, 13.8), Mats.concrete(Color(0.4, 0.33, 0.27)), o)   # overflow ledge
	Kit.slab(geo, Vector3(POOL_X0 - 4.5, -9.0, POOL_Z0 - 3.0), Vector3(POOL_X1 + 4.5, -2.2, 11.3), Mats.concrete(Color(0.4, 0.33, 0.27)), o)
	var tile := Mats.pool_floor()
	Kit.slab(geo, Vector3(POOL_X0, -2.2, POOL_Z0), Vector3(POOL_X1, -1.9, POOL_Z1), tile, o)
	Kit.slab(geo, Vector3(POOL_X0 - 0.3, -2.2, POOL_Z0 - 0.3), Vector3(POOL_X1 + 0.3, -0.6, POOL_Z0), tile, o)
	Kit.slab(geo, Vector3(POOL_X0 - 0.3, -2.2, POOL_Z0), Vector3(POOL_X0, -0.6, POOL_Z1), tile, o)
	Kit.slab(geo, Vector3(POOL_X1, -2.2, POOL_Z0), Vector3(POOL_X1 + 0.3, -0.6, POOL_Z1), tile, o)
	var water := MeshInstance3D.new()
	water.name = "Pool"
	var pm := PlaneMesh.new()
	pm.size = Vector2(POOL_X1 - POOL_X0, POOL_Z1 - POOL_Z0)
	water.mesh = pm
	water.material_override = Mats.pool_water()
	water.position = Vector3((POOL_X0 + POOL_X1) * 0.5, -0.12, (POOL_Z0 + POOL_Z1) * 0.5)
	water.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	geo.add_child(water)
	Kit.hitbox(geo, Vector3(POOL_X1 - POOL_X0, 0.2, POOL_Z1 - POOL_Z0), water.position - Vector3(0, 0.1, 0), Kit.WATER, "water", "water")
	# low kerb along the cliff edge
	Kit.slab(geo, Vector3(-34.5, 0.0, 11.05), Vector3(POOL_X0, 0.22, 11.3), Mats.concrete(WHITE), o)
	Kit.slab(geo, Vector3(POOL_X1, 0.0, 11.05), Vector3(36.6, 0.22, 11.3), Mats.concrete(WHITE), o)


# ---------------------------------------------------------------------------------------------- house

static func _front(geo: Node3D, x0: float, x1: float, y0: float, y1: float, mat: Material) -> void:
	Kit.slab(geo, Vector3(x0, y0, -2.3), Vector3(x1, y1, -2.0), mat)


static func _house(geo: Node3D) -> void:
	var wall := Mats.stucco(CREAM)
	var trim := Mats.concrete(WHITE)
	var floorm := Mats.wood(WOOD)
	var inner := Mats.stucco(Color(0.5, 0.42, 0.36))
	# ground storey shell
	Kit.slab(geo, Vector3(-20.0, 0.0, -12.0), Vector3(14.0, 4.5, -11.7), inner)
	Kit.slab(geo, Vector3(-20.0, 0.0, -11.7), Vector3(-19.7, 4.5, -2.3), wall)
	Kit.slab(geo, Vector3(13.7, 0.0, -11.7), Vector3(14.0, 4.5, -2.3), wall)
	Kit.slab(geo, Vector3(-19.7, 0.0, -11.7), Vector3(13.7, 0.03, -2.3), floorm, {"surf": "wood"})
	_front(geo, -20.0, -18.4, 0.0, 4.5, wall)
	_front(geo, -18.4, -13.6, 0.0, 0.2, wall)
	_front(geo, -18.4, -13.6, 3.9, 4.5, wall)
	_front(geo, -13.6, -12.75, 0.0, 4.5, wall)
	_front(geo, -12.75, -11.25, 2.5, 4.5, wall)
	_front(geo, -11.25, -4.0, 0.0, 4.5, wall)
	_front(geo, -4.0, 12.0, 0.0, 0.2, wall)
	_front(geo, -4.0, 12.0, 3.7, 4.5, wall)
	_front(geo, 12.0, 14.0, 0.0, 4.5, wall)
	_front(geo, 3.94, 4.06, 0.2, 3.7, Mats.metal(STEEL))
	# slab between storeys, which is also the roof of the single-storey wing
	Kit.slab(geo, Vector3(-20.3, 4.45, -12.3), Vector3(14.3, 4.8, -1.7), trim)
	Kit.slab(geo, Vector3(-20.3, 4.8, -12.3), Vector3(-10.0, 5.15, -12.0), trim)
	Kit.slab(geo, Vector3(-20.3, 4.8, -12.0), Vector3(-20.0, 5.15, -1.7), trim)
	Kit.slab(geo, Vector3(-20.0, 4.8, -2.0), Vector3(-10.0, 5.0, -1.7), trim)
	# balcony over the pool, on three columns
	Kit.slab(geo, Vector3(-8.0, 4.45, -1.7), Vector3(18.0, 4.8, 5.0), Mats.paving(MARBLE, 0.5))
	for cx: float in [-7.7, 5.0, 17.7]:
		Kit.slab(geo, Vector3(cx - 0.25, 0.0, 3.35), Vector3(cx + 0.25, 4.45, 3.85), trim)
	# upper storey shell
	Kit.slab(geo, Vector3(-10.0, 4.8, -12.0), Vector3(14.0, 9.1, -11.7), inner)
	Kit.slab(geo, Vector3(-10.0, 4.8, -11.7), Vector3(-9.7, 9.1, -2.3), wall)
	Kit.slab(geo, Vector3(13.7, 4.8, -11.7), Vector3(14.0, 9.1, -2.3), wall)
	_front(geo, -10.0, -6.0, 4.8, 9.1, wall)
	_front(geo, -6.0, 12.0, 8.5, 9.1, wall)
	_front(geo, 12.0, 14.0, 4.8, 9.1, wall)
	_front(geo, 3.1, 3.2, 4.8, 8.5, Mats.metal(STEEL))
	_front(geo, 4.8, 4.9, 4.8, 8.5, Mats.metal(STEEL))
	# roof terrace
	Kit.slab(geo, Vector3(-10.4, 9.05, -12.4), Vector3(14.4, 9.4, -1.6), trim)
	Kit.slab(geo, Vector3(-10.4, 9.4, -12.4), Vector3(14.4, 9.95, -12.1), trim)
	Kit.slab(geo, Vector3(-10.4, 9.4, -12.1), Vector3(-10.1, 9.95, -1.6), trim)
	Kit.slab(geo, Vector3(14.1, 9.4, -12.1), Vector3(14.4, 9.95, -1.6), trim)
	Kit.slab(geo, Vector3(-10.1, 9.4, -1.85), Vector3(14.1, 9.62, -1.6), trim)
	# stair head on the roof
	Kit.slab(geo, Vector3(-9.6, 9.4, -9.3), Vector3(-2.7, 11.9, -9.1), wall)
	Kit.slab(geo, Vector3(-9.6, 9.4, -9.1), Vector3(-9.4, 11.9, -6.9), wall)
	Kit.slab(geo, Vector3(-2.9, 9.4, -9.1), Vector3(-2.7, 11.9, -6.9), wall)
	Kit.slab(geo, Vector3(-9.4, 9.4, -7.1), Vector3(-4.3, 11.9, -6.9), wall)
	Kit.slab(geo, Vector3(-4.3, 11.5, -7.1), Vector3(-2.9, 11.9, -6.9), wall)
	Kit.slab(geo, Vector3(-9.8, 11.9, -9.5), Vector3(-2.5, 12.1, -6.7), trim)
	# pergola
	var beam := Mats.wood(Color(0.42, 0.3, 0.2))
	for px: float in [-4.6, 9.0]:
		for pz: float in [-10.6, -5.2]:
			Kit.slab(geo, Vector3(px - 0.09, 9.4, pz - 0.09), Vector3(px + 0.09, 12.2, pz + 0.09), beam, {"surf": "wood"})
	for pz: float in [-10.6, -5.2]:
		Kit.slab(geo, Vector3(-5.0, 12.2, pz - 0.08), Vector3(9.4, 12.38, pz + 0.08), beam, {"collide": false})
	for k in 9:
		var sx := -4.6 + k * 1.7
		Kit.slab(geo, Vector3(sx - 0.05, 12.38, -11.0), Vector3(sx + 0.05, 12.5, -4.8), beam, {"collide": false})
	# stairs: ground to upper, upper to roof, both along the back of the rooms
	var stairm := Mats.wood(Color(0.46, 0.33, 0.22))
	for k in 16:
		var x0 := 5.5 + k * 0.375
		Kit.slab(geo, Vector3(x0, 0.0, -8.6), Vector3(x0 + 0.375, (k + 1) * 0.3, -7.4), stairm, {"surf": "wood"})
	for k in 15:
		var x0 := -9.0 + k * (5.5 / 15.0)
		Kit.slab(geo, Vector3(x0, 4.8 + k * (4.6 / 15.0) - 0.3, -8.6), Vector3(x0 + 5.5 / 15.0, 4.8 + (k + 1) * (4.6 / 15.0), -7.4), stairm, {"surf": "wood"})
	# furniture, enough for the rooms to read as rooms through the glass
	var sofa := Mats.cloth(Color(0.3, 0.36, 0.42))
	var dark := Mats.wood(Color(0.3, 0.22, 0.16))
	Kit.slab(geo, Vector3(-9.6, 0.03, -10.4), Vector3(-6.2, 0.5, -9.3), sofa, {"surf": "wood"})
	Kit.slab(geo, Vector3(-9.6, 0.5, -10.7), Vector3(-6.2, 1.0, -10.4), sofa, {"surf": "wood"})
	Kit.slab(geo, Vector3(-18.6, 0.03, -11.5), Vector3(-14.0, 2.4, -11.0), dark, {"surf": "wood"})
	Kit.slab(geo, Vector3(-3.2, 0.72, -10.6), Vector3(1.0, 0.8, -9.2), dark, {"surf": "wood"})
	Kit.slab(geo, Vector3(-3.0, 0.03, -10.4), Vector3(-2.8, 0.72, -9.4), dark, {"collide": false})
	Kit.slab(geo, Vector3(0.6, 0.03, -10.4), Vector3(0.8, 0.72, -9.4), dark, {"collide": false})
	Kit.slab(geo, Vector3(-8.6, 0.031, -8.9), Vector3(-5.2, 0.05, -5.0), Mats.cloth(Color(0.55, 0.2, 0.16)), {"collide": false})
	Kit.slab(geo, Vector3(6.4, 4.8, -11.4), Vector3(9.6, 5.35, -9.2), Mats.cloth(Color(0.86, 0.84, 0.8)), {"surf": "wood"})
	Kit.slab(geo, Vector3(6.4, 4.8, -11.7), Vector3(9.6, 6.1, -11.4), dark, {"surf": "wood"})
	Kit.slab(geo, Vector3(-1.6, 4.8, -11.5), Vector3(1.6, 7.2, -10.9), dark, {"surf": "wood"})
	Kit.slab(geo, Vector3(-5.6, 6.2, -11.69), Vector3(-3.2, 7.6, -11.66), Mats.glow(Color(0.85, 0.55, 0.3), 0.5), {"collide": false})
	Kit.slab(geo, Vector3(9.0, 1.6, -11.69), Vector3(12.0, 3.2, -11.66), Mats.glow(Color(0.35, 0.55, 0.7), 0.45), {"collide": false})
	# warm light inside
	Kit.omni(geo, Vector3(-9.0, 3.9, -6.5), Color(1.0, 0.8, 0.55), 2.6, 12.0)
	Kit.omni(geo, Vector3(5.0, 3.9, -6.5), Color(1.0, 0.8, 0.55), 2.6, 12.0)
	Kit.omni(geo, Vector3(-16.0, 3.9, -6.5), Color(1.0, 0.8, 0.55), 1.8, 8.0)
	Kit.omni(geo, Vector3(2.0, 8.6, -6.5), Color(1.0, 0.82, 0.6), 2.8, 13.0)
	# front door frame
	Kit.slab(geo, Vector3(-12.87, 0.0, -2.35), Vector3(-12.75, 2.6, -1.95), Mats.wood(Color(0.3, 0.2, 0.14)), {"collide": false})
	Kit.slab(geo, Vector3(-11.25, 0.0, -2.35), Vector3(-11.13, 2.6, -1.95), Mats.wood(Color(0.3, 0.2, 0.14)), {"collide": false})


static func _outbuildings(geo: Node3D) -> void:
	# garage
	Kit.slab(geo, Vector3(-33.0, 0.0, -10.0), Vector3(-22.0, 3.7, -2.0), Mats.stucco(CREAM_DARK))
	Kit.slab(geo, Vector3(-33.5, 3.65, -10.5), Vector3(-21.5, 4.15, -1.4), Mats.stucco(TERRACOTTA))
	Kit.slab(geo, Vector3(-31.0, 0.0, -2.0), Vector3(-24.6, 2.9, -1.9), Mats.metal(Color(0.5, 0.5, 0.52), 0.5), {"surf": "metal"})
	for k in 6:
		Kit.slab(geo, Vector3(-31.0, 0.45 * (k + 1), -1.9), Vector3(-24.6, 0.45 * (k + 1) + 0.03, -1.88), Mats.solid(Color(0.3, 0.3, 0.32)), {"collide": false})
	# generator shed, which carries the fuse box
	Kit.slab(geo, Vector3(24.0, 0.0, -8.0), Vector3(31.0, 2.9, -2.0), Mats.concrete(CONCRETE))
	Kit.slab(geo, Vector3(23.6, 2.88, -8.4), Vector3(31.4, 3.15, -1.6), Mats.concrete(Color(0.6, 0.59, 0.58)))
	Kit.slab(geo, Vector3(27.2, 0.0, -2.0), Vector3(28.6, 2.2, -1.93), Mats.metal(Color(0.36, 0.4, 0.38), 0.6), {"surf": "metal"})
	# gate pillars where the drive leaves
	for gz: float in [-0.4, 3.4]:
		Kit.slab(geo, Vector3(-34.5, 0.0, gz - 0.3), Vector3(-33.9, 2.4, gz + 0.3), Mats.stucco(CREAM_DARK))
		Kit.ball(geo, 0.26, Vector3(-34.2, 2.6, gz), Mats.concrete(WHITE))


# ---------------------------------------------------------------------------------- props the rules use

static func _pane(geo: Node3D, lv: Lv.Level, a: Vector3, b: Vector3) -> void:
	var p := lv.add_prop(Lv.K_PANE, -1, minf(a.x, b.x), maxf(a.x, b.x), (a + b) * 0.5)
	p.node = Kit.slab(geo, a, b, Mats.glass(), {"layer": Kit.GLASS, "kind": Lv.K_PANE, "surf": "glass", "ref": p, "shadow": false})


static func _props(geo: Node3D, lv: Lv.Level, f0: int, f1: int) -> void:
	# windows
	_pane(geo, lv, Vector3(-18.4, 0.2, -2.17), Vector3(-13.6, 3.9, -2.13))
	_pane(geo, lv, Vector3(-4.0, 0.2, -2.17), Vector3(3.94, 3.7, -2.13))
	_pane(geo, lv, Vector3(4.06, 0.2, -2.17), Vector3(12.0, 3.7, -2.13))
	_pane(geo, lv, Vector3(-6.0, 4.8, -2.17), Vector3(3.1, 8.5, -2.13))
	_pane(geo, lv, Vector3(4.9, 4.8, -2.17), Vector3(12.0, 8.5, -2.13))
	_pane(geo, lv, Vector3(-8.0, 4.8, -1.7), Vector3(-7.96, 5.9, 5.0))
	_pane(geo, lv, Vector3(17.96, 4.8, -1.7), Vector3(18.0, 5.9, 5.0))

	# the two glass rails over the pool
	var steel := Mats.metal(Color(0.7, 0.72, 0.74), 0.25)
	for seg: Array in [[-7.8, 5.0], [5.0, 17.8]]:
		var x0: float = seg[0]
		var x1: float = seg[1]
		var p := lv.add_prop(Lv.K_RAIL, f1, x0, x1, Vector3((x0 + x1) * 0.5, 5.35, 4.97))
		var holder := Node3D.new()
		geo.add_child(holder)
		p.node = holder
		p.parts["glass"] = Kit.slab(holder, Vector3(x0 + 0.05, 4.82, 4.95), Vector3(x1 - 0.05, 5.86, 4.99), Mats.glass(Color(0.6, 0.82, 0.86, 0.26)),
			{"layer": Kit.GLASS, "kind": Lv.K_RAIL, "surf": "glass", "ref": p, "shadow": false})
		p.parts["bar"] = Kit.slab(holder, Vector3(x0, 5.86, 4.93), Vector3(x1, 5.92, 5.01), steel, {"collide": false})
	for px: float in [-7.9, 5.0, 17.9]:
		Kit.slab(geo, Vector3(px - 0.05, 4.8, 4.92), Vector3(px + 0.05, 5.92, 5.02), steel, {"collide": false})

	# wet patio by the pool steps, and the fuse box that makes it live
	var hz := lv.add_prop(Lv.K_HAZARD, f0, 16.6, 22.6, Vector3(19.6, 0.0, 1.6))
	var pud := MeshInstance3D.new()
	var pudm := PlaneMesh.new()
	pudm.size = Vector2(7.4, 5.2)
	pud.mesh = pudm
	pud.material_override = Mats.puddle()
	pud.position = Vector3(19.6, 0.012, 1.6)
	pud.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	geo.add_child(pud)
	hz.node = pud
	Kit.slab(geo, Vector3(22.6, 0.0, 0.9), Vector3(23.4, 0.5, 1.7), Mats.metal(Color(0.3, 0.42, 0.5), 0.5), {"surf": "metal"})
	Kit.slab(geo, Vector3(23.0, 0.0, -1.9), Vector3(23.06, 0.06, 1.3), Mats.solid(Color(0.08, 0.08, 0.08)), {"collide": false})
	Kit.slab(geo, Vector3(23.0, 0.0, -1.96), Vector3(25.0, 0.06, -1.9), Mats.solid(Color(0.08, 0.08, 0.08)), {"collide": false})
	Kit.slab(geo, Vector3(24.97, 0.0, -1.96), Vector3(25.03, 1.4, -1.9), Mats.solid(Color(0.08, 0.08, 0.08)), {"collide": false})
	var fuse := lv.add_prop(Lv.K_FUSE, -1, 24.6, 25.4, Vector3(25.0, 1.8, -1.84))
	fuse.link = hz
	fuse.node = Kit.slab(geo, Vector3(24.62, 1.35, -1.98), Vector3(25.38, 2.25, -1.72), Mats.metal(Color(0.62, 0.64, 0.62), 0.45),
		{"layer": Kit.PROP, "kind": Lv.K_FUSE, "surf": "metal", "ref": fuse})
	Kit.slab(geo, Vector3(24.7, 1.95, -1.72), Vector3(25.3, 2.12, -1.71), Mats.glow(Color(0.95, 0.75, 0.1), 0.6), {"collide": false})
	Kit.slab(geo, Vector3(24.94, 1.5, -1.72), Vector3(25.06, 1.8, -1.7), Mats.solid(Color(0.1, 0.1, 0.1)), {"collide": false})

	# the car on the drive: a round in the bodywork sets off the alarm
	var car := lv.add_prop(Lv.K_CAR, f0, -28.6, -23.6, Vector3(-26.1, 0.8, -0.4))
	car.lure_x = -22.7
	var cn := Node3D.new()
	cn.position = Vector3(-26.1, 0.0, -0.4)
	geo.add_child(cn)
	car.node = cn
	var paint := Mats.paint(Color(0.36, 0.05, 0.06))
	Kit.box(cn, Vector3(4.9, 0.62, 1.86), Vector3(0.0, 0.62, 0.0), paint, {"collide": false})
	Kit.box(cn, Vector3(2.6, 0.56, 1.66), Vector3(-0.2, 1.2, 0.0), Mats.glass(Color(0.08, 0.1, 0.12, 0.85)), {"collide": false})
	Kit.box(cn, Vector3(2.7, 0.05, 1.7), Vector3(-0.2, 1.5, 0.0), paint, {"collide": false})
	for wx: float in [-1.6, 1.6]:
		for wz: float in [-0.9, 0.9]:
			Kit.cyl(cn, 0.34, 0.34, 0.24, Vector3(wx, 0.34, wz), Mats.solid(Color(0.06, 0.06, 0.06), 0.9), {"rot": Vector3(PI * 0.5, 0.0, 0.0), "segments": 12})
	var lamps: Array = []
	for lz: float in [-0.65, 0.65]:
		lamps.append(Kit.box(cn, Vector3(0.06, 0.16, 0.36), Vector3(2.46, 0.7, lz), Mats.solid(Color(0.9, 0.9, 0.85), 0.2), {"collide": false}))
		lamps.append(Kit.box(cn, Vector3(0.06, 0.14, 0.36), Vector3(-2.46, 0.74, lz), Mats.solid(Color(0.5, 0.05, 0.05), 0.2), {"collide": false}))
	car.parts["lamps"] = lamps
	Kit.hitbox(cn, Vector3(4.9, 1.5, 1.86), Vector3(0.0, 0.78, 0.0), Kit.PROP, Lv.K_CAR, "metal", car)

	# builders' hoist on the wing roof, a pallet of stone slung over the path below
	var load := lv.add_prop(Lv.K_LOAD, f0, -15.95, -14.45, Vector3(-15.2, 3.0, 1.5))
	load.land_y = 0.0
	Kit.slab(geo, Vector3(-15.33, 4.8, -1.2), Vector3(-15.07, 7.0, -0.94), Mats.metal(Color(0.8, 0.62, 0.1), 0.5), {"surf": "metal"})
	Kit.slab(geo, Vector3(-15.3, 6.8, -1.2), Vector3(-15.1, 7.0, 1.9), Mats.metal(Color(0.8, 0.62, 0.1), 0.5), {"surf": "metal"})
	Kit.slab(geo, Vector3(-15.3, 5.0, -1.0), Vector3(-15.1, 5.15, 0.4), Mats.metal(Color(0.8, 0.62, 0.1), 0.5), {"collide": false, "rot": Vector3(-0.9, 0.0, 0.0)})
	var rope := Node3D.new()
	geo.add_child(rope)
	Kit.cyl(rope, 0.035, 0.035, 3.3, Vector3(-15.2, 5.15, 1.5), Mats.metal(Color(0.2, 0.2, 0.2), 0.6), {"segments": 6})
	Kit.hitbox(rope, Vector3(0.26, 3.2, 0.26), Vector3(-15.2, 5.2, 1.5), Kit.PROP, "rope", "metal", load)
	load.parts["rope"] = rope
	# the load itself is six loose bodies, frozen until the chain parts
	var ln := Node3D.new()
	geo.add_child(ln)
	var bodies: Array = []
	var pallet := Kit.rigid_box(ln, Vector3(1.6, 0.14, 1.2), Vector3(-15.2, 2.57, 1.5), Mats.wood(Color(0.5, 0.38, 0.24)), 30.0, Lv.K_LOAD, "wood", load)
	bodies.append(pallet)
	for k in 5:
		bodies.append(Kit.rigid_box(ln, Vector3(1.4, 0.15, 1.0), Vector3(-15.2 + 0.02 * (k % 2), 2.716 + k * 0.152, 1.5), Mats.concrete(Color(0.7, 0.66, 0.6)), 26.0, Lv.K_LOAD, "stone", load))
	load.node = pallet
	load.parts["bodies"] = bodies
	load.parts["struck"] = false
	for sx: float in [-0.7, 0.7]:
		Kit.box(rope, Vector3(0.04, 0.6, 0.04), Vector3(-15.2 + sx * 0.6, 3.65, 1.5), Mats.metal(Color(0.2, 0.2, 0.2), 0.6), {"collide": false, "rot": Vector3(0.0, 0.0, sx * 0.9)})

	# wall lamps
	for lp: Vector3 in [Vector3(-19.2, 2.8, -1.9), Vector3(13.3, 2.8, -1.9), Vector3(-9.2, 7.4, -1.9), Vector3(13.3, 7.4, -1.9), Vector3(-22.8, 2.4, -1.9), Vector3(23.4, 1.9, -1.9)]:
		var lamp := lv.add_prop(Lv.K_LAMP, -1, lp.x - 0.2, lp.x + 0.2, lp)
		var holder := Node3D.new()
		geo.add_child(holder)
		lamp.node = holder
		lamp.parts["bulb"] = Kit.box(holder, Vector3(0.24, 0.36, 0.2), lp, Mats.glow(Color(1.0, 0.82, 0.55), 2.2),
			{"layer": Kit.PROP, "kind": Lv.K_LAMP, "surf": "glass", "ref": lamp, "shadow": false})
		Kit.box(holder, Vector3(0.3, 0.05, 0.26), lp + Vector3(0.0, 0.2, 0.0), Mats.metal(STEEL), {"collide": false})


# ------------------------------------------------------------------------------------------- dressing

static func _dressing(geo: Node3D, lv: Lv.Level) -> void:
	var steel := Mats.metal(STEEL)
	# brazier where the calibration sheets burn
	Kit.cyl(geo, 0.5, 0.32, 0.4, Vector3(-4.25, 0.62, 2.7), Mats.metal(Color(0.2, 0.17, 0.15), 0.7), {"collide": true, "surf": "metal"})
	Kit.cyl(geo, 0.1, 0.16, 0.44, Vector3(-4.25, 0.22, 2.7), Mats.metal(Color(0.2, 0.17, 0.15), 0.7))
	Kit.cyl(geo, 0.42, 0.42, 0.04, Vector3(-4.25, 0.82, 2.7), Mats.glow(Color(1.0, 0.42, 0.1), 3.0), {"shadow": false})
	Kit.omni(geo, Vector3(-4.25, 1.3, 2.7), Color(1.0, 0.55, 0.2), 1.6, 6.0)
	# table, bottle and glasses where he drinks
	var cloth := Mats.cloth(Color(0.9, 0.88, 0.84))
	Kit.cyl(geo, 0.6, 0.6, 0.04, Vector3(-10.4, 0.76, 2.9), cloth, {"collide": true, "surf": "wood"})
	Kit.cyl(geo, 0.05, 0.05, 0.74, Vector3(-10.4, 0.37, 2.9), steel)
	var brk := {"collide": true, "layer": Kit.PROP, "kind": "breakable", "surf": "glass"}
	Kit.cyl(geo, 0.02, 0.045, 0.3, Vector3(-10.25, 0.93, 2.85), Mats.glass(Color(0.1, 0.3, 0.14, 0.8)), brk)
	Kit.cyl(geo, 0.035, 0.02, 0.12, Vector3(-10.6, 0.84, 3.0), Mats.glass(Color(0.9, 0.85, 0.6, 0.5)), brk)
	# loungers and umbrella left of the pool
	for lx: float in [-10.6, -7.6]:
		Kit.slab(geo, Vector3(lx - 0.35, 0.22, 6.4), Vector3(lx + 0.35, 0.3, 8.3), cloth, {"surf": "wood"})
		Kit.slab(geo, Vector3(lx - 0.35, 0.3, 6.0), Vector3(lx + 0.35, 0.38, 6.7), cloth, {"collide": false, "rot": Vector3(0.6, 0.0, 0.0)})
		Kit.slab(geo, Vector3(lx - 0.3, 0.0, 6.5), Vector3(lx + 0.3, 0.22, 8.2), Mats.wood(Color(0.42, 0.3, 0.2)), {"collide": false})
	Kit.cyl(geo, 0.03, 0.03, 2.5, Vector3(-9.1, 1.25, 9.0), steel)
	Kit.cyl(geo, 0.05, 1.7, 0.55, Vector3(-9.1, 2.55, 9.0), Mats.cloth(Color(0.93, 0.9, 0.82)), {"segments": 10})
	# hedge along the courtyard
	Kit.hitbox(geo, Vector3(5.0, 1.15, 1.4), Vector3(33.1, 0.575, -0.5), Kit.WORLD, "solid", "leaf")
	var hedge := MeshInstance3D.new()
	hedge.mesh = Flora.hedge(5.2, 1.25, 1.5, 4, 1)
	hedge.material_override = Mats.leaves()
	hedge.position = Vector3(33.1, 0.0, -0.5)
	geo.add_child(hedge)
	lv.hedges.append(AABB(Vector3(30.2, 0.0, -1.6), Vector3(5.8, 1.4, 2.4)))
	for px: float in [-21.4, 15.2]:
		Kit.cyl(geo, 0.34, 0.26, 0.6, Vector3(px, 0.3, -1.4), Mats.stucco(TERRACOTTA))
		var shrub := MeshInstance3D.new()
		shrub.mesh = Flora.bush(int(px) + 40, 1)
		shrub.material_override = Mats.leaves()
		shrub.position = Vector3(px, 0.55, -1.4)
		shrub.scale = Vector3(1.25, 1.25, 1.25)
		geo.add_child(shrub)
	# windsock on the roof
	Kit.cyl(geo, 0.03, 0.04, 3.0, Vector3(12.9, 10.9, -11.6), steel)

## Contact shading. This renderer has no screen-space ambient occlusion, so the darkening where
## things meet the ground is laid in by hand: a crease along the foot of each wall and a soft patch
## under anything that stands on the terrace.
static func _contact(geo: Node3D) -> void:
	Kit.ao_strip(geo, -20.0, 14.0, 0.013, -2.0, 1.1, 0.5)
	Kit.ao_strip(geo, -33.0, -22.0, 0.013, -2.0, 1.0, 0.45)
	Kit.ao_strip(geo, 24.0, 31.0, 0.013, -2.0, 1.0, 0.45)
	Kit.ao_strip(geo, -8.0, 14.0, 4.813, -2.0, 0.9, 0.4)
	Kit.ao_strip(geo, 30.6, 35.6, 0.013, 0.2, 0.7, 0.4)
	Kit.blob(geo, Vector3(-26.1, 0.014, -0.4), Vector2(6.0, 2.9), 0.6)
	Kit.blob(geo, Vector3(-10.4, 0.014, 2.9), Vector2(1.9, 1.9), 0.4)
	Kit.blob(geo, Vector3(-4.25, 0.014, 2.7), Vector2(1.5, 1.5), 0.45)
	Kit.blob(geo, Vector3(-9.1, 0.014, 9.0), Vector2(1.0, 1.0), 0.35)
	for lx: float in [-10.6, -7.6]:
		Kit.blob(geo, Vector3(lx, 0.014, 7.35), Vector2(1.3, 2.6), 0.5)
	for cx: float in [-7.7, 5.0, 17.7]:
		Kit.blob(geo, Vector3(cx, 0.014, 3.6), Vector2(1.5, 1.5), 0.45)
	for px: float in [-21.4, 15.2]:
		Kit.blob(geo, Vector3(px, 0.014, -1.4), Vector2(1.4, 1.4), 0.45)
	Kit.blob(geo, Vector3(23.0, 0.014, 1.3), Vector2(1.6, 1.6), 0.4)

