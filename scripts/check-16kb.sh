#!/usr/bin/env bash
# Fails when the release APK is not ready for 16 KB memory pages (Google Play requires it for apps that target Android 15 or
# higher on 64-bit devices; review R31, step 5 of docs/PLAY_RELEASE.md). Two static checks, after :androidApp:assembleRelease:
#   1. zipalign -c -P 16: uncompressed native libraries start on 16 KB boundaries inside the APK;
#   2. every 64-bit native library has ELF LOAD segments aligned to at least 16 KB (0x4000).
# Not covered: running the app on an emulator image with 16 KB pages (still to do by hand or in CI).
#   scripts/check-16kb.sh [apk]   (default: the release APK under androidApp/build/outputs/apk/release)
set -euo pipefail
apk="${1:-$(ls androidApp/build/outputs/apk/release/*.apk 2>/dev/null | head -1)}"
[ -n "$apk" ] && [ -f "$apk" ] || { echo "check-16kb: no release APK (run :androidApp:assembleRelease first)"; exit 2; }

sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-${LOCALAPPDATA:-$HOME}/Android/Sdk}}"
zipalign=$( (ls "$sdk"/build-tools/*/zipalign "$sdk"/build-tools/*/zipalign.exe 2>/dev/null || true) | sort -V | tail -1)
[ -n "$zipalign" ] || { echo "check-16kb: zipalign not found under $sdk/build-tools"; exit 2; }

fail=0
report=$(mktemp)
trap 'rm -f "$report"' EXIT
if "$zipalign" -c -P 16 -v 4 "$apk" >"$report" 2>&1; then
  echo "check-16kb: zipalign -P 16 ok"
else
  echo "check-16kb: the APK's native libraries are not 16 KB aligned:"; grep -v "(OK" "$report" | head -10; fail=1
fi

python3 - "$apk" <<'PYEOF' || fail=1
import struct, sys, zipfile
bad, checked = [], 0
z = zipfile.ZipFile(sys.argv[1])
for name in z.namelist():
    if not name.endswith(".so") or not ("arm64-v8a" in name or "x86_64" in name):
        continue
    d = z.read(name)
    if d[:4] != b"\x7fELF" or d[4] != 2:
        bad.append(f"{name}: not a 64-bit ELF"); continue
    (phoff,) = struct.unpack_from("<Q", d, 0x20)
    phentsize, phnum = struct.unpack_from("<HH", d, 0x36)
    aligns = [struct.unpack_from("<Q", d, phoff + i * phentsize + 48)[0]
              for i in range(phnum) if struct.unpack_from("<I", d, phoff + i * phentsize)[0] == 1]
    checked += 1
    if not aligns or min(aligns) < 0x4000:
        bad.append(f"{name}: LOAD segment alignment {sorted(set(aligns))}")
if checked == 0:
    # The APK has native libraries today; finding none means the check looks in the wrong place, not that all is well.
    print("check-16kb: no 64-bit native library found in the APK (arm64-v8a or x86_64): the check proved nothing"); sys.exit(1)
if bad:
    print("check-16kb: ELF segments below 16 KB:"); [print("  " + b) for b in bad]; sys.exit(1)
print(f"check-16kb: {checked} 64-bit native libraries have 16 KB segment alignment")
PYEOF

[ "$fail" -eq 0 ] && echo "check-16kb: ok"
exit "$fail"
