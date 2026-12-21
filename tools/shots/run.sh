#!/usr/bin/env bash
# Takes the screenshots on a booted emulator. Usage: bash tools/shots/run.sh <app.apk> <test.apk> <seed dir> <out dir>
set -u
APP=$1; TEST=$2; SEED=$3; OUT=$4
PKG=com.karthik.unicorn
mkdir -p "$OUT"
rm -f "$OUT/emulator-died"
adb wait-for-device
for _ in $(seq 1 120); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && break; sleep 2; done
adb root >/dev/null 2>&1; sleep 4; adb wait-for-device
adb install -r -t -g "$APP" && adb install -r -t -g "$TEST"
adb shell appops set --uid $PKG MANAGE_EXTERNAL_STORAGE allow
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS
adb shell appops set $PKG GET_USAGE_STATS allow
# Nothing here needs a network, and Google's Messages app would fetch hundreds of emoji in the middle of the pictures.
adb shell cmd connectivity airplane-mode enable
adb shell pm disable-user --user 0 com.google.android.apps.messaging
[ "${KEYS:-soft}" = hard ] && adb shell settings put secure show_ime_with_hard_keyboard 0
for d in "$SEED"/*/; do adb push "$d" /sdcard/ >/dev/null; done
adb shell content call --method scan_volume --uri content://media --arg external_primary >/dev/null
adb shell settings put system screen_off_timeout 2147483647
adb shell settings put secure immersive_mode_confirmations confirmed
# a slow emulator's own launcher must not put "isn't responding" over the pictures
adb shell settings put global hide_error_dialogs 1
adb shell am force-stop com.google.android.apps.nexuslauncher
adb shell cmd uimode night yes
# a tidy status bar: full battery, full signal, 9:30
adb shell settings put global sysui_demo_allowed 1
D="adb shell am broadcast -a com.android.systemui.demo -e command"
$D enter >/dev/null; $D clock -e hhmm 0930 >/dev/null; $D battery -e level 100 -e plugged false >/dev/null
$D network -e airplane hide >/dev/null; $D network -e wifi show -e level 4 -e fully true >/dev/null; $D network -e mobile show -e datatype 5g -e level 4 -e fully true >/dev/null; $D notifications -e visible false >/dev/null
adb logcat -c
# What the phone said until its last second, and how much memory the computer had left: the only clues when an emulator dies.
adb logcat -v time > "$OUT/live-log.txt" 2>/dev/null &
LIVE=$!
( while true; do echo "$(date -u +%H:%M:%S) $(free -m | awk '/Mem:/{print "used " $3 " free " $7}') emulator $(ps -o rss= -C qemu-system-x86_64 -C qemu-system-x86_64-headless | sort -n | tail -1)"; sleep 5; done ) > "$OUT/host-memory.txt" 2>/dev/null &
WATCH=$!
for TRY in 1 2; do
  timeout 1500 adb shell am instrument -w -e class com.karthik.unicorn.ShotsTour $PKG.test/androidx.test.runner.AndroidJUnitRunner | tee "$OUT/instrument.txt"
  [ "$(timeout 40 adb shell ls /sdcard/Android/data/$PKG/files/shots 2>/dev/null | grep -c png)" -gt 40 ] && break
done
# If the emulator died, do not wait for it for ever: the workflow tries once more on a new one.
ALIVE=yes; timeout 40 adb shell true >/dev/null 2>&1 || ALIVE=no
kill $LIVE $WATCH 2>/dev/null
if [ $ALIVE = no ]; then
  echo "died" > "$OUT/emulator-died"
  { date -u; free -m; ps aux --sort=-rss | head -8 | cut -c1-200; sudo dmesg -T | tail -n 40; ls -la /tmp/android-runner; } > "$OUT/host-at-death.txt" 2>&1
  tail -n 400 "$OUT/live-log.txt" > "$OUT/last-words.txt"; rm -f "$OUT/live-log.txt"
  mv "$OUT/last-words.txt" "$OUT/last-words-$(date +%s).txt"; mv "$OUT/host-at-death.txt" "$OUT/host-at-death-$(date +%s).txt"; mv "$OUT/host-memory.txt" "$OUT/host-memory-$(date +%s).txt"
  exit 1
fi
rm -f "$OUT/live-log.txt"
timeout 120 adb pull /sdcard/Android/data/$PKG/files/shots/. "$OUT/" 2>&1 | tail -n 2
timeout 60 adb logcat -d -v time Shots:V AndroidRuntime:E "*:F" | tail -n 600 > "$OUT/logcat.txt"
ls "$OUT" | wc -l
