# tfix21 checkpoint — 2026-12-09, versionCode 63

One archive to resume this work without rebuilding the engine:

**`pes17-tfix21-checkpoint-2026-12-09-vc63.tar.zst`** — 570,046,687 B,
SHA-256 `5cbe1234446ccbab4559397feb9a21dc0013cd1f86c45ced403e7dab7848b05a`

GoFile: <https://gofile.io/d/TOIzptyM>

The debug apk alone is also on GoFile: <https://gofile.io/d/M9T6txq5>
(59,051,471 B, `24709edd…`).

It is cut from branch `tfix21`. Everything in it is reproducible from that
branch plus the owner's `default.xex`; the archive only saves time.

## What is in it

| Path | What it is |
|---|---|
| `engine/libpes17.so` | **The engine.** 139,514,160 B, `763087fb6b46e2ef…`. Built from the owner's `default.xex` by the `tfix21` tree, stripped with `llvm-strip --strip-unneeded`. This is the library the apk ships. |
| `engine/libpes17-unstripped.so` | The same link before stripping, 459,617,504 B, `8bc25f80db371172…`, with symbols for a crash trace. |
| `engine/libppc_recomp.a` | The 1,673 guest objects as one static archive, 670 MB. This is the ~50 minutes of compiling the archive saves. |
| `engine/libc++_shared.so` | NDK r28c's C++ runtime, `cd6176284…`, byte-identical to the one in the apk. |
| `ppc/` | The 1,420 generated guest sources (478 MB) from XenonRecomp, profile `balanced`, 0 jump-table errors. |
| `build-android/` | The CMake/Ninja tree: `build.ninja`, `CMakeCache.txt`, `_deps`, `.ninja_deps`, `.ninja_log` and all object files. Its `libpes17.so` and `libppc_recomp.a` are in `engine/` instead, so they are stored once. |
| `apk/app-debug.apk` | Debug container, 59,051,471 B, `24709edd…`, versionCode 63 / `V0.2.5-native`. `lib/arm64-v8a/libpes17.so` inside it hashes to `763087fb…`. |
| `checkpoint/` | This file and the two scripts. |

Not in it, on purpose: the retail `default.xex` (re-supply it, it must hash to
`b914ec9a1abb3a9b42a64255b6aa8ff27312da126f7c18f8c880106b832779e6`), the Android
SDK/JDK (install them as usual), `android/app/build/` (Gradle intermediates, ~10
minutes to recreate), and the NDK and zig binaries — `toolchain-setup.sh`
downloads them to the exact paths the build tree names.

## Restore

```bash
git clone https://github.com/typhon-op/pes2017-recomp.git
cd pes2017-recomp && git checkout tfix21

tar --zstd -xf /path/to/pes17-tfix21-checkpoint-2026-12-09-vc63.tar.zst \
    -C . ppc build-android engine apk
checkpoint/restore.sh /path/to/pes17-tfix21-checkpoint-2026-12-09-vc63.tar.zst .
```

`restore.sh` also copies `engine/libpes17-unstripped.so` and
`engine/libppc_recomp.a` back into `build-android/`, checks the two hashes, and
installs the toolchain with `toolchain-setup.sh` if `/tmp/tc` is missing.

### Where to place the files

| Archive path | Goes to | Notes |
|---|---|---|
| `ppc/` | `<checkout>/ppc/` | Generated sources. `CMakeLists.txt` globs this directory. |
| `build-android/` | `<checkout>/build-android/` | The CMake/Ninja tree. |
| `engine/` | `<checkout>/engine/` | Not a build input; a shelf for the finished library. |
| `apk/` | `<checkout>/apk/` | The container that was uploaded to GoFile. |
| `checkpoint/` | `<checkout>/checkpoint/` | These scripts, also in git. |

### One caveat that matters

`build-android/build.ninja` and `.ninja_deps` hold the absolute path this tree
was built at, `/workspace/chats/c212292931dea08b795b887f`. Restored to that
path, `ninja -C build-android` does nothing (the tree is up to date) and an edit
to a runtime source costs one compile and a link. Restored anywhere else, the
guest objects are still there and the engine is still built, but ninja treats
every object as stale and a `ninja` run recompiles all 1,681 edges (~50 min on 4
cores). Starting a fresh build directory costs the same. So:

- to **package an apk**: use `engine/libpes17.so` with `-PprebuiltNative`; no
  engine build at all;
- to **change the engine**: reconfigure `build-android` and accept the ~50 min,
  or restore this chat's workspace, which is already at that path.

## Hashes

| File | Bytes | SHA-256 |
|---|---|---|
| `engine/libpes17.so` | 139,514,160 | `763087fb6b46e2efd2365326ecdeb6da145af86a4b45bc409b3ecb68d69de2f6` |
| `engine/libpes17-unstripped.so` | 459,617,504 | `8bc25f80db3711722bf84c8fd7b6882a86dc51d6ad09e0c8fa7b1e6cdd18355a` |
| `apk/app-debug.apk` | 59,051,471 | `24709edd19bae8ec430c35bf993edbd5d6982404f6366210ad2e8162001a04f7` |
| `default.xex` (not shipped) | 32,493,568 | `b914ec9a1abb3a9b42a64255b6aa8ff27312da126f7c18f8c880106b832779e6` |

## Toolchain the tree expects

`checkpoint/toolchain-setup.sh` installs these and nothing else changes:

| Path | What |
|---|---|
| `/tmp/tc/ndk` | Android NDK r28c, 28.2.13676358 |
| `/tmp/tc/zig` | zig 0.13.0 |
| `/tmp/tc/zigcc`, `zigcxx` | `zig cc` / `zig c++`, for `build.sh` |
| `/tmp/tc/zigcc-host`, `zigcxx-host` | the same with `-mno-avx512f`, for XenonRecomp |
| `/tmp/venv` | cmake 4.5.1, ninja, capstone, pyelftools |

JDK 17 and the Android SDK (platform 35, build-tools 35.0.0) are separate: put
them under `$HOME/toolchain/jdk-17` and `$HOME/toolchain/sdk`, then build with

```bash
JAVA_HOME=$HOME/toolchain/jdk-17 ANDROID_HOME=$HOME/toolchain/sdk \
  ./gradlew :app:assembleDebug --no-daemon --no-parallel --max-workers=1
```

Gradle needs that heap limit on a 8 GB machine:
`-Dorg.gradle.jvmargs="-Xmx1400m -XX:MaxMetaspaceSize=512m -Dfile.encoding=UTF-8"
-Dkotlin.daemon.jvm.options=-Xmx900m`.
