extends RefCounted
# Procedural textures and PBR materials. Nothing here is loaded from an image file:
# albedo grain, tile joints, plank seams and normal maps are all generated from noise at start-up.

static var _cache := {}
static var _tex := {}


static func clear() -> void:
	_cache.clear()
	_tex.clear()


static func _noise(seed: int, freq: float, octaves: int, cellular := false) -> FastNoiseLite:
	var n := FastNoiseLite.new()
	n.seed = seed
	n.noise_type = FastNoiseLite.TYPE_CELLULAR if cellular else FastNoiseLite.TYPE_SIMPLEX_SMOOTH
	n.frequency = freq
	n.fractal_type = FastNoiseLite.FRACTAL_FBM
	n.fractal_octaves = octaves
	return n


static func _finish(img: Image) -> ImageTexture:
	img.generate_mipmaps()
	return ImageTexture.create_from_image(img)


## Greyscale grain around `base` brightness, tileable.
static func _grain_image(seed: int, freq: float, base: float, amount: float, size := 256) -> Image:
	var img := _noise(seed, freq, 4).get_seamless_image(size, size, false, false, 0.2)
	img.convert(Image.FORMAT_RGB8)
	# compress contrast toward `base`: blend the noise over a flat fill
	var flat := Image.create_empty(size, size, false, Image.FORMAT_RGBA8)
	flat.fill(Color(base, base, base, 1.0 - amount))
	var out := Image.create_empty(size, size, false, Image.FORMAT_RGBA8)
	img.convert(Image.FORMAT_RGBA8)
	out.blit_rect(img, Rect2i(0, 0, size, size), Vector2i.ZERO)
	out.blend_rect(flat, Rect2i(0, 0, size, size), Vector2i.ZERO)
	out.convert(Image.FORMAT_RGB8)
	return out


static func _normal_from_height(height: Image, strength: float) -> ImageTexture:
	var img := height.duplicate() as Image
	img.convert(Image.FORMAT_RGBA8)
	img.bump_map_to_normal_map(strength)
	return _finish(img)


static func tex(name: String) -> Texture2D:
	if _tex.has(name):
		return _tex[name]
	var t: Texture2D
	match name:
		"grain":
			t = _finish(_grain_image(11, 0.03, 0.9, 0.22))
		"grain_n":
			t = _normal_from_height(_noise(12, 0.06, 4).get_seamless_image(256, 256, false, false, 0.2), 5.0)
		"rock":
			t = _finish(_grain_image(21, 0.012, 0.78, 0.5))
		"rock_n":
			t = _normal_from_height(_noise(22, 0.02, 5, true).get_seamless_image(256, 256, false, false, 0.2), 14.0)
		"tiles", "tiles_n":
			var g := _grain_image(31, 0.02, 0.93, 0.16)
			var h := Image.create_empty(256, 256, false, Image.FORMAT_RGB8)
			h.fill(Color.WHITE)
			for i in 2:
				var o := i * 128
				g.fill_rect(Rect2i(o, 0, 2, 256), Color(0.55, 0.53, 0.5))
				g.fill_rect(Rect2i(0, o, 256, 2), Color(0.55, 0.53, 0.5))
				h.fill_rect(Rect2i(o, 0, 3, 256), Color(0.25, 0.25, 0.25))
				h.fill_rect(Rect2i(0, o, 256, 3), Color(0.25, 0.25, 0.25))
			_tex["tiles"] = _finish(g)
			_tex["tiles_n"] = _normal_from_height(h, 4.0)
			return _tex[name]
		"planks", "planks_n":
			var g := _grain_image(41, 0.05, 0.86, 0.3)
			var h := Image.create_empty(256, 256, false, Image.FORMAT_RGB8)
			h.fill(Color.WHITE)
			for i in 8:
				g.fill_rect(Rect2i(0, i * 32, 256, 1), Color(0.4, 0.34, 0.28))
				h.fill_rect(Rect2i(0, i * 32, 256, 2), Color(0.2, 0.2, 0.2))
				var sx := (i * 97) % 256
				g.fill_rect(Rect2i(sx, i * 32, 1, 32), Color(0.4, 0.34, 0.28))
				h.fill_rect(Rect2i(sx, i * 32, 2, 32), Color(0.2, 0.2, 0.2))
			_tex["planks"] = _finish(g)
			_tex["planks_n"] = _normal_from_height(h, 3.0)
			return _tex[name]
		"water_n":
			t = _normal_from_height(_noise(51, 0.035, 3).get_seamless_image(256, 256, false, false, 0.2), 6.0)
		"leaf":
			t = _finish(_grain_image(61, 0.09, 0.72, 0.6))
		"soft":
			# round soft sprite for particles
			var grad := Gradient.new()
			grad.set_color(0, Color(1, 1, 1, 1))
			grad.set_color(1, Color(1, 1, 1, 0))
			var gt := GradientTexture2D.new()
			gt.gradient = grad
			gt.fill = GradientTexture2D.FILL_RADIAL
			gt.fill_from = Vector2(0.5, 0.5)
			gt.fill_to = Vector2(0.5, 0.0)
			gt.width = 64
			gt.height = 64
			t = gt
	_tex[name] = t
	return t


static func _std(key: String) -> StandardMaterial3D:
	var m := StandardMaterial3D.new()
	_cache[key] = m
	return m


static func _tri(m: StandardMaterial3D, scale: float) -> void:
	m.uv1_triplanar = true
	m.uv1_world_triplanar = true
	m.uv1_scale = Vector3(scale, scale, scale)


## Plain coloured surface.
static func solid(c: Color, rough := 0.8, metal := 0.0) -> StandardMaterial3D:
	var key := "solid%s%.2f%.2f" % [c.to_html(), rough, metal]
	if _cache.has(key):
		return _cache[key]
	var m := _std(key)
	m.albedo_color = c
	m.roughness = rough
	m.metallic = metal
	return m


## Painted render: fine grain, matte.
static func stucco(c: Color) -> StandardMaterial3D:
	var key := "stucco" + c.to_html()
	if _cache.has(key):
		return _cache[key]
	var m := _std(key)
	m.albedo_color = c
	m.albedo_texture = tex("grain")
	m.normal_enabled = true
	m.normal_texture = tex("grain_n")
	m.normal_scale = 0.35
	m.roughness = 0.92
	_tri(m, 0.3)
	return m


static func concrete(c: Color) -> StandardMaterial3D:
	var key := "concrete" + c.to_html()
	if _cache.has(key):
		return _cache[key]
	var m := _std(key)
	m.albedo_color = c
	m.albedo_texture = tex("rock")
	m.normal_enabled = true
	m.normal_texture = tex("grain_n")
	m.normal_scale = 0.6
	m.roughness = 0.85
	_tri(m, 0.18)
	return m


## Polished stone paving: one metre tiles, low roughness so it picks up the sky.
static func paving(c: Color, rough := 0.28) -> StandardMaterial3D:
	var key := "paving%s%.2f" % [c.to_html(), rough]
	if _cache.has(key):
		return _cache[key]
	var m := _std(key)
	m.albedo_color = c
	m.albedo_texture = tex("tiles")
	m.normal_enabled = true
	m.normal_texture = tex("tiles_n")
	m.normal_scale = 0.8
	m.roughness = rough
	m.metallic_specular = 0.6
	_tri(m, 0.5)
	return m


static func wood(c: Color) -> StandardMaterial3D:
	var key := "wood" + c.to_html()
	if _cache.has(key):
		return _cache[key]
	var m := _std(key)
	m.albedo_color = c
	m.albedo_texture = tex("planks")
	m.normal_enabled = true
	m.normal_texture = tex("planks_n")
	m.normal_scale = 0.7
	m.roughness = 0.55
	_tri(m, 0.4)
	return m


## Terrain: colour comes from the mesh's vertex colours, relief from a cellular normal map.
static func rock() -> StandardMaterial3D:
	if _cache.has("rock"):
		return _cache["rock"]
	var m := _std("rock")
	m.vertex_color_use_as_albedo = true
	m.albedo_texture = tex("rock")
	m.normal_enabled = true
	m.normal_texture = tex("rock_n")
	m.normal_scale = 1.1
	m.roughness = 0.96
	_tri(m, 0.07)
	return m


static func glass(tint := Color(0.16, 0.26, 0.3, 0.24)) -> StandardMaterial3D:
	var key := "glass" + tint.to_html()
	if _cache.has(key):
		return _cache[key]
	var m := _std(key)
	m.albedo_color = tint
	m.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
	m.roughness = 0.05
	m.metallic = 0.0
	m.metallic_specular = 0.55
	m.cull_mode = BaseMaterial3D.CULL_DISABLED
	return m


static func metal(c: Color, rough := 0.35) -> StandardMaterial3D:
	return solid(c, rough, 0.85)


static func glow(c: Color, energy := 2.0) -> StandardMaterial3D:
	var key := "glow%s%.2f" % [c.to_html(), energy]
	if _cache.has(key):
		return _cache[key]
	var m := _std(key)
	m.albedo_color = c
	m.emission_enabled = true
	m.emission = c
	m.emission_energy_multiplier = energy
	m.roughness = 0.5
	return m


## Leaves and hedges: rough, with back-lighting so the sun glows through the thin edges.
static func foliage(c: Color) -> StandardMaterial3D:
	var key := "foliage" + c.to_html()
	if _cache.has(key):
		return _cache[key]
	var m := _std(key)
	m.albedo_color = c
	m.albedo_texture = tex("leaf")
	m.normal_enabled = true
	m.normal_texture = tex("rock_n")
	m.normal_scale = 1.4
	m.roughness = 0.9
	m.backlight_enabled = true
	m.backlight = Color(0.35, 0.42, 0.12)
	_tri(m, 0.6)
	return m


static func cloth(c: Color) -> StandardMaterial3D:
	return solid(c, 0.88, 0.0)


static func skin(c: Color) -> StandardMaterial3D:
	var key := "skin" + c.to_html()
	if _cache.has(key):
		return _cache[key]
	var m := _std(key)
	m.albedo_color = c
	m.roughness = 0.55
	m.backlight_enabled = true
	m.backlight = Color(0.5, 0.16, 0.1)
	m.rim_enabled = true
	m.rim = 0.25
	return m


## Soft billboard for dust, smoke and spray. Particle colour comes through vertex colour.
static func sprite(additive := false) -> StandardMaterial3D:
	var key := "sprite%s" % additive
	if _cache.has(key):
		return _cache[key]
	var m := _std(key)
	m.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
	m.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
	m.blend_mode = BaseMaterial3D.BLEND_MODE_ADD if additive else BaseMaterial3D.BLEND_MODE_MIX
	m.albedo_texture = tex("soft")
	m.vertex_color_use_as_albedo = true
	m.billboard_mode = BaseMaterial3D.BILLBOARD_PARTICLES
	m.billboard_keep_scale = true
	m.cull_mode = BaseMaterial3D.CULL_DISABLED
	m.disable_receive_shadows = true
	return m


const WATER_SHADER := """
shader_type spatial;
render_mode cull_back, diffuse_burley, specular_schlick_ggx;
uniform vec3 deep : source_color = vec3(0.02, 0.09, 0.14);
uniform vec3 shallow : source_color = vec3(0.06, 0.28, 0.34);
uniform sampler2D nmap : hint_normal, repeat_enable, filter_linear_mipmap;
uniform float tile = 0.05;
uniform float flow = 0.02;
uniform float rough = 0.06;
uniform float relief = 0.9;
uniform float lift = 0.0;
varying vec3 wpos;

void vertex() {
	wpos = (MODEL_MATRIX * vec4(VERTEX, 1.0)).xyz;
}

void fragment() {
	vec2 uv = wpos.xz * tile;
	vec3 a = texture(nmap, uv + vec2(TIME * flow, TIME * flow * 0.6)).rgb;
	vec3 b = texture(nmap, uv * 2.3 + vec2(-TIME * flow * 1.4, TIME * flow * 0.9)).rgb;
	NORMAL_MAP = mix(a, b, 0.5);
	NORMAL_MAP_DEPTH = relief;
	float f = pow(1.0 - clamp(dot(NORMAL, VIEW), 0.0, 1.0), 3.0);
	ALBEDO = mix(shallow, deep, f);
	EMISSION = shallow * lift;
	ROUGHNESS = rough;
	SPECULAR = 0.6;
	METALLIC = 0.0;
}
"""


## Animated water: two scrolling normal layers and a fresnel blend, lit by the sky like any PBR surface,
## so it mirrors the sun and the horizon.
static func water(deep: Color, shallow: Color, tile: float, flow: float, rough := 0.06, relief := 0.9, lift := 0.0) -> ShaderMaterial:
	var sh: Shader
	if _cache.has("water_shader"):
		sh = _cache["water_shader"]
	else:
		sh = Shader.new()
		sh.code = WATER_SHADER
		_cache["water_shader"] = sh
	var m := ShaderMaterial.new()
	m.shader = sh
	m.set_shader_parameter("deep", deep)
	m.set_shader_parameter("shallow", shallow)
	m.set_shader_parameter("nmap", tex("water_n"))
	m.set_shader_parameter("tile", tile)
	m.set_shader_parameter("flow", flow)
	m.set_shader_parameter("rough", rough)
	m.set_shader_parameter("relief", relief)
	m.set_shader_parameter("lift", lift)
	return m
