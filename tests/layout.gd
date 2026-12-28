extends SceneTree
# Prints where the menu buttons sit, in 720-high units from the screen centre (used by tools/emu-shots.sh).
func _initialize() -> void:
	main = (load("res://main.tscn") as PackedScene).instantiate()
	root.add_child(main)
	_run(main)

var main: Node

func _dump(n: Node, tag: String) -> void:
	for c in n.get_children():
		if c is Button:
			var r: Rect2 = c.get_global_rect()
			var mid: Vector2 = r.get_center() - main.screen.get_global_rect().get_center()
			print("%s | %s | dx %.0f dy %.0f | %s" % [tag, c.text.left(24), mid.x, mid.y, str(r.size)])
		_dump(c, tag)

func _run(_m: Node) -> void:
	for i in 10:
		await process_frame
	_dump(main.ui, "title")
	main._dossier()
	for i in 10:
		await process_frame
	_dump(main.ui, "dossier")
	quit()
