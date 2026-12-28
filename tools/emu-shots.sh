#!/usr/bin/env bash
# Runs the game on a booted emulator, taps through to a scoped shot and saves screenshots.
# Used by .github/workflows/screens.yml. usage: tools/emu-shots.sh APK OUT_DIR
# Tap positions assume a 2400x1080 landscape screen (the pixel_6 profile).
set -x
APK="$1"
OUT="$2"
PKG=com.ekarthikp.glassclause
mkdir -p "$OUT"
adb wait-for-device
for i in $(seq 1 120); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ] && break; sleep 2; done
adb shell settings put system screen_off_timeout 1800000
adb shell settings put global hide_error_dialogs 1 || true
adb shell svc power stayon true
# the first-run "Viewing full screen" card would cover the game
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard || true
sleep 25
adb shell input keyevent KEYCODE_HOME
sleep 5
adb install -r -g "$APK" > "$OUT/install.txt" 2>&1
adb logcat -c
# Diagnostic: start the game with one audio feature switched off at a time and see which runs survive.
probe() {
  adb shell am force-stop "$PKG"
  sleep 2
  adb logcat -c
  adb shell am start -W -n "$PKG/com.godot.game.GodotAppLauncher" --esa command_line_params "--,gcprobe=$1" > /dev/null 2>&1
  sleep 32
  P="$(adb shell pidof "$PKG" | tr -d '\r')"
  C="$(adb logcat -d | grep -c 'Fatal signal')"
  G="$(adb logcat -d | grep -m1 -o 'gcprobe [0-9]*')"
  echo "probe $1: pid=${P:-none} fatal=$C seen='$G'" >> "$OUT/probe.txt"
}
for n in 0 64 1 2 4 8 16 32 127; do probe "$n"; done
adb shell am force-stop "$PKG"
sleep 2
adb logcat -c
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 > /dev/null 2>&1
snap() { sleep "$1"; adb exec-out screencap -p > "$OUT/$2.png"; }
snap 50 0_launch
adb shell input tap 2050 498
snap 4 1_title
adb shell wm size > "$OUT/size.txt"
adb shell input tap 1200 516
snap 8 2_dossier
adb shell input tap 1470 1006
snap 40 3_overview
adb shell input tap 2298 525
sleep 1
adb shell input tap 2298 525
snap 10 4_scope
adb shell input swipe 900 500 1100 560 1500
snap 6 5_aimed
adb shell input tap 2241 915
snap 5 6_fired
adb logcat -d -v time > "$OUT/logcat_full.txt"
grep -iE "godot|FATAL|AndroidRuntime|SCRIPT ERROR|ERROR:" "$OUT/logcat_full.txt" | awk '!seen[substr($0, 20)]++' | head -n 250 > "$OUT/logcat.txt"
rm -f "$OUT/logcat_full.txt"
adb shell pidof "$PKG" > "$OUT/pid.txt" || true
echo done > "$OUT/DONE"
