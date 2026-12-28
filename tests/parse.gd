extends SceneTree
# Loads every script so parse errors show up in one pass.
func _initialize() -> void:
	var bad := 0
	for dir: String in ["res://scripts", "res://tests"]:
		for f in DirAccess.get_files_at(dir):
			if f.ends_with(".gd") and f != "parse.gd":
				var s: Variant = load(dir + "/" + f)
				if s == null or not (s as GDScript).can_instantiate():
					bad += 1
					print("BAD ", f)
	print("parse: %d bad" % bad)
	quit(1 if bad > 0 else 0)
