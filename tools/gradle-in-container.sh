#!/usr/bin/env bash
# Runs Gradle in a Temurin 21 container:
#   tools/gradle-in-container.sh :app:testDebugUnitTest :app:assembleDebug
# The container stays up for each checkout, so that Gradle's daemon is warm for the next build; it stops by itself
# after an hour without one.
set -euo pipefail
repo="$(cd "$(dirname "$0")/.." && pwd)"
sdk="${ANDROID_HOME:-$HOME/Android/Sdk}"
cache="${XDG_CACHE_HOME:-$HOME/.cache}/tiledhome-gradle"
name="tiledhome-gradle-$(sha256sum <<< "$repo" | cut -c1-8)"
mkdir -p "$cache"
exec 9> "$cache/$name.lock"
flock 9
if [ -z "$(docker ps -q --filter "name=^$name$")" ]; then
  docker run -d --rm --name "$name" \
    -u "$(id -u):$(id -g)" -e HOME=/gradle-home \
    -v "$repo:$repo" -w "$repo" \
    -v "$sdk:$sdk:ro" -e ANDROID_HOME="$sdk" \
    -v "$cache:/gradle-home" -e GRADLE_USER_HOME=/gradle-home \
    eclipse-temurin:21 bash -c 'touch /tmp/used; while [ $(( $(date +%s) - $(stat -c %Y /tmp/used) )) -lt 3600 ]; do sleep 60; done' > /dev/null
fi
docker exec "$name" touch /tmp/used
docker exec "$name" ./gradlew "$@"
