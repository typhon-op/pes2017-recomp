# PES 2017 recomp — session checkpoints

Everything needed to resume without rebuilding anything.

## tfix22 (current, 2026-12-11, versionCode 68)

Archive: **`pes17-tfix22-checkpoint-2026-12-11-vc68.tar.zst`**, 910,975,399 B,
SHA-256 `6a4a3d12bfc382380a50633362e7e8a4e027a46f3bdbfaca8996da88980ef7c9`,
storage.to <https://storage.to/lOqczFxS6> (GoFile twin `https://gofile.io/d/i6lX1EG3`;
the GoFile API refused a guest download from this machine). It is cut from branch
`tfix22`, commit `78dd925dc0d39e7ead570ec686fc6f2d770005bd`, and holds `ppc/`
(1,420 files, `balanced`), the whole `build-android/` tree (1,673 objects,
`libppc_recomp.a` `5897de52…`), `build-tests/` (34 tests), the stripped engine
`b9b8c1c0…` (the exact library in the approved APK), the unstripped link
`549a9eec…`, and `apk/app-debug.apk` (`25e3d805…`, 59,091,499 B). Read
`checkpoint/README-tfix22.md` inside the archive. It was built at
`/workspace/chats/605ccb25728da10a1a903b47`, so a `ninja` run anywhere else treats
every edge as stale; package with `-PprebuiltNative`, or relink from the existing
`libppc_recomp.a` plus the changed runtime units instead.

## Task T-ST1 and this checkpoint

The fresh-install startup work (T-ST1, plan section T-ST1) is app-only: Kotlin in
`android/app/src/main`, one `exit` view in `view_back_bar.xml`, and JVM tests in
`android/app/src/test`. It changes no native source, so it needs **no engine rebuild** and
does not invalidate this checkpoint. Package its APK with `-PprebuiltNative` from
`engine/libpes17.so` (`b9b8c1c0…`). The engine relink (T-G1, T-F1) still comes last and
still resumes from this checkpoint's `libppc_recomp.a` and `ppc/`.

The round-4 decisions (Exit and Back, reuse of the existing all-files button, `Try again`
and `View log`, and routing on `installed` rather than `seenWelcome`) change no native file
and no build input, so this checkpoint stays valid and reusable as it is.

## Competitor driver review (2026-12-11, tfix22)

Read-only. The owner's APK (134,399,798 B, `2825a342…`, `com.pes2018.port`
1.0-06.12.1803) uses the same adrenotools mechanism as v70, with no family-specific
loader: family comes from `GL_RENDERER`, packages are imported with shallow checks, and
`PES_GPU_DRIVER` is passed in `config.txt`. Full text: plan §10. It changes no source,
build input or driver, so this checkpoint and the v70 APK stay valid. Two app-side tasks
were added (post-crash revert prompt, curated source list) and the PowerVR statement was
corrected: `JimVulkan/img-pvr` v1.0.0 exists (GE8320, DDK 1.11) but stays recognition-only.

## Vendor driver backends (2026-12-11, tfix22)

Investigation and planning only, in `docs/PLAN_2026-12-11_BASELINE_GRAPHICS_WHEELS.md`
§8 (findings) and §9 (tasks T-DRV0, T-M1, T-M2, T-PV1, T-X1, T-DRV3, T-DRV4, T-DRV5).
No native source, Gradle source or driver binary changed, so this checkpoint and the v70
APK stay valid and no rebuild is needed for it. The v70 APK packaged the seven
`lib/arm64-v8a` libraries listed in `PROJECT_HANDOFF.md` §7.10 and no `assets/drivers/`.
When the vendor backends are implemented they are app-side; the engine rebuild (T-P1 stage
2) is still the last phase.

## tfix21 (2026-12-09)

Archive: **`pes17-tfix21-checkpoint-2026-12-09-vc63.tar.zst`**, 570,046,687 B,
SHA-256 `5cbe1234446ccbab4559397feb9a21dc0013cd1f86c45ced403e7dab7848b05a`,
GoFile <https://gofile.io/d/TOIzptyM>. It carries the engine rebuilt from the XEX (`763087fb…`), the stripped and
unstripped libraries, `libppc_recomp.a`, the 1,420 generated sources, the whole
`build-android/` tree, and the versionCode 63 apk (`24709edd…`). Restore steps,
hashes and the one path caveat: **`checkpoint/README.md`**; the scripts are
`checkpoint/restore.sh` and `checkpoint/toolchain-setup.sh`.

## tfix8 (2026-12-01)

Archive: **`pes17-tfix8-checkpoint-2026-12-01-vc62.tar.zst`** -- the engine
rebuilt from the XEX, the versionCode 62 / `V0.2.5-native` pin, and the
`ENGINE_SOURCE=tree` fallback that keeps a build working while the pin has no
release asset. Two older archives are the same code before the version bump
(`...-native`) and before the engine was built (`...2026-12-01`). Branch
`tfix8`, on top of `264cc44`.

| Path in the archive | What it is |
|---|---|
| `repo/pes17-tfix8.bundle` | Every ref of the checkout (`git bundle`), so `git clone` restores the branch at its HEAD. |
| `repo/tree/` | The working tree as files: `runtime/`, `tests/`, `android/` sources and build scripts, `docs/`, `patches/`, `CMakeLists.txt`, `build.sh`, `Makefile`, both markdown handoffs. |
| `engine/built/libpes17.so` | **The engine rebuilt from the XEX**, stripped: 139,422,208 B, `cf336cf9...`. This is the engine in the APK. |
| `engine/built/libpes17-unstripped.so` | The same build before stripping: 463,181,936 B, `e53b8fa9...`, with its symbols. |
| `engine/reference/libpes17.so` | The V0.2.4 reference engine, 139,437,904 B, `0f23d706...`, kept as the fallback and for comparison. |
| `engine/reference/libc++_shared.so` | Its C++ runtime, 1,253,544 B, `cd617628...` (byte-identical to the NDK r28c one used here). |
| `ppc/` | The 1,420 generated C++ files (478 MB) and `PROFILE`, produced from `default.xex`. Regenerable by `build.sh`, but shipping it saves the recompile. |
| `logs/` | `pes-recomp.log`, `pes-native-build.log`, `gradle-test.log`, `gradle-apk*.log`, `ctest.log`, `ninja.log` from this session. |
| `HASHES.txt` | SHA-256 of both apks (debug and unsigned release, versionCode 62), both engines, the xex and the archive itself. |
| `GIT-HEAD.txt`, `ENVIRONMENT.txt` | The commit this was cut from, and the cores / RAM / disk / tool versions actually available. |
| `CHECKPOINT-RESUME.md`, `PROJECT_HANDOFF.md` | These documents. |

**Not in it, on purpose:** the retail `default.xex` (copyright; re-supply it and
check `b914ec9a...`), and `build-android/` (2.0 GB of CMake/Ninja state: 659 MB
of objects, the static archive and the linked library). It is pure build output:
with `ppc/` restored it rebuilds in ~50 minutes with the command below, and the
finished library is already in `engine/built/`.

Restore:

```bash
git clone /path/to/repo/pes17-tfix8.bundle pes17-recomp
cd pes17-recomp && git checkout tfix8
cp -r /path/to/checkpoint/ppc .            # generated C++, 1,420 files
# Gradle, if the machine is new:
export JAVA_HOME=$HOME/toolchain/jdk-17 ANDROID_HOME=$HOME/toolchain
mkdir -p /tmp/prebuilt/arm64-v8a
cp /path/to/checkpoint/engine/built/libpes17.so /tmp/prebuilt/arm64-v8a/
cp /path/to/checkpoint/engine/reference/libc++_shared.so /tmp/prebuilt/arm64-v8a/
cd android && ./gradlew :app:testDebugUnitTest :app:assembleDebug -PprebuiltNative=/tmp/prebuilt
```

`-PprebuiltNative` wants a directory holding `arm64-v8a/libpes17.so` and
`arm64-v8a/libc++_shared.so`. Swapping `engine/built` for `engine/reference` in
that copy is how the fallback engine is packaged instead.

To rebuild the library from `ppc/` rather than use the archived one:

```bash
export ANDROID_NDK_ROOT=$HOME/toolchain/android-ndk-r28c
cmake -S . -B build-android -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE=$ANDROID_NDK_ROOT/build/cmake/android.toolchain.cmake \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_shared \
  -DPES17_DIAGNOSTICS=OFF -DPES17_USE_SDL=OFF -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_CXX_FLAGS_RELEASE="-O2 -DNDEBUG"
ninja -C build-android -j3 pes17          # ~50 min at 4 cores, peak RSS ~1.3 GB
```

Regenerating `ppc/` from the XEX (needs the game, `~/dl/xex/default.xex`):

```bash
RECOMPILE_ONLY=1 GAME=$HOME/dl/xex PROFILE=balanced JOBS=4 \
  CMAKE_CC=$HOME/toolchain/zigcc CMAKE_CXX=$HOME/toolchain/zigcxx \
  CXXFLAGS="-include cstdlib" ./build.sh
```

That flag pair matters: GCC 13 refuses the vendored `XenonUtils/xbox.h`
(anonymous union members with constructors), so the host recompiler needs zig's
clang, and zig's libc++ headers need `cstdlib` force-included for the bundled fmt.

The native test tree is rebuilt the way the project documents it:

```bash
cmake -S tests -B /tmp/build-tests -G Ninja \
  -DCMAKE_C_COMPILER=$HOME/toolchain/zigcc -DCMAKE_CXX_COMPILER=$HOME/toolchain/zigcxx
ninja -C /tmp/build-tests -k 0 -j4     # bc-test fails: no Vulkan headers, expected
ctest --test-dir /tmp/build-tests -E '^bc$'
```

The native rebuild itself fits this machine: the whole engine was compiled here
on 4 cores / 8 GB in about 50 minutes. `PROJECT_HANDOFF.md` records the sizes,
hashes and the comparison against the reference engine.

## tfix6 (previous)

Branch `tfix6`, HEAD `df1ff6cbd933207e4edf390771a2e8e87aababe1`
("Lock the Snapdragon path before any low-end work lands"), pushed to
`origin/tfix6`.

## What is in this archive

| Path | What it is |
|---|---|
| `pes17-tfix6.bundle` | Every ref of the repo (`git bundle`). `git clone pes17-tfix6.bundle` restores the worktree at HEAD. |
| `tree/` | The working tree at HEAD, plain files (docs, patches, `android/`, `runtime/`, sources) so nothing depends on git being readable first. |
| `_checkpoint/pes17-native-engine-checkpoint-tfix5/` | The engine checkpoint: source, `build-android/` (CMake/Ninja tree with objects and the incremental cache), `engine6`–`engine9` prebuilt `libmain.so` sets, `MANIFEST.sha256`, `BUILD-INFO.txt`, `check-sources.sh`. |
| `android/app/build/` | The Gradle build tree as of the 0.3.4 release APK: intermediates, merged libs, R class, test results. Reused by `assembleRelease`. |
| `_kit/` | Toolchain scripts and the portable kit (`kit.tar.zst`, `kit.list`, `nsbuild.sh`, `supplied.apk`, `default.xex`). The *extracted* `_kit/resume-kit/` (2.2 GB) is deliberately left out: it is `kit.tar.zst` unpacked, and it stays in the persistent workspace. |
| `_apk/…0.3.4….apk` | The newest APK (0.3.4 / 54). Older APKs stay in the workspace only. |
| `PROJECT_HANDOFF.md`, `docs/`, `patches/` | Same as the tree, duplicated here for convenience. |

## Restore

```bash
mkdir -p ~/pes && cd ~/pes
git clone /path/to/checkpoint/pes17-tfix6.bundle pes17-recomp
cd pes17-recomp && git checkout tfix6        # exact HEAD, full history
```

Then place the build trees back where the scripts expect them:

```bash
# engine checkpoint (source + build-android + engineN libs)
mv /path/to/checkpoint/_checkpoint .          # ./_checkpoint/pes17-native-engine-checkpoint-tfix5
# android build tree (incremental, optional but avoids a full Gradle build)
mv /path/to/checkpoint/android/app/build android/app/
# toolchain, if the machine is new
mkdir -p _kit && tar -xf /path/to/checkpoint/_kit/kit.tar.zst -C _kit
```

## Build commands (unchanged from the port's own docs)

Android APK, reusing the Gradle tree (no `clean`):

```bash
cd android
JAVA_HOME=$HOME/toolchain/jdk-17 ANDROID_HOME=$HOME/toolchain \
PES17_VERSION_NAME=0.3.5 PES17_VERSION_CODE=55 \
./gradlew :app:assembleRelease \
  -PprebuiltNative=$PWD/../_checkpoint/pes17-native-engine-checkpoint-tfix5/engine9 \
  --no-daemon --max-workers=2 -x lint -x lintVitalRelease
```

Environment variables must come **before** `./gradlew`.

Engine, incremental (only touched translation units rebuild):

```bash
cd _checkpoint/pes17-native-engine-checkpoint-tfix5
cmake -S engine -B build-android -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE=$ANDROID_NDK/build/cmake/android.toolchain.cmake \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 \
  -DCMAKE_BUILD_TYPE=Release -DPES17_VULKAN_DYNAMIC=1
ninja -C build-android            # do NOT delete build-android; it holds the objects
```

Unit tests (423 tests, 0 failures at this commit):

```bash
cd android && JAVA_HOME=$HOME/toolchain/jdk-17 ANDROID_HOME=$HOME/toolchain \
  ./gradlew :app:testDebugUnitTest --no-daemon --max-workers=2
```

Native tests:

```bash
cmake -S tests -B /tmp/build-tests -G Ninja && ninja -C /tmp/build-tests -k 0
ctest --test-dir /tmp/build-tests -E '^bc$'
```

## Where the work stands

- Lowest preset (opt-in, never detected), preset-switch fix, preset-row hint,
  frame-stats pairing patch: all committed and pushed.
- Newest change is test-only: `DeviceProfileTest` locks the Snapdragon column of
  the GPU table, the High preset's values, "only Lowest turns the crowd off", and
  the unknown-GPU → Medium fallback.
- Nothing low-end is applied globally; the renderer's vendor branches
  (`pipeline.cpp:299/308` Adreno, `:466` Qualcomm, `:801` `IsMali()`) are unchanged.
- Unverified: any on-device claim (G85 30 FPS, FIFO vs mailbox, pinning A/B, the
  hint's on-screen look). No device or emulator in this environment.
- Toolchain comes from the kit: JDK 17, `build-tools/35.0.0`, NDK, `platforms`,
  all under `$HOME/toolchain` (`$ANDROID_HOME`, `$ANDROID_NDK`).

## v72 — intact checkpoint recovered, and the known-good package (2026-12-12)

**The intact checkpoint is good.** `https://gofile.io/d/i6lX1EG3` serves
`pes17-tfix22-checkpoint-2026-12-11-vc68.tar.zst`, 910,975,399 B, SHA-256
`6a4a3d12bfc382380a50633362e7e8a4e027a46f3bdbfaca8996da88980ef7c9` — the hash at
the top of this file. `zstd -t` passes; it holds 4,060,334,080 B in 16,152
entries, including `ppc/`, `build-android/` (1,712 objects), `build-tests/`,
`engine/libppc_recomp.a` `5897de52…` and `engine/libpes17.so` `b9b8c1c0…` (the
v68 engine). The `storage.to` mirror (`lOqczFxS6`) now answers **403**, so use
the GoFile link. The truncated upload described below (`raPmmbBe`) stays
unusable.

**Toolchain, as installed here (no root):** Temurin JDK 17.0.21, Android SDK
platform-35 and build-tools 35.0.0 (cmdline-tools), NDK r28c, CMake 4.5.1 and
Ninja 1.13.2 under `.toolchain/`, plus `~/.local/bin/{cmake,ninja}` from pip.
CMake needs `pes/default.xex` (`b914ec9a…`); copy it from `invest/default.xex`.

**Packaging without a native build:**

```bash
mkdir -p .toolchain/prebuilt-v64/arm64-v8a
cp <APK C>/lib/arm64-v8a/libpes17.so <APK C>/lib/arm64-v8a/libc++_shared.so \
   .toolchain/prebuilt-v64/arm64-v8a/
cd android && JAVA_HOME=../.toolchain/jdk-17.0.21.1+2 \
  ANDROID_HOME=../.toolchain/sdk PES17_VERSION_CODE=72 \
  PES17_VERSION_NAME=V0.3.1-known-good \
  ./gradlew --no-daemon :app:assembleDebug \
  -PprebuiltNative=../.toolchain/prebuilt-v64
```

Result: **`release/pes17-tfix22-v72-known-good.apk`**, 59,090,329 B, SHA-256
`6ef49194543e6ea455fcf5aad3f08803f0fe2d2f70b131bcb5faccb41fdbf331`, versionCode 72,
versionName `V0.3.1-known-good`, its `lib/arm64-v8a/libpes17.so` byte-identical to
APK C's engine (`c9e9f427…`). Tests: `:app:testDebugUnitTest`, 867 tests, 0
failures.

**Incremental native build: not usable from this archive.** The archived
`build-android/` tree can be moved here by rewriting its recorded paths, but its
`.ninja_deps` was cut when the tree was archived, so `ninja` plans a full rebuild
(1,669 edges, roughly 30 s an object on 4 cores). Reconfigure from scratch
(`cmake -S . -B build-android` with the NDK r28c toolchain, `ninja -j3 pes17`) is
the reliable way, and it costs about 50 minutes.
