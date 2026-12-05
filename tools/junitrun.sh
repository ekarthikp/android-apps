#!/usr/bin/env bash
# Compile and run a pure Kotlin/JVM JUnit4 test (no android.* imports) with the compiler bundled in Gradle.
# Usage: bash tools/junitrun.sh com.karthik.unicorn.SomeTest file1.kt file2.kt ...
# Exits with JUnitCore's status (0 when every test passed).
set -e
CLASS="$1"; shift
L=/opt/gradle/lib
CP=$L/kotlin-compiler-embeddable-2.0.21.jar:$L/kotlin-stdlib-2.0.21.jar:$L/kotlin-script-runtime-2.0.21.jar:$L/kotlin-reflect-2.0.21.jar:$L/kotlinx-coroutines-core-jvm-1.6.4.jar:$L/trove4j-1.0.20200330.jar:$L/annotations-24.0.1.jar:$L/kotlin-daemon-embeddable-2.0.21.jar
LIB=$L/kotlin-stdlib-2.0.21.jar:$L/kotlinx-coroutines-core-jvm-1.6.4.jar
JUNIT=$L/junit-4.13.2.jar:$L/hamcrest-core-1.3.jar
OUT=$(mktemp -d)
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
java -Xmx2g -cp "$CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -nowarn -cp "$LIB:$L/junit-4.13.2.jar" -d "$OUT" "$@"
set +e
java -cp "$OUT:$LIB:$JUNIT" org.junit.runner.JUnitCore "$CLASS"
STATUS=$?
rm -rf "$OUT"
exit $STATUS
