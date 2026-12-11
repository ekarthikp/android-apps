#!/usr/bin/env bash
# Takes screenshots of every main screen on a running emulator. Used by .github/workflows/screens.yml.
# usage: tools/shots.sh APK OUT_DIR
set -x
APK="$1"
OUT="$2"
PKG=com.ekarthikp.taipeitalk
mkdir -p "$OUT"
adb wait-for-device
for i in $(seq 1 120); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ] && break; sleep 2; done
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard || true
adb install -r -g "$APK" > "$OUT/install.txt" 2>&1
adb logcat -c
adb shell am start -W -n "$PKG/.MainActivity" > /dev/null
sleep 10
SHOTS="onboarding learn practice phrases me intro picture meaning build speak tones respond wrong summary roleplay roleplays tonelab zen zenapps unit culture hokkien sounds showcard settings coach block"
for s in $SHOTS; do
  adb shell am start -W -n "$PKG/.MainActivity" --es shot "$s" > /dev/null
  sleep 4
  adb exec-out screencap -p > "$OUT/$s.png"
  if [ "$s" = "block" ]; then adb shell input keyevent KEYCODE_BACK; sleep 1; fi
done
adb logcat -d -v time > "$OUT/logcat.txt"
grep -E "FATAL EXCEPTION|AndroidRuntime" -A 30 "$OUT/logcat.txt" > "$OUT/crashes.txt" || true
adb shell pidof "$PKG" > "$OUT/pid.txt" || true
echo done > "$OUT/DONE"
