# Fresh session: build the engine and the APK, then validate on the phones

This is the entry point for a session that has this branch but not the conversation
that produced it. Read it top to bottom once; then follow §5 and §6 to build.

The session that wrote this had no NDK, JDK or Android SDK and no checkpoint in the
tree, so it left **no native library and no APK**. Both exist as of 2026-12-01 — they
were built from this branch at `5b49966` and frozen in the checkpoint archive below.
Everything after that section is still the shortest path to rebuilding them, plus the
checks that say whether they contain the new code.

---

## Checkpoint archive (2026-12-01)

| | |
| --- | --- |
| Archive | `pes17-engine-checkpoint-2026-12-01-r3.tar.zst` (159,506,497 B, zstd; 758,405,120 B unpacked, 3,416 files checksummed) |
| Download (page) | <https://gofile.io/d/cmCLLsB8> |
| Download (direct, verified) | <https://x0.at/Ehce.zst> |
| SHA-256 | `68922d34667a433f61c82cfdf0269acc1343bab16d22bc5fe1735f90063852c0` |
| MD5 | `e163f4b175b335f1f556fc6bf18825bb` |
| Supersedes | r2 (`121b293a…`, <https://x0.at/t8BH.zst>, <https://gofile.io/d/ABm4yiAZ>): the **engine, the generated tree and the release APK are byte-identical**; r3 replaces `tree/` with the branch head `8b413a8`, adds `apk/APK-DEBUG.txt` (the debug build's hash and link) and `SIGNALS-STATUS.md` (the ball-carrier / possession / facing work abandoned with no code change, and where to restart it) |
| Source commit | tree `8b413a8`; engine compiled from `5b49966` -- nothing under `runtime/` changed after it |
| Engine | `libpes17.so`, 156,360,464 B, sha256 `bfda68114b8d9c8f6f65054d190bc211c3aea24195c4fd914313a9c935ee2742` |
| APK inside | `pes17-V0.2.5-native-unsigned.apk`, 55,529,476 B, sha256 `8d524bb10ca9dc108ea4d1545dca946742669cf47b971e9c9e5f3d38d8c264f0`, versionCode 62, versionName V0.2.5, unsigned |
| Debug APK (not inside) | `pes17-V0.2.5-debug.apk`, 63,756,734 B, sha256 `5b94b61ca995cfa15c3bbb6974196060110f8606e3e22789d63e04120cc041d2`, versionCode 62, versionName V0.2.5-debug, Android debug key: <https://gofile.io/d/Y3Rnw9JL>. Built after the archive was frozen, so it is the one to install; the run that checks it is in [PROJECT_HANDOFF.md](PROJECT_HANDOFF.md#v025-apks-the-unsigned-release-and-the-debug-build-2026-12-01) |

The archive carries the tracked tree at that commit, the **1,420 generated `ppc/`
units** (so no disc is needed to relink), the exact `config/` inputs they were made
with, `third_party/libadrenotools` at `8fae8ce`, the built engine, the unsigned APK,
the build logs, `scripts/` and `ENGINE_CHECKPOINT_README.md`. The game image is
**not** in it (it is the player's own file); the disc hash is passed on the CMake
command line instead, as CI does.

Resume:

```bash
tar -I zstd -xf pes17-engine-checkpoint-2026-12-01-r3.tar.zst
cd pes17-engine-checkpoint-2026-12-01-r3
sha256sum -c CHECKSUMS.sha256 | tail -3    # 3,416 files
export ANDROID_NDK=$HOME/android-ndk-r28c        # 28.2.13676358
scripts/resume.sh                                # ~25 min at -j4; prints the engine sha256
```

Verified in the session that made it: the archive extracts clean, all 3,427 inner
checksums verify, the CMake configure step and two real compilation units (one
`ppc/` unit, one `runtime/` unit) run from the extracted copy, and the download link
returns a file with the same sha256. A **full 1,664-edge rebuild from the archive was
not re-run to completion**: it was started from the published link (it resumed from
the preserved objects at 115/1,379 edges with 0 errors and was then stopped by
request), while the identical command completed once in that session and produced the
engine hash above. No device has run either the engine or the APK.

### BC fallback verification (2026-12-01)

The BC (block-compression) fallback improvements were checked against the built
binaries, not assumed from the sources: `ENGINE_CHECKPOINT_README.md` §8 has the full
table. Both pieces of BC work are in the new engine — `58ba347`'s BC1/BC2/BC3 → ASTC
4x4 transcoder, RGBA8 decode, host swizzle and timing counters (also in the v0.2.4
engine, `0f23d706…`), and `4dfc5f3`'s BC4 → R8, BC5 → R8G8, `BcPath`/`ChoosePath`,
`PES17_ADRENO_BC=dxt1` and the upload diagnostics (absent from v0.2.4, present here —
proved by distinctive strings that occur only in the new `libpes17.so`). `bc_decoder_test`
passes 513,330 checks / 0 failures on this commit. Nothing was missing and nothing had
to be restored.

---

## 1. Where the work is

| What | Value |
| --- | --- |
| Repository | `github.com/typhon-op/pes2017-recomp` |
| Branch | `freebuff/a24508401c1d22652a62c3ef` |
| Work commit | see `HANDOFF-COMMIT` at the end of this file (the commit that carries the source changes) |
| Historical baseline | `tfix6` = `df1ff6cbd933207e4edf390771a2e8e87aababe1` ("Lock the Snapdragon path before any low-end work lands"); V0.2.4 is built from it |
| Engine checkpoint | `_checkpoint/pes17-native-engine-checkpoint-tfix5/` (engine source `4e2a680`), **not in this repository** -- restore it per `CHECKPOINT-RESUME.md` |
| App package | `com.pes2017.recomp` |
| ABI | `arm64-v8a` only |

The engine is *not* built from this repository. This repository carries the port:
`runtime/` here is the checkpoint's engine tree plus the port's changes, and the
engine's own sources live in the checkpoint. **Every `runtime/` file this branch
touched has to be copied into the checkpoint before the engine is built** -- §4 does
it with one script, and the script also tells you when the two have drifted.

## 2. What changed in this branch (and why)

The full reasoning is in the files themselves; this is the map.

### Stability

| File | Change | Why |
| --- | --- | --- |
| `runtime/gpu/vulkan/writeback_policy.h` | Rewritten: an effect needs **30 consecutive frames** or **40 resolves in 60**; its resolves are **held** and flushed when the run stops; every reset only ever permits a write-back (2 idle frames, size change, frame going backwards, match-flow change, `no_writeback_cap`). | The shipped cap of twelve resolves *per run* left every kit after the twelfth reading zeroed guest memory (black players). The rule after it dropped the ambiguous frame instead of writing it. Now a composition that begins the very next frame after an effect at the same size still lands. |
| `runtime/gpu/vulkan/renderer_resolve.cpp` | Holds `HeldWriteBack` entries per destination, flushes them from `FlushHeldWriteBacks` each frame, resets on a match-flow change (`ResetWriteBackUsesOnFlowChange`). | Plumbing for the above. A held frame is only copied out if the resolve copy still holds it, which is how an effect's interior is told from a composition without guessing. |
| `runtime/gpu/vulkan/pipeline.{h,cpp}` | `TimedOut(where)` and `Hung()`; a missed fence is treated as a lost device. | A GPU that will not signal a fence in seconds will not signal the next one, and the command buffers/staging/images it names can never be reused. |
| `runtime/gpu/vulkan/renderer_frame.cpp` | `WaitForSlot` leaves the slot `inFlight` on a timeout, `RetireBeforeDestroy` documented, `CurrentSubmission()` added. | Clearing `inFlight` on a timeout is what would let the next frame record into a pending command buffer. |
| `runtime/gpu/vulkan/renderer_targets.cpp` | Set-up fence bounded (2 s, then 5 s) and a miss is `TimedOut`, not an unbounded wait. | The set-up command buffer is one object for the run; it is never recorded into again after a miss. |
| `runtime/gpu/vulkan/renderer_diagnostics.cpp` | Dump/read-back fences bounded; a lost copy **leaks** its buffer instead of freeing one the GPU may still read. | It used to free the buffer the pending copy was reading. |
| `runtime/gpu/vulkan/texture_cache.cpp` | Upload fence bounded, staging quarantined after a miss, command pool poisoned, and eviction now keeps only images whose bound submission has **completed** (`lastBoundSerial` vs `CompletedSubmission()`). | A texture a live submission samples must never be freed; a frame count cannot say that when the GPU is behind. |
| `runtime/gpu/vulkan/renderer.{h,cpp}` | `CurrentSubmission()` accessor (+ the non-Vulkan stub). | What the texture cache stores per bind. |

### Gameplay-state signals

| File | Change |
| --- | --- |
| `runtime/game_signals.h` | **New.** Versioned snapshot (v1), derivation rules (facing, movement, possession, attacking direction), seqlock store, packed wire format. |
| `runtime/game_signals.cpp` | **New.** Producer: one sample per player-1 pad poll; reads the title's client chain when it is derived; publishes; the seam for possession/attacking direction. |
| `runtime/kernel/input.cpp` | `signals::Sample()` on player 1's poll. |
| `runtime/android/jni.cpp` | `nativeGameSignals(jlongArray) -> version`. |
| `android/.../NativeBridge.kt`, `GameSignals.kt` | **`GameSignals.kt` is new.** The app's side: field order, enums, `read()`. |
| `docs/game-signals-interface.md` | **New.** Exact interface, units, coordinates, threading, how to fill the rest. |

The interface is *delivered*; most of its fields are UNKNOWN in this build, because
the title's pose chain (`runtime/title.h`, five constants) and its match structures
have not been traced. That is documented, not hidden: `§5` of the interface doc says
exactly what to derive to turn each group on.

### Tests and docs

`tests/writeback_policy_test.cpp` (91 checks), `tests/game_signals_test.cpp` (**new**,
59 checks) and `tests/CMakeLists.txt`; `docs/performance.md` (the write-back and
eviction sections, the device list), `docs/device-validation.md` (section 6, the
Galaxy S21), `docs/game-signals-interface.md` (new), `PROJECT_HANDOFF.md`.

## 3. Host checks (already run; re-run them before building)

No engine, disc or phone needed:

```bash
cmake -S tests -B /tmp/build-tests -G Ninja
ninja -C /tmp/build-tests -k 0
ctest --test-dir /tmp/build-tests --output-on-failure
```

Measured in the session that wrote this, by compiling each check on its own with
`g++ -std=c++20 -Iruntime`:

| Check | Result |
| --- | --- |
| `writeback_policy` | 91 checks, 0 failures |
| `game_signals` | 59 checks, 0 failures (also at `-O2`, five runs) |
| `cpu_topology` | 36 checks, 0 failures |
| `frame_stats` | 29 checks, 0 failures |
| `match_state` | 43 checks, 0 failures |
| `game_phase` | 19 checks, 0 failed |
| `bc_decoder` | 513,330 checks, 0 failures (needs `bc_decoder.cpp` + `texture_formats.cpp` and the Vulkan headers) |

Syntax checks (no link, Vulkan headers only):

```bash
g++ -std=c++20 -fsyntax-only -DPES17_HAVE_VULKAN=1 -DPES17_ANDROID=1 -Iruntime \
    -I<vulkan-headers>/include runtime/gpu/vulkan/renderer_resolve.cpp
# likewise renderer_frame.cpp, texture_cache.cpp, game_signals.cpp
```

Clean for `renderer_resolve.cpp`, `renderer_frame.cpp`, `texture_cache.cpp`,
`game_signals.cpp`. `renderer_resolve.cpp` does **not** compile without
`PES17_ANDROID` -- `Swap()`'s `android::GetPaths()` calls at the `no_writeback_cap`
check are outside the `#ifdef` -- which is a pre-existing desktop-build break, left
untouched.

## 4. Restore the checkpoint and sync this branch into it

```bash
# 1. the checkpoint (see CHECKPOINT-RESUME.md for the archive layout)
mkdir -p ~/pes && cd ~/pes
git clone git@github.com:typhon-op/pes2017-recomp.git repo
cd repo && git checkout freebuff/a24508401c1d22652a62c3ef
mv /path/to/checkpoint/_checkpoint .
ls _checkpoint/pes17-native-engine-checkpoint-tfix5/engine/runtime

# 2. carry every runtime change into the engine tree (and report drift)
tools/sync-engine-sources.sh _checkpoint/pes17-native-engine-checkpoint-tfix5 --check
tools/sync-engine-sources.sh _checkpoint/pes17-native-engine-checkpoint-tfix5

# 3. if the checkpoint has no ppc/ sources, generate them (they come from the disc)
ls _checkpoint/pes17-native-engine-checkpoint-tfix5/engine/ppc | head
#   missing? the checkpoint's check-sources.sh and the root build.sh generate them:
#   ./build.sh does it from pes/default.xex (extracted from the ISO by tools/);
#   without the ISO there is nothing to generate them from, and the engine cannot
#   be linked. Do not try to fake them.
```

`tools/sync-engine-sources.sh` lists exactly the files it copies, and exits non-zero
if the checkpoint already differs (in `--check` mode) or if a source is missing.

## 5. Build the engine

Toolchain (from the kit; see `CHECKPOINT-RESUME.md`):

```bash
export JAVA_HOME=$HOME/toolchain/jdk-17
export ANDROID_HOME=$HOME/toolchain
export ANDROID_NDK=$ANDROID_HOME/ndk/<version>
```

Incremental CMake/Ninja build of the checkpoint (do **not** delete `build-android`;
it holds the objects and the compiler cache):

```bash
cd _checkpoint/pes17-native-engine-checkpoint-tfix5
cmake -S engine -B build-android -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE=$ANDROID_NDK/build/cmake/android.toolchain.cmake \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 \
  -DCMAKE_BUILD_TYPE=Release -DPES17_VULKAN_DYNAMIC=1 -DPES17_DIAGNOSTICS=ON
ninja -C build-android
ls -l build-android/libpes17.so
sha256sum build-android/libpes17.so          # record this
```

`-DPES17_DIAGNOSTICS=ON` is the **device-validation** build: it is what logs
`fstats:`, `resolve:`, `textures:`, `stutter:` and the thread dumps the phone
profiles need. The shipping build is the same command with `-DPES17_DIAGNOSTICS=OFF`
(or `./build.sh`, which is what `release_engine.sh` calls); a shipping engine logs
none of it and must not be used for a device report.

The port's own one-liner, if the checkpoint's `build.sh` is present:

```bash
DIAGNOSTICS=1 ./build.sh      # checkpoint library with the log lines
./build.sh                    # the shipping engine
```

## 6. Build the APK **with the engine you just built**

The APK is built by Gradle from *this repository*. `-PprebuiltNative=<dir>` packages
a native library instead of building one, and the directory must contain
`arm64-v8a/libpes17.so` and `arm64-v8a/libc++_shared.so`.

```bash
cd <this repo>
mkdir -p _checkpoint/engine-audit/arm64-v8a
cp _checkpoint/pes17-native-engine-checkpoint-tfix5/build-android/libpes17.so \
   _checkpoint/engine-audit/arm64-v8a/
cp $ANDROID_NDK/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so \
   _checkpoint/engine-audit/arm64-v8a/

cd android
JAVA_HOME=$HOME/toolchain/jdk-17 ANDROID_HOME=$HOME/toolchain \
PES17_VERSION_NAME=0.2.4-audit PES17_VERSION_CODE=62 \
./gradlew :app:assembleRelease \
  -PprebuiltNative=$PWD/../_checkpoint/engine-audit \
  --no-daemon --max-workers=2 -x lint -x lintVitalRelease
```

Expected output: `android/app/build/outputs/apk/release/app-release.apk`
(an **unsigned release** APK; the project signs nothing in CI either).
Package `com.pes2017.recomp`, ABI `lib/arm64-v8a/`, `versionName 0.2.4-audit`,
`versionCode 62`. The version numbers are deliberate: a validation build must not
look like a release to the updater, and 62 is above the released 61 so it installs
over V0.2.4.

### Verify the APK carries the **new** engine, not the pinned prebuilt

This is the check that the whole handoff exists for -- the pinned prebuilt engines
(`engine6`..`engine9`, and the one inside V0.2.4, sha256 `0f23d706...`) do not
contain any of these fixes:

```bash
cd <this repo>
unzip -p android/app/build/outputs/apk/release/app-release.apk lib/arm64-v8a/libpes17.so \
  | sha256sum
# must equal the sha256 of build-android/libpes17.so recorded in §5

# and the new interface must be in the shipped library:
unzip -p android/app/build/outputs/apk/release/app-release.apk lib/arm64-v8a/libpes17.so \
  > /tmp/libpes17.so
tools/engine_symbols.sh /tmp/libpes17.so | grep -i nativeGameSignals   # present
strings -a /tmp/libpes17.so | grep -c 'the match flow is'              # >= 1 (new log line)
strings -a /tmp/libpes17.so | grep -c 'signals: gameplay state v1'     # 1 (new log line)
```

If `nativeGameSignals` is absent, or the two strings are not there, the APK was
built with `-PprebuiltNative=<engineN>` instead of the folder from §6, or Gradle
reused a cached `jniLibs` merge: `./gradlew :app:clean` and rebuild, and check the
`sha256` again. Do not ship it on the strength of the version number alone.

## 7. Install and validate

```bash
adb install -r android/app/build/outputs/apk/release/app-release.apk
adb shell am force-stop com.pes2017.recomp
```

The order, and what each run answers (full profiles in `docs/device-validation.md`):

1. **POCO F1 (SD845/Adreno 630)** -- `pinning:` must say
   `clusters prime 0xF0 perf 0xF0 worker 0x0F ... from capacity`. Then the loading
   stall: the whole of a cold launch to the first match, with the last ten lines if
   it stops.
2. **Galaxy S21** -- identity first: `ro.product.model` and the app's
   `vulkan: device` line. Exynos 2100/Mali-G78 MP14 and Snapdragon 888/Adreno 660
   are different phones; record which one ran. Same capture as the POCO F1.
3. **Black kits/players** -- the write-back A/B on either Adreno: one run as built,
   one with `adb shell touch .../files/no_writeback_cap` (every resolve written
   back). `resolve: ... is a screen effect after N resolves in 60 frames` should be
   *absent* in the second run; kits should look the same in both. A kit that is
   black in the first and correct in the second is a write-back decision; a kit
   black in both is somewhere else.
4. **Freezes** -- `textures:` eviction bursts, `fstats:` windows, `stutters:` with
   Developer tools on, and whether the log ends with
   `the GPU has stopped answering fences`.

Pull the log after each run:

```bash
adb pull /sdcard/Android/data/com.pes2017.recomp/files/game.log run-N.log
grep -E 'pinning:|fstats:|vulkan: device|compressed textures|resolve:|textures:|signals:|stutter' run-N.log
```

## 8. What is still unverified (do not claim otherwise)

* **No device validation at all.** Neither phone has run this code. The POCO F1's
  stuck-at-loading is *not* diagnosed; three waits that could turn a stall into a
  permanent one are now bounded, and the S21 report is not even attributable to a
  GPU yet.
* **Nothing compiled.** No native build, no APK, no engine sha256 -- the ones above
  are placeholders to be replaced by the numbers the build prints.
* **The `-fsyntax-only` checks are not a build**: they do not link, and they do not
  exercise a driver.
* **The gameplay interface is host-tested only.** In this build it answers UNKNOWN
  for pose, possession, attacking direction, ids; the app side (`GameSignals.kt`)
  has not been compiled by Gradle or run on a phone.
* **The write-back hold has a residual shape**: a composition that interrupts an
  effect with more than three consecutive resolves at the same surface size loses
  its earliest frames. Documented in `docs/performance.md`; the log line above
  names every destination that became an effect.
* **Two unbounded waits remain, both deliberate**: `vkDeviceWaitIdle` in
  `RetireBeforeDestroy` (`renderer_frame.cpp`) -- it waits for completion, and a
  timeout would leave images dangling; the presenter's own waits
  (`presenter.cpp`) -- window thread only, reached by nothing but the 250 ms
  `WaitUntilTaken`.

## 9. The first command to run

```bash
cd <repo> && git checkout freebuff/a24508401c1d22652a62c3ef && \
  tools/sync-engine-sources.sh _checkpoint/pes17-native-engine-checkpoint-tfix5 --check
```

`--check` says, before anything is built, whether the checkpoint still matches this
branch. Then §4 (copy), §5 (engine), §6 (APK + the sha256/`nativeGameSignals`
checks), §7 (phones).

---

## HANDOFF-COMMIT

The work commit this file describes is
`55f2e310d57aa9ed7c402e339d14df4885c32035` ("Keep every resolve a kit may need, and
expose gameplay state to the app"), on `freebuff/a24508401c1d22652a62c3ef`, directly
on top of `4dfc5f3`. This file's own commit is the one after it. `git log` on the
branch is the authority if the two ever disagree.
