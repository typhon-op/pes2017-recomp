#!/bin/bash
# Put the toolchain this checkpoint was built with at the paths its build tree
# expects.
#
#   checkpoint/toolchain-setup.sh
#
# The restored build-android/ has /tmp/tc/ndk and /tmp/tc/zig written into its
# CMakeCache and its compiler commands. Those paths are what this script
# recreates, so a restored tree needs no reconfigure.
#
# Installed:
#   /tmp/tc/ndk            Android NDK r28c (28.2.13676358), the one that built
#                          the engine: clang, lld, llvm-strip, libc++_shared.so
#   /tmp/tc/zig            zig 0.13.0, the host clang the recompiler needs
#   /tmp/tc/zigcc          zig cc  (host C compiler for build.sh)
#   /tmp/tc/zigcxx         zig c++ (host C++ compiler for build.sh)
#   /tmp/tc/zigcc-host     zig cc  -mno-avx512f (host compiler for XenonRecomp)
#   /tmp/tc/zigcxx-host    zig c++ -mno-avx512f
#   /tmp/venv              cmake, ninja, capstone, pyelftools for build.sh
#
# Nothing is written outside /tmp/tc and /tmp/venv.
set -euo pipefail

TC=/tmp/tc
NDK_ZIP=https://dl.google.com/android/repository/android-ndk-r28c-linux.zip
ZIG_TXZ=https://ziglang.org/download/0.13.0/zig-linux-x86_64-0.13.0.tar.xz

mkdir -p "$TC" /tmp/dl

say() { printf '%s\n' "$*"; }

# ---- NDK r28c -------------------------------------------------------------
if [ ! -f "$TC/ndk/source.properties" ]; then
    say "downloading NDK r28c (about 700 MB)"
    [ -f /tmp/dl/android-ndk-r28c-linux.zip ] || \
        curl -fL --retry 3 -o /tmp/dl/android-ndk-r28c-linux.zip "$NDK_ZIP"
    rm -rf "$TC/ndk" /tmp/dl/ndk-unpack
    mkdir -p /tmp/dl/ndk-unpack
    unzip -q /tmp/dl/android-ndk-r28c-linux.zip -d /tmp/dl/ndk-unpack
    mv /tmp/dl/ndk-unpack/android-ndk-r28c "$TC/ndk"
fi
grep -q 'Pkg.Revision = 28.2.13676358' "$TC/ndk/source.properties" || {
    say "ERROR: $TC/ndk is not NDK 28.2.13676358 (r28c)"; exit 1; }

# ---- zig 0.13.0 -----------------------------------------------------------
if [ ! -x "$TC/zig/zig" ]; then
    say "downloading zig 0.13.0 (about 45 MB)"
    [ -f /tmp/dl/zig.tar.xz ] || curl -fL --retry 3 -o /tmp/dl/zig.tar.xz "$ZIG_TXZ"
    rm -rf "$TC/zig" /tmp/dl/zig-unpack
    mkdir -p /tmp/dl/zig-unpack
    tar -xJf /tmp/dl/zig.tar.xz -C /tmp/dl/zig-unpack
    mv /tmp/dl/zig-unpack/zig-linux-x86_64-0.13.0 "$TC/zig"
fi
[ "$("$TC/zig/zig" version)" = 0.13.0 ] || { say "ERROR: zig is not 0.13.0"; exit 1; }

write_wrapper() {  # name, compiler, extra flags
    printf '#!/bin/sh\nexec /tmp/tc/zig/zig %s %s"$@"\n' "$2" "$3" > "$TC/$1"
    chmod +x "$TC/$1"
}
write_wrapper zigcc      cc  ''
write_wrapper zigcxx     c++ ''
write_wrapper zigcc-host cc  '-mno-avx512f '
write_wrapper zigcxx-host c++ '-mno-avx512f '
# -mno-avx512f: the host CPU has no usable AVX-512 and xxHash's build assumes it.

# ---- cmake / ninja / python deps -----------------------------------------
if [ ! -x /tmp/venv/bin/cmake ]; then
    say "creating /tmp/venv with cmake, ninja, capstone, pyelftools"
    python3 -m venv /tmp/venv
    /tmp/venv/bin/pip -q install --upgrade pip
    /tmp/venv/bin/pip -q install cmake ninja capstone pyelftools
fi

say "toolchain ready:"
say "  NDK  $("$TC/ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/clang" --version | head -1)"
say "  zig  $("$TC/zig/zig" version)"
say "  cmake $(/tmp/venv/bin/cmake --version | head -1)"
say "  ninja $(/tmp/venv/bin/ninja --version)"
