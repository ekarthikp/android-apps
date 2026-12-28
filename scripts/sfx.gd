extends Node
# Every sound is synthesised at start-up from noise and sine waves. There are no audio files.

const RATE := 22050

var streams := {}
var players: Array[AudioStreamPlayer] = []
var ambient: AudioStreamPlayer
var enabled := true
var haptics := true
var rng := RandomNumberGenerator.new()


func _ready() -> void:
	process_mode = Node.PROCESS_MODE_ALWAYS
	rng.seed = 4242
	_build()
	for i in 10:
		var p := AudioStreamPlayer.new()
		add_child(p)
		players.append(p)
	ambient = AudioStreamPlayer.new()
	ambient.stream = streams["ambient"]
	ambient.volume_db = -22.0
	add_child(ambient)


func set_enabled(on: bool) -> void:
	enabled = on
	if on and not ambient.playing and is_inside_tree():
		ambient.play()
	elif not on:
		ambient.stop()


func play(name: String, vol := 1.0, pitch := 1.0, delay := 0.0) -> void:
	if not enabled or not streams.has(name) or vol <= 0.01:
		return
	if delay > 0.02:
		get_tree().create_timer(delay, false).timeout.connect(_now.bind(name, vol, pitch))
	else:
		_now(name, vol, pitch)


func _now(name: String, vol: float, pitch: float) -> void:
	for p in players:
		if not p.playing:
			p.stream = streams[name]
			p.volume_db = linear_to_db(clampf(vol, 0.02, 1.0))
			p.pitch_scale = pitch
			p.play()
			return


func buzz(kind: String) -> void:
	if not haptics:
		return
	var ms := 0
	match kind:
		"trigger": ms = 18
		"recoil": ms = 70
		"bolt": ms = 12
		"tick": ms = 8
		"confirm": ms = 120
		"deny": ms = 30
	if ms > 0:
		Input.vibrate_handheld(ms)


func _wav(samples: PackedFloat32Array, loop := false) -> AudioStreamWAV:
	var n := samples.size()
	var data := PackedByteArray()
	data.resize(n * 2)
	for i in n:
		data.encode_s16(i * 2, int(clampf(samples[i], -1.0, 1.0) * 30000.0))
	var s := AudioStreamWAV.new()
	s.format = AudioStreamWAV.FORMAT_16_BITS
	s.mix_rate = RATE
	s.stereo = false
	s.data = data
	if loop:
		s.loop_mode = AudioStreamWAV.LOOP_FORWARD
		s.loop_begin = 0
		s.loop_end = n
	return s


## Noise burst through a one-pole low-pass with an exponential decay, plus an optional sine thump.
func _burst(dur: float, decay: float, lp: float, gain: float, thump_hz := 0.0, thump_decay := 12.0, thump_gain := 0.0) -> PackedFloat32Array:
	var n := int(dur * RATE)
	var out := PackedFloat32Array()
	out.resize(n)
	var y := 0.0
	for i in n:
		var t := float(i) / RATE
		y += lp * (rng.randf_range(-1.0, 1.0) - y)
		var v := y * exp(-t * decay) * gain
		if thump_gain > 0.0:
			v += sin(TAU * thump_hz * t) * exp(-t * thump_decay) * thump_gain
		out[i] = v
	return out


func _mix(a: PackedFloat32Array, b: PackedFloat32Array, at: float, gain := 1.0) -> void:
	var o := int(at * RATE)
	for i in b.size():
		if o + i >= a.size():
			break
		a[o + i] += b[i] * gain


func _tone(dur: float, hz: float, decay: float, gain: float, square := false) -> PackedFloat32Array:
	var n := int(dur * RATE)
	var out := PackedFloat32Array()
	out.resize(n)
	for i in n:
		var t := float(i) / RATE
		var s := sin(TAU * hz * t)
		if square:
			s = signf(s) * 0.6
		out[i] = s * exp(-t * decay) * gain * minf(1.0, t * 200.0)
	return out


func _build() -> void:
	# rifle report: sharp crack, chest thump, long tail
	var shot := _burst(1.1, 9.0, 0.9, 0.9, 62.0, 13.0, 0.85)
	_mix(shot, _burst(1.0, 2.6, 0.08, 0.55), 0.03)
	streams["shot"] = _wav(shot)
	var bolt := _burst(0.5, 60.0, 0.8, 0.5)
	_mix(bolt, _burst(0.1, 55.0, 0.6, 0.6), 0.22)
	_mix(bolt, _tone(0.1, 1900.0, 40.0, 0.12), 0.22)
	streams["bolt"] = _wav(bolt)
	streams["click"] = _wav(_burst(0.08, 70.0, 0.7, 0.5))
	var reload := _burst(1.0, 50.0, 0.7, 0.45)
	_mix(reload, _burst(0.15, 40.0, 0.5, 0.5), 0.4)
	_mix(reload, _burst(0.12, 55.0, 0.8, 0.55), 0.78)
	streams["reload"] = _wav(reload)
	# breaking glass: bright noise and a scatter of pings
	var glass := _burst(1.1, 6.0, 0.95, 0.55)
	for k in 14:
		_mix(glass, _tone(0.35, rng.randf_range(2600.0, 6200.0), rng.randf_range(10.0, 22.0), 0.16), rng.randf_range(0.0, 0.5))
	for i in glass.size():
		glass[i] -= glass[maxi(i - 1, 0)] * 0.55   # tilt toward the highs
	streams["glass"] = _wav(glass)
	streams["impact"] = _wav(_burst(0.4, 17.0, 0.35, 0.8, 110.0, 22.0, 0.5))
	var ping := _burst(0.6, 30.0, 0.9, 0.4)
	for hz: float in [1850.0, 2930.0, 4310.0]:
		_mix(ping, _tone(0.55, hz, 9.0, 0.22), 0.0)
	streams["impact_metal"] = _wav(ping)
	var splash := _burst(1.0, 4.5, 0.25, 0.9)
	for i in splash.size():
		splash[i] *= minf(1.0, float(i) / (0.05 * RATE))
	streams["splash"] = _wav(splash)
	# mains short: a hard buzz chopped by crackle
	var zn := int(1.4 * RATE)
	var zap := PackedFloat32Array()
	zap.resize(zn)
	var gate := 1.0
	for i in zn:
		var t := float(i) / RATE
		if i % 300 == 0:
			gate = 1.0 if rng.randf() < 0.75 else 0.1
		zap[i] = (signf(sin(TAU * 100.0 * t)) * 0.35 + rng.randf_range(-0.4, 0.4)) * gate * (1.0 - smoothstep(1.0, 1.4, t))
	streams["zap"] = _wav(zap)
	# car alarm: two alternating tones
	var an := int(1.9 * RATE)
	var alarm := PackedFloat32Array()
	alarm.resize(an)
	for i in an:
		var t := float(i) / RATE
		var hz := 950.0 if int(t / 0.24) % 2 == 0 else 700.0
		alarm[i] = signf(sin(TAU * hz * t)) * 0.3 * (1.0 - smoothstep(1.7, 1.9, t))
	streams["alarm"] = _wav(alarm)
	streams["thud"] = _wav(_burst(0.35, 20.0, 0.15, 0.6, 58.0, 16.0, 0.9))
	var crash := _burst(1.4, 4.0, 0.2, 1.0, 44.0, 6.0, 0.9)
	_mix(crash, _burst(0.5, 12.0, 0.9, 0.5), 0.0)
	streams["crash"] = _wav(crash)
	streams["flesh"] = _wav(_burst(0.22, 26.0, 0.2, 0.7, 150.0, 30.0, 0.4))
	var sting := _tone(1.6, 110.0, 2.2, 0.4)
	_mix(sting, _tone(1.6, 116.5, 2.2, 0.4), 0.0)
	_mix(sting, _tone(1.6, 233.0, 3.0, 0.2), 0.0)
	streams["sting"] = _wav(sting)
	var win := _tone(0.9, 392.0, 3.5, 0.35)
	_mix(win, _tone(1.2, 587.3, 2.6, 0.35), 0.28)
	_mix(win, _tone(1.0, 784.0, 2.6, 0.2), 0.28)
	streams["win"] = _wav(win)
	var lose := _tone(1.5, 196.0, 2.4, 0.4)
	_mix(lose, _tone(1.2, 185.0, 2.4, 0.4), 0.3)
	streams["lose"] = _wav(lose)
	# wind and surf bed, crossfaded at the seam so the loop does not click
	var n := int(6.0 * RATE)
	var amb := PackedFloat32Array()
	amb.resize(n)
	var y := 0.0
	var y2 := 0.0
	for i in n:
		var t := float(i) / RATE
		y += 0.02 * (rng.randf_range(-1.0, 1.0) - y)
		y2 += 0.25 * (y - y2)
		amb[i] = y2 * 6.0 * (0.6 + 0.4 * sin(TAU * t / 6.0))
	var xf := int(0.5 * RATE)
	for i in xf:
		var k := float(i) / xf
		amb[i] = amb[i] * k + amb[n - xf + i] * (1.0 - k)
	amb.resize(n - xf)
	streams["ambient"] = _wav(amb, true)
