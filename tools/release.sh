#!/usr/bin/env bash
# Builds the signed release APK: dist/tiledhome-<version>.apk.
# The APK gets AGP's baseline profile at assets/art-profile/baseline.prof, where Android 15+ reads it at install time
# and compiles the profiled code. Without it, a sideloaded install runs uncompiled until the phone is next idle and
# charging. AGP only writes assets/dexopt/, which needs a library to apply it.
# The key comes from keystore.properties (storeFile, storePassword, keyAlias, keyPassword), or KEYSTORE_PROPERTIES.
# Usage: tools/release.sh [--no-build]
set -euo pipefail
cd "$(dirname "$0")/.."
sdk=${ANDROID_HOME:-$(sed -n 's/^sdk.dir=//p' local.properties 2>/dev/null)}
tools=$(ls -d "$sdk/build-tools/"* | sort -V | tail -n 1)
version=$(sed -n 's/^tiledhome.versionName=//p' gradle.properties)
[ "${1:-}" = --no-build ] || ./gradlew -q :app:assembleRelease
source <(sed 's/^\([a-zA-Z]*\)=\(.*\)$/\1="\2"/' "${KEYSTORE_PROPERTIES:-keystore.properties}")
built=app/build/outputs/apk/release
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir -p dist "$tmp/assets/art-profile"
# The profile for API 31+ is in the .dm file next to the APK. It refers to the dex files by checksum, and adding an
# uncompressed entry leaves their bytes unchanged.
dm=$(python3 -c 'import json, sys; m = json.load(open(sys.argv[1])); print(next(f for p in m["baselineProfiles"] if p["minApi"] >= 31 for f in p["baselineProfiles"]))' "$built/output-metadata.json")
unzip -q -p "$built/$dm" primary.prof > "$tmp/assets/art-profile/baseline.prof"
cp "$built/app-release-unsigned.apk" "$tmp/app.apk"
(cd "$tmp" && zip -q -0 -X app.apk assets/art-profile/baseline.prof)
"$tools/zipalign" -f -P 16 4 "$tmp/app.apk" "$tmp/aligned.apk"
out="dist/tiledhome-$version.apk"
mapping="dist/tiledhome-$version-mapping.txt"
"$tools/apksigner" sign --ks "$storeFile" --ks-pass "pass:$storePassword" --ks-key-alias "$keyAlias" --key-pass "pass:$keyPassword" --out "$out" "$tmp/aligned.apk"
cp app/build/outputs/mapping/release/mapping.txt "$mapping"
rm -f "$out.idsig"
ls -l "$out" "$mapping"
