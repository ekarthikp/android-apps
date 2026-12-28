extends Node
# Every sound is synthesised at start-up from noise and sine waves. There are no audio files.

const RATE := 22050

var streams := {}
var players: Array[AudioStreamPlayer] = []
var ambient: AudioStreamPlayer
var cicadas: AudioStreamPlayer
var gusts: AudioStreamPlayer
var enabled := true
var haptics := true
var rng := RandomNumberGenerator.new()


func _ready() -> void:
	process_mode = Node.PROCESS_MODE_ALWAYS
	rng.seed = 4242
	_build()
	for i in 12:
		var p := AudioStreamPlayer.new()
		add_child(p)
		players.append(p)
	ambient = _loop("ambient", -24.0)
	cicadas = _loop("cicadas", -36.0)
	gusts = _loop("gust", -60.0)


func _loop(name: String, db: float) -> AudioStreamPlayer:
	var p := AudioStreamPlayer.new()
	p.stream = streams[name]
	p.volume_db = db
	add_child(p)
	return p


## The wind bed swells with the gusts, and the cicadas come up as the light goes.
func set_weather(gust: float, dusk: float) -> void:
	if not enabled:
		return
	gusts.volume_db = lerpf(-44.0, -17.0, clampf(gust, 0.0, 1.0))
	cicadas.volume_db = lerpf(-37.0, -27.0, clampf(dusk, 0.0, 1.0))


func set_enabled(on: bool) -> void:
	enabled = on
	for p: AudioStreamPlayer in [ambient, cicadas, gusts]:
		if on and not p.playing and is_inside_tree():
			p.play()
		elif not on:
			p.stop()


## Plays a sound. No two triggers are the same: pitch and level are nudged every time, so a
## repeated footstep or impact never sounds like a sample on a loop.
func play(name: String, vol := 1.0, pitch := 1.0, delay := 0.0, far := false) -> void:
	if not enabled or not streams.has(name) or vol <= 0.02:
		return
	if delay > 0.02:
		get_tree().create_timer(delay, false).timeout.connect(_now.bind(name, vol, pitch, far))
	else:
		_now(name, vol, pitch, far)


func _now(name: String, vol: float, pitch: float, far: bool) -> void:
	var key := name + "_far" if far and streams.has(name + "_far") else name
	for p in players:
		if not p.playing:
			p.stream = streams[key]
			p.volume_db = linear_to_db(clampf(vol * rng.randf_range(0.86, 1.0), 0.02, 1.0))
			p.pitch_scale = pitch * rng.randf_range(0.94, 1.06)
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


## A looping stream carries sixteen wrap-around samples past its loop point. Godot's mixer reads
## one sample beyond loop_end; with nothing there the read runs off the end of the buffer, which
## Android's allocator turns into a crash whenever the buffer size happens to be a multiple of 16.
func _wav(samples: PackedFloat32Array, loop := false) -> AudioStreamWAV:
	var n := samples.size()
	var total := n + (16 if loop else 0)
	var data := PackedByteArray()
	data.resize(total * 2)
	for i in total:
		data.encode_s16(i * 2, int(clampf(samples[i % n], -1.0, 1.0) * 30000.0))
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


## Footfall, heartbeat and the two extra ambience loops.
func _build_more() -> void:
	streams["step"] = _wav(_burst(0.16, 34.0, 0.3, 0.6, 85.0, 40.0, 0.5))
	var heart := _burst(0.55, 30.0, 0.05, 0.0, 52.0, 17.0, 0.9)
	_mix(heart, _burst(0.3, 30.0, 0.05, 0.0, 47.0, 19.0, 0.7), 0.22)
	streams["heart"] = _wav(heart)
	# cicadas: two high carriers chopped into a fast rattle, swelling and fading over four seconds
	var cn := 4 * RATE
	var cic := PackedFloat32Array()
	cic.resize(cn)
	for i in cn:
		var t := float(i) / RATE
		var rattle := 0.5 + 0.5 * signf(sin(TAU * 58.0 * t))
		var swell := 0.55 + 0.45 * sin(TAU * t / 4.0) * sin(TAU * t / 2.0)
		cic[i] = (sin(TAU * 4300.0 * t) + 0.7 * sin(TAU * 5150.0 * t)) * rattle * swell * 0.22
	streams["cicadas"] = _wav(cic, true)
	# gust: a heavier, lower wind that the game fades in and out
	var gn := 5 * RATE
	var gst := PackedFloat32Array()
	gst.resize(gn)
	var y := 0.0
	for i in gn:
		var t := float(i) / RATE
		y += 0.05 * (rng.randf_range(-1.0, 1.0) - y)
		gst[i] = y * 3.2 * (0.7 + 0.3 * sin(TAU * t / 5.0))
	var xf := int(0.5 * RATE)
	for i in xf:
		var k := float(i) / xf
		gst[i] = gst[i] * k + gst[gn - xf + i] * (1.0 - k)
	gst.resize(gn - xf)
	streams["gust"] = _wav(gst, true)


## The same sound heard from across the bay: the air has taken the highs off, and a faint, later
## copy comes back off the hillside. Baked once here, so nothing is filtered while the game runs.
func _far(src: PackedFloat32Array) -> PackedFloat32Array:
	var n := src.size()
	var total := n + int(0.4 * RATE)
	var out := PackedFloat32Array()
	out.resize(total)
	var y1 := 0.0
	var y2 := 0.0
	for i in total:
		var x := src[i] if i < n else 0.0
		y1 += 0.3 * (x - y1)
		y2 += 0.3 * (y1 - y2)
		out[i] = y2 * 1.25
	var d := int(0.19 * RATE)
	var i := total - 1
	while i >= d:
		out[i] += out[i - d] * 0.22
		i -= 1
	return out


func _build_far() -> void:
	for name: String in ["shot", "glass", "crash", "alarm", "zap", "splash", "impact", "chip", "impact_metal", "thud", "flesh", "step"]:
		var raw: PackedByteArray = (streams[name] as AudioStreamWAV).data
		var src := PackedFloat32Array()
		src.resize(raw.size() / 2)
		for i in src.size():
			src[i] = raw.decode_s16(i * 2) / 30000.0
		streams[name + "_far"] = _wav(_far(src))


func _build() -> void:
	# Suppressed rifle, heard from behind it. No boom: the can swallows the muzzle blast, and
	# what is left is the action (a hard mechanical tick), a short dry crack as the round goes
	# supersonic past the end of the baffles, a cough of gas, and a little of the stock in the chest.
	var shot := _burst(0.36, 85.0, 0.95, 0.95)
	for i in shot.size():
		shot[i] -= shot[maxi(i - 1, 0)] * 0.45      # tilt the crack toward the top end
	_mix(shot, _burst(0.3, 30.0, 0.22, 0.7, 92.0, 34.0, 0.5), 0.004)
	_mix(shot, _burst(0.34, 15.0, 0.05, 0.45), 0.012)
	_mix(shot, _tone(0.05, 2450.0, 95.0, 0.14), 0.0)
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
	# a round into concrete: a hard bright snap, then the grit it knocked off pattering down
	var chip := _burst(0.5, 70.0, 0.95, 0.85, 240.0, 60.0, 0.3)
	_mix(chip, _tone(0.04, 3300.0, 120.0, 0.2), 0.0)
	for k in 9:
		_mix(chip, _burst(0.03, 160.0, 0.9, rng.randf_range(0.08, 0.2)), 0.05 + 0.04 * k + rng.randf_range(0.0, 0.03))
	streams["chip"] = _wav(chip)
	# confirmation: two soft, level tones a fifth apart. Clinical. It is a claim clearing, not a fanfare.
	var conf := _tone(0.5, 880.0, 7.0, 0.16)
	_mix(conf, _tone(0.6, 1318.5, 6.0, 0.14), 0.13)
	for i in mini(conf.size(), int(0.008 * RATE)):
		conf[i] *= float(i) / (0.008 * RATE)
	streams["confirm"] = _wav(conf)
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
	_build_more()
	_build_far()
