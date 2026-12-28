extends SceneTree
# Renders still frames of the level for a visual check.
# Run under a display: godot --path . --rendering-driver opengl3 -s res://tests/shots.gd -- <out_dir>

const Stage = preload("res://scripts/stage.gd")
const Aim = preload("res://scripts/aim.gd")

var out_dir := "/tmp/gc-shots"


func _initialize() -> void:
	var args := OS.get_cmdline_user_args()
	if args.size() > 0:
		out_dir = args[0]
	DirAccess.make_dir_recursive_absolute(out_dir)
	var stage := Stage.new()
	root.add_child(stage)
	stage.build()
	var cam := Camera3D.new()
	cam.keep_aspect = Camera3D.KEEP_WIDTH
	cam.near = 120.0
	cam.far = 3000.0
	root.add_child(cam)
	cam.make_current()
	_run(stage, cam)


func _run(stage: Stage, cam: Camera3D) -> void:
	var eye: Vector3 = stage.level.eye
	var base := deg_to_rad(20.5)
	var views := [
		["wide", Vector3(4.0, 4.2, 0.0), 1.0, 0.0],
		["wide_dusk", Vector3(4.0, 4.2, 0.0), 1.0, 0.92],
		["terrace", Vector3(-10.0, 2.0, 0.0), 2.5, 0.35],
		["balcony", Vector3(2.0, 5.6, 4.0), 5.0, 0.6],
		["fuse", Vector3(22.0, 1.4, 0.0), 5.0, 0.2],
		["hoist", Vector3(-17.0, 3.5, 1.0), 5.0, 0.2],
		["pool", Vector3(9.0, -0.4, 8.0), 5.0, 0.15],
		["seam", Vector3(-12.0, -2.5, 12.0), 3.0, 0.1],
		["trees", Vector3(-41.0, 4.0, -1.5), 5.0, 0.1],
		["slope", Vector3(40.0, 22.0, -60.0), 3.0, 0.3],
	]
	var only := OS.get_cmdline_user_args().slice(1)
	for v: Array in views:
		if not only.is_empty() and not only.has(v[0]):
			continue
		cam.fov = rad_to_deg(Aim.zoomed_fov(base, v[2]))
		stage.set_time(v[3])
		cam.look_at_from_position(eye, v[1], Vector3.UP)
		for i in 8:
			await process_frame
		var img := root.get_texture().get_image()
		img.save_png("%s/%s.png" % [out_dir, v[0]])
		print("saved ", v[0])
	quit()
