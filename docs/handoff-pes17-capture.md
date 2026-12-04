# Handoff: the pause menu's game-state investigation tool

State at **V0.2.7-capture** (versionCode 65). This page is what a fresh session
needs to pick the work up without re-deriving it. It records what is built,
what was verified, what was not, and the exact commands.

## What it is

One pause-menu entry, **Find game state**, directly under **Dump guest memory**.
It arms the engine's write watch (`files/watch_guest`) over a range of the
guest's memory, resumes the match, and on stop ranks the stores it caught: the
address, the `sub_XXXXXXXX` function that wrote it (from the fault stack the
runtime prints), the 64 bytes around it as big-endian floats, and what changed
since the previous capture.

Everything else lives on that secondary page; the root menu is untouched.

## Where the code is

| File | Role |
| --- | --- |
| `android/app/src/main/java/com/pes2017/recomp/WatchReport.kt` | Pure Kotlin. Parses `debugwatch:` log lines, tallies functions/addresses, ranks Top Picks, decodes float windows, formats the report. `Mode` = ORIENTATION / POSSESSION / GENERIC (ranking hint only, never capture). |
| `android/app/src/main/java/com/pes2017/recomp/StateCapture.kt` | Arms/stops the watch, reads `game.log` slices, requests 64-byte windows through `dump_guest`, keeps candidates, writes reports and per-profile history, runs the 20 s auto-widening watchdog. |
| `android/app/src/main/java/com/pes2017/recomp/Investigation.kt` | Profiles (built-in + saved custom), range parsing, plain-text persistence, capture `History` (value per capture, change notes). |
| `android/app/src/main/java/com/pes2017/recomp/GameActivity.kt` | The secondary pages: capture, profiles, new profile, action note, results, full report. |
| `android/app/src/main/java/com/pes2017/recomp/NativeBridge.kt` | Sets `PES17_LOG_ALL=1` before `System.loadLibrary`, so every fault's stack is printed instead of collapsed by the log's repeat counter. |
| `android/app/src/main/res/values/strings.xml` | The tool's labels, all marked `translatable="false"`: it is a debug tool, English only on purpose. |
| tests | `WatchReportTest.kt` (10), `InvestigationTest.kt` (9), `TranslationsTest.kt` (6, now skips strings marked `translatable="false"`). |

## Flow

1. Pause → **Find game state** → **Start automatic capture**. It arms the first
   range of the selected profile and closes the menu.
2. Play. The watchdog moves to the profile's next range after 20 s with zero
   writes. Optionally, on the armed screen, **What you did** records an action
   label before stopping.
3. Pause → **Stop and analyse**. It re-arms the watch on a quiet image page
   (`0x83FFF000`, the runtime has no off switch), reads the log slice, ranks,
   reads candidate windows, updates history, writes the report, shows Top Picks.
4. **Capture the opposite case now** runs the second capture; the comparison
   against `candidates.txt` produces the delta (a half turn for heading).

## Output

- Reports: `/storage/emulated/0/pes17dumps/pes17-tool/latest-results.txt`,
  `results-<stamp>.txt`, `capture-<stamp>.txt` (raw log slice),
  `history-<profile>.txt`, `candidates.txt`. Fallback folder:
  `Android/data/com.pes2017.recomp/files/pes17-tool/`.
- Saved profiles: app-private `files/investigation-profiles.txt`.
- Report layout: profile/action/capture line, `TOP PICKS` (3 candidates, writer,
  value delta, verdict), `VALUE HISTORY`, counts, top functions/addresses with
  float windows, `WHAT TO DO NEXT`, file path.

## Latest build

`V0.2.7-capture`, versionCode 65, signed with the build VM's debug key.
The tracked `android/app/build/outputs/apk/debug/app-debug.apk` is this build.

- sha256 `906d8afca4c13ed05eb43fcb1336f3101b90665bf0b3cb3cfcf2a8ae7e932884`
- md5 `e4d13b2ce25bece817bcf417bbed8b4c`
- Gofile copy: <https://gofile.io/d/5lfHxMKu> (temporary host; rebuild from this
  commit if the link is gone). A fresh chat has no build toolchain: install a
  JDK 17, the Android SDK (platform 35, build-tools 35.0.0) and extract the
  three native libraries from a shipped APK before running the commands below.

## Build and test

Toolchain used on the build VM (not in the repo): Temurin JDK 17 in
`~/tools/jdk`, Android SDK in `~/tools/sdk`, and the unchanged native libraries
in `~/prebuilt/arm64-v8a/` (`libpes17.so`, `libc++_shared.so`,
`libarchive-jni.so`), extracted from the shipped APK. There is no `ppc/` tree
and no NDK on that VM, so the engine cannot be rebuilt there.

```sh
cd android
JAVA_HOME=$HOME/tools/jdk ANDROID_HOME=$HOME/tools/sdk \
PES17_VERSION_CODE=65 PES17_VERSION_NAME=V0.2.7-capture \
./gradlew :app:testDebugUnitTest --tests "com.pes2017.recomp.WatchReportTest" \
  --tests "com.pes2017.recomp.InvestigationTest" \
  --tests "com.pes2017.recomp.TranslationsTest" \
  :app:assembleDebug -PprebuiltNative=$HOME/prebuilt --console=plain
```

The APK is `android/app/build/outputs/apk/debug/app-debug.apk`, signed with the
build VM's debug key (SHA-256 `e225cb40…15fc0f`). Installing over a build from
another machine needs the old app uninstalled, which deletes
`Android/data/com.pes2017.recomp/` — back it up first.

## Verified vs unverified

Verified here: 25 targeted unit tests pass; the APK builds and `apksigner
verify` passes; packaged resources carry "Find game state", the profile, action
and history labels. Full suite: 613 tests, 611 pass — the 2 failures are
`DeviceProfileTest.lowestKeepsASceneBigEnoughToStayReadable` and
`lowestWithNoStoredChoiceLeavesNothingToRestore`, in graphics code this work
never touched and failing independently of it.

**Not verified: anything on hardware.** The write watch, the `sub_` frame
naming via `dladdr`, the 20 s widening, `dump_guest` windows and the files have
not run on a phone. When a device is available, check in this order: the row
appears under Dump guest memory; `Android/data/com.pes2017.recomp/files/game.log`
gains `debugwatch:` headers with `sub_` frames; a report appears at the path
above; two captures with opposite actions show a delta (≈3.1416 rad for heading).

## If the heading is found

The address and writer belong in the engine, not the app: wire the value into
`runtime/title.h` constants, which needs a native build the user must authorise.
Do not rebuild the engine opportunistically.

## Guardrails that still apply

- `tfix10` history is not to be rewritten, rebased, reset or cherry-picked.
  Fast-forward commits on top are fine (this handoff arrived as one).
- `pes/default.xex` and `pes/default.pe` stay untracked (`.gitignore` has `/pes/`)
  and untouched.
- Do not ask for `.bin` dumps; never modify the user's `~/storage/shared/pes17dumps`
  files. The tool writes only its own text files under `pes17-tool/`.
