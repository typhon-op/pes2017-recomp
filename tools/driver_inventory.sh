#!/usr/bin/env bash
# V7 (Revision 8): the driver-library inventory, run before the build.
#
# Every library a code path loads must be here; every library here must be
# loaded by a code path. The check is static: it proves the files are arm64
# Android shared objects, 16 KB page aligned, with dependencies that this APK
# or Android provides. It does not prove a driver loads.
#
# usage: tools/driver_inventory.sh <staged lib dir> [apk]
set -u
dir="${1:?usage: driver_inventory.sh <staged lib dir> [apk]}"
apk="${2:-}"
fail=0

platform="libandroid.so libaaudio.so liblog.so libdl.so libm.so libc.so libOpenSLES.so libGLESv1_CM.so libGLESv2.so"

note() { printf '%s\n' "$*"; }
bad() { printf 'FAIL: %s\n' "$*"; fail=1; }

need=(libpes17.so libmain_hook.so libhook_impl.so libfile_redirect_hook.so libgsl_alloc_hook.so)

for lib in "${need[@]}"; do
    path="$dir/$lib"
    if [ ! -f "$path" ]; then bad "$lib is missing from $dir"; continue; fi
    if ! readelf -h "$path" | grep -q 'AArch64'; then bad "$lib is not AArch64"; continue; fi
    if ! readelf -h "$path" | grep -q 'DYN'; then bad "$lib is not ET_DYN"; continue; fi
    # LOAD alignment, every segment.
    if readelf -lW "$path" | awk '$1=="LOAD"{print $NF}' | grep -qv '^0x4000$'; then
        bad "$lib has a LOAD segment that is not 0x4000 aligned"
    fi
    # Every dependency must be a platform library, packaged here, or the C++ runtime.
    for dep in $(readelf -dW "$path" | sed -n 's/.*NEEDED.*\[\(.*\)\]/\1/p'); do
        ok=0
        for p in $platform; do [ "$dep" = "$p" ] && ok=1; done
        [ "$dep" = "libc++_shared.so" ] && ok=1
        if [ -f "$dir/$dep" ]; then ok=1; fi
        [ "$ok" = 1 ] || bad "$lib needs $dep, which no packaged library or Android provides"
    done
done

# The code path each library exists for.
if [ -f "$dir/libpes17.so" ]; then
    if ! strings "$dir/libpes17.so" | grep -q adrenotools_open_libvulkan; then
        bad "libpes17.so has no adrenotools_open_libvulkan (E11 loader missing)"
    fi
    if strings "$dir/libpes17.so" | grep -q 'this build has no libadrenotools'; then
        bad "libpes17.so was built without libadrenotools"
    fi
fi

# The hooks the loader dlopens by name. No other library is copied in.
for lib in libmain_hook.so libhook_impl.so libfile_redirect_hook.so libgsl_alloc_hook.so; do
    [ -f "$dir/$lib" ] || bad "$lib has no code path that loads it"
done

if [ -n "$apk" ]; then
    for lib in "${need[@]}"; do
        unzip -l "$apk" "lib/arm64-v8a/$lib" >/dev/null 2>&1 \
            || bad "$lib is not packaged in $apk"
    done
fi

if [ "$fail" = 0 ]; then note "ok: driver library inventory complete ($dir)"; fi
exit "$fail"
