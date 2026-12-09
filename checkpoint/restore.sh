#!/bin/bash
# Restore the tfix21 checkpoint over a checkout of branch tfix21.
#
#   git clone https://github.com/typhon-op/pes2017-recomp.git && cd pes2017-recomp
#   git checkout tfix21
#   checkpoint/restore.sh /path/to/pes17-tfix21-checkpoint-2026-12-09-vc63.tar.zst
#
# The archive holds, under its own root:
#   ppc/            the 1,420 generated guest sources (478 MB)
#   build-android/  the CMake/Ninja tree: 1,673 objects, build.ninja,
#                   CMakeCache.txt, _deps, .ninja_deps, .ninja_log
#                   (its two big outputs are in engine/ instead)
#   engine/         libpes17.so (stripped, what the apk ships),
#                   libpes17-unstripped.so, libc++_shared.so, libppc_recomp.a
#   apk/            app-debug.apk, the versionCode 63 container
#   checkpoint/     these scripts and the README
#
# Everything is copied into the checkout, nothing is deleted except the two
# engine copies this script puts back where ninja and the linker expect them.
set -euo pipefail

ARCHIVE=${1:?usage: restore.sh <checkpoint.tar.zst> [repo-root]}
HERE=$(cd "$(dirname "$0")" && pwd)
ROOT=${2:-$(cd "$HERE/.." && pwd)}
BUILT_AT=/workspace/chats/c212292931dea08b795b887f

say() { printf '%s\n' "$*"; }
die() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }

sha_of() { sha256sum "$1" | awk '{print $1}'; }

[ -f "$ARCHIVE" ] || die "no such archive: $ARCHIVE"
[ -f "$ROOT/tools/engine_pin.sh" ] || die "$ROOT is not the pes2017-recomp checkout"

say "archive: $ARCHIVE"
say "checkout: $ROOT"

# ---- unpack --------------------------------------------------------------
say "unpacking (about 2 GB, a few minutes on a spinning disk)"
tar --zstd -xf "$ARCHIVE" -C "$ROOT" \
    ppc build-android engine apk checkpoint

# ---- put the built outputs where the build tree expects them -------------
cp -f "$ROOT/engine/libpes17-unstripped.so" "$ROOT/build-android/libpes17.so"
cp -f "$ROOT/engine/libppc_recomp.a" "$ROOT/build-android/libppc_recomp.a"

# ---- check what landed ---------------------------------------------------
say "checking hashes"
expect() {  # file, sha, label
    [ -f "$1" ] || die "missing $1"
    got=$(sha_of "$1")
    [ "$got" = "$2" ] || die "$3: $got, expected $2"
    say "  ok  $3  $got"
}
expect "$ROOT/engine/libpes17.so" \
    763087fb6b46e2efd2365326ecdeb6da145af86a4b45bc409b3ecb68d69de2f6 \
    "libpes17.so (stripped, the one the apk ships)"
expect "$ROOT/apk/app-debug.apk" \
    24709edd19bae8ec430c35bf993edbd5d6982404f6366210ad2e8162001a04f7 \
    "app-debug.apk (versionCode 63)"

# ---- toolchain -----------------------------------------------------------
if [ ! -f /tmp/tc/ndk/source.properties ] || [ ! -x /tmp/tc/zig/zig ]; then
    say "toolchain is not at /tmp/tc -- running checkpoint/toolchain-setup.sh"
    bash "$ROOT/checkpoint/toolchain-setup.sh"
fi

# ---- can it continue without a full recompile? ---------------------------
# Ninja's deps log stores absolute paths from the machine the tree was built on.
# A tree restored to a different absolute path still links, but ninja treats
# every object as out of date and recompiles the 1,681 guest edges (~50 min).
# The engine is already built either way; this only decides what an incremental
# edit costs.
if grep -q "$BUILT_AT" "$ROOT/build-android/build.ninja"; then
    say
    say "build tree is still absolute to $BUILT_AT."
    if [ "$ROOT" = "$BUILT_AT" ]; then
        say "This checkout is at that path, so ninja resumes with no rebuild."
    else
        say "This checkout is elsewhere. Do NOT edit build-android in place if"
        say "you want the recompiled guest kept: either keep using the shipped"
        say "libpes17.so, or reconfigure a fresh build dir and pay the ~50 min."
        say "A packaging build needs no engine build at all: see the steps below."
    fi
else
    say "build tree names this checkout: ninja resumes with no rebuild."
fi

say
say "done. Engine for a packaging build:"
say "  mkdir -p /tmp/prebuilt/arm64-v8a"
say "  cp $ROOT/engine/libpes17.so /tmp/prebuilt/arm64-v8a/"
say "  cp $ROOT/engine/libc++_shared.so /tmp/prebuilt/arm64-v8a/"
say "  cp $ROOT/build-android/adrenotools/src/hook/lib*.so /tmp/prebuilt/arm64-v8a/"
say "  cd $ROOT/android && JAVA_HOME=\$HOME/toolchain/jdk-17 ANDROID_HOME=\$HOME/toolchain \\"
say "    ./gradlew :app:assembleDebug -PprebuiltNative=/tmp/prebuilt"
