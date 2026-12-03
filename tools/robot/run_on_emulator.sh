#!/usr/bin/env bash
# Runs the screen tests and the monkey crash robot on a booted emulator.
#
# Usage: bash tools/robot/run_on_emulator.sh <app.apk> <test.apk> <seed dir> <out dir>
#
# <seed dir> is the folder make_seed.py wrote to (it holds RobotSeed/).
# Writes <out>/screen.status and <out>/robot.status (ok or failed), <out>/screen/instrument.txt,
# <out>/robot/summary.txt and <out>/robot/seed-N/ (monkey output, crash logcat, ANR traces,
# the app's own crash files). Never stops on a single failure. Exit 0 only when both are ok.
set -u

APP_APK="${1:-}"
TEST_APK="${2:-}"
SEED_DIR="${3:-}"
OUT="${4:-robot-out}"

PKG=com.karthik.unicorn
TEST_PKG=com.karthik.unicorn.test
RUNNER=androidx.test.runner.AndroidJUnitRunner
SEEDS="1 2 3"
EVENTS=8000

mkdir -p "$OUT/screen" "$OUT/robot"
echo failed > "$OUT/screen.status"
echo failed > "$OUT/robot.status"
: > "$OUT/robot/summary.txt"
LOG="$OUT/run.log"
: > "$LOG"

log() { echo "[robot $(date +%H:%M:%S)] $*" | tee -a "$LOG"; }

if [ -z "$APP_APK" ] || [ -z "$TEST_APK" ] || [ -z "$SEED_DIR" ]; then
  log "usage: run_on_emulator.sh <app.apk> <test.apk> <seed dir> <out dir>"
  exit 1
fi

sh_q() { adb shell "$@" 2>&1 | tr -d '\r'; }

# ---------------------------------------------------------------- device setup
log "waiting for the device"
timeout 300 adb wait-for-device || log "wait-for-device timed out"
for _ in $(seq 1 150); do
  [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break
  sleep 2
done
log "sys.boot_completed=$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')"
for _ in $(seq 1 60); do adb shell pm path android >/dev/null 2>&1 && break; sleep 2; done

# Root lets us read /data/anr (google_apis images allow it). Optional.
if adb root >>"$LOG" 2>&1; then
  sleep 3
  timeout 120 adb wait-for-device || true
  for _ in $(seq 1 30); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break; sleep 2; done
fi
ROOT=no
[ "$(adb shell id -u 2>/dev/null | tr -d '\r')" = "0" ] && ROOT=yes
log "adb root: $ROOT"

adb shell settings put global window_animation_scale 0 >>"$LOG" 2>&1
adb shell settings put global transition_animation_scale 0 >>"$LOG" 2>&1
adb shell settings put global animator_duration_scale 0 >>"$LOG" 2>&1
adb shell settings put system screen_off_timeout 2147483647 >>"$LOG" 2>&1
adb shell settings put secure immersive_mode_confirmations confirmed >>"$LOG" 2>&1
adb shell svc power stayon true >>"$LOG" 2>&1
adb shell input keyevent KEYCODE_WAKEUP >>"$LOG" 2>&1
adb shell wm dismiss-keyguard >>"$LOG" 2>&1

# ---------------------------------------------------------------- install
APP_OK=no
TEST_OK=no
log "installing $APP_APK"
if [ -f "$APP_APK" ] && adb install -r -t -g "$APP_APK" >>"$LOG" 2>&1; then APP_OK=yes; fi
log "installing $TEST_APK"
if [ -f "$TEST_APK" ] && adb install -r -t -g "$TEST_APK" >>"$LOG" 2>&1; then TEST_OK=yes; fi
log "app installed: $APP_OK, test apk installed: $TEST_OK"

grant() {
  # MANAGE_EXTERNAL_STORAGE is a per-uid app op on API 30+; --uid takes the package name.
  adb shell appops set --uid "$PKG" MANAGE_EXTERNAL_STORAGE allow >>"$LOG" 2>&1 \
    || adb shell appops set "$PKG" MANAGE_EXTERNAL_STORAGE allow >>"$LOG" 2>&1
  adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >>"$LOG" 2>&1
  log "appops: $(sh_q appops get --uid "$PKG" MANAGE_EXTERNAL_STORAGE | head -n 1)"
}
[ "$APP_OK" = yes ] && grant

# ---------------------------------------------------------------- seed files
if [ -d "$SEED_DIR/RobotSeed" ]; then
  log "pushing seed files"
  adb shell rm -rf /sdcard/RobotSeed >>"$LOG" 2>&1
  adb shell mkdir -p /sdcard/Download >>"$LOG" 2>&1
  adb push "$SEED_DIR/RobotSeed" /sdcard/ 2>&1 | tail -n 3 | tee -a "$LOG"
  for f in office/document.docx office/sheet.xlsx office/slides.pptx pdf/one-page.pdf pdf/corrupt.pdf \
           archives/zip-slip.zip archives/duplicate-names.zip archives/truncated-corrupt.zip \
           apps/fake.apk apps/fake.xapk images/gradient.png images/corrupt.jpg text/notes.md \
           media/random-bytes.mp4 media/random-bytes.srt media/tone.wav; do
    adb shell cp "/sdcard/RobotSeed/$f" /sdcard/Download/ >>"$LOG" 2>&1
  done
  adb shell content call --method scan_volume --uri content://media --arg external_primary >>"$LOG" 2>&1
  log "on device: $(sh_q 'find /sdcard/RobotSeed -type f | wc -l') seed files"
else
  log "no seed folder at $SEED_DIR/RobotSeed; running without seed files"
fi

# ---------------------------------------------------------------- screen tests
if [ "$APP_OK" = yes ] && [ "$TEST_OK" = yes ]; then
  log "screen tests: am instrument"
  adb logcat -b all -c >/dev/null 2>&1
  timeout 1200 adb shell am instrument -w -r "$TEST_PKG/$RUNNER" 2>&1 | tr -d '\r' > "$OUT/screen/instrument.txt"
  RC=${PIPESTATUS[0]}
  adb logcat -d -b crash > "$OUT/screen/logcat-crash-buffer.txt" 2>&1
  S="$OUT/screen/instrument.txt"
  if [ "$RC" -eq 124 ]; then
    echo "TIMEOUT: am instrument did not finish in 1200 s" >> "$S"
    log "screen tests: timed out"
  elif grep -q "FAILURES!!!" "$S" || grep -qE "^INSTRUMENTATION_CODE: 0$" "$S" \
       || grep -qE "INSTRUMENTATION_FAILED|Process crashed|INSTRUMENTATION_ABORTED|shortMsg=" "$S"; then
    log "screen tests: failures"
  elif grep -qE "^OK \(" "$S"; then
    echo ok > "$OUT/screen.status"
    log "screen tests: $(grep -E '^OK \(' "$S" | tail -n 1)"
  else
    log "screen tests: no OK line in the output"
  fi
else
  echo "not run: app installed=$APP_OK, test apk installed=$TEST_OK" > "$OUT/screen/instrument.txt"
  log "screen tests: not run"
fi
adb shell am force-stop "$PKG" >>"$LOG" 2>&1

# ---------------------------------------------------------------- monkey robot
app_crash_files() {
  # The app's own reports: filesDir/crashes/*.txt (CrashLog.kt). Debug build, so run-as works.
  local names
  names=$(adb shell run-as "$PKG" ls files/crashes 2>/dev/null | tr -d '\r' | grep '\.txt$')
  for n in $names; do
    echo "==== $n"
    adb shell run-as "$PKG" cat "files/crashes/$n" 2>&1 | tr -d '\r'
    echo
  done
}

ROBOT_OK=yes
if [ "$APP_OK" != yes ]; then
  ROBOT_OK=no
  echo "robot not run: the app did not install" >> "$OUT/robot/summary.txt"
  log "robot: not run"
else
  for SEED in $SEEDS; do
    D="$OUT/robot/seed-$SEED"
    mkdir -p "$D"
    log "robot seed $SEED: preparing"
    adb shell am force-stop "$PKG" >>"$LOG" 2>&1
    adb shell run-as "$PKG" rm -rf files/crashes >>"$LOG" 2>&1
    [ "$ROOT" = yes ] && adb shell 'rm -rf /data/anr/*' >>"$LOG" 2>&1
    grant
    adb logcat -b all -c >/dev/null 2>&1
    adb shell am start -W -n "$PKG/.MainActivity" >>"$LOG" 2>&1
    sleep 3

    log "robot seed $SEED: monkey, $EVENTS events"
    # Percentages add up to 100, so every kind not listed (system keys, app switch, rotation,
    # flip, permission, any-event) gets 0. -p keeps monkey inside the app.
    timeout 1200 adb shell monkey -p "$PKG" -s "$SEED" --throttle 25 \
      --pct-touch 40 --pct-motion 30 --pct-trackball 4 --pct-nav 12 --pct-majornav 10 --pct-pinchzoom 4 \
      --pct-syskeys 0 --pct-appswitch 0 \
      --ignore-security-exceptions --kill-process-after-error --monitor-native-crashes \
      -v -v "$EVENTS" 2>&1 | tr -d '\r' > "$D/monkey.txt"
    MRC=${PIPESTATUS[0]}
    [ "$MRC" -eq 124 ] && echo "TIMEOUT: monkey did not finish in 1200 s" >> "$D/monkey.txt"

    adb logcat -d -b crash 2>&1 | tr -d '\r' > "$D/logcat-crash-buffer.txt"
    adb logcat -d 2>&1 | tr -d '\r' | grep -E "FATAL EXCEPTION|ANR in $PKG|AndroidRuntime" > "$D/logcat-crash-lines.txt"
    if [ "$ROOT" = yes ] || adb shell ls /data/anr >/dev/null 2>&1; then
      adb pull /data/anr "$D/" >>"$LOG" 2>&1 || true
    fi
    app_crash_files > "$D/app-crash-files.txt"

    CRASHES=$(grep -c "// CRASH: $PKG" "$D/monkey.txt")
    ANRS=$(grep -c "// NOT RESPONDING: $PKG" "$D/monkey.txt")
    LOG_ANRS=$(grep -c "ANR in $PKG" "$D/logcat-crash-lines.txt")
    [ "$LOG_ANRS" -gt "$ANRS" ] && ANRS=$LOG_ANRS
    BUF=$(grep -cE "Process: $PKG([, ]|$)|>>> $PKG <<<" "$D/logcat-crash-buffer.txt")
    FILES=$(grep -c "^==== " "$D/app-crash-files.txt")
    INJECTED=$(grep -oE "Events injected: [0-9]+" "$D/monkey.txt" | tail -n 1 | grep -oE "[0-9]+$")
    INJECTED=${INJECTED:-0}
    VERDICT=ok
    if [ "$CRASHES" -gt 0 ] || [ "$ANRS" -gt 0 ] || [ "$BUF" -gt 0 ] || [ "$FILES" -gt 0 ]; then
      VERDICT=failed
    elif ! grep -q "// Monkey finished" "$D/monkey.txt"; then
      VERDICT="failed (monkey stopped early)"
    fi
    LINE="seed $SEED: $VERDICT - crashes $CRASHES, ANRs $ANRS, crash-buffer entries $BUF, app crash files $FILES, events $INJECTED/$EVENTS"
    echo "$LINE" >> "$OUT/robot/summary.txt"
    log "robot $LINE"
    case "$VERDICT" in ok) ;; *) ROBOT_OK=no ;; esac
  done
fi
adb shell am force-stop "$PKG" >>"$LOG" 2>&1

[ "$ROBOT_OK" = yes ] && echo ok > "$OUT/robot.status"
log "screen: $(cat "$OUT/screen.status"), robot: $(cat "$OUT/robot.status")"
[ "$(cat "$OUT/screen.status")" = ok ] && [ "$(cat "$OUT/robot.status")" = ok ]
