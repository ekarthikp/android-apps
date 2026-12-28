#!/usr/bin/env bash
# Compiles the rules with the Kotlin compiler bundled in a local Gradle install and runs the checks.
# usage: rules-kotlin/test.sh   (needs JDK 17+ and a Gradle install at /opt/gradle or $GRADLE_HOME)
set -e
cd "$(dirname "$0")"
G="${GRADLE_HOME:-/opt/gradle}/lib"
STD="$(ls "$G"/kotlin-stdlib-2*.jar | head -n 1)"
KC="$(ls "$G"/kotlin-compiler-embeddable-*.jar | head -n 1):$STD:$(ls "$G"/kotlin-script-runtime-*.jar | head -n 1):$(ls "$G"/kotlin-reflect-*.jar | head -n 1):$(ls "$G"/kotlin-daemon-embeddable-*.jar | head -n 1):$(ls "$G"/trove4j-*.jar | head -n 1):$(ls "$G"/annotations-2*.jar | head -n 1):$(ls "$G"/kotlinx-coroutines-core-jvm-*.jar | head -n 1)"
OUT="${OUT:-/tmp/glassclause-rules}"
rm -rf "$OUT"
mkdir -p "$OUT"
java -Xmx2g -Djava.awt.headless=true -cp "$KC" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -nowarn \
  -cp "$STD" -jvm-target 17 -d "$OUT" core/*.kt Tests.kt
java -Djava.awt.headless=true -cp "$OUT:$STD" TestsKt
