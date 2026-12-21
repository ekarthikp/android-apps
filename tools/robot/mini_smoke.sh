#!/usr/bin/env bash
# The shrunk build on the emulator: opens one file of every kind through its real screens, then lets the robot loose.
# Shrinking can break code only when it runs, so this is the check that counts for the store build.
# Usage: bash tools/robot/mini_smoke.sh <mini.apk> <seed dir> <out dir>       writes <out>/mini.status and <out>/mini/
set -u
APK=$1; SEED=$2; OUT=$3; PKG=com.karthik.unicorn
mkdir -p "$OUT/mini"; echo failed > "$OUT/mini.status"
S="$OUT/mini/summary.txt"; : > "$S"
adb uninstall $PKG.test >/dev/null 2>&1
adb install -r -g "$APK" >> "$S" 2>&1 || { echo "could not install" >> "$S"; exit 1; }
adb shell appops set --uid $PKG MANAGE_EXTERNAL_STORAGE allow
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS
adb logcat -b all -c
crashes() { adb logcat -d -b crash 2>/dev/null | grep -cE "Process: $PKG|>>> $PKG <<<"; }
open() { # file mime activity
  local before; before=$(crashes)
  adb shell am start -W -a android.intent.action.VIEW -d "file://$1" -t "$2" -n "$PKG/.$3" >/dev/null 2>&1
  sleep 4
  local after; after=$(crashes)
  if [ "$after" -gt "$before" ]; then echo "CRASH opening $1 in $3" >> "$S"; else echo "ok    $3 $(basename "$1")" >> "$S"; fi
  adb shell input keyevent BACK; sleep 1
}
D=/sdcard/Download
adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 6
open $D/one-page.pdf application/pdf OpenActivity
open $D/gradient.png image/png OpenActivity
open $D/document.docx application/vnd.openxmlformats-officedocument.wordprocessingml.document OpenActivity
open $D/sheet.xlsx application/vnd.openxmlformats-officedocument.spreadsheetml.sheet OpenActivity
open $D/slides.pptx application/vnd.openxmlformats-officedocument.presentationml.presentation OpenActivity
open $D/tone.wav audio/wav OpenActivity
open /sdcard/RobotSeed/office/book.epub application/epub+zip OpenActivity
open /sdcard/RobotSeed/office/letter.rtf application/rtf OpenActivity
open /sdcard/RobotSeed/office/corrupt.epub application/epub+zip OpenActivity
open $D/notes.md text/markdown TextEditActivity
for a in $(adb shell ls /sdcard/RobotSeed/archives | tr -d '\r'); do open "/sdcard/RobotSeed/archives/$a" application/zip OpenActivity; done
adb shell am start -W -n $PKG/.PadActivity >/dev/null; sleep 4
for SEEDN in 11 12; do
  adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 2
  timeout 700 adb shell monkey -p $PKG -s $SEEDN --throttle 60 --pct-touch 40 --pct-motion 30 --pct-trackball 4 --pct-nav 12 --pct-majornav 10 --pct-pinchzoom 4 --pct-syskeys 0 --pct-appswitch 0 \
    --ignore-security-exceptions --kill-process-after-error -v 5000 2>&1 | tail -n 5 | grep -E "Events injected|CRASH|finished" >> "$S"
done
N=$(crashes)
adb logcat -d -b crash | tail -n 400 > "$OUT/mini/crash-buffer.txt"
echo "crashes: $N" >> "$S"
[ "$N" -eq 0 ] && ! grep -q "^CRASH" "$S" && echo ok > "$OUT/mini.status"
cat "$S"
