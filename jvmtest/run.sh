#!/usr/bin/env bash
# Runs the dedupe and matching tests without Gradle and without the Android SDK:
# the pure-Kotlin core files plus jvmtest/Test.kt, compiled with kotlinc and run on the JVM.
# Test.kt exits non-zero when a check fails, so this script (and the CI step that calls it) fails with it.
# If a new file is added to app/src/main/java/org/photocleaner/app/core, add it to CORE below.
set -euo pipefail
cd "$(dirname "$0")/.."

KOTLIN_VERSION=1.9.24
CORE=app/src/main/java/org/photocleaner/app/core
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

curl -sSLo "$WORK/kotlin.zip" \
  "https://github.com/JetBrains/kotlin/releases/download/v${KOTLIN_VERSION}/kotlin-compiler-${KOTLIN_VERSION}.zip"
unzip -q "$WORK/kotlin.zip" -d "$WORK"

# UpdateLogic.kt is deliberately Android-free (the JSON reading lives in UpdateManifest.kt),
# so the update decision is tested here too.
"$WORK/kotlinc/bin/kotlinc" \
  "$CORE/Answers.kt" \
  "$CORE/DocContent.kt" \
  "$CORE/Explain.kt" \
  "$CORE/Matcher.kt" \
  "$CORE/Protection.kt" \
  "$CORE/Quality.kt" \
  "$CORE/Signals.kt" \
  app/src/main/java/org/photocleaner/app/UpdateLogic.kt \
  jvmtest/Test.kt \
  -include-runtime -d "$WORK/dedupe-tests.jar"

java -jar "$WORK/dedupe-tests.jar"
