extends RefCounted
# Procedural meshes for living and broken things: tree crowns, cypresses, hedges, rocks, rubble.
# Each is assembled from noise-deformed icosahedra. Colour is carried in the vertices, with the
# undersides and insides darkened, and UV.x marks what is leaf (1) and what is wood or stone (0).

const ICO_F := [[0, 11, 5], [0, 5, 1], [0, 1, 7], [0, 7, 10], [0, 10, 11], [1, 5, 9], [5, 11, 4], [11, 10, 2], [10, 7, 6], [7, 1, 8],
	[3, 9, 4], [3, 4, 2], [3, 2, 6], [3, 6, 8], [3, 8, 9], [4, 9, 5], [2, 4, 11], [6, 2, 10], [8, 6, 7], [9, 8, 1]]

static var _sphere := {}
static var _noise: FastNoiseLite


static func _n() -> FastNoiseLite:
	if _noise == null:
		_noise = FastNoiseLite.new()
		_noise.seed = 31
		_noise.noise_type = FastNoiseLite.TYPE_SIMPLEX_SMOOTH
		_noise.frequency = 1.0
		_noise.fractal_octaves = 2
	return _noise


## Unit icosphere, subdivided `detail` times. Returns [vertices, indices], wound for Godot.
static func _ico(detail: int) -> Array:
	if _sphere.has(detail):
		return _sphere[detail]
	var t := (1.0 + sqrt(5.0)) * 0.5
	var v: Array[Vector3] = [Vector3(-1, t, 0), Vector3(1, t, 0), Vector3(-1, -t, 0), Vector3(1, -t, 0), Vector3(0, -1, t), Vector3(0, 1, t),
		Vector3(0, -1, -t), Vector3(0, 1, -t), Vector3(t, 0, -1), Vector3(t, 0, 1), Vector3(-t, 0, -1), Vector3(-t, 0, 1)]
	for i in v.size():
		v[i] = v[i].normalized()
	var f: Array = ICO_F.duplicate(true)
	for d in detail:
		var cache := {}
		var nf: Array = []
		for tri: Array in f:
			var m: Array[int] = []
			for e in 3:
				var a: int = tri[e]
				var b: int = tri[(e + 1) % 3]
				var key := mini(a, b) * 100000 + maxi(a, b)
				if not cache.has(key):
					cache[key] = v.size()
					v.append(((v[a] + v[b]) * 0.5).normalized())
				m.append(cache[key])
			nf.append([tri[0], m[0], m[2]])
			nf.append([tri[1], m[1], m[0]])
			nf.append([tri[2], m[2], m[1]])
			nf.append([m[0], m[1], m[2]])
		f = nf
	var verts := PackedVector3Array(v)
	var idx := PackedInt32Array()
	for tri: Array in f:
		var a: Vector3 = verts[tri[0]]
		var b: Vector3 = verts[tri[1]]
		var c: Vector3 = verts[tri[2]]
		# front faces are clockwise in Godot
		if (b - a).cross(c - a).dot(a + b + c) > 0.0:
			idx.append_array([tri[0], tri[2], tri[1]])
		else:
			idx.append_array([tri[0], tri[1], tri[2]])
	_sphere[detail] = [verts, idx]
	return _sphere[detail]


static func _begin() -> Dictionary:
	return {"v": PackedVector3Array(), "n": PackedVector3Array(), "c": PackedColorArray(), "u": PackedVector2Array(), "i": PackedInt32Array()}


static func _finish(b: Dictionary) -> ArrayMesh:
	var arrays := []
	arrays.resize(Mesh.ARRAY_MAX)
	arrays[Mesh.ARRAY_VERTEX] = b["v"]
	arrays[Mesh.ARRAY_NORMAL] = b["n"]
	arrays[Mesh.ARRAY_COLOR] = b["c"]
	arrays[Mesh.ARRAY_TEX_UV] = b["u"]
	arrays[Mesh.ARRAY_INDEX] = b["i"]
	var mesh := ArrayMesh.new()
	mesh.add_surface_from_arrays(Mesh.PRIMITIVE_TRIANGLES, arrays)
	return mesh


## Splits shared vertices so every face keeps its own normal: hard, broken edges for stone.
static func _flat(b: Dictionary) -> Dictionary:
	var vv: PackedVector3Array = b["v"]
	var cc: PackedColorArray = b["c"]
	var uu: PackedVector2Array = b["u"]
	var ii: PackedInt32Array = b["i"]
	var ov := PackedVector3Array()
	var on := PackedVector3Array()
	var oc := PackedColorArray()
	var ou := PackedVector2Array()
	var oi := PackedInt32Array()
	for t in range(0, ii.size(), 3):
		var a := vv[ii[t]]
		var nrm := (vv[ii[t + 2]] - a).cross(vv[ii[t + 1]] - a).normalized()
		for k in 3:
			var j := ii[t + k]
			oi.append(ov.size())
			ov.append(vv[j])
			on.append(nrm)
			oc.append(cc[j])
			ou.append(uu[j])
	return {"v": ov, "n": on, "c": oc, "u": ou, "i": oi}


## One deformed icosphere. `radii` stretches it, `jag` is how far the noise pushes the surface in
## and out, `freq` how lumpy that is. Tone runs from `lo` at height y0 up to full colour at y1.
static func _lobe(b: Dictionary, seed: float, center: Vector3, radii: Vector3, jag: float, freq: float, color: Color, leaf: float, detail: int, lo: float, y0: float, y1: float) -> void:
	var n := _n()
	var ico := _ico(detail)
	var sv: PackedVector3Array = ico[0]
	var si: PackedInt32Array = ico[1]
	var vv: PackedVector3Array = b["v"]
	var nn: PackedVector3Array = b["n"]
	var cc: PackedColorArray = b["c"]
	var uu: PackedVector2Array = b["u"]
	var ii: PackedInt32Array = b["i"]
	var base := vv.size()
	for p in sv:
		var k := 1.0 + jag * n.get_noise_3d(p.x * freq + seed, p.y * freq + seed * 1.7, p.z * freq - seed)
		var q := center + p * radii * k
		vv.append(q)
		nn.append((p / radii).normalized())
		var up := clampf((q.y - y0) / maxf(y1 - y0, 0.001), 0.0, 1.0)
		var fleck := 0.88 + 0.24 * (n.get_noise_3d(q.x * 17.0 + seed, q.y * 17.0, q.z * 17.0) * 0.5 + 0.5)
		var tone := lerpf(lo, 1.0, up) * fleck
		cc.append(Color(color.r * tone, color.g * tone, color.b * tone, 1.0))
		uu.append(Vector2(leaf, 0.0))
	for i in si:
		ii.append(base + i)
	b["v"] = vv
	b["n"] = nn
	b["c"] = cc
	b["u"] = uu
	b["i"] = ii


## Tapered trunk from a to b, leaning if they are not in line.
static func _trunk(b: Dictionary, a: Vector3, top: Vector3, r0: float, r1: float, color: Color, sides := 7) -> void:
	var vv: PackedVector3Array = b["v"]
	var nn: PackedVector3Array = b["n"]
	var cc: PackedColorArray = b["c"]
	var uu: PackedVector2Array = b["u"]
	var ii: PackedInt32Array = b["i"]
	var base := vv.size()
	for ring in 2:
		var c := a if ring == 0 else top
		var r := r0 if ring == 0 else r1
		var tone := 0.7 if ring == 0 else 1.0
		for s in sides:
			var ang := TAU * s / sides
			var dir := Vector3(cos(ang), 0.0, sin(ang))
			vv.append(c + dir * r)
			nn.append(dir)
			cc.append(Color(color.r * tone, color.g * tone, color.b * tone, 1.0))
			uu.append(Vector2(0.0, 0.0))
	for s in sides:
		var s1 := (s + 1) % sides
		ii.append_array([base + s, base + sides + s, base + s1, base + s1, base + sides + s, base + sides + s1])
	b["v"] = vv
	b["n"] = nn
	b["c"] = cc
	b["u"] = uu
	b["i"] = ii


## Olive or stone pine, one unit tall: a leaning trunk into the ground and four to six overlapping
## crowns. Olives are low, wide and silvery; pines carry a flatter, darker crown on a longer trunk.
static func tree(seed: int, pine: bool, detail: int) -> ArrayMesh:
	var rng := RandomNumberGenerator.new()
	rng.seed = seed * 7919 + 13
	var b := _begin()
	var lean := Vector3(rng.randf_range(-0.07, 0.07), 0.0, rng.randf_range(-0.07, 0.07))
	var fork := 0.56 if pine else 0.36
	_trunk(b, Vector3(0, -0.08, 0), lean + Vector3(0, fork, 0), 0.045, 0.026, Color(0.3, 0.23, 0.17))
	var leaf := Color(0.2, 0.31, 0.15) if pine else Color(0.36, 0.41, 0.25)
	var lobes := rng.randi_range(4, 6)
	for k in lobes:
		var ang := TAU * k / lobes + rng.randf_range(-0.4, 0.4)
		var out := rng.randf_range(0.1, 0.24) * (1.25 if pine else 1.0)
		var c := lean + Vector3(cos(ang) * out, fork + rng.randf_range(0.14, 0.3) * (0.7 if pine else 1.0), sin(ang) * out)
		var r := rng.randf_range(0.2, 0.3)
		var radii := Vector3(r, r * (0.55 if pine else 0.8), r)
		var tint := leaf.lerp(Color(0.42, 0.4, 0.22), rng.randf_range(0.0, 0.3))
		_lobe(b, seed * 3.1 + k * 5.7, c, radii, 0.26, 2.4, tint, 1.0, detail, 0.5, fork, fork + 0.5)
	return _finish(b)


## Cypress, one unit tall: a short visible trunk and six stacked, tapering, noise-roughened clusters.
static func cypress(seed: int, detail: int) -> ArrayMesh:
	var rng := RandomNumberGenerator.new()
	rng.seed = seed * 104729 + 7
	var b := _begin()
	_trunk(b, Vector3(0, -0.05, 0), Vector3(0, 0.16, 0), 0.024, 0.016, Color(0.27, 0.2, 0.15), 6)
	for k in 6:
		var u := k / 5.0
		var w := lerpf(0.105, 0.03, pow(u, 1.3))
		var c := Vector3(rng.randf_range(-0.012, 0.012), lerpf(0.2, 0.9, u), rng.randf_range(-0.012, 0.012))
		var tint := Color(0.19, 0.29, 0.16).lerp(Color(0.27, 0.36, 0.19), rng.randf_range(0.0, 0.5))
		_lobe(b, seed * 2.3 + k * 4.1, c, Vector3(w, 0.115, w), 0.24, 3.2, tint, 1.0, detail, 0.55, 0.1, 1.0)
	return _finish(b)


## Low shrub or clipped ball: lobes only, sitting on the origin.
static func bush(seed: int, detail: int) -> ArrayMesh:
	var rng := RandomNumberGenerator.new()
	rng.seed = seed * 31 + 5
	var b := _begin()
	for k in 4:
		var ang := TAU * k / 4.0 + rng.randf_range(-0.5, 0.5)
		var c := Vector3(cos(ang) * 0.2, 0.42 + rng.randf_range(-0.06, 0.1), sin(ang) * 0.2)
		var r := rng.randf_range(0.32, 0.42)
		_lobe(b, seed + k * 3.3, c, Vector3(r, r * 0.9, r), 0.22, 2.6, Color(0.2, 0.33, 0.16), 1.0, detail, 0.45, 0.0, 0.8)
	return _finish(b)


## Hedge: a row of overlapping lobes filling the given box, origin at the centre of its base.
static func hedge(length: float, height: float, depth: float, seed: int, detail: int) -> ArrayMesh:
	var rng := RandomNumberGenerator.new()
	rng.seed = seed * 17 + 3
	var b := _begin()
	var count := int(ceil(length / (height * 0.6)))
	for k in count:
		var x := lerpf(-length * 0.5 + height * 0.35, length * 0.5 - height * 0.35, k / maxf(count - 1.0, 1.0))
		var c := Vector3(x, height * 0.52, rng.randf_range(-0.06, 0.06))
		var radii := Vector3(height * 0.5, height * rng.randf_range(0.5, 0.58), depth * 0.55)
		_lobe(b, seed + k * 2.9, c, radii, 0.16, 3.0, Color(0.18, 0.3, 0.15).lerp(Color(0.25, 0.34, 0.17), rng.randf()), 1.0, detail, 0.5, 0.0, height)
	return _finish(b)


## Boulder about one unit across: large lumps, sharp enough to read as broken rock.
static func rock(seed: int, detail: int) -> ArrayMesh:
	var rng := RandomNumberGenerator.new()
	rng.seed = seed * 53 + 11
	var b := _begin()
	var tone := Color(0.46, 0.39, 0.31).lerp(Color(0.33, 0.29, 0.26), rng.randf())
	_lobe(b, seed * 1.9, Vector3.ZERO, Vector3(0.55, rng.randf_range(0.3, 0.42), rng.randf_range(0.42, 0.55)), 0.42, 1.5, tone, 0.0, detail, 0.55, -0.4, 0.4)
	return _finish(_flat(b))


## Broken concrete, about one unit across: angular and uneven.
static func chunk(seed: int) -> ArrayMesh:
	var rng := RandomNumberGenerator.new()
	rng.seed = seed * 97 + 29
	var b := _begin()
	var radii := Vector3(rng.randf_range(0.3, 0.55), rng.randf_range(0.2, 0.4), rng.randf_range(0.3, 0.5))
	_lobe(b, seed * 2.7, Vector3.ZERO, radii, 0.5, 1.9, Color(0.62, 0.6, 0.57).lerp(Color(0.45, 0.44, 0.42), rng.randf()), 0.0, 0, 0.6, -0.4, 0.4)
	return _finish(_flat(b))


## A length of reinforcing bar torn out of concrete: about 0.8 m, ribbed-dark, with two bends.
static func rebar(seed: int) -> ArrayMesh:
	var rng := RandomNumberGenerator.new()
	rng.seed = seed * 131 + 7
	var b := _begin()
	var rust := Color(0.3, 0.19, 0.14).lerp(Color(0.2, 0.19, 0.19), rng.randf())
	var at := Vector3(0.0, -0.4, 0.0)
	var lean := Vector3.ZERO
	for k in 4:
		var step := rng.randf_range(0.16, 0.26)
		if k > 0:
			lean += Vector3(rng.randf_range(-0.12, 0.12), 0.0, rng.randf_range(-0.12, 0.12)) * float(k)
		var to := at + Vector3(lean.x, step, lean.z)
		_trunk(b, at, to, 0.011, 0.011, rust, 5)
		at = to
	return _finish(b)


## A sliver of broken glass, roughly 0.3 m: an uneven triangle with a little thickness.
static func shard(seed: int) -> ArrayMesh:
	var rng := RandomNumberGenerator.new()
	rng.seed = seed * 53 + 11
	var a := Vector3(rng.randf_range(-0.16, -0.06), rng.randf_range(-0.14, -0.04), 0.0)
	var c := Vector3(rng.randf_range(0.08, 0.2), rng.randf_range(-0.12, 0.02), 0.0)
	var e := Vector3(rng.randf_range(-0.06, 0.08), rng.randf_range(0.1, 0.24), 0.0)
	var th := Vector3(0.0, 0.0, 0.006)
	var b := _begin()
	var vv: PackedVector3Array = b["v"]
	var nn: PackedVector3Array = b["n"]
	var cc: PackedColorArray = b["c"]
	var uu: PackedVector2Array = b["u"]
	var ii: PackedInt32Array = b["i"]
	for side in 2:
		var off := th if side == 0 else -th
		var base := vv.size()
		for pt: Vector3 in [a, c, e]:
			vv.append(pt + off)
			nn.append(Vector3(0.0, 0.0, 1.0 if side == 0 else -1.0))
			cc.append(Color(0.8, 0.92, 0.95))
			uu.append(Vector2.ZERO)
		if side == 0:
			ii.append_array([base, base + 2, base + 1])
		else:
			ii.append_array([base, base + 1, base + 2])
	b["v"] = vv
	b["n"] = nn
	b["c"] = cc
	b["u"] = uu
	b["i"] = ii
	return _finish(b)
