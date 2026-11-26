#!/usr/bin/env bash
# Compile and run pure Kotlin/JVM files (no android.* imports) with the compiler bundled in Gradle.
# Usage: bash tools/ktrun.sh MainClassKt file1.kt file2.kt ...
set -e
MAIN="$1"; shift
L=/opt/gradle/lib
CP=$L/kotlin-compiler-embeddable-2.0.21.jar:$L/kotlin-stdlib-2.0.21.jar:$L/kotlin-script-runtime-2.0.21.jar:$L/kotlin-reflect-2.0.21.jar:$L/kotlinx-coroutines-core-jvm-1.6.4.jar:$L/trove4j-1.0.20200330.jar:$L/annotations-24.0.1.jar:$L/kotlin-daemon-embeddable-2.0.21.jar
LIB=$L/kotlin-stdlib-2.0.21.jar:$L/kotlinx-coroutines-core-jvm-1.6.4.jar
OUT=$(mktemp -d)
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
java -Xmx2g -cp "$CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -nowarn -cp "$LIB" -d "$OUT" "$@"
java -cp "$OUT:$LIB" "$MAIN"
