#!/usr/bin/env bash
# Prints latest.json for a release: what the app reads to see whether there is a newer version. Used by release.yml.
#   scripts/latest-json.sh v0.5.5 path/to/app.apk release-notes.md owner/repo
# Set GRADLE_FILE to read another file (the self-test).
set -euo pipefail
tag="$1" apk="$2" notes="$3" repo="$4"
version="${tag#v}"
gradle="${GRADLE_FILE:-androidApp/build.gradle.kts}"
code=$(sed -n 's/^[[:space:]]*versionCode[[:space:]]*=[[:space:]]*\([0-9][0-9]*\).*/\1/p' "$gradle" | head -1)
jq -cn --arg version "$version" --argjson versionCode "$code" \
  --arg apkUrl "https://github.com/$repo/releases/download/$tag/ChapterPlayer-$version.apk" \
  --argjson size "$(wc -c < "$apk")" --rawfile notes "$notes" \
  '{version: $version, versionCode: $versionCode, apkUrl: $apkUrl, size: $size, notes: ($notes | gsub("\r"; "") | sub("\n+$"; ""))}'
