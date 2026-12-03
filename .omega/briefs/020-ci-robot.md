# Brief 020: ci-robot
Status: accepted
Created: 2026-12-03

## Goal
A tests workflow runs unit tests, screen tests and a monkey crash robot on a CI emulator and publishes results to a test-results branch

## Read
- docs/ARCHITECTURE.md
- docs/stability-plan.md
- app/build.gradle.kts
- .github/workflows/build-apk.yml
- tools/ci_build.sh
- app/src/main/java/com/karthik/unicorn/CrashLog.kt
- app/src/main/java/com/karthik/unicorn/DocParsers.kt
- app/src/main/AndroidManifest.xml

## Done when
- run: python3 -c "import yaml,sys; yaml.safe_load(open('.github/workflows/tests.yml'))" && bash -n tools/robot/run_on_emulator.sh && bash -n tools/ci_tests.sh && rm -rf /tmp/seedchk && python3 tools/robot/make_seed.py /tmp/seedchk && test $(find /tmp/seedchk -type f | wc -l) -gt 3000 && grep -q 'android-emulator-runner' .github/workflows/tests.yml && grep -q 'test-results-' .github/workflows/tests.yml && grep -q monkey tools/robot/run_on_emulator.sh

## Notes
Stability plan step 2 (docs/stability-plan.md): the crash-hunting robot and the CI test pipeline. You own: .github/workflows/tests.yml, tools/robot/make_seed.py, tools/robot/run_on_emulator.sh, tools/ci_tests.sh. Do not edit Gradle files, the manifest, app sources or the existing .github/workflows/build-apk.yml (it keeps building the release APK on its own). Two other workers are writing the tests this pipeline runs: Robolectric JVM tests in app/src/test (task :app:testDebugUnitTest) and Compose screen tests in app/src/androidTest (test package com.karthik.unicorn.test, runner androidx.test.runner.AndroidJUnitRunner).

Facts already in place (read app/build.gradle.kts and .github/workflows/build-apk.yml first): Gradle 8.13 via gradle/actions/setup-gradle@v4 with gradle-version 8.13 (no wrapper in the repo); the debug build type includes arm64-v8a AND x86_64 so it installs on an x86_64 emulator, the release build is arm64 only; Robolectric tests run on Robolectric SDK 35 and need JDK 21 for the test task; the build itself is fine on JDK 21 too (jvmTarget stays 17). applicationId com.karthik.unicorn. The app's own crash reports are written to filesDir/crashes/*.txt (CrashLog.kt); the debug build is debuggable so `adb shell run-as com.karthik.unicorn` can read them.

.github/workflows/tests.yml (look up current docs for every action you use; reactivecircus/android-emulator-runner is at v2.38.0 as of July 2026; read its README for the KVM step, emulator options, and the rule that each line of `script:` runs separately so call one bash script):
- Triggers: push to any branch except apk-builds-* and test-results-*, plus workflow_dispatch. Concurrency per ref, cancel in progress. permissions: contents: write. One job on ubuntu-latest, timeout about 75 minutes, steps run in order and every stage records its own outcome without stopping the later stages:
  1. Unit tests: `gradle --no-daemon :app:testDebugUnitTest`; keep the JUnit XML results.
  2. Build `:app:assembleDebug :app:assembleDebugAndroidTest`.
  3. Seed files: `python3 tools/robot/make_seed.py <dir>`.
  4. Emulator (api-level 35, target google_apis, arch x86_64, a phone profile, no animations, enough RAM and disk for a 3 GB data partition is NOT needed, keep the seed small enough) running `bash tools/robot/run_on_emulator.sh <debug apk> <androidTest apk> <seed dir> <out dir>`.
  5. Publish: always, push a branch test-results-<branch with / replaced by -> (same technique as build-apk.yml: fresh git init in a temp dir, force push) containing SOURCE_SHA, STATUS (ok only when every stage passed, else failed), summary.txt (one line per stage: unit tests passed/failed counts, screen tests passed/failed counts, robot: crashes and ANRs found per seed), and folders unit/ (failed test names with the first lines of each failure, parsed from the XML), screen/ (instrumentation output), robot/ (monkey output per seed, the crash part of logcat, ANR traces, and the app's own crash files), each trimmed to a sensible size.
  6. Finally fail the job when STATUS is failed (after publishing).

tools/robot/make_seed.py <dir>: pure Python 3 standard library. Writes a deterministic set of awkward files under <dir>/RobotSeed: nested folders including one with 3,000 small files and one 12 levels deep; very long and unicode file names, names with spaces, emoji and leading dots (hidden files); text files: a 20 MB log, CRLF text, Windows-1252 text, UTF-16 with BOM, one 200 KB single line, empty file, a JSON and a Kotlin source; a .md and an .html file with links and an image tag; zip files built with zipfile: normal, nested folders, a zip with two entries with the same name, a zip-slip entry ("../evil.txt"), an empty zip, a truncated (corrupt) zip; a .tar.gz via tarfile; small valid PNG and BMP images written by hand (zlib + struct for PNG), a corrupt .jpg; a minimal valid PDF (write the bytes by hand, one page) and a corrupt .pdf; a minimal .docx/.xlsx/.pptx built with zipfile and the minimal XML parts (DocParsers.kt in the app shows which parts the app reads); a fake .apk and a fake .xapk (zip with a manifest.json) that must not install; a tiny .wav (wave module) and a file named .mp4 with random bytes; a 1-line .srt next to it. Total size under about 60 MB. Print a one-line summary. It must run in under a minute.

tools/robot/run_on_emulator.sh <app.apk> <test.apk> <seed dir> <out dir>: bash, `set -u`, never stop on a single failure; write <out>/screen.status and <out>/robot.status (ok or failed) for the workflow to read.
- adb wait-for-device; wait for sys.boot_completed; disable animations (settings put global window_animation_scale 0 etc.); install both APKs with -r -g.
- Grant: `adb shell appops set --uid com.karthik.unicorn MANAGE_EXTERNAL_STORAGE allow` (check the exact syntax that works on API 35) and `adb shell pm grant com.karthik.unicorn android.permission.POST_NOTIFICATIONS`.
- Push the seed: adb push <seed>/RobotSeed /sdcard/RobotSeed and a copy of a few files into /sdcard/Download.
- Screen tests: `adb shell am instrument -w -r com.karthik.unicorn.test/androidx.test.runner.AndroidJUnitRunner` with a timeout (timeout 1200), output to <out>/screen/instrument.txt; failed when the output has "FAILURES!!!" or "INSTRUMENTATION_CODE: 0"/crash markers, or no "OK (" line.
- Robot: clear logcat; run monkey on the package with three fixed seeds (for example 1, 2, 3), each about 8,000 events, throttle about 25 ms, system keys and app switching off or very low, touch/motion/navigation/major navigation weighted so it drags, long-presses and scrolls a lot (look up the monkey options on developer.android.com/studio/test/monkey); before each seed force-stop the app and start MainActivity (`am start -n com.karthik.unicorn/.MainActivity`) so the run begins in the app; keep monkey's output; after each seed save `adb logcat -d -b crash` and the lines of `adb logcat -d` containing "FATAL EXCEPTION", "ANR in com.karthik.unicorn" or "AndroidRuntime"; pull /data/anr when readable; copy the app's crash files with `adb shell run-as com.karthik.unicorn sh -c 'cat files/crashes/*.txt'`. A seed fails when monkey reports a crash or ANR for our package, or the crash buffer has an entry for com.karthik.unicorn. Re-grant the storage appop and restart the app between seeds in case monkey revoked anything.
- Be careful with monkey options that can change the emulator itself; keep it confined to the package with -p.

tools/ci_tests.sh: like tools/ci_build.sh (read it) but waits for the test-results branch for the current HEAD SHA (up to about 80 minutes, polling every 30 s), prints summary.txt and, when failed, the unit/ failures, the last 80 lines of screen/instrument.txt and the robot crash logs; exit 0 only when STATUS is ok. It must not commit or push by itself unless called with --push (then commit staged changes with a message argument and push first, exactly like ci_build.sh does).

## When finished
Run `python3 .claude/omega/check.py 020 --by worker` and report its last line plus the files you changed.
