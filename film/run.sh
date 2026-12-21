#!/usr/bin/env bash
# The film shoot on a booted emulator. Usage: bash film/run.sh <app.apk> <test.apk> <out dir>
set -u
APP=$1; TEST=$2; OUT=$3
PKG=com.karthik.unicorn
mkdir -p "$OUT"; rm -f "$OUT/emulator-died"
adb wait-for-device
for _ in $(seq 1 120); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && break; sleep 2; done
adb root >/dev/null 2>&1; sleep 4; adb wait-for-device
adb shell wm size; adb shell wm density
adb install -r -t -g "$APP" && adb install -r -t -g "$TEST"
adb shell appops set --uid $PKG MANAGE_EXTERNAL_STORAGE allow
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS
adb shell appops set $PKG GET_USAGE_STATS allow
adb shell cmd connectivity airplane-mode enable
adb shell pm disable-user --user 0 com.google.android.apps.messaging
adb shell settings put secure show_ime_with_hard_keyboard 0
for k in $(adb shell ime list -s -a | tr -d '\r'); do adb shell pm disable-user --user 0 "${k%%/*}"; done
for s in window_animation_scale transition_animation_scale; do adb shell settings put global $s 0; done
adb shell settings put global animator_duration_scale 1
D0=/data/media/0
top() { case "$1" in *"Row 47.jpg"|*"Cat, asleep.jpg"|*"Good morning (37).jpg"|*/Fireworks.mp4) return 0;; esac; return 1; }
dress() { # path size when: the size is only claimed, the space behind it is a hole
  adb shell "truncate -s $2 \"$D0/$1\"; touch -t $3 \"$D0/$1\"" < /dev/null
}
adb shell mkdir -p /sdcard/DCIM/Camera /sdcard/Download
while IFS=$'\t' read -r rel size when; do top "$rel" && continue; adb push "film/seed/$rel" "/sdcard/$rel" >/dev/null < /dev/null; dress "$rel" "$size" "$when"; done < film/files.tsv
adb shell content call --method scan_volume --uri content://media --arg external_primary >/dev/null
for want in "Row 47.jpg" "Cat, asleep.jpg" "Good morning (37).jpg" "/Fireworks.mp4"; do
  grep -F "$want" film/files.tsv | head -1 | while IFS=$'\t' read -r rel size when; do
    adb push "film/seed/$rel" "/sdcard/$rel" >/dev/null < /dev/null; dress "$rel" "$size" "$when"; sleep 2
    adb shell "content call --method scan_file --uri content://media --arg \"/storage/emulated/0/$rel\"" >/dev/null < /dev/null; sleep 2
  done
done
adb shell "echo 3 > /proc/sys/vm/drop_caches"
adb shell "ls -la /sdcard/Download" >> "$OUT/files.txt"
adb shell "ls -la $D0/DCIM/Camera $D0/Download" >> "$OUT/files.txt"
adb shell "content query --uri content://media/external/files --projection _data:_size:date_modified:date_added:media_type --where \"_size>0\"" | head -80 > "$OUT/index.txt"
adb shell settings put system screen_off_timeout 2147483647
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell settings put global hide_error_dialogs 1
adb shell am force-stop com.google.android.apps.nexuslauncher
adb shell cmd uimode night yes
adb shell settings put global sysui_demo_allowed 1
D="adb shell am broadcast -a com.android.systemui.demo -e command"
$D enter >/dev/null; $D clock -e hhmm 0930 >/dev/null; $D battery -e level 100 -e plugged false >/dev/null
$D network -e airplane hide >/dev/null; $D network -e wifi hide >/dev/null; $D network -e mobile hide >/dev/null; $D notifications -e visible false >/dev/null
adb logcat -c
for TRY in 1 2; do
  timeout 1700 adb shell am instrument -w -e class com.karthik.unicorn.FilmTour $PKG.test/androidx.test.runner.AndroidJUnitRunner | tee "$OUT/instrument.txt"
  [ "$(timeout 40 adb shell ls /sdcard/Android/data/$PKG/files/film 2>/dev/null | grep -c png)" -gt 120 ] && break
done
timeout 40 adb shell true >/dev/null 2>&1 || { echo died > "$OUT/emulator-died"; exit 1; }
timeout 600 adb pull /sdcard/Android/data/$PKG/files/film/. "$OUT/" 2>&1 | tail -n 2
timeout 60 adb logcat -d -v time Film:V AndroidRuntime:E "*:F" | tail -n 900 > "$OUT/logcat.txt"
ls "$OUT" | wc -l
