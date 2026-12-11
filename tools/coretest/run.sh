#!/bin/sh
# Compiles the app's pure-Kotlin core with the test and runs it. Needs kotlinc on PATH or KOTLINC set.
set -e
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
KOTLINC="${KOTLINC:-kotlinc}"
OUT="${TMPDIR:-/tmp}/taipeitalk-coretest"
mkdir -p "$OUT"
"$KOTLINC" -nowarn "$ROOT"/app/src/main/java/com/ekarthikp/taipeitalk/core/*.kt "$ROOT/tools/coretest/CoreTest.kt" -include-runtime -d "$OUT/coretest.jar"
java -cp "$OUT/coretest.jar" CoreTestKt "$ROOT"
