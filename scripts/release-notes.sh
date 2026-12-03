#!/usr/bin/env bash
# Checks a release tag and prints the notes for it (review R12). Used by .github/workflows/release.yml.
#   scripts/release-notes.sh v0.5.5   prints the "## 0.5.5 (...)" section of CHANGELOG.md, without its heading line.
# Fails when: the tag is not vMAJOR.MINOR.PATCH; androidApp/build.gradle.kts has another versionName; the changelog has no
# section for the version, or an empty one. Set CHANGELOG_FILE and GRADLE_FILE to check other files (the self-test).
set -euo pipefail
tag="${1:-}"
changelog="${CHANGELOG_FILE:-CHANGELOG.md}"
gradle="${GRADLE_FILE:-androidApp/build.gradle.kts}"

if ! [[ "$tag" =~ ^v([0-9]+\.[0-9]+\.[0-9]+)$ ]]; then
  echo "release-notes: '$tag' is not a release tag like v0.5.5" >&2
  exit 1
fi
version="${BASH_REMATCH[1]}"

built=$(sed -n 's/^[[:space:]]*versionName[[:space:]]*=[[:space:]]*"\([^"]*\)".*/\1/p' "$gradle" | head -1)
if [ "$built" != "$version" ]; then
  echo "release-notes: the tag is $version but $gradle says versionName \"$built\"; bump it first" >&2
  exit 1
fi

# "## 0.5.5 (date)" or "## [0.5.5] (date)"; blank lines around the section are dropped.
notes=$(awk -v v="$version" '/^## /{ on = ($2 == v || $2 == "[" v "]"); next } on' "$changelog" | sed '/./,$!d' | sed -e :a -e '/^\n*$/{$d;N;ba' -e '}')
if [ -z "$(printf '%s' "$notes" | tr -d '[:space:]')" ]; then
  echo "release-notes: $changelog has no notes under \"## $version\"" >&2
  exit 1
fi
printf '%s\n' "$notes"
