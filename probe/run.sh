#!/usr/bin/env bash
# Which part of the app makes a slow phone stop answering? Usage: bash probe/run.sh NAME APP TEST OUT ; KEYS=soft|hard GLASS=on|off WHAT=rest|robot
set -u
NAME=$1; APP=$2; TEST=$3; OUT=$4; PKG=com.karthik.unicorn; mkdir -p "$OUT"
adb wait-for-device; for _ in $(seq 1 120); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && break; sleep 2; done
adb root >/dev/null 2>&1; sleep 4; adb wait-for-device
adb install -r -t -g "$APP" >/dev/null && adb install -r -t -g "$TEST" >/dev/null
adb shell appops set --uid $PKG MANAGE_EXTERNAL_STORAGE allow; adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS
adb shell cmd connectivity airplane-mode enable; adb shell pm disable-user --user 0 com.google.android.apps.messaging >/dev/null
adb shell settings put secure stylus_handwriting_enabled 0; adb shell settings put system screen_off_timeout 2147483647; adb shell svc power stayon true
[ "$KEYS" = hard ] && adb shell settings put secure show_ime_with_hard_keyboard 0
adb shell settings put global window_animation_scale 0; adb shell settings put global transition_animation_scale 0; adb shell settings put global animator_duration_scale ${SCALE:-1}
if [ "$WHAT" = rest ]; then
  adb logcat -c
  timeout 600 adb shell am instrument -w -e class com.karthik.unicorn.RestTest $PKG.test/androidx.test.runner.AndroidJUnitRunner > "$OUT/$NAME-instrument.txt" 2>&1
  cat "$OUT/$NAME-instrument.txt"; adb logcat -d -v time | grep -E " Rest |AndroidRuntime|TestRunner" | tail -n 200 > "$OUT/$NAME-log.txt"
  adb pull /sdcard/Android/data/$PKG/files/rest.txt "$OUT/$NAME-rest.txt" || true
  exit 0
fi
adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 6; adb shell am force-stop $PKG; sleep 1
if [ "$GLASS" = off ]; then adb shell "sed -i '/name=\"glass\"/d; s#</map>#<boolean name=\"glass\" value=\"false\" /></map>#' /data/data/$PKG/shared_prefs/look.xml"; fi
adb shell "grep -c glass /data/data/$PKG/shared_prefs/look.xml; grep glass /data/data/$PKG/shared_prefs/look.xml" > "$OUT/$NAME-prefs.txt"
M=${ROBOT:-$PKG}
[ -n "${SIZE:-}" ] && { adb shell wm size "${SIZE%%:*}"; adb shell wm density "${SIZE##*:}"; sleep 3; }
for SEED in ${SEEDS:-1 2 3}; do
  adb shell am force-stop $PKG; adb shell am force-stop $M; adb shell am force-stop com.google.android.apps.nexuslauncher; adb logcat -G 16M; adb logcat -c; adb shell 'rm -rf /data/anr/*'; [ $M = $PKG ] && adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 3
  # how long each frame takes, every second, until the robot is done
  ( while true; do echo "$(date +%T.%1N) $(timeout 5 adb shell dumpsys gfxinfo $M 2>/dev/null | tr -d '\r' | grep -E 'Total frames|50th percentile|99th percentile|50th gpu|99th gpu' | awk -F: '{printf "%s;", $2}')"; sleep 1; done ) > "$OUT/$NAME-seed$SEED-frames.txt" 2>/dev/null & W=$!
  timeout 700 adb shell monkey -p $M -s $SEED --throttle 60 --pct-touch 40 --pct-motion 30 --pct-trackball 4 --pct-nav 12 --pct-majornav 10 --pct-pinchzoom 4 --pct-syskeys 0 --pct-appswitch 0 --ignore-security-exceptions --kill-process-after-error --monitor-native-crashes -v -v 6000 2>&1 | tr -d '\r' > "$OUT/$NAME-seed$SEED-monkey.txt"
  kill $W 2>/dev/null
  echo "$NAME seed $SEED: $(grep -oE 'Events injected: [0-9]+' "$OUT/$NAME-seed$SEED-monkey.txt" | tail -1); $(grep -cE 'NOT RESPONDING' "$OUT/$NAME-seed$SEED-monkey.txt") freezes; $(grep -cE '// CRASH' "$OUT/$NAME-seed$SEED-monkey.txt") crashes; $(grep -E 'ANR in' "$OUT/$NAME-seed$SEED-monkey.txt" | head -1)" | tee -a "$OUT/$NAME-summary.txt"
  adb shell ps -A -o PID,NAME | tr -d "\r" > "$OUT/$NAME-seed$SEED-ps.txt"; adb logcat -d -v time | grep -E "Davey|ANR in|am_anr|Skipped" | cut -c1-120 > "$OUT/$NAME-seed$SEED-log.txt"
  adb pull /data/anr "$OUT/$NAME-seed$SEED-anr" >/dev/null 2>&1
  tail -n 400 "$OUT/$NAME-seed$SEED-monkey.txt" > "$OUT/x" && mv "$OUT/x" "$OUT/$NAME-seed$SEED-monkey.txt"
done
