extends Node3D
# The lit world: sky, sun, fog, colour grade and the level geometry.

const Villa = preload("res://scripts/villa.gd")

var level
var sun: DirectionalLight3D
var env: Environment
var sun_dir := Vector3(-0.74, 0.4, 0.54).normalized()   # towards the sun: low, left of the rifle
var lean := false


func build() -> void:
	env = Environment.new()
	var sky := Sky.new()
	var sm := ProceduralSkyMaterial.new()
	sm.sky_top_color = Color(0.19, 0.32, 0.56)
	sm.sky_horizon_color = Color(1.0, 0.79, 0.57)
	sm.sky_curve = 0.1
	sm.ground_bottom_color = Color(0.08, 0.13, 0.17)
	sm.ground_horizon_color = Color(0.86, 0.7, 0.55)
	sm.ground_curve = 0.06
	sm.sun_angle_max = 28.0
	sm.sun_curve = 0.1
	sky.sky_material = sm
	sky.radiance_size = Sky.RADIANCE_SIZE_128
	env.background_mode = Environment.BG_SKY
	env.sky = sky
	# cool sky fill against the warm low sun, so shadows go blue instead of grey
	env.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR
	env.ambient_light_color = Color(0.5, 0.6, 0.86)
	env.ambient_light_energy = 0.42
	env.reflected_light_source = Environment.REFLECTION_SOURCE_SKY
	env.tonemap_mode = Environment.TONE_MAPPER_FILMIC
	env.tonemap_exposure = 0.92
	env.tonemap_white = 2.2
	env.glow_enabled = true
	env.glow_intensity = 0.4
	env.glow_bloom = 0.02
	env.glow_hdr_threshold = 1.2
	env.fog_enabled = true
	env.fog_light_color = Color(0.74, 0.7, 0.72)
	env.fog_light_energy = 0.9
	env.fog_sun_scatter = 0.12
	env.fog_density = 0.00032
	env.fog_sky_affect = 0.1
	env.adjustment_enabled = true
	env.adjustment_contrast = 1.14
	env.adjustment_saturation = 1.18
	var we := WorldEnvironment.new()
	we.environment = env
	add_child(we)

	sun = DirectionalLight3D.new()
	sun.light_color = Color(1.0, 0.85, 0.66)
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
