#!/usr/bin/env bash
# Runs the Gradle wrapper with this PC's toolchain; keeps caches and build output off C:.
set -euo pipefail
export JAVA_HOME='C:\Program Files\Zulu\zulu-21'
export ANDROID_HOME='F:\Android\Sdk'
export GRADLE_USER_HOME='F:\Android\gradle-home'
cd "$(dirname "$0")"
exec ./gradlew "$@"
