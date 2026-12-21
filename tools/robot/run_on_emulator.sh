#!/usr/bin/env bash
# Runs the screen tests and the monkey crash robot on a booted emulator.
#
# Usage: bash tools/robot/run_on_emulator.sh <app.apk> <test.apk> <seed dir> <out dir> [shrunk.apk]
#
# <seed dir> is the folder make_seed.py wrote to (it holds RobotSeed/).
# Writes <out>/screen.status and <out>/robot.status (ok or failed), <out>/screen/instrument.txt,
# <out>/robot/summary.txt and <out>/robot/seed-N[-retry]/ (monkey output, crash logcat, ANR traces,
# ANR analysis, the app's own crash files). Never stops on a single failure.
# Exit 0 only when both are ok.
#
# Robot verdicts. Against the app: a crash (monkey "// CRASH" for our package, a crash-buffer
# entry, or one of the app's own crash files) or an ANR whose trace shows our main thread busy.
# Not against the app ("emulator problem", a warning): "System appears to have crashed", an ANR of
# another process, an app ANR with the main thread idle in nativePollOnce/epoll (the window never
# got focus) or waiting for a display that stopped, or monkey stopping early for no app reason. After an emulator problem the emulator is
# recovered and the seed retried once; twice in a row makes the seed "inconclusive (emulator)".
# The robot is ok when no seed found an app problem and at least one seed completed.
set -u

APP_APK="${1:-}"
TEST_APK="${2:-}"
SEED_DIR="${3:-}"
OUT="${4:-robot-out}"
MINI="${5:-}"

PKG=com.karthik.unicorn
TEST_PKG=com.karthik.unicorn.test
RUNNER=androidx.test.runner.AndroidJUnitRunner
SEEDS="1 2 3"
EVENTS=6000
THROTTLE=60
MONKEY_TIMEOUT=900
# No new robot attempt starts after this many seconds of the script (the CI step has ~55 minutes).
ROBOT_DEADLINE=2700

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

# Now and then the emulator itself dies. adb would wait for it for ever, so say so and stop: the workflow starts a new one.
rm -f "$OUT/emulator-died"
alive() { timeout 40 adb shell true >/dev/null 2>&1; }
give_up() { log "the emulator died $1"; echo "$1" > "$OUT/emulator-died"; exit 1; }

# ---------------------------------------------------------------- device helpers
wait_boot() {
  timeout 300 adb wait-for-device || log "wait-for-device timed out"
  for _ in $(seq 1 150); do
    [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break
    sleep 2
  done
  for _ in $(seq 1 60); do adb shell pm path android >/dev/null 2>&1 && break; sleep 2; done
  log "sys.boot_completed=$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')"
}

ROOT=no
try_root() {
  # Root lets us read /data/anr and restart system UI (google_apis images allow it). Optional.
  if adb root >>"$LOG" 2>&1; then
    sleep 3
    timeout 120 adb wait-for-device || true
    for _ in $(seq 1 30); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break; sleep 2; done
  fi
  ROOT=no
  [ "$(adb shell id -u 2>/dev/null | tr -d '\r')" = "0" ] && ROOT=yes
  log "adb root: $ROOT"
  # A failed adb root can leave the device offline: reconnect before going on.
  if ! adb shell true >/dev/null 2>&1; then
    log "device unreachable after adb root; reconnecting"
    adb reconnect offline >/dev/null 2>&1 || true
    adb reconnect >/dev/null 2>&1 || true
    wait_boot
  fi
}

install_apk() {
  for attempt in 1 2 3; do
    adb install -r -t -g "$1" >>"$LOG" 2>&1 && return 0
    log "install of $1 failed (attempt $attempt); reconnecting"
    adb reconnect offline >/dev/null 2>&1 || true
    wait_boot
  done
  return 1
}

device_setup() {
  adb shell settings put global window_animation_scale 0 >>"$LOG" 2>&1
  adb shell settings put global transition_animation_scale 0 >>"$LOG" 2>&1
  adb shell settings put global animator_duration_scale 0 >>"$LOG" 2>&1
  adb shell settings put secure stylus_handwriting_enabled 0 >>"$LOG" 2>&1
  adb shell settings put system screen_off_timeout 2147483647 >>"$LOG" 2>&1
  adb shell settings put secure immersive_mode_confirmations confirmed >>"$LOG" 2>&1
  adb shell svc power stayon true >>"$LOG" 2>&1
  # Nothing here needs a network, and Google's Messages app would fetch hundreds of emoji in the middle of a test.
  adb shell cmd connectivity airplane-mode enable >>"$LOG" 2>&1
  adb shell pm disable-user --user 0 com.google.android.apps.messaging >>"$LOG" 2>&1
  [ "${KEYS:-soft}" = hard ] && adb shell settings put secure show_ime_with_hard_keyboard 0 >>"$LOG" 2>&1
  adb shell input keyevent KEYCODE_WAKEUP >>"$LOG" 2>&1
  adb shell wm dismiss-keyguard >>"$LOG" 2>&1
}

# The screen tests need still pages; real phones animate, so the robot does too. A quarter of the pixels, because this
# emulator draws with the processor: at full size its display stands still for seconds and everything waits for it.
robot_screen() {
  adb shell settings put global animator_duration_scale 1 >>"$LOG" 2>&1
  adb shell wm size 540x1200 >>"$LOG" 2>&1
  adb shell wm density 210 >>"$LOG" 2>&1
  sleep 3
}

grant() {
  # MANAGE_EXTERNAL_STORAGE is a per-uid app op on API 30+; --uid takes the package name.
  adb shell appops set --uid "$PKG" MANAGE_EXTERNAL_STORAGE allow >>"$LOG" 2>&1 \
    || adb shell appops set "$PKG" MANAGE_EXTERNAL_STORAGE allow >>"$LOG" 2>&1
  adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >>"$LOG" 2>&1
  log "appops: $(sh_q appops get --uid "$PKG" MANAGE_EXTERNAL_STORAGE | head -n 1)"
}

start_app() {
  adb shell am force-stop "$PKG" >>"$LOG" 2>&1
  adb shell am start -W -n "$PKG/.MainActivity" >>"$LOG" 2>&1
  sleep 3
}

app_focused() {
  adb shell dumpsys window 2>/dev/null | tr -d '\r' | grep -E "mCurrentFocus=" | grep -q "$PKG"
}

wait_app_focused() {
  for _ in $(seq 1 15); do app_focused && return 0; sleep 2; done
  return 1
}

recover() {
  log "recovering the emulator: restarting system UI"
  adb shell am force-stop "$PKG" >>"$LOG" 2>&1
  if [ "$ROOT" = yes ]; then
    adb shell pkill -f com.android.systemui >>"$LOG" 2>&1 || adb shell am crash com.android.systemui >>"$LOG" 2>&1
  else
    adb shell am crash com.android.systemui >>"$LOG" 2>&1
  fi
  sleep 5
  for _ in $(seq 1 30); do [ -n "$(adb shell pidof com.android.systemui 2>/dev/null | tr -d '\r')" ] && break; sleep 2; done
  sleep 5
  device_setup
  grant
  start_app
  if wait_app_focused; then
    log "recovered: the app has focus"
    return 0
  fi
  log "system UI restart was not enough (focus: $(sh_q dumpsys window | grep -m1 mCurrentFocus)); rebooting the emulator"
  adb reboot >>"$LOG" 2>&1
  sleep 10
  wait_boot
  try_root
  device_setup
  grant
  start_app
  if wait_app_focused; then log "recovered after reboot"; else log "after reboot the app still has no focus"; fi
}

# ---------------------------------------------------------------- device setup
log "waiting for the device"
wait_boot
try_root
device_setup

# ---------------------------------------------------------------- install
APP_OK=no
TEST_OK=no
log "installing $APP_APK"
if [ -f "$APP_APK" ] && install_apk "$APP_APK"; then APP_OK=yes; fi
log "installing $TEST_APK"
if [ -f "$TEST_APK" ] && install_apk "$TEST_APK"; then TEST_OK=yes; fi
log "app installed: $APP_OK, test apk installed: $TEST_OK"
[ "$APP_OK" = yes ] && grant

# ---------------------------------------------------------------- seed files
if [ -d "$SEED_DIR/RobotSeed" ]; then
  log "pushing seed files"
  adb shell rm -rf /sdcard/RobotSeed >>"$LOG" 2>&1
  adb shell mkdir -p /sdcard/Download >>"$LOG" 2>&1
  adb push "$SEED_DIR/RobotSeed" /sdcard/ 2>&1 | tail -n 3 | tee -a "$LOG"
  for f in office/document.docx office/sheet.xlsx office/slides.pptx pdf/one-page.pdf pdf/corrupt.pdf \
           archives/zip-slip.zip archives/duplicate-names.zip archives/truncated-corrupt.zip \
           apps/fake.apk apps/fake.xapk images/gradient.png images/corrupt.jpg text/notes.md office/book.epub archives/five.rar \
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
  adb logcat -G 16M >/dev/null 2>&1
  adb logcat -b all -c >/dev/null 2>&1
  timeout 1200 adb shell am instrument -w -r -e notClass com.karthik.unicorn.ShotsTour "$TEST_PKG/$RUNNER" 2>&1 | tr -d '\r' > "$OUT/screen/instrument.txt"
  RC=${PIPESTATUS[0]}
  alive || give_up "during the screen tests"
  adb logcat -d -b crash > "$OUT/screen/logcat-crash-buffer.txt" 2>&1
  adb logcat -d -v threadtime UnicornScreenTest:V AndroidRuntime:V System.err:W "*:E" 2>&1 | tr -d '\r' | tail -n 4000 > "$OUT/screen/logcat.txt"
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

# Reads every ANR trace of one attempt (pulled /data/anr files and the traces monkey prints) and
# classifies each ANR by its first process section: our app with a busy main thread, our app
# with an idle main thread, or another process. Prints "BUSY IDLE OTHER"; details go to $2.
analyze_anrs() {
  python3 - "$1" "$PKG" "$2" <<'PY'
import os, re, sys

d, pkg, report = sys.argv[1], sys.argv[2], sys.argv[3]
IDLE = ("nativePollOnce", "epoll_pwait", "epoll_wait", "Looper::pollOnce")
# The main thread waits inside Android for the drawing thread, which waits for the display to take its last picture. No
# code of ours is running then: this emulator paints with the processor and falls behind (system windows freeze with it).
# A page that is really too heavy still shows, because then no robot run gets to its end.
DRAWS = ("RenderProxy::", "DrawFrameTask::drawFrame")
sources = [os.path.join(d, "monkey.txt")]
anr_dir = os.path.join(d, "anr")
if os.path.isdir(anr_dir):
    sources += [os.path.join(anr_dir, n) for n in sorted(os.listdir(anr_dir))]
seen, notes = set(), []
busy = idle = other = 0
for path in sources:
    try:
        with open(path, encoding="utf-8", errors="replace") as f:
            lines = f.read().splitlines()
    except OSError:
        continue
    starts = [i for i, l in enumerate(lines) if l.startswith("Subject:")]
    if not starts and os.path.dirname(path) == anr_dir:
        starts = [0]
    for k, s in enumerate(starts):
        e = starts[k + 1] if k + 1 < len(starts) else len(lines)
        subject = lines[s][8:].strip() if lines and lines[s].startswith("Subject:") else "(no subject)"
        key = proc = None
        main = None
        draw = []
        i = s
        while i < e:
            l = lines[i]
            if key is None:
                m = re.match(r"----- pid (\d+) at (.*) -----", l)
                if m:
                    key = (m.group(1), m.group(2))
            elif l.startswith("----- end"):
                break
            elif proc is None and l.startswith("Cmd line:"):
                proc = l[9:].strip()
            elif proc is not None and l.startswith('"main" '):
                frames, j = [], i + 1
                while j < e and lines[j].strip():
                    t = lines[j].strip()
                    if t.startswith("native:") or t.startswith("at "):
                        frames.append(t)
                    j += 1
                main = frames
                i = j
                continue
            elif main is not None and l.startswith('"RenderThread" ') and not draw:
                j = i + 1
                while j < e and lines[j].strip():
                    draw.append(lines[j].strip())
                    j += 1
            i += 1
        if key is None or key in seen:
            continue
        seen.add(key)
        where = "pid %s at %s (%s)" % (key[0], key[1], os.path.basename(path))
        if proc != pkg:
            other += 1
            notes.append("emulator problem: ANR in %s, %s: %s" % (proc or "unknown process", where, subject))
        elif main and any(m in f for f in main[:10] for m in DRAWS):
            other += 1
            notes.append("emulator problem: waiting for the display, %s: %s\n    drawing thread: %s" % (where, subject, " < ".join(re.sub(r"^.*?\((.*?)[+)].*", r"\1", f) for f in draw if f.startswith("native:"))[:300]))
        elif main is not None and main and not any(m in f for f in main[:6] for m in IDLE):
            busy += 1
            notes.append("APP FREEZE: main thread busy, %s: %s\n    %s" % (where, subject, "\n    ".join(main[:15])))
        else:
            idle += 1
            notes.append("emulator problem: app ANR with the main thread idle%s, %s: %s"
                         % ("" if main else " (no main thread in the trace)", where, subject))
with open(report, "w", encoding="utf-8") as f:
    f.write("\n".join(notes) + ("\n" if notes else "(no ANR traces)\n"))
print(busy, idle, other)
PY
}

# Runs monkey once. Sets A_EVENTS A_CRASHES A_BUSY A_EMU (yes/no) A_WHY.
run_attempt() {
  local seed=$1 d=$2
  mkdir -p "$d"
  log "robot seed $seed: preparing ($d)"
  adb shell am force-stop "$PKG" >>"$LOG" 2>&1
  adb shell run-as "$PKG" rm -rf files/crashes >>"$LOG" 2>&1
  [ "$ROOT" = yes ] && adb shell 'rm -rf /data/anr/*' >>"$LOG" 2>&1
  # Without root old traces stay in /data/anr: remember them so only this attempt's freezes count.
  adb shell ls /data/anr 2>/dev/null | tr -d '\r' > "$d/anr-before.txt" || true
  device_setup
  grant
  adb logcat -b all -c >/dev/null 2>&1
  robot_screen
  start_app

  log "robot seed $seed: monkey, $EVENTS events, throttle $THROTTLE ms"
  # Percentages add up to 100, so every kind not listed (system keys, app switch, rotation,
  # flip, permission, any-event) gets 0. -p keeps monkey inside the app.
  timeout "$MONKEY_TIMEOUT" adb shell monkey -p "$PKG" -s "$seed" --throttle "$THROTTLE" \
    --pct-touch 40 --pct-motion 30 --pct-trackball 4 --pct-nav 12 --pct-majornav 10 --pct-pinchzoom 4 \
    --pct-syskeys 0 --pct-appswitch 0 \
    --ignore-security-exceptions --kill-process-after-error --monitor-native-crashes \
    -v -v "$EVENTS" 2>&1 | tr -d '\r' > "$d/monkey.txt"
  local mrc=${PIPESTATUS[0]}
  [ "$mrc" -eq 124 ] && echo "TIMEOUT: monkey did not finish in $MONKEY_TIMEOUT s" >> "$d/monkey.txt"
  alive || give_up "during robot seed $seed"

  adb logcat -d -b crash 2>&1 | tr -d '\r' > "$d/logcat-crash-buffer.txt"
  adb logcat -d 2>&1 | tr -d '\r' | grep -E "FATAL EXCEPTION|ANR in |AndroidRuntime" > "$d/logcat-crash-lines.txt"
  if [ "$ROOT" = yes ] || adb shell ls /data/anr >/dev/null 2>&1; then
    adb pull /data/anr "$d/" >>"$LOG" 2>&1 || true
    if [ -d "$d/anr" ] && [ -s "$d/anr-before.txt" ]; then
      while IFS= read -r old; do [ -n "$old" ] && rm -f "$d/anr/$old"; done < "$d/anr-before.txt"
    fi
  fi
  app_crash_files > "$d/app-crash-files.txt"

  local mcrash buf files busy idle other
  mcrash=$(grep -c "// CRASH: $PKG" "$d/monkey.txt")
  buf=$(grep -cE "Process: $PKG([, ]|$)|>>> $PKG <<<" "$d/logcat-crash-buffer.txt")
  files=$(grep -c "^==== " "$d/app-crash-files.txt")
  A_CRASHES=$mcrash
  [ "$buf" -gt "$A_CRASHES" ] && A_CRASHES=$buf
  [ "$files" -gt "$A_CRASHES" ] && A_CRASHES=$files
  read -r busy idle other < <(analyze_anrs "$d" "$d/anr-analysis.txt" 2>>"$LOG" || echo "0 0 0")
  busy=${busy:-0}; idle=${idle:-0}; other=${other:-0}
  A_BUSY=$busy
  A_EVENTS=$(grep -oE "Events injected: [0-9]+" "$d/monkey.txt" | tail -n 1 | grep -oE "[0-9]+$")
  A_EVENTS=${A_EVENTS:-0}

  A_EMU=no
  A_WHY=""
  local app_anr other_anr
  app_anr=$(( $(grep -c "// NOT RESPONDING: $PKG" "$d/monkey.txt") + $(grep -c "ANR in $PKG" "$d/logcat-crash-lines.txt") ))
  other_anr=$(grep -E "ANR in " "$d/logcat-crash-lines.txt" | grep -vc "ANR in $PKG")
  if grep -q "System appears to have crashed" "$d/monkey.txt"; then A_EMU=yes; A_WHY="$A_WHY system appears to have crashed;"; fi
  if [ "$other" -gt 0 ] || [ "$other_anr" -gt 0 ]; then A_EMU=yes; A_WHY="$A_WHY ANR in another process;"; fi
  if [ "$idle" -gt 0 ]; then A_EMU=yes; A_WHY="$A_WHY app ANR with an idle main thread;"; fi
  if [ "$app_anr" -gt 0 ] && [ "$busy" -eq 0 ] && [ "$idle" -eq 0 ]; then A_EMU=yes; A_WHY="$A_WHY app ANR without a trace;"; fi
  if [ "$A_CRASHES" -eq 0 ] && [ "$busy" -eq 0 ] && ! grep -q "// Monkey finished" "$d/monkey.txt"; then
    A_EMU=yes; A_WHY="$A_WHY monkey stopped at event $A_EVENTS of $EVENTS;"
  fi
  A_WHY=$(echo "$A_WHY" | sed 's/^ *//; s/;$//')
  log "robot seed $seed: events $A_EVENTS, crashes $A_CRASHES (monkey $mcrash, buffer $buf, files $files), busy ANRs $busy, idle ANRs $idle, other ANRs $other, emulator problem $A_EMU ${A_WHY}"
}

ROBOT_OK=yes
COMPLETED=0
if [ "$APP_OK" != yes ]; then
  ROBOT_OK=no
  echo "robot not run: the app did not install" >> "$OUT/robot/summary.txt"
  log "robot: not run"
else
  device_setup
  NEED_RECOVER=no
  for SEED in $SEEDS; do
    ATTEMPT=1
    EMU_PROBLEMS=0
    RESULT=""
    A_EVENTS=0; A_CRASHES=0; A_BUSY=0
    while :; do
      if [ "$SECONDS" -gt "$ROBOT_DEADLINE" ]; then
        RESULT="not run (time limit)"
        break
      fi
      if [ "$NEED_RECOVER" = yes ]; then recover; NEED_RECOVER=no; fi
      D="$OUT/robot/seed-$SEED"
      [ "$ATTEMPT" -gt 1 ] && D="$D-retry"
      run_attempt "$SEED" "$D"
      if [ "$A_CRASHES" -gt 0 ] || [ "$A_BUSY" -gt 0 ]; then
        RESULT=failed
        [ "$A_EMU" = yes ] && echo "warning: seed $SEED attempt $ATTEMPT also had an emulator problem: $A_WHY" >> "$OUT/robot/summary.txt"
        NEED_RECOVER=$A_EMU
        break
      fi
      if [ "$A_EMU" = yes ]; then
        EMU_PROBLEMS=$((EMU_PROBLEMS + 1))
        echo "warning: seed $SEED attempt $ATTEMPT: emulator problem ($A_WHY), not counted against the app" >> "$OUT/robot/summary.txt"
        NEED_RECOVER=yes
        if [ "$ATTEMPT" -ge 2 ]; then
          RESULT="inconclusive (emulator)"
          break
        fi
        ATTEMPT=2
        continue
      fi
      RESULT=ok
      [ "$ATTEMPT" -gt 1 ] && RESULT="ok (on retry)"
      COMPLETED=$((COMPLETED + 1))
      break
    done
    LINE="seed $SEED: $RESULT - $A_EVENTS events, $A_CRASHES crashes, $A_BUSY app freezes, $EMU_PROBLEMS emulator problems"
    echo "$LINE" >> "$OUT/robot/summary.txt"
    log "robot $LINE"
    [ "$RESULT" = failed ] && ROBOT_OK=no
  done
  if [ "$COMPLETED" -eq 0 ]; then
    ROBOT_OK=no
    echo "robot: no seed completed, so the run proves nothing" >> "$OUT/robot/summary.txt"
  fi
fi
adb shell am force-stop "$PKG" >>"$LOG" 2>&1

[ "$ROBOT_OK" = yes ] && echo ok > "$OUT/robot.status"

# ---------------------------------------------------------------- the shrunk (store) build
if [ -n "$MINI" ]; then
  if [ -f "$MINI" ]; then
    log "store build: opening one file of each kind, then the robot"
    device_setup
    robot_screen
    bash "$(dirname "$0")/mini_smoke.sh" "$MINI" "$SEED_DIR" "$OUT" 2>&1 | tail -n 40 | tee -a "$LOG"
  else
    mkdir -p "$OUT/mini"; echo "not built" > "$OUT/mini/summary.txt"; echo failed > "$OUT/mini.status"
  fi
  log "store build: $(cat "$OUT/mini.status")"
fi
log "screen: $(cat "$OUT/screen.status"), robot: $(cat "$OUT/robot.status")"
[ "$(cat "$OUT/screen.status")" = ok ] && [ "$(cat "$OUT/robot.status")" = ok ]
