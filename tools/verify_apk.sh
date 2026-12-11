#!/usr/bin/env bash
# I3 (Revision 8): verify the delivered APK.
#
# usage: tools/verify_apk.sh <apk> [staged lib dir]
#
# Checks: one ABI, the V7 library set, no stale reference library, 16 KB LOAD
# alignment on every packaged library, zip alignment, the loader strings, the
# absent Indonesian resources, and -- when a staged dir is given -- that every
# packaged library is byte-identical to the file the build produced.
set -u
apk="${1:?usage: verify_apk.sh <apk> [staged lib dir]}"
dir="${2:-}"
fail=0
bad() { printf 'FAIL: %s\n' "$*"; fail=1; }

[ -f "$apk" ] || { echo "FAIL: no apk at $apk"; exit 1; }

# One ABI only.
abis=$(unzip -l "$apk" | sed -n 's#.*lib/\([^/]*\)/.*#\1#p' | sort -u)
if [ "$abis" != "arm64-v8a" ]; then bad "ABIs are: $abis"; fi

need=(libpes17.so libarchive-jni.so libc++_shared.so \
      libmain_hook.so libhook_impl.so libfile_redirect_hook.so libgsl_alloc_hook.so)
for lib in "${need[@]}"; do
    unzip -l "$apk" "lib/arm64-v8a/$lib" >/dev/null 2>&1 || bad "$lib missing"
done

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
unzip -q -o "$apk" 'lib/arm64-v8a/*' -d "$tmp" || bad "cannot unpack lib/"

for path in "$tmp"/lib/arm64-v8a/*.so; do
    [ -f "$path" ] || continue
    name=$(basename "$path")
    readelf -h "$path" | grep -q 'AArch64' || bad "$name is not AArch64"
    if readelf -lW "$path" | awk '$1=="LOAD"{print $NF}' | grep -qv '^0x4000$'; then
        bad "$name has a LOAD segment that is not 0x4000 aligned"
    fi
    if [ -n "$dir" ] && [ -f "$dir/$name" ]; then
        a=$(sha256sum "$path" | cut -d' ' -f1)
        b=$(sha256sum "$dir/$name" | cut -d' ' -f1)
        [ "$a" = "$b" ] || bad "$name in the apk ($a) differs from the build output ($b)"
    fi
done

engine="$tmp/lib/arm64-v8a/libpes17.so"
[ -f "$engine" ] || bad "libpes17.so missing"
if [ -f "$engine" ]; then
    strings "$engine" | grep -q adrenotools_open_libvulkan || bad "loader symbol absent (I3b)"
    strings "$engine" | grep -q 'this build has no libadrenotools' && bad "engine says it has no libadrenotools (I3b)"
fi

# No Indonesian resources, and no stale reference library from the old APK.
unzip -l "$apk" | grep -q 'values-id' && bad "values-id is packaged"
unzip -l "$apk" | grep -qE 'libmain100|libmain105' && bad "a competitor/reference library is packaged"

# Zip alignment.
zipa=$(ls -d "${ANDROID_HOME:-$HOME/toolchain/sdk}"/build-tools/*/zipalign 2>/dev/null | tail -1)
if [ -n "$zipa" ] && [ -x "$zipa" ]; then
    "$zipa" -c -P 16 4 "$apk" >/dev/null || bad "zipalign -c -P 16 4 fails"
else
    echo "note: zipalign not found; skipped the zip-alignment row"
fi

if [ "$fail" = 0 ]; then echo "ok: $apk passes I3/I3b"; fi
exit "$fail"
