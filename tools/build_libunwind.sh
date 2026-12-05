#!/usr/bin/env bash
# Build the libunwind the Android engine links, with a real MTE capability guard.
#
# Why this exists
# ---------------
# The NDK ships one prebuilt aarch64 libunwind.a, and libunwind's aarch64
# DwarfInstructions::stepWithDwarf contains
#
#     if (stage2 && cieInfo.mteTaggedFrame)
#       for (p = sp & ~0xf; p < cfa; p += 16)  stg  ...
#
# where `stg` is an ARMv8.5 memory-tagging instruction: a core without the
# extension executes it as UNDEFINED (SIGILL). The CIE flag alone is not a
# capability test -- it says the frame was produced by code compiled with
# tagging, not that this CPU has the extension -- so this script rebuilds
# libunwind from llvm-project with the guard that the engine actually needs:
#
#     if (stage2 && cieInfo.mteTaggedFrame && hasMemoryTagging())
#
# hasMemoryTagging() is `getauxval(AT_HWCAP2) & HWCAP2_MTE`, so the retag loop
# cannot run on an ARMv8.0 core. tools/find_mte_instructions.py proves it on the
# built library: the instruction is allowed only behind that exact test.
#
# Usage
# -----
#     ANDROID_NDK_HOME=/path/to/ndk tools/build_libunwind.sh
#
# It installs into the NDK in place (the previous archive is kept as
# libunwind.a.orig next to it) and prints the engine gate to run afterwards.
# Needs cmake, ninja, curl, tar and ~400 MB of scratch space; no device.
set -euo pipefail

: "${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME to the NDK the engine is built with}"
VERSION="${LLVM_VERSION:-19.1.7}"
WORK="${WORK:-/tmp/libunwind-build}"
HOST_TAG=linux-x86_64
HOST="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$HOST_TAG"
ARCHIVE="$HOST/lib/clang/19/lib/linux/aarch64/libunwind.a"
for tool in cmake ninja curl tar python3; do
    command -v "$tool" >/dev/null || { echo "missing $tool" >&2; exit 1; }
done
[ -f "$ARCHIVE" ] || { echo "no $ARCHIVE -- is this the NDK the engine uses?" >&2; exit 1; }

mkdir -p "$WORK" && cd "$WORK"
SRC="$WORK/llvm-project-$VERSION.src"
if [ ! -d "$SRC/libunwind/src" ]; then
    echo "[1/4] fetching llvm-project $VERSION"
    curl -fsSL -o "llvm-$VERSION.tar.xz" \
        "https://github.com/llvm/llvm-project/releases/download/llvmorg-$VERSION/llvm-project-$VERSION.src.tar.xz"
    # libunwind, and the cmake modules a standalone build of it needs.
    tar -xJf "llvm-$VERSION.tar.xz" --wildcards \
        "llvm-project-$VERSION.src/libunwind/*" \
        "llvm-project-$VERSION.src/llvm/cmake/*" \
        "llvm-project-$VERSION.src/cmake/*" \
        "llvm-project-$VERSION.src/runtimes/cmake/*"
    rm -f "llvm-$VERSION.tar.xz"
fi

echo "[2/4] applying the HWCAP2_MTE guard"
python3 - "$SRC/libunwind/src/DwarfInstructions.hpp" <<'PYTHON'
import sys

path = sys.argv[1]
source = open(path).read()

guard_include = '''#include "config.h"

#if defined(__aarch64__) && defined(__linux__)
#include <sys/auxv.h>
#ifndef HWCAP2_MTE
#define HWCAP2_MTE (1UL << 1)
#endif
namespace {
// True only on a CPU that reports the memory-tagging extension.
inline bool hasMemoryTagging() {
  return (getauxval(AT_HWCAP2) & HWCAP2_MTE) != 0;
}
}  // namespace
#endif
'''
include_anchor = '#include "config.h"\n'

condition = '''#if defined(__aarch64__)
      // Memory tagging is an ARMv8.5 optional extension. The retag loop below
      // uses `stg`, which faults on a core without it, so it may only run when
      // the CPU actually reports the feature -- the CIEs that set
      // mteTaggedFrame are necessary but not sufficient, since a tagged frame
      // can only be produced by a process running with MTE enabled.
      if (stage2 && cieInfo.mteTaggedFrame && hasMemoryTagging()) {'''
condition_anchor = '''#if defined(__aarch64__)
      if (stage2 && cieInfo.mteTaggedFrame) {'''

if "hasMemoryTagging" in source:
    print("already patched")
    sys.exit(0)
for anchor, replacement in ((include_anchor, guard_include), (condition_anchor, condition)):
    if anchor not in source:
        sys.exit(f"cannot patch {path}: expected text not found:\n{anchor}")
    source = source.replace(anchor, replacement, 1)
open(path, "w").write(source)
print("patched", path)
PYTHON

echo "[3/4] building libunwind for arm64-v8a / android-26"
cmake -S "$SRC/libunwind" -B "$WORK/build" -G Ninja \
    -DCMAKE_MAKE_PROGRAM="$(command -v ninja)" \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 \
    -DLLVM_PATH="$SRC" \
    -DLIBUNWIND_ENABLE_SHARED=OFF -DLIBUNWIND_ENABLE_STATIC=ON \
    -DLIBUNWIND_ENABLE_ASSERTIONS=OFF -DLLVM_INCLUDE_TESTS=OFF \
    -DCMAKE_BUILD_TYPE=Release > "$WORK/configure.log" 2>&1
cmake --build "$WORK/build" --target unwind_static -j "$(nproc)" > "$WORK/build.log" 2>&1

# The standalone build does not compile the aarch64 register save/restore
# assembly; the NDK's archive has it, and it carries no MTE instructions, so
# take those two members from there.
echo "[4/4] installing into the NDK"
mkdir -p "$WORK/merge" && cd "$WORK/merge"
ar x "$ARCHIVE" UnwindRegistersRestore.S.o UnwindRegistersSave.S.o
cp "$WORK/build/lib/libunwind.a" .
ar r libunwind.a UnwindRegistersRestore.S.o UnwindRegistersSave.S.o
[ -f "$ARCHIVE.orig" ] || cp "$ARCHIVE" "$ARCHIVE.orig"
cp libunwind.a "$ARCHIVE"

echo
echo "installed $ARCHIVE"
echo "now rebuild the engine and run both gates:"
echo "  tools/find_mte_instructions.py --expect-none <engine>/libpes17.so"
echo "  tools/find_lse_instructions.py --require-dispatch <engine>/libpes17.so"
