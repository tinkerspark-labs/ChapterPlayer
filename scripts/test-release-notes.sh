#!/usr/bin/env bash
# Self-test of scripts/release-notes.sh (review R12). Run in docs-check.yml.
set -u
here=$(cd "$(dirname "$0")" && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
fail=0
check() { if [ "$2" != "$3" ]; then echo "FAIL $1: expected [$2] got [$3]"; fail=1; fi; }

cat > "$tmp/CHANGELOG.md" <<'EOF'
# Changelog

Intro.

## 0.5.5 (1 December 2026)
**New**
- One thing.

**Fixed**
- Another.

## 0.5.4 (18 November 2026)

- Old after a blank line.

## [0.5.2] (bracketed)
- Bracketed.


## 0.5.3
EOF
printf 'android {\n    defaultConfig {\n        versionName = "0.5.5"\n    }\n}\n' > "$tmp/build.gradle.kts"
run() { CHANGELOG_FILE="$tmp/CHANGELOG.md" GRADLE_FILE="$tmp/build.gradle.kts" bash "$here/release-notes.sh" "$@" 2>&1; }

out=$(run v0.5.5); code=$?
check "notes exit" 0 "$code"
check "notes text" $'**New**\n- One thing.\n\n**Fixed**\n- Another.' "$out"

run v0.5.5x >/dev/null; check "a bad tag fails" 1 "$?"
printf 'android {\n    defaultConfig {\n        versionName = "0.5.4"\n    }\n}\n' > "$tmp/build.gradle.kts"
out=$(run v0.5.4); check "no leading blank line" "- Old after a blank line." "$out"
printf 'android {\n    defaultConfig {\n        versionName = "0.5.2"\n    }\n}\n' > "$tmp/build.gradle.kts"
out=$(run v0.5.2); check "a bracketed heading" "- Bracketed." "$out"
printf 'android {\n    defaultConfig {\n        versionName = "0.5.5"\n    }\n}\n' > "$tmp/build.gradle.kts"
run 0.5.5 >/dev/null; check "a tag without v fails" 1 "$?"
run v0.5.4 >/dev/null; check "a version that is not the build's fails" 1 "$?"
printf 'android {\n    defaultConfig {\n        versionName = "0.5.3"\n    }\n}\n' > "$tmp/build.gradle.kts"
run v0.5.3 >/dev/null; check "a version with an empty section fails" 1 "$?"
printf 'android {\n    defaultConfig {\n        versionName = "9.9.9"\n    }\n}\n' > "$tmp/build.gradle.kts"
run v9.9.9 >/dev/null; check "a version with no section fails" 1 "$?"

# latest.json, which the app reads to see whether there is a newer version.
printf 'android {\n    defaultConfig {\n        versionCode = 27\n        versionName = "0.5.5"\n    }\n}\n' > "$tmp/build.gradle.kts"
printf 'x%.0s' 1 2 3 4 5 > "$tmp/app.apk"
printf -- '- A "quoted" thing.\n- Another.\n' > "$tmp/notes.md"
out=$(GRADLE_FILE="$tmp/build.gradle.kts" bash "$here/latest-json.sh" v0.5.5 "$tmp/app.apk" "$tmp/notes.md" owner/repo); code=$?
check "latest.json exit" 0 "$code"
check "latest.json" '{"version":"0.5.5","versionCode":27,"apkUrl":"https://github.com/owner/repo/releases/download/v0.5.5/ChapterPlayer-0.5.5.apk","size":5,"notes":"- A \"quoted\" thing.\n- Another."}' "$(printf '%s' "$out" | tr -d '\r')"

[ "$fail" -eq 0 ] && echo "test-release-notes: ok"
exit "$fail"
