extends RefCounted
# Procedural textures and PBR materials. Nothing here is loaded from an image file:
# albedo grain, tile joints, plank seams and normal maps are all generated from noise at start-up.

static var _cache := {}
static var _tex := {}
static var detail := true        # stain and roughness layers; switched off by the low-graphics setting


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
		"stain":
			# broad, slow blotches: weather and age, laid over the fine grain
			t = _finish(_grain_image(71, 0.006, 0.95, 0.4))
		"rough":
			t = _finish(_grain_image(81, 0.014, 0.78, 0.5))
		"weave_n":
			t = _normal_from_height(_noise(91, 0.4, 2).get_seamless_image(128, 128, false, false, 0.2), 3.0)
		"edge":
			var eg := Gradient.new()
			eg.set_color(0, Color(1, 1, 1, 1))
			eg.set_color(1, Color(1, 1, 1, 0))
			var et := GradientTexture2D.new()
			et.gradient = eg
			et.fill = GradientTexture2D.FILL_LINEAR
			et.fill_from = Vector2(0.5, 0.0)
			et.fill_to = Vector2(0.5, 1.0)
			et.width = 8
			et.height = 64
			t = et
		"caustic":
			# cell-edge noise: the bright web that light makes on the floor of a pool
			var cn := _noise(101, 0.045, 1, true)
			cn.cellular_return_type = FastNoiseLite.RETURN_DISTANCE2_SUB
			var ci := cn.get_seamless_image(256, 256, false, false, 0.2)
			ci.convert(Image.FORMAT_RGB8)
			t = _finish(ci)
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


## Second layer: large weather stains multiplied over the base, on their own world-space scale,
## so a long wall is not one even tone.
static func _stain(m: StandardMaterial3D, scale: float) -> void:
	if not detail:
		return
	m.detail_enabled = true
	m.detail_albedo = tex("stain")
	m.detail_blend_mode = BaseMaterial3D.BLEND_MODE_MUL
	m.detail_uv_layer = BaseMaterial3D.DETAIL_UV_2
	m.uv2_triplanar = true
	m.uv2_world_triplanar = true
	m.uv2_scale = Vector3(scale, scale, scale)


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
	m.roughness = 0.98
	if detail:
		m.roughness_texture = tex("rough")
		m.roughness_texture_channel = BaseMaterial3D.TEXTURE_CHANNEL_RED
	_tri(m, 0.3)
	_stain(m, 0.05)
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
	m.roughness = 0.95
	if detail:
		m.roughness_texture = tex("rough")
		m.roughness_texture_channel = BaseMaterial3D.TEXTURE_CHANNEL_RED
	_tri(m, 0.18)
	_stain(m, 0.04)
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
	m.roughness = minf(1.0, rough * 1.3)
	m.roughness_texture = tex("rough")
	m.roughness_texture_channel = BaseMaterial3D.TEXTURE_CHANNEL_RED
	m.metallic_specular = 0.6
	_tri(m, 0.5)
	_stain(m, 0.035)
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


const GLASS_SHADER := """
shader_type spatial;
render_mode blend_mix, cull_disabled, diffuse_burley, specular_schlick_ggx;
uniform vec3 tint : source_color = vec3(0.16, 0.26, 0.3);
uniform float base_alpha = 0.16;
void fragment() {
	// Fresnel: clear when you look straight through it, a mirror of the sky at a glancing angle
	float f = pow(1.0 - clamp(abs(dot(NORMAL, VIEW)), 0.0, 1.0), 3.0);
	ALBEDO = tint * (1.0 - 0.5 * f);
	ROUGHNESS = 0.05;
	METALLIC = 0.0;
	// glass returns about four percent of what hits it square on, nearly all of it at a glancing angle
	SPECULAR = 0.5;
	ALPHA = clamp(base_alpha * 0.8 + 0.6 * f, 0.0, 0.95);
}
"""


## Architectural glass: roughness 0.05, so it carries a sharp sun glint and a clean sky reflection,
## with Fresnel deciding how much of each you get.
static func glass(tint := Color(0.16, 0.26, 0.3, 0.2)) -> ShaderMaterial:
	var key := "glass" + tint.to_html()
	if _cache.has(key):
		return _cache[key]
	if not _cache.has("glass_shader"):
		var gs := Shader.new()
		gs.code = GLASS_SHADER
		_cache["glass_shader"] = gs
	var m := ShaderMaterial.new()
	m.shader = _cache["glass_shader"]
	m.set_shader_parameter("tint", Color(tint.r, tint.g, tint.b))
	m.set_shader_parameter("base_alpha", tint.a)
	_cache[key] = m
	return m


static func metal(c: Color, rough := 0.35) -> StandardMaterial3D:
	var key := "metal%s%.2f" % [c.to_html(), rough]
	if _cache.has(key):
		return _cache[key]
	var m := _std(key)
	m.albedo_color = c
	m.metallic = 0.85
	m.roughness = minf(1.0, rough * 1.25)
	m.roughness_texture = tex("rough")
	m.roughness_texture_channel = BaseMaterial3D.TEXTURE_CHANNEL_RED
	m.uv1_triplanar = true
	m.uv1_scale = Vector3(0.6, 0.6, 0.6)
	return m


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


## Woven cloth: matte, with a fine weave in the normal map that stays fixed to the wearer.
static func cloth(c: Color) -> StandardMaterial3D:
	var key := "cloth" + c.to_html()
	if _cache.has(key):
		return _cache[key]
	var m := _std(key)
	m.albedo_color = c
	m.albedo_texture = tex("grain")
	m.normal_enabled = true
	m.normal_texture = tex("weave_n")
	m.normal_scale = 0.5
	m.roughness = 0.9
	m.uv1_triplanar = true
	m.uv1_scale = Vector3(6.0, 6.0, 6.0)
	return m


## Car paint: metallic base under a glossy clear coat.
static func paint(c: Color) -> StandardMaterial3D:
	var key := "paint" + c.to_html()
	if _cache.has(key):
		return _cache[key]
	var m := _std(key)
	m.albedo_color = c
	m.metallic = 0.55
	m.roughness = 0.38
	m.clearcoat_enabled = true
	m.clearcoat = 0.9
	m.clearcoat_roughness = 0.08
	return m


## Flat dark patch with a soft edge, for contact shadows.
static func blob(strength: float) -> StandardMaterial3D:
	var key := "blob%.2f" % strength
	if _cache.has(key):
		return _cache[key]
	var m := _std(key)
	m.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
	m.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
	m.albedo_texture = tex("soft")
	m.albedo_color = Color(0.0, 0.0, 0.0, strength)
	m.disable_receive_shadows = true
	return m


## Dark along one edge, fading out: the crease where a wall meets the ground.
static func ao_edge(strength: float) -> StandardMaterial3D:
	var key := "edge%.2f" % strength
	if _cache.has(key):
		return _cache[key]
	var m := _std(key)
	m.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
	m.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
	m.albedo_texture = tex("edge")
	m.albedo_color = Color(0.0, 0.0, 0.0, strength)
	m.disable_receive_shadows = true
	return m


## Standing water: a dark, near-mirror film with a soft edge, so it reads as a puddle and not a tile.
static func puddle() -> StandardMaterial3D:
	if _cache.has("puddle"):
		return _cache["puddle"]
	var m := _std("puddle")
	m.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
	m.albedo_texture = tex("soft")
	m.albedo_color = Color(0.03, 0.03, 0.04, 0.85)
	m.roughness = 0.14
	m.metallic_specular = 0.45
	return m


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


const LEAF_SHADER := """
shader_type spatial;
render_mode diffuse_burley;
uniform sampler2D grain : source_color, repeat_enable, filter_linear_mipmap;
uniform float wind = 1.0;
uniform float sway = 0.03;
varying vec3 wpos;

void vertex() {
	wpos = (MODEL_MATRIX * vec4(VERTEX, 1.0)).xyz;
	// the higher up the tree, the further it moves; the foot of the trunk stays planted
	float h = max(VERTEX.y, 0.0);
	float ph = TIME * (0.9 + 0.2 * abs(wind)) + wpos.x * 0.11 + wpos.z * 0.13;
	vec2 off = vec2(sin(ph) + 0.4 * sin(ph * 2.7 + 1.3), 0.7 * cos(ph * 0.83));
	VERTEX.xz += off * sway * h * (0.3 + 0.3 * abs(wind));
}

void fragment() {
	float leafy = UV.x;
	vec3 t = 0.5 * texture(grain, wpos.xz * 0.9).rgb + 0.5 * texture(grain, wpos.xy * 0.9 + vec2(0.37)).rgb;
	ALBEDO = COLOR.rgb * mix(vec3(1.0), t * 1.45, leafy);
	ROUGHNESS = 0.92;
	SPECULAR = 0.15;
	BACKLIGHT = vec3(0.3, 0.34, 0.1) * leafy;
	// light rattles around inside a canopy: the shaded side of a tree is never black
	EMISSION = ALBEDO * 0.14 * leafy;
}
"""


## Foliage and trunks: vertex colour, a leaf-grain texture, light through the thin edges, and a sway
## that grows with height and with the wind.
static func leaves() -> ShaderMaterial:
	if _cache.has("leaves"):
		return _cache["leaves"]
	var sh := Shader.new()
	sh.code = LEAF_SHADER
	var m := ShaderMaterial.new()
	m.shader = sh
	m.set_shader_parameter("grain", tex("leaf"))
	_cache["leaves"] = m
	return m


const POOL_WATER_SHADER := """
shader_type spatial;
render_mode blend_mix, cull_back, diffuse_burley, specular_schlick_ggx;
uniform sampler2D nmap : hint_normal, repeat_enable, filter_linear_mipmap;
uniform vec3 body : source_color = vec3(0.04, 0.42, 0.5);
varying vec3 wpos;

void vertex() {
	wpos = (MODEL_MATRIX * vec4(VERTEX, 1.0)).xyz;
}

void fragment() {
	vec2 uv = wpos.xz * 0.2;
	vec3 a = texture(nmap, uv + TIME * vec2(0.022, 0.014)).rgb;
	vec3 b = texture(nmap, uv * 2.1 + TIME * vec2(-0.03, 0.02)).rgb;
	NORMAL_MAP = mix(a, b, 0.5);
	NORMAL_MAP_DEPTH = 0.42;
	// looking down you see into the pool; at a glancing angle the surface turns to mirror
	float f = pow(1.0 - clamp(dot(NORMAL, VIEW), 0.0, 1.0), 4.0);
	ALBEDO = body;
	ROUGHNESS = 0.04;
	SPECULAR = 0.75;
	ALPHA = mix(0.5, 0.96, f);
}
"""

const POOL_FLOOR_SHADER := """
shader_type spatial;
render_mode diffuse_burley;
uniform sampler2D tiles : source_color, repeat_enable, filter_linear_mipmap;
uniform sampler2D caustic : repeat_enable, filter_linear_mipmap;
uniform vec3 tint : source_color = vec3(0.22, 0.6, 0.66);
varying vec3 wpos;
varying vec3 wnrm;

void vertex() {
	wpos = (MODEL_MATRIX * vec4(VERTEX, 1.0)).xyz;
	wnrm = normalize((MODEL_MATRIX * vec4(NORMAL, 0.0)).xyz);
}

void fragment() {
	vec2 uv = abs(wnrm.y) > 0.5 ? wpos.xz : (abs(wnrm.x) > 0.5 ? wpos.zy : wpos.xy);
	ALBEDO = tint * texture(tiles, uv * 0.5).rgb;
	ROUGHNESS = 0.3;
	// two drifting layers of cell-edge noise, multiplied: where both are bright, the light gathers
	float c1 = texture(caustic, uv * 0.3 + TIME * vec2(0.03, 0.017)).r;
	float c2 = texture(caustic, uv * 0.41 - TIME * vec2(0.021, 0.034)).r;
	float c = pow(clamp(c1 * c2 * 2.6, 0.0, 1.0), 2.2);
	EMISSION = vec3(0.55, 0.95, 0.9) * c * 0.55;
}
"""


static func _shader(key: String, code: String) -> Shader:
	if not _cache.has(key):
		var sh := Shader.new()
		sh.code = code
		_cache[key] = sh
	return _cache[key]


## Pool surface: two layers of moving ripples, see-through from above, a mirror at a glancing angle.
static func pool_water() -> ShaderMaterial:
	var m := ShaderMaterial.new()
	m.shader = _shader("pool_water_shader", POOL_WATER_SHADER)
	m.set_shader_parameter("nmap", tex("water_n"))
	return m


## Pool floor and walls: turquoise tile with caustics shimmering across it.
static func pool_floor() -> ShaderMaterial:
	var m := ShaderMaterial.new()
	m.shader = _shader("pool_floor_shader", POOL_FLOOR_SHADER)
	m.set_shader_parameter("tiles", tex("tiles"))
	m.set_shader_parameter("caustic", tex("caustic"))
	return m
