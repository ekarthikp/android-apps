extends Node3D
# The lit world: sky, sun, fog, colour grade and the level geometry.

const Villa = preload("res://scripts/villa.gd")

var level
var sun: DirectionalLight3D
var env: Environment
var sun_dir := Vector3(-0.74, 0.4, 0.54).normalized()   # towards the sun: low, left of the rifle
var lean := false
var day := -1.0
var sky_day := -1.0
var sky_mat: ProceduralSkyMaterial
var lamps: Array = []           # [light, its energy at the start of the evening]


func build() -> void:
	env = Environment.new()
	var sky := Sky.new()
	var sm := ProceduralSkyMaterial.new()
	sm.sky_top_color = Color(0.19, 0.32, 0.56)
	sm.sky_horizon_color = Color(0.95, 0.83, 0.7)
	sm.sky_curve = 0.1
	sm.ground_bottom_color = Color(0.2, 0.18, 0.16)
	sm.ground_horizon_color = Color(0.48, 0.43, 0.38)
	sm.ground_curve = 0.06
	sm.sun_angle_max = 28.0
	sm.sun_curve = 0.1
	sky.sky_material = sm
	sky.process_mode = Sky.PROCESS_MODE_INCREMENTAL
	sky_mat = sm
	sky.radiance_size = Sky.RADIANCE_SIZE_128
	env.background_mode = Environment.BG_SKY
	env.sky = sky
	# Fill light is a hemisphere taken from the sky itself: warm-to-blue from above, an earthy
	# bounce from below, so the underside of the balcony and the shadowed walls are not one flat grey.
	env.ambient_light_source = Environment.AMBIENT_SOURCE_SKY
	env.ambient_light_sky_contribution = 1.0
	env.ambient_light_energy = 0.6
	env.reflected_light_source = Environment.REFLECTION_SOURCE_SKY
	env.tonemap_mode = Environment.TONE_MAPPER_ACES
	env.tonemap_exposure = 0.88
	env.tonemap_white = 5.0
	env.glow_enabled = true
	env.glow_intensity = 0.4
	env.glow_bloom = 0.02
	env.glow_hdr_threshold = 1.2
	# exponential golden haze: the hillside behind sits visibly further back than the villa
	env.fog_enabled = true
	env.fog_light_color = Color(0.86, 0.77, 0.66)
	env.fog_light_energy = 0.9
	env.fog_sun_scatter = 0.2
	env.fog_density = 0.0005
	env.fog_sky_affect = 0.1
	env.adjustment_enabled = true
	env.adjustment_contrast = 1.04
	env.adjustment_saturation = 0.94
	var we := WorldEnvironment.new()
	we.environment = env
	add_child(we)

	sun = DirectionalLight3D.new()
	sun.light_color = Color(1.0, 0.9, 0.76)
	sun.light_energy = 1.45
	sun.shadow_enabled = true
	# phones draw two cascades instead of four: half the shadow passes for a small loss at 1x
	lean = OS.has_feature("mobile")
	sun.directional_shadow_mode = DirectionalLight3D.SHADOW_PARALLEL_2_SPLITS if lean else DirectionalLight3D.SHADOW_PARALLEL_4_SPLITS
	sun.directional_shadow_blend_splits = true
	sun.shadow_bias = 0.06
	sun.shadow_normal_bias = 1.2
	add_child(sun)
	sun.look_at_from_position(sun_dir * 100.0, Vector3.ZERO, Vector3.UP)
	set_shadow_range(false)

	level = Villa.build(self)
	_collect_lamps(self)


func _collect_lamps(n: Node) -> void:
	for c in n.get_children():
		if c is OmniLight3D:
			lamps.append([c, (c as OmniLight3D).light_energy])
		_collect_lamps(c)


## Time of day across the contract: 0 is late golden hour, 1 is the sun on the ridge.
## The sun sinks and swings round, so every shadow on the terrace lengthens and crawls while you
## wait; the light reddens, the haze thickens and the lamps come up.
func set_time(k: float) -> void:
	k = clampf(k, 0.0, 1.0)
	if absf(k - day) < 0.002:
		return
	day = k
	var elev := deg_to_rad(lerpf(23.5, 8.0, k))
	var azim := deg_to_rad(lerpf(-54.0, -63.0, k))
	sun_dir = Vector3(sin(azim) * cos(elev), sin(elev), cos(azim) * cos(elev))
	sun.look_at_from_position(sun_dir * 100.0, Vector3.ZERO, Vector3.UP)
	sun.light_color = Color(1.0, 0.9, 0.76).lerp(Color(1.0, 0.74, 0.52), k)
	sun.light_energy = lerpf(1.45, 0.8, k)
	env.ambient_light_energy = lerpf(0.6, 0.54, k)
	env.fog_light_color = Color(0.86, 0.77, 0.66).lerp(Color(0.78, 0.62, 0.56), k)
	env.fog_density = lerpf(0.0005, 0.00075, k)
	var glow := smoothstep(0.2, 1.0, k)
	for l: Array in lamps:
		(l[0] as OmniLight3D).light_energy = l[1] * (1.0 + 1.6 * glow)
	# the sky is re-lit only now and then: rebuilding its reflection map every frame would cost a phone dearly
	if absf(k - sky_day) > 0.04:
		sky_day = k
		sky_mat.sky_horizon_color = Color(0.95, 0.83, 0.7).lerp(Color(1.0, 0.66, 0.46), k)
		sky_mat.sky_top_color = Color(0.19, 0.32, 0.56).lerp(Color(0.11, 0.16, 0.36), k)
		sky_mat.ground_horizon_color = Color(0.48, 0.43, 0.38).lerp(Color(0.42, 0.34, 0.3), k)


## The long lens sits 200 m out, so the shadow cascades are spent on that band; the kill-cam is close.
func set_shadow_range(close: bool) -> void:
	if close:
		sun.directional_shadow_max_distance = 70.0
		sun.directional_shadow_split_1 = 0.1
		sun.directional_shadow_split_2 = 0.25
		sun.directional_shadow_split_3 = 0.5
	else:
		sun.directional_shadow_max_distance = 330.0
		sun.directional_shadow_split_1 = 0.62 if lean else 0.3
		sun.directional_shadow_split_2 = 0.5
		sun.directional_shadow_split_3 = 0.72
