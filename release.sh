#!/usr/bin/env bash
# Builds a signed release APK and publishes it as a GitHub Release.
# Usage: ./release.sh 0.1.0   (needs VIGIA_KEYSTORE / VIGIA_KEYSTORE_PASSWORD in the environment)
set -euo pipefail
v="${1:?version, e.g. 0.1.0}"
: "${VIGIA_KEYSTORE:?path to the signing keystore}" "${VIGIA_KEYSTORE_PASSWORD:?keystore password}"
export VIGIA_VERSION_NAME="$v"
# 0.1.0 (1) and 0.1.1 (2) were built before the repo had tags, so tag N gets versionCode N + 3.
export VIGIA_VERSION_CODE="${VIGIA_VERSION_CODE:-$(( $(git tag -l 'v*' | wc -l) + 3 ))}"
./gradlew --console=plain testReleaseUnitTest assembleRelease
out=build/release; rm -rf "$out"; mkdir -p "$out"
cp app/build/outputs/apk/release/app-release.apk "$out/vigia.apk"
cp "$out/vigia.apk" "$out/vigia-$v.apk"
sha256sum "$out/vigia.apk" | cut -d' ' -f1 > "$out/vigia.apk.sha256"
git tag "v$v"
git push origin "v$v"
gh release create "v$v" "$out/vigia.apk" "$out/vigia.apk.sha256" "$out/vigia-$v.apk" --title "Vigia $v" --generate-notes
