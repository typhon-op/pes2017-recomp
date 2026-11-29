#!/usr/bin/env bash
# Post-link checks on libpes17.so (and any apk given as $2), borrowed from the
# Skate3-Port build: a library linked for 4 KB pages does not load on Android 15
# devices that use 16 KB pages, and it fails at install time on the phone, not here.
#
# The last check keeps DotProd out of the library: SDOT/UDOT are not part of the
# ARMv8.2-A + fp16 baseline this build targets, and the first one is a SIGILL on
# a core without DotProd (Snapdragon 845 / POCO F1). The pinned engine has none,
# and the preflight in NativeBridge.kt requires no dot-product feature
# (CpuPreflightTest) -- this is the other half of that, on the built code.
#   usage: verify_android_libs.sh <lib.so> [app.apk]
set -euo pipefail
lib=${1:?usage: verify_android_libs.sh <lib.so> [app.apk]}
NDK=${ANDROID_NDK_ROOT:-$(ls -d "$HOME"/Library/Android/sdk/ndk/28.* 2>/dev/null | tail -1)}
readelf=$(find "$NDK/toolchains/llvm/prebuilt" -path '*/bin/llvm-readelf' -print -quit)
saw=false
while IFS= read -r alignment; do
    saw=true
    (( alignment >= 0x4000 )) || { echo "FAIL: $(basename "$lib") has a LOAD segment aligned below 16 KB ($alignment)"; exit 1; }
done < <("$readelf" -lW "$lib" | awk '$1 == "LOAD" { print $NF }')
$saw || { echo "FAIL: no LOAD segments in $lib"; exit 1; }
echo "ok: $(basename "$lib") LOAD segments are 16 KB aligned"
# No ARMv8.0-only outline atomics should be left when built for ARMv8.2.
if "$readelf" -sW "$lib" | grep -q '__aarch64_\(cas\|ldadd\|swp\|ldset\|ldclr\)'; then
    echo "note: $(basename "$lib") still calls outline-atomics helpers (built without PES_ARMV82?)"
fi
# No DotProd instructions: -march=armv8.2-a+fp16 does not emit them, and a build
# that put +dotprod back (or a source that spells out an SDOT/UDOT intrinsic)
# fails here instead of on a phone that lacks the feature.
objdump=$(find "$NDK/toolchains/llvm/prebuilt" -path '*/bin/llvm-objdump' -print -quit)
if [ -n "$objdump" ]; then
    # awk, not grep: it reads the whole stream and its END block is the answer.
    # `grep -q` stopped at the first match, objdump died of SIGPIPE, and under
    # pipefail that read as "no match" -- the check passed on a library that did
    # contain SDOT. A plain `grep ... >/dev/null` was measured hanging on this
    # pipe on some hosts, so the matcher writes nothing and is one process.
    if "$objdump" -d --no-show-raw-insn "$lib" \
            | awk '/^[[:space:]]*[0-9a-f]+:[[:space:]]+(sdot|udot)([[:space:]]|$)/ { hit = 1 } END { exit hit ? 0 : 1 }'; then
        echo "FAIL: $(basename "$lib") contains SDOT/UDOT (ARMv8.2-A DotProd); the build's baseline has none"
        exit 1
    fi
    echo "ok: $(basename "$lib") has no SDOT/UDOT instructions"
else
    echo "note: no llvm-objdump under $NDK; SDOT/UDOT check skipped"
fi
if [ -n "${2:-}" ]; then
    zipalign=$(ls -d "${ANDROID_HOME:-$HOME/Library/Android/sdk}"/build-tools/*/zipalign 2>/dev/null | tail -1)
    "$zipalign" -c -P 16 4 "$2" && echo "ok: $(basename "$2") native libraries are 16 KB zip-aligned"
fi
