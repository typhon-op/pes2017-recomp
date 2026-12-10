# PES 2017 Android — Implementation Progress Tracker

**Read this file first in every session. It is the single source of truth for state.**

Last updated: 2026-12-10 (tfix22: the engine pin names the shipped APK's engine `c9e9f427…` in container `c3bbbba`, APK `7cc76a59…`; remaining work: `docs/REMAINING_PLAN_2026-12-10.md`)
Document version: 3

---

## 1. Overall status

| Field | Value |
|---|---|
| Project state | **IMPLEMENTING** |
| Implementation started | **Yes — 2026-12-08, branch `tfix20`** |
| Current phase | P0 native foundation — T01 and **T02 done**; T03 needs the owner's logs, T04 needs a device |
| Current task | Nothing actionable is left that this workspace can do: P9, P10-T03 and P11 all need a phone or emulator, and P0-T03/T04 need the owner's logs and a device |
| Next task | With a device: P9-T01 (matrix run), then P10-T03, then P11. With the owner's G95 logs: P0-T03, then P0-T04 |
| Branch | `tfix21` (from `tfix20` @ `55ab589`) |
| HEAD | see §11 session log for the latest commit |
| Working tree | clean at each pushed task |
| Builds | JVM/Gradle **and** debug APK: `:app:testDebugUnitTest :app:assembleDebug -PprebuiltNative=<staged engine>` with JDK 17 + Android SDK 35 + NDK r28c. The native engine **is** now buildable here: `ppc/` is generated from the owner's `default.xex` and `ninja -C build-android pes17` produces `libpes17.so` (see P0-T02 in §4) |
| Tests | 746 unit tests in 75 classes, 0 failures; the engine's host checks build and pass with `g++` (see §4); the changed native translation units compile for `aarch64-linux-android28` with NDK r28c (`-Wall -Wextra`); `tools/fetch_engine.sh` against the pinned container |
| Release | none |

**Implementation approval status:** **Given** — the owner's 2026-12-08 instruction explicitly authorizes execution of P0–P11, one task at a time, each committed and pushed to `origin/tfix20`.

---

## 2. Milestones

| Milestone | State | Evidence |
|---|---|---|
| Investigation (competitor architecture, PES 2017 target, licensing) | **Complete** | `docs/IMPLEMENTATION_HANDOFF.md` §2, §11 |
| Corrected handoff (19 sections) | **Complete** | `docs/IMPLEMENTATION_HANDOFF.md` |
| Task breakdown P0–P11 (41 tasks) | **Complete** | `docs/IMPLEMENTATION_TASKS.md` |
| Plan validation | **Complete — 4 internal inconsistencies found and fixed** (see §7) | this file, §7 |
| P0 — baseline and pin | **In progress** — T01 done; T02 needs NDK + `ppc/`; T03 needs G95 evidence | §4 |
| P1–P11 | **Not started** | none |

---

## 3. Phase status

| Phase | Tasks | State |
|---|---|---|
| P0 Baseline, pin, attribution | T01–T04 | T01 and **T02 done** (engine rebuilt from the owner's `default.xex`, two clean builds, identical hash, cameras pass, APK packages it); T03 blocked (G95 evidence); T04 blocked (needs a device) |
| P1 Shell skeleton | T01–T04 | **all four done** (JVM-validated and built; the shell owns the LAUNCHER filter; device checks outstanding) |
| P2 Imagem | T01–T03 | **all three done** (T02 built with a host-tested native policy; T03's coverage test green) |
| P3 Capability router + profile DB | T01–T05 | **T01–T05 done** (T01 compiled + host-tested, device parity outstanding; T02–T05 built, T04 without FXAA/CAS by decision) |
| P4 GPU/Driver | T01–T03 | T01 **done** (four families, page not locked out); T02 **done** (GPU page, built + tested); T03 **done** (bare `.so` import, validated) |
| P5 Controles hub, editor, left stick, layouts | T01–T05 | T01–T04 **done** (built and tested); T05 (touch parity on a device) **blocked** |
| P6 Migration | T01–T03 | T01 **done**, T02 **done** (in the layouts page), T03 tests done / device run blocked |
| P7 HUD, background, locales, licences | T01–T04 | T01, T02 and T04 **done** (built and tested; every device check outstanding); T03 **done** — Italian, German and Turkish, eleven languages total |
| P8 In-match cohesion | T01–T02 | T01 **done** (palette and typography only; not viewed on a device); T02's HUD placement **wired** (device D2/D3 outstanding) |
| P9 Device matrix and tuning | T01–T03 | pending |
| P10 Packaging | T01–T03 | T01 **partly done** (since 2026-12-10 the pin names the shipped engine `c9e9f427…` in container `c3bbbba`, APK `7cc76a59…`; fetch verifies both hashes; measurement-based notes wait on P9); T02 APK audit **done**; T03 signing and upgrade/downgrade **blocked** (needs a device) |
| P11 Rollout and rollback | T01–T02 | T01 **blocked** (a staged release and players' logs do not exist here); T02 **runbook written** — `docs/ROLLBACK.md` — with the rehearsal table still empty because no device was available |

Task detail: `docs/IMPLEMENTATION_TASKS.md`. Do not restate it here; record state and evidence.

---

## 4. Completed tasks and evidence

### P0-T01 — Re-pin the engine to the shipped build — **DONE**

| Field | Value |
|---|---|
| Commit | see §11 ("P0-T01"); pushed to `origin/tfix20` |
| Files | `tools/engine_pin.sh` |
| Change | `ENGINE_COMMIT` `90785c4` → `b11aaab`, `ENGINE_REPO_COMMIT` → `b11aaab9c42035b89e80042b3973406ff6b6a101`, `ENGINE_APK_SHA256` `58dc5f88…` → `5933d3a1…`, `ENGINE_SO_SHA256` `1a4e082e…` → `b67a636a…`; comments now name the shipped container. `ENGINE_TAG`, `ENGINE_SOURCE=tree`, `ENGINE_ASSET` unchanged. |
| Shipped APK | GoFile `PES2017-tfix11-halfstep.apk`, 58,744,771 B, SHA-256 `5933d3a1a797eb5c696d791ac9a45545641324d77022e489430071a8a6122ef2` — **byte-identical** to `android/app/build/outputs/apk/debug/app-debug.apk` at commit `b11aaab` (`git show b11aaab:… | sha256sum` reproduces it) |
| Shipped engine | `lib/arm64-v8a/libpes17.so`, 139,510,424 B, SHA-256 `b67a636a1d775f007e73c9ef60b93eb474b5c361ebc48b9913dfceb69bb37204`, `ELF 64-bit LSB shared object, ARM aarch64, stripped`, BuildID `fa7b2d353c8d999286f8459e319552b77d6fe228` |
| Other shipped libs | `libc++_shared.so` 1,253,544 B `cd617628…` (same as the NDK r28c copy); `libarchive-jni.so` 2,031,592 B; `libhook_impl.so` 308,024 B; `libfile_redirect_hook.so` 6,808 B; `libgsl_alloc_hook.so` 8,144 B; `libmain_hook.so` 8,296 B — all `arm64-v8a` only, no 32-bit ABI |
| Tests run | (1) `tools/fetch_engine.sh /tmp/stage2` — release asset 404, then the committed container at `b11aaab`: `apk sha256 ok` **and** `libpes17.so sha256 ok`, exit 0. (2) `--from=<shipped libpes17.so>` — `sha256 ok`, exit 0. (3) `--from=<libc++_shared.so>` — refused, exit 1. |
| AC status | Both hashes reproduce from the repository; a deliberately wrong library is refused. Met. |
| Remaining issue | `ENGINE_TAG=V0.2.5-native` still has no GitHub release asset (GoFile-only container). `ENGINE_SOURCE=tree` plus the committed container covers CI; publishing the asset is P10-T01. |
| Rollback | `git revert` the pin commit; the previous four values are quoted in §11. |

---

### P0-T02 — Restore, rebuild and prove reproducibility — **DONE** (commit in §11)

| Field | Value |
|---|---|
| Guest executable | The owner's `default.xex` was downloaded from the supplied Dropbox link: 32,493,568 B, SHA-256 `b914ec9a1abb3a9b42a64255b6aa8ff27312da126f7c18f8c880106b832779e6` — **the recorded hash, byte for byte**. Kept read-only; not modified, not committed |
| Guest sources | `python3 tools/xexdump.py` decompressed the XEX, `XenonAnalyse` produced the jump tables (1,329 after `find_missed_switches`), then `XenonRecomp` generated `ppc/`: **1,420 files, 478 MB**, profile `balanced`, **one pass** (bounds did not change), **0 jump-table errors**, 44 undecodable words (the same words the earlier checkpoint reported), kernel imports 281 needed / 212 implemented / 69 stubbed |
| Host compiler | GCC 13 refuses the vendored `XenonUtils/xbox.h`, so XenonRecomp was built with **zig 0.13.0's clang 18** (`zig cc`, `-include cstdlib`), which in turn needed `-mno-avx512f` for the vendored xxHash. No vendored source was edited |
| Android toolchain | **NDK r28c** (28.2.13676358), cmake 4.5.1, ninja 1.13.2, JDK 17, SDK 35; `android/fetch_deps.sh` cloned `third_party/libadrenotools`, so CMake configured with `PES17_HAVE_ADRENOTOOLS=1` — the same define the pinned engine was built with |
| Machine | **4 vCPU, 8 GiB RAM, ~15 GB free disk.** The requested 8 cores / 16 GiB / 100 GB could not be provisioned here: this workspace is not resizable and no larger runner is reachable from it. The rebuild fits the minimum (4 cores / 8 GiB): 1,681 compile edges, about 54 minutes, peak RSS ~2.5 GiB at link |
| libunwind | The first link carried one **unguarded** `stg` (`0x7f5fc04`) from the NDK's prebuilt libunwind. `ANDROID_NDK_HOME=/tmp/tc/ndk tools/build_libunwind.sh` rebuilt llvm-project's libunwind 19.1.7 with the `getauxval(AT_HWCAP2) & HWCAP2_MTE` guard and installed it into the NDK; the relinked library passes the gate |
| Build 1 (after the libunwind fix) | unstripped `build-android/libpes17.so` **459,617,504 B, SHA-256 `8bc25f80db3711722bf84c8fd7b6882a86dc51d6ad09e0c8fa7b1e6cdd18355a`**; stripped (`llvm-strip --strip-unneeded`) **139,514,160 B, SHA-256 `763087fb6b46e2efd2365326ecdeb6da145af86a4b45bc409b3ecb68d69de2f6`** |
| Reproducibility | `ninja -C build-android -t clean` then a full rebuild in the same directory (1,681 edges again): unstripped `8bc25f80…`, stripped `763087fb…` — **identical to the first build**. The difference against the pinned `b67a636a…` is explained by the source: this tree carries P1–P8 work that postdates `b11aaab`, and by the rebuilt libunwind |
| Gates on the built file | `find_mte_instructions.py --expect-none` → ok, the one `stg` sits behind `getauxval` + `HWCAP2_MTE`; `find_lse_instructions.py --require-dispatch` → ok, 17 LSE instructions, all inside outlined-atomic helpers behind a load-time dispatch byte; `verify_android_libs.sh` → LOAD segments 16 KB aligned; `engine_symbols.sh` → all **46** entry points the app calls, engine exports 51 |
| APK | `:app:assembleDebug -PprebuiltNative=/tmp/engine` → **BUILD SUCCESSFUL**; `app-debug.apk` **59,051,471 B, SHA-256 `24709edd19bae8ec430c35bf993edbd5d6982404f6366210ad2e8162001a04f7`**; `lib/arm64-v8a/libpes17.so` inside it hashes to **`763087fb…`**, so no stale prebuilt was packaged; the four adrenotools hook libraries are packaged beside it; `zipalign -c -P 16 4` passes |
| Tests run | `:app:testDebugUnitTest` → **746 tests, 0 failures** (run before packaging, with the new Turkish folder) |
| AC status | Build completes — met. Two builds give the same hash — met (clean rebuild in place). Scanners pass — met. **Nothing was run on a phone**: the rebuilt engine was not executed, so "it runs" and every fps claim remain untested |
| Rollback | Delete `build-android/` and `ppc/` (both git-ignored build state); the pin still names `b67a636a…` until P10-T01 |

---

### P1-T01 — Extract launcher logic into testable classes — **DONE (JVM side)**

| Field | Value |
|---|---|
| Commit | see §11 ("P1-T01"); pushed to `origin/tfix20` |
| New files | `GameLocator.kt` (which installation a refresh believes, and the disc-hash check), `DriverApplier.kt` (+ `DriverDecision`, the saved-driver rules), `PreRunActions.kt` (the save-copy/start ordering and the bounded restart wait), `UpdatePresenter.kt` (+ `UpdateAction`, which update answers are worth showing) |
| Changed | `MainActivity.kt` — `refresh()` installation resolution, `verifyAndSet()` hash check, `applyDriverChoice()`, `currentDriverName()`, `startGame()`, `startGameWhenPreviousRunIsGone()`, `checkForUpdates()` now call those classes. No behaviour change was intended, and none of the comments' reasoning was dropped — each rule moved with its explanation. |
| New test | `LauncherLogicTest.kt` — 22 tests over all four classes. The 58 existing test files were **not modified**. |
| Tests run | `./gradlew :app:testDebugUnitTest` → **BUILD SUCCESSFUL**, 674 tests in 62 result classes, 0 failures, 0 errors, 0 skipped (XML totals). |
| AC status | "`./gradlew test` green" — met. The per-path device checklist (cold start, folder pick, auto-detect, auto-launch, quit-return guard) is **not run**: no device or emulator in this workspace. |
| Remaining issue | Device checklist for P1-T01 outstanding, tracked in §9 of the plan's device gates; it must be run before P10. |
| Rollback | Revert the commit; `MainActivity` returns to inline logic, the four new files are unused. |

### P1-T02 — HomeActivity skeleton, layout, theme — **DONE (built)**

| Field | Value |
|---|---|
| Commit | see §11 ("P1-T02"); pushed to `origin/tfix20` |
| New files | `HomeActivity.kt`, `res/layout/activity_home.xml` |
| Changed | `AndroidManifest.xml` (`.HomeActivity`, `exported=false`, `Theme.PES17.Shell`, **no** LAUNCHER filter yet), `res/values/themes.xml` (`Theme.PES17.Shell` added; `Theme.PES17`, `.Dark`, `.Game`, `.Menu` untouched), `res/values*/strings.xml` (8 new keys in all 8 shipped languages) |
| Screen | Header (build + GPU + driver), JOGAR card, status line, section area, tab strip GAME · IMAGE · GPU/DRIVER · CONTROLS · HUD · BACKGROUND · EXTRAS. Back from any tab returns to GAME; the tab survives rotation (`onSaveInstanceState`). JOGAR opens `MainActivity` until P1-T03 wires the real paths. |
| Tests run | `./gradlew :app:testDebugUnitTest :app:assembleDebug -PprebuiltNative=/tmp/prebuilt` → **BUILD SUCCESSFUL**; 674 tests in 62 classes, 0 failures. `TranslationsTest` was the guard that caught two untranslated Indonesian labels (`GPU / DRIVER`, `HUD`), fixed in `values-id` rather than by relaxing the test. |
| Build evidence | `app-debug.apk` 58,662,597 B, sha256 `48274b72…`, containing `lib/arm64-v8a/libpes17.so` = `b67a636a…` — i.e. the P0-T01 pin is what gets packaged. The tracked prebuilt container `android/app/build/outputs/apk/debug/app-debug.apk` was restored unchanged after the build (`git checkout`), so build output is not committed. |
| AC status | Tabs open and return, layout compiles and packages, no crash path on missing game/GPU/runtime (each is a text line). Screenshots and a real rotate/back check need a device: **not run**. |
| Rollback | Revert the commit; the manifest entry and the theme block are the only touch points outside the two new files. |

### P1-T03 — Wire the real launcher paths into the shell — **DONE (built)**

| Field | Value |
|---|---|
| Commit | see §11 ("P1-T03"); pushed to `origin/tfix20` |
| New file | `UpdateUi.kt` — the update dialog, the download, the “install unknown apps” return path and the install hand-off, moved out of `MainActivity` verbatim so both screens share one implementation instead of a copy |
| Changed | `HomeActivity.kt` — JOGAR (installed check → save copy → `GameActivity.start`), folder pick with the all-files-access flow, disc-hash verification, auto-detect and adoption, auto-launch latch, quit-return guard, `QuickGraphics` relaunch, driver application, live status line; the EXTRAS tab opens SETTINGS, INSTALL, GRAPHICS DRIVER, PATCHES, LANGUAGE, CHECK UPDATES and SELECT FOLDER. `MainActivity.kt` — `checkForUpdates`/`onResume`/`onDestroy` now delegate to `UpdateUi`, the duplicate download receiver and dialog code deleted. `activity_home.xml` — extras panel. |
| Tests run | `:app:testDebugUnitTest :app:assembleDebug -PprebuiltNative=/tmp/prebuilt` → **BUILD SUCCESSFUL**; 674 tests, 0 failures. Built `app-debug.apk` 58,669,805 B, packaged `libpes17.so` = `b67a636a…` (pin intact). |
| AC status | Every path in the P1-T01 checklist is now reachable from the shell in code, and the apk builds. **Not exercised on a device** (no emulator/hardware here), so cold start, folder pick, auto-detect, auto-launch and the quit guard are unverified at runtime. |
| Known gap for P1-T04's parity table | The shell has no LOG viewer yet (the old launcher's summary/whole-log export lives in `MainActivity.showLog`); it must be moved to a shared screen before the LAUNCHER filter moves, or recorded explicitly in the parity table. |
| Rollback | Revert the commit; `MainActivity` returns to its own update code and `HomeActivity` to the P1-T02 skeleton. |

### P1-T04 — Launcher parity audit and retirement — **DONE (built)**

| Field | Value |
|---|---|
| Commit | see §11 ("P1-T04"); pushed to `origin/tfix20` |
| New file | `LogUi.kt` — the log summary, the whole log and EXPORT REPORT, moved out of `MainActivity` verbatim so the shell could show them (this was P1-T03's recorded gap) |
| Changed | `AndroidManifest.xml` (LAUNCHER filter moved to `.HomeActivity`, `exported=true`; `.MainActivity` keeps every path, stays exported, no filter), `HomeActivity.kt` (+ LOG and OLD LAUNCHER in EXTRAS), `MainActivity.kt` (log delegates to `LogUi`), `activity_home.xml`, `res/values*/strings.xml` (`home_old_launcher` in all 8 languages) |
| Build evidence | `:app:testDebugUnitTest :app:assembleDebug -PprebuiltNative=/tmp/prebuilt` → BUILD SUCCESSFUL; 674 tests / 0 failures; `aapt2 dump badging` → `launchable-activity: com.pes2017.recomp.HomeActivity`; apk 58,671,745 B with `libpes17.so` = `b67a636a…` |
| AC status | "Zero missing actions" — met **through the OLD LAUNCHER entry**, not by the shell owning every row yet (see the table). D1 cold boot (the app opening on the shell) builds but is **not run on a device**. |
| Rollback | Move the `<intent-filter>` back to `.MainActivity` — one edit, no code change. |

#### Parity table (old launcher → shell)

| Old launcher action | In the shell |
|---|---|
| KICK OFF | JOGAR card, same rules (`GameLocator`/`PreRunActions`) |
| SELECT FOLDER (+ access, hash check) | EXTRAS → SELECT FOLDER, same flow |
| INSTALL | EXTRAS → INSTALL |
| SETTINGS | EXTRAS → SETTINGS |
| GRAPHICS DRIVER | EXTRAS → GRAPHICS DRIVER |
| PATCHES | EXTRAS → PATCHES |
| LANGUAGE | EXTRAS → LANGUAGE |
| CHECK UPDATES | EXTRAS → CHECK UPDATES (`UpdateUi`, identical dialog and download) |
| VIEW LOG | EXTRAS → LOG (`LogUi`, identical). Note: the log **export/share** now lives only in `LogUi`, which has no page of its own yet; P7-T04's diagnostics work must expose it |
| DARK MODE toggle | only via OLD LAUNCHER. WrapperTheme still honours the stored choice, so the shell is already drawn in both modes; a shell-side toggle is P7 work |
| QUIT | only via OLD LAUNCHER (system back leaves the shell) |
| "Kick off straight away" switch | only via OLD LAUNCHER; the shell **honours** the setting (`prefs.autoLaunch` in `refresh()`) |
| GitHub link | only via OLD LAUNCHER (P7 EXTRAS) |
| Status/detail text | header + status line in the shell |
| OLD LAUNCHER | EXTRAS → OLD LAUNCHER (kept one release, as the plan asks) |

### P2-T01 — Image screen scaffold, resolution and format — **DONE (built)**

| Field | Value |
|---|---|
| Commit | see §11 ("P2-T01"); pushed to `origin/tfix20` |
| New files | `ImagePresets.kt` (pure: what each named resolution writes), `ImageSettingsActivity.kt`, `res/layout/activity_image_settings.xml`, `ImagePresetsTest.kt` |
| Changed | `AndroidManifest.xml` (`.ImageSettingsActivity`), `HomeActivity.kt` (the IMAGE tab opens the page), `res/values*/strings.xml` (8 keys in all 8 languages) |
| Controls | 360p / 540p / 720p / NATIVE / SCREEN (→ `Prefs.renderScale`, `Prefs.resolutionScale`, `Prefs.stretchToScreen`); WIDEN THE VIEW (→ `Prefs.widescreen`, PES17_ASPECT); FILL THE SCREEN (→ `Prefs.stretchToScreen`); SHARPER UPSCALING (FSR, → `Prefs.fsr`); the numeric scale behind an "Advanced" disclosure, stepping the runtime's own ladder (`GraphicsOptions.INTERNAL_SCALE`, 50–300%) |
| No new state | Every control writes a key that existed and is carried to the engine by `GameActivity.applyOptions()`; the preset table is a name for those same numbers |
| Tests run | `:app:testDebugUnitTest :app:assembleDebug -PprebuiltNative=/tmp/prebuilt` → **BUILD SUCCESSFUL**; **681 tests in 63 classes, 0 failures** (7 new in `ImagePresetsTest`); apk 58,688,757 B with `libpes17.so` = `b67a636a…` |
| AC status | "Each control writes the same key it writes today" — verified by reading the writers (the same `Prefs` properties the old Settings page uses) and by the build. **No on-screen change was observed**: no device, so the claim that a restart applies the new scale is unverified. |
| Note for P2-T02 | The `PES17_SCALE` ladder the slider uses is the app's existing one; whether the engine reports the applied step is `nativeScaleReport`, not re-measured here. |
| Rollback | Hide the IMAGE tab's `startActivity`; the page is otherwise unreferenced. |

### P2-T02 — Dynamic resolution, FPS, sharpening, shadows, crowd — **DONE (built; native policy host-tested)**

| Field | Value |
|---|---|
| Commit | see §11 ("P2-T02"); pushed to `origin/tfix20` |
| New files | `ImageOptions.kt` (pure: what the page can offer and what it cannot), `ImageOptionsTest.kt` (4 tests) |
| Changed | `ImageSettingsActivity.kt` (sharpening + smartness slider, the two dynamic-resolution rules + cooler, 30/60, shadows, crowd), `activity_image_settings.xml` (five sections), `Prefs.kt` (`shadows`, `coolerBias`, two keys), `GameActivity.kt` (`PES17_COOLER_BIAS`, `PES17_NO_SHADOW` now `ImageOptions.shadowsOff(...)`), `runtime/gpu/vulkan/dynamic_scale.h` (`SetCooler`), `runtime/gpu/vulkan/renderer.cpp` (reads `PES17_COOLER_BIAS`, logs it), `tests/dynamic_scale_test.cpp` (new `Cooler()`), `res/values*/strings.xml` (14 keys in all 8 languages) |
| Controls that exist | sharpening `Prefs.fsr` + `Prefs.fsrSharpness` (`PES17_UPSCALER`, `PES17_FSR_SHARPNESS`); heat rule `Prefs.heatScale` (`PES17_HEAT_SCALE`); GPU-load rule `Prefs.loadScale` (`PES17_LOAD_SCALE`); **cooler mode** `Prefs.coolerBias` (`PES17_COOLER_BIAS`) — the heat table read one Android status earlier, disabled unless the heat rule is on; frame rate 30 / 60 (`Prefs.fpsLimit` → `PES17_FPS_LIMIT`); shadows `Prefs.shadows` (`PES17_NO_SHADOW`, now decoupled: low-memory mode still forces it off, but turning low-memory off no longer forces it on); crowd full / none (`Prefs.crowd` → `PES17_NO_CROWD`) |
| Three choices NOT offered, with the evidence | **120 FPS** — `runtime/frame_rate.h` caps a frame limit at the console's 60 and the guest draws 60, so 120 would be a number with nothing to cap; the only doubled-rate path is frame generation (`framegen.h`), its own switch. **CAS** — U6 resolved: `upscaler.cpp` builds EASU and RCAS together and RCAS samples EASU's output, so no sharpening pass exists without the upscale (§7.6). **A crowd level between full and none** — the runtime has one switch; `PES17_CROWD_LEVEL` is P3-T04's. |
| Tests run | `:app:testDebugUnitTest :app:assembleDebug -PprebuiltNative=/tmp/prebuilt` → **BUILD SUCCESSFUL**; **685 tests in 64 result classes, 0 failures** (4 new). Native policy: `g++ -std=c++20 -I runtime tests/dynamic_scale_test.cpp` → **213 checks, 0 failures** (the 10 new cooler-bias checks are in that run; the rest of the engine suite needs CMake/Vulkan headers and was not run). APK 58,714,913 B with `lib/arm64-v8a/libpes17.so` = `b67a636a…`; the tracked prebuilt container was restored afterwards. |
| AC status | "Each option changes its `PES17_*` value" — the transports are in `applyOptions()` and the two new rules are covered by `ImageOptionsTest`; the cooler bias's arithmetic is covered by the host check. **No on-screen change was observed and crowd reduced/none was not compared on a device** (none here), so the visual half of the AC is unverified. |
| Rollback | Revert the commit; `shadows` defaults to on and `coolerBias` to off, so an older build reads the same behaviour it had. `PES17_NO_SHADOW` keeps its old value when low-memory is on. |

### P2-T03 — Options transport audit — **DONE**

| Field | Value |
|---|---|
| Commit | see §11 ("P2-T03"); pushed to `origin/tfix20` |
| New file | `ApplyOptionsCoverageTest.kt` (5 tests). `GameActivity.kt` needed no change — the audit found no orphan; `Prefs.kt` was read only. |
| What the test holds | (1) every `prefs.x =` the IMAGE page writes has an entry in the transport table, or is one of the two the app itself consumes (`resolutionScale`, `stretchToScreen`: the SurfaceView's buffer scale and stretch, no `PES17_*` on purpose); (2) every preference in the table is declared by `Prefs.kt`; (3) every preference with a switch is actually sent; (4) every `PES17_*` name the Kotlin sources send is a quoted literal somewhere under `runtime/` — the orphan-typo check; (5) every switch is set inside `applyOptions()` except the driver pair, which `applyDriverChoice()` sets and which is named in the test with its reason. |
| Coverage table (preference → switch) | `renderScale`→`PES17_SCALE`; `sceneScalePercent`→`PES17_SCENE_SCALE`; `ballScalePercent`→`PES17_BALL_SCALE`; `widescreen`→`PES17_ASPECT`; `fsr`→`PES17_UPSCALER`; `fsrSharpness`→`PES17_FSR_SHARPNESS`; `heatScale`→`PES17_HEAT_SCALE`; `loadScale`→`PES17_LOAD_SCALE`; `coolerBias`→`PES17_COOLER_BIAS`; `fpsLimit`→`PES17_FPS_LIMIT`; `frameGeneration`→`PES17_FRAMEGEN`; `shadows`→`PES17_NO_SHADOW`; `lowMemory`→`PES17_NO_SHADOW`; `crowd`→`PES17_NO_CROWD`; `multisampling`→`PES17_NO_MSAA`; `maxAniso`→`PES17_MAX_ANISO`; `maliCompat`→`PES17_MALI_COMPAT`; `audioEnabled`→`PES17_NO_AUDIO`; `textureBudgetMB`→`PES17_TEXTURE_BUDGET_MB`; `blackGuard`→`PES17_BLACK_GUARD`; `perfHint`→`PES17_HINT`; `framePacing`→`PES17_PACING`; `cpuPinning`→`PES17_PINNING`; `prewarmAllShaders`→`PES17_SHADER_PREWARM_ALL`; `arenaMB`→`PES17_ARENA_MB`; `resolutionScale`/`stretchToScreen`→ the app's own SurfaceView. |
| Tests run | `:app:testDebugUnitTest :app:assembleDebug -PprebuiltNative=/tmp/prebuilt` → **BUILD SUCCESSFUL**; **690 tests in 65 result classes, 0 failures** (5 new). The first run failed with `PES17_* set somewhere other than applyOptions(): [PES17_DRIVER_EXPECT_DEVICE, PES17_DRIVER_EXPECT_VENDOR]`; the driver pair is set by `applyDriverChoice()`, which is correct, so the test now names that exception instead of the code being bent to the test. apk unchanged (`f03c237a…`, 58,714,913 B, `libpes17.so` = `b67a636a…`) — the task added no product code. |
| AC status | "Test green; no orphan keys" — met against the source. It audits what the app sends, not what the engine does with it: whether a value changes the picture is still device work (P9). |
| Rollback | Delete the test; nothing else changed. |

### P3-T02 — GPU profile database and matcher — **DONE**

| Field | Value |
|---|---|
| Commit | see §11 ("P3-T02"); pushed to `origin/tfix20` |
| New files | `assets/gpu_profiles.json` (schema v1, 7 profiles), `GpuProfiles.kt` (loader + matcher), `GpuProfileMatchTest.kt` (12 tests) |
| Schema | `{"version":1, "profiles":[{id, deviceIds[], names[], vendorId|vendorIds[], unverified, note, settings{...}}]}`. `settings` fields are all optional: a field a profile leaves out is **not** overridden, so a profile states only what it changes and adding a knob never changes an existing profile. `unverified` defaults to **true** — an entry that does not say it was measured is treated as unchecked. |
| Matching order | device id (exact) → Vulkan device-name substring, first entry in file order → vendor id (single or array) → the `generic` profile, which states nothing. A null database, or a database with no generic entry, returns null: the caller then behaves exactly as it did before there was a database. |
| Loader tolerance | A document that cannot be used at all (not JSON, no `version`, a version other than 1, no `profiles` array) returns null and the feature goes inert; a single unusable entry is skipped and the rest load; a `settings` value of the wrong type is ignored rather than thrown. Rationale in the file: settings must still open, and guessing at a broken entry is worse than ignoring it. |
| Profiles shipped | `generic` (no overrides); `adreno-650` (0x5143, **verified** — the Snapdragon 865 the port was tuned on); `adreno-6xx`, `mali-g57`, `mali-g52`, `mali-g76` (**unverified**, the tier values quoted from `DeviceProfile.kt`, each with a note saying where the numbers came from); `powervr` (0x1010, unverified, no settings claimed). |
| Tests run | `:app:testDebugUnitTest :app:assembleDebug -PprebuiltNative=/tmp/prebuilt` → **BUILD SUCCESSFUL**; **702 tests in 66 result classes, 0 failures** (12 new). `unzip -l` shows `assets/gpu_profiles.json` (3548 B) in the apk, which carries `libpes17.so` = `b67a636a…`. The tracked prebuilt container was restored afterwards. |
| AC status | "All matcher branches covered; unknown GPU → generic" — met: the shipped asset parses, every branch (id, name, vendor, generic) and every failure mode (null, non-JSON, wrong version, no array, broken entry, wrong-typed value) has a test. **Nothing on a device**: no real GPU identity was fed through it yet, and no profile has been shown to change a run (that is P3-T03). |
| Rollback | Delete the three files (or just the asset): `GpuProfiles.match` returns null and the app is unchanged. No preference and no transport was touched. |

### P3-T01 — Native capability detection — **DONE (compile-checked; device parity outstanding)**

| Field | Value |
|---|---|
| Commit | see §11 ("P3-T01"); pushed to `origin/tfix20` |
| New files | `runtime/gpu/capability.h` (the `Capabilities`/`Facts` structs and the three rules), `runtime/gpu/capability.cpp` (`Software`, `Derive`, `Describe` — no Vulkan header), `tests/capability_test.cpp` (36 checks) |
| Changed | `runtime/android/gpu_probe.cpp` (reads `vkGetPhysicalDeviceFeatures` and `vkEnumerateDeviceExtensionProperties(device, nullptr, …)`, takes `limits.maxClipDistances` and `android::perf::TotalMemoryMB()`, logs `gpu: …` once per process), `runtime/android/android.h` (`Probe::caps`), `runtime/android/jni.cpp` (`nativeProbeGpu` appends `caps=…`; buffer 512 → 1024), `tests/CMakeLists.txt` (registers `capability-test`). `CMakeLists.txt` needed no edit: both new sources are already covered — `runtime/gpu/*.cpp` and `runtime/android/*.cpp` are globbed into the same target. |
| The rules | ASTC counts only when **both** `VK_KHR_texture_compression_astc_ldr` and `_hdr` are present (half a path is not a path to convert textures for); BC is `textureCompressionBC`; `wideLines` is a **feature** (`VkPhysicalDeviceFeatures`), not a limit — the first draft put it in `VkPhysicalDeviceLimits`, which does not have the member, and the compiler said so; `maxClipDistances` is a limit; `software` is the device name (`SwiftShader`, `llvmpipe`), matched exactly because a loose fragment could drop a real GPU. |
| Tests run | `g++ -std=c++20 -Wall -Wextra -I runtime tests/capability_test.cpp runtime/gpu/capability.cpp` → **36 checks, 0 failures**, no warnings. NDK r28c `clang++ --target=aarch64-linux-android28 -std=c++20 -Wall -Wextra -fsyntax-only` over `runtime/android/gpu_probe.cpp`, `runtime/gpu/capability.cpp` and `runtime/android/jni.cpp` → **clean** (no diagnostics). This is a compile check, not a link: a full `libpes17.so` still needs the generated `ppc/` tree (P0-T02). `ctest` was not run (no CMake in this workspace); the test binary was built and run directly. |
| AC status | "Values match `vulkaninfo`/`nativeProbeGpu` on two devices; no crash without Vulkan" — **unverified**: no device. The code paths that answer "no Vulkan" are the existing ones (`ok=false`, nothing logged) and are unchanged; the added fields are additive and the app's parser ignores unknown keys (checked against `GpuProbe.parse`). |
| Rollback | Delete the two new sources and the three edits; `Probe::caps` disappears with `android.h`. |

### P3-T03 — Router → engine options — **DONE (built; no device)**

| Field | Value |
|---|---|
| Commit | see §11 ("P3-T03"); pushed to `origin/tfix20` |
| New files | `GpuRouter.kt` (pure `Values`, `resolve`, `log`), `GpuRouterTest.kt` (6 tests) |
| Changed | `GameActivity.kt` — `applyOptions()` resolves a profile first and sends the routed values for `PES17_SCENE_SCALE`, `PES17_NO_MSAA`, `PES17_HEAT_SCALE`, `PES17_LOAD_SCALE`, `PES17_NO_CROWD`, `PES17_UPSCALER`, `PES17_FPS_LIMIT`, `PES17_NO_SHADOW`, `PES17_MAX_ANISO`, and logs `gpu: profile=… unverified=… scene=… …`; new `gpuProfile()` reads the cached probe identity (`Prefs.gpuInfo`) and matches the shipped asset. |
| Rule | A profile field that is stated replaces the stored value **for this run only**; nothing is written back, so there is no second copy of any option and no override to undo. No profile, no database, no probe answer, or an unparsable asset all resolve to the stored values — the same run as before the router existed. Every value stays overridable by the command line because the PES17_* switch is still the only transport (`ApplyOptionsCoverageTest` still passes). |
| Tests run | `:app:testDebugUnitTest :app:assembleDebug -PprebuiltNative=/tmp/prebuilt` → **BUILD SUCCESSFUL**; **708 tests in 67 result classes, 0 failures** (6 new). One compile error caught and fixed en route: the test helper passed a `Profile` where `Settings` was meant. apk 58,722,505 B (`ce5c6d7c…`) carrying `libpes17.so` = `b67a636a…`; the tracked container was restored. |
| AC status | "With DB present, the log shows the profile and the resulting values; with DB absent, behaviour equals today" — the second half is a unit test (`noProfileLeavesEveryStoredValueAlone`); the first half is implemented and compiled but **the log line has not been read on a device**, and no profile has been shown to change a run (that needs a phone: P9). |
| Rollback | Delete `GpuRouter.kt` and revert the `applyOptions` call sites; the preferences were never written by the router, so no data needs undoing. |

### P3-T04 — New native options — **DONE for crowd level and cooler bias; FXAA and CAS not added**

| Field | Value |
|---|---|
| Commit | see §11 ("P3-T04"); pushed to `origin/tfix20` |
| `PES17_CROWD_LEVEL` (0/1/2) | `runtime/gpu/vulkan/renderer_draw.cpp`: `CrowdLevel()` (read once, clamped to 2, default 2); level 0 makes `CrowdOff()` true so either switch empties the stands; level 1 drops every second crowd draw, counted per frame (`g_crowdDrawsThisFrame`, reset in `FlipCrowdEvery`) so the same spectators are missing every frame instead of the crowd flickering. The draw site is now one test — `IsCrowdShader(hash) && (CrowdOff() || CrowdSkipped())`. |
| App side | `Prefs.crowdLevel` (0/1/2) replaces the on/off `crowd` flag, reading the old `crowd` key on upgrade and writing both keys so a downgrade still finds a crowd state; `crowd` stays as a derived on/off view. `GpuProfiles.Settings.crowdLevel` (the asset's `crowd` booleans became `crowdLevel`), `GpuRouter.Values.crowdLevel`, `PES17_CROWD_LEVEL` in `applyOptions()` (with `PES17_NO_CROWD` still set for level 0), the IMAGE page's crowd row is now FULL / HALF / NONE, and the hint in all eight languages says what the levels do. |
| `PES17_COOLER_BIAS` | Already implemented in P2-T02 (`dynamic_scale.h SetCooler`, read in `renderer.cpp`, host-tested); nothing further was needed here. |
| `PES17_FXAA` — **not added** | A new full-screen pass needs a shader, a render pass, a pipeline and a place in the presenter chain, and **none of it can be exercised here**: `renderer_draw.cpp` — the file any crowd or pass change touches — does not even compile without the generated `ppc/` tree (`kernel/kernel.h` includes `../../ppc/ppc_recomp_shared.h`), so there is no build and no GPU to see a frame. The plan itself names "FXAA pass breaking the presenter chain" as the risk; shipping that unverified would be a guess, so it is left for the device phase (P9). |
| `PES17_CAS` — **not added** | U6 is resolved: there is no standalone CAS in the runtime (RCAS samples EASU's output inside FSR 1, `upscaler.cpp`). Adding one would be new GPU work with no way to verify it, for a label nobody asked for once the truth was known. |
| Tests run | `:app:testDebugUnitTest :app:assembleDebug -PprebuiltNative=/tmp/prebuilt` → **BUILD SUCCESSFUL**; **708 tests in 67 result classes, 0 failures** (the existing router/profile/coverage tests were updated to the new field). apk 58,771,193 B (`7c680afd…`) with `libpes17.so` = `b67a636a…`; tracked container restored. The native edit was **not compiled**: see the FXAA row for why. |
| AC status | "Each option changes output/behaviour on device; unset = today's behaviour" — unset is 2 and 0-change for settings, which the code states; **no device accepted it**. `PES17_CROWD_LEVEL=1` visibly thinning the stands is unverified. |
| Rollback | Delete `CrowdLevel`/`CrowdSkipped` and restore the old one-line crowd test; Kotlin side: `crowdLevel` defaults to 2, and the old `crowd` key is still written. |

### P3-T05 — Overrides, economy mode, reset — **DONE (built; no device)**

| Field | Value |
|---|---|
| Commit | see §11 ("P3-T05"); pushed to `origin/tfix20` |
| New file | `CapabilityDefaultsTest.kt` (7 tests) |
| Changed | `Prefs.kt` (`shellProfileId`, `shellProfileOverrides`, both additive), `GpuProfiles.kt` (`Overrides`: the same optional fields as `Settings`, stored as `key=value;…`), `GpuRouter.kt` (`economy(memoryMB)`, the four-layer `resolve`, `economy=` in the log), `GameActivity.kt` (reads the phone's RAM, parses the overrides, honours a hand-chosen profile id, logs `economy=`) |
| Layer order | stored preference → economy mode → matched profile → the player's overrides. Reasoning recorded in the code: economy mode is about the RAM (so only ever lowers), a profile is about *this GPU* (so it outranks the RAM rule), and the player is the most specific thing there is. |
| Economy mode | Automatic at **≤ 4096 MB**; an unreadable memory value (0) is **not** economy. It takes the cheapest value of each choice — scene 50%, 30 FPS, no crowd, no FSR, no multisampling — and never raises a cheaper choice the player already stored. |
| Reset | `shellProfileOverrides = ""` and `shellProfileId = ""`; there is no second copy of a value, so "reset to automatic" is the absence of an override, and the test pins that it produces the same run as never having overridden anything. A `shellProfileId` that no longer exists in the database is ignored rather than leaving the phone with no profile. |
| Tests run | `:app:testDebugUnitTest :app:assembleDebug -PprebuiltNative=/tmp/prebuilt` → **BUILD SUCCESSFUL**; **715 tests in 68 result classes, 0 failures** (7 new). apk 58,729,727 B (`3f1e1e61…`) with `libpes17.so` = `b67a636a…`; tracked container restored. |
| AC status | "Overriding one field leaves the others profile-driven; reset restores; downgrade unaffected" — the first two are tests (`overridingOneFieldLeavesTheOthersProfileDriven`, `resettingToAutomaticIs…`); downgrade safety is by construction (`Prefs` keys are additive and nothing existing is rewritten). **No device check**: the economy threshold on a real 4 GB phone is unverified. |
| Rollback | Delete the two tests' assumptions by reverting the commit; both new preference keys default to empty, so an older build ignores them. |

### P4-T01 — Vendor recognition for PowerVR and Xclipse — **DONE (built)**

| Field | Value |
|---|---|
| Commit | see §11 ("P4-T01"); pushed to `origin/tfix20` |
| New file | `DriverVendorFamilyTest.kt` (8 tests). The existing `DriverVendorTest.kt` was **not** modified (the 58 original test files stay untouched). |
| Changed | `DriverVendor.kt`: `POWERVR("powervr", 0x1010, "powervr")`, `XCLIPSE("xclipse", 0x1002, "xclipse")`, `isXclipse(name)`, `of(info)`, `GpuInfo.vendor` now uses `of`, and `DriverSections.SECTIONS` with an `enabled()` that does not lock the page for a family it has no section for. `DriverActivity.kt`: the `when` gained the two branches (labels are brand names, `translatable="false"`). `res/values/strings.xml`: the two non-translatable labels. |
| Why the name comes first | Xclipse is an AMD RDNA part, so its vendor id is AMD's `0x1002` — the same id a desktop Radeon reports. `fromVendorId(0x1002)` therefore answers **null**: a phone is an Xclipse because of its name, and `of()` checks the name before the id. A test pins that an unnamed AMD device claims nothing. |
| The regression the tests caught before it shipped | `DriverSections.enabled(detected, section)` was `detected == null || detected == section`. With PowerVR recognised and no PowerVR section on the Drivers page, both sections would have been disabled on exactly the phones this task recognises — locking the player out of the only screen that can change a driver. It now treats a family with no section as "not detected" for that purpose, and the package guard still refuses the wrong family's folder. |
| Tests run | `:app:testDebugUnitTest :app:assembleDebug -PprebuiltNative=/tmp/prebuilt` → **BUILD SUCCESSFUL**; **723 tests in 69 result classes, 0 failures** (8 new). One compile error en route: the non-exhaustive `when` in `DriverActivity` (caught by the compiler, fixed with the two branches). apk 58,730,843 B (`eee5e3f5…`) with `libpes17.so` = `b67a636a…`; tracked container restored. |
| AC status | "Ids parsed from text and vendor; mismatch refused" — tests cover both, plus the store-path guard and the probe record. **No PowerVR or Xclipse device exists here**, so neither family has been seen recognised on hardware. |
| Rollback | Delete the two enum values and the `SECTIONS` gate; the folders were never written to. |

### P4-T02 — GpuSettingsActivity — **DONE (built)**

| Field | Value |
|---|---|
| Commit | see §11 ("P4-T02"); pushed to `origin/tfix21` |
| New files | `GpuSettingsActivity.kt` (the screen), `GpuSettings.kt` (pure: the ten fields, the override cycle, the effective-value reader), `res/layout/activity_gpu_settings.xml`, `view_gpu_row.xml`, `view_gpu_choice.xml`, `GpuSettingsTest.kt` (4 tests) |
| Changed | `HomeActivity.kt` (the GPU / DRIVER tab now opens the page, `TAB_GPU = 2`), `AndroidManifest.xml` (`.GpuSettingsActivity`, `exported=false`, parent `HomeActivity`), `res/values*/strings.xml` (16 keys in all eight languages) |
| What the page shows | the probe's facts (`Prefs.gpuInfo()`: name, vendor id, device id, Vulkan API, driver version) or a plain "the probe has not run yet" when there is none; the active profile (`mali-g57 · unverified`-style, `AUTO` = the match) with the economy-mode notice on a 4 GB phone; the driver in use (`DriverApplier.label`); one cycle per field — scene, frame rate, anisotropy, crowd, MSAA, FSR, low memory, heat rule, load rule, shadows — each reading `AUTO · <value>` when the profile decides and the value itself when overridden; RESET TO AUTOMATIC writes `shellProfileId=""` and `shellProfileOverrides=""`; GRAPHICS DRIVER opens the existing `DriverActivity` |
| Why it cannot disagree with a run | the effective values are `GpuRouter.resolve(profile, stored, overrides, economy)` with the same stored values `GameActivity.applyOptions()` reads, and a test pins that the page's reader returns exactly those values; the profile line is built from the same `GpuProfiles.Profile` the run routes (`unverified` flag included) |
| Override semantics | AUTO is the absence of a field in `shellProfileOverrides`, never a copy of the profile's value, so a later database fix still reaches a player who overrides nothing. A tap cycles from the value **in force** (`GpuSettings.next`): AUTO → next offered value → … → AUTO, so the first tap is always a visible change and the last returns the field to the profile |
| Tests run | `:app:testDebugUnitTest :app:assembleDebug -PprebuiltNative=/tmp/prebuilt` → **BUILD SUCCESSFUL**; **728 tests in 70 result classes, 0 failures** (4 new in `GpuSettingsTest`). apk 58,754,962 B with `libpes17.so` = `b67a636a…` (pin intact); tracked container restored. |
| Environment | the sandbox was rebuilt: JDK 17 (Temurin 17.0.21.1), Android SDK 35 + build-tools 35.0.0 + NDK r28c installed under `~/toolchain`. `gradle.properties` asks for `-Xmx4g`, which an OOM kill takes down on this 4 GB host, so the build ran with `-Dorg.gradle.jvmargs="-Xmx1400m …" -Dkotlin.daemon.jvm.options=-Xmx900m --no-parallel --max-workers=1` (no tracked file changed). |
| AC status | "Shows the same values the log reports; no Vulkan → clear message" — the value path is unit-tested against `GpuRouter`, and the no-probe path is a text line. **Screenshots and a real tap-through need a device: not run.** |
| Rollback | Revert the commit; the manifest entry, the theme-free layout and the `TAB_GPU` branch are the only touch points outside the new files. |

### P4-T03 — Driver import, validation and revert — **DONE (built)**

| Field | Value |
|---|---|
| Commit | see §11 ("P4-T03"); pushed to `origin/tfix21` |
| What already existed | the zip import, the ARM64/Android/API/vendor/GPU checks (`DriverPackage.vet`), the family guard on selection (`DriverApplier`), the one-tap System Stock Driver row, and the refusal reasons in every language |
| What was missing | a bare `.so` could not be imported at all: the picker took a zip and `DriverStore` unzipped it. A library handed over on its own — which is what most community Turnip/PanVK builds are — was refused as a bad zip |
| New | `DriverStore.importLibrary` (writes the library into a staging folder plus a synthesized `meta.json`), `DriverStore.importAny` (one picker: the first four bytes decide zip or ELF), `DriverStore.install` (the validation-and-move tail the two imports now share), `DriverPackage.bareMeta` + `escapeJson` |
| Changed | `DriverActivity.kt` — the picker calls `importAny`; its comment says both forms are accepted. `DriverPackage.kt`, `DriverStore.kt` as above. New test file `DriverLibraryImportTest.kt` (3 tests) |
| Validation of a bare library | the same `vet` a package goes through: ARM64 ELF header, no `GLIBC_`/`GLIBCXX_`, the declared API against the phone, and the vendor family against the section it was imported into. `gpuIds`/`gpuFamilies` checks are skipped because a bare file states none — the page never claims it is known-good for this phone |
| Apply on next run / revert | unchanged and already the only path: `DriverApplier.decide` runs from the launcher before a match, a foreign or missing package is cleared and the system driver used, and choosing the System Stock Driver row writes `prefs.driverDirectory = ""` |
| Tests run | `:app:testDebugUnitTest :app:assembleDebug -PprebuiltNative=/tmp/prebuilt` → **BUILD SUCCESSFUL**; **731 tests in 71 result classes, 0 failures** (3 new). apk built with `libpes17.so` = `b67a636a…`; tracked container restored |
| AC status | "Wrong family refused; system restore offline; failed load falls back with a message" — the first two are covered by unit tests and existing code; **the device run with an imported driver and a refusal case was not possible here (no phone, no adb)** |
| Rollback | Revert the commit; `import`/`importStream` are unchanged in behaviour, the bare-library path is additive |

### P5-T01 — ControlsHubActivity — **DONE (built)**

| Field | Value |
|---|---|
| Commit | see §11 ("P5"); pushed to `origin/tfix21` |
| New files | `ControlsHubActivity.kt`, `res/layout/activity_controls_hub.xml` |
| Changed | `HomeActivity.kt` (the CONTROLS tab opens the hub, `TAB_CONTROLS = 3`), `AndroidManifest.xml` |
| Cards | EDIT CONTROLS (`ControlsEditorActivity`), LEFT STICK (`LeftStickActivity`, with the mode it will use appended on resume), PREVIEW (`LeftStickPreviewActivity`), LAYOUTS (`LayoutsActivity`), SETTINGS (`SettingsActivity`) |
| Nothing reimplemented | every card opens the screen that already existed; the in-match pause menu keeps its own entries |

### P5-T02 — Editor in shell chrome — **DONE (built, styling only)**

| Field | Value |
|---|---|
| New file | `res/layout/view_editor_bar.xml` (BACK + the editor's title on a translucent strip) |
| Changed | `ControlsEditorActivity.kt` — inflates and adds the strip above the canvas; `finish()` on BACK |
| What is untouched | the pad canvas, `TouchOverlayView`, `ControlEditPanel`, every control coordinate, the `Theme.PES17.Game` theme and the full-screen handling — the strip is additive and no touch path was altered |

### P5-T03 — Left Stick screens in the shell — **DONE (built)**

| Field | Value |
|---|---|
| Change | both stick screens are cards on the hub (P5-T01); the screens themselves, their `Prefs` keys and the preview view are unmodified |
| AC status | "all stick settings round-trip" is covered by the existing `LeftStickFeelTest`/`StickVectorTest`/`StickPreviewSizeTest` (unmodified, green); **before/after screenshots need a device: not run** |

### P5-T04 — LayoutsActivity over LayoutStore — **DONE (built)**

| Field | Value |
|---|---|
| New files | `LayoutsActivity.kt`, `res/layout/activity_layouts.xml` |
| Changed | `AndroidManifest.xml` |
| The page | the five numbered places always listed (empty ones say so), then named layouts sorted by name; tapping an empty place saves the pad in use into it; tapping a saved one offers Load / Rename / Duplicate / Export / Delete; EXPORT CURRENT shares the pad in use; IMPORT reads a file through `LayoutEnvelope` and stores it in a free place without applying it |
| Storage | only `LayoutStore`/`ControlLayout` slot helpers — no second scheme, no format change, ids stay the file names and names stay inside the file |
| AC status | five slots always listed and named layouts sorted — both are the code's own ordering and the existing `LayoutSlotsTest` covers the store. **Screenshots and a file-listing check on a device were not possible** |

### P5-T05 — Touch parity evidence — **BLOCKED (device)**

Every §6 subsystem has to be exercised on a phone at a fixed layout, with screenshots and the 58 original test files re-run. The unit suite (731 tests, all 58 original files unmodified) is green here, but **there is no device or emulator in this workspace**, so the parity report is not produced and the phase's device gate stays open.

### P6-T01 — Additive shell keys and ShellMigration — **DONE (built)**

| Field | Value |
|---|---|
| New files | `ShellMigration.kt`, `ShellMigrationTest.kt` (7 tests) |
| Changed | `Prefs.kt` — **additive only**: `shellVersion`, `shellHudSeeded`, `shellHudVisible`, `shellHudLevel`; no existing key was renamed, retyped or removed. `HomeActivity.kt` — runs the migration once, with the profile the database would match |
| Rules | runs once (`shellVersion`); seeds the shell's HUD copy from `hudLevel`/`showStats` only when it has never been written; pins the matched profile only when the player has neither chosen one nor overridden a field; never touches an old key |
| Tests run | `:app:testDebugUnitTest :app:assembleDebug -PprebuiltNative=/tmp/prebuilt` → **BUILD SUCCESSFUL**; **738 tests in 72 classes, 0 failures** (7 new). apk built with `libpes17.so` = `b67a636a…`; tracked container restored |
| AC status | "running twice changes nothing; old keys untouched" — the second scenario is exactly what `aFreshVersionPlansNothing` / `runningTwicePlansTheSameNothing` assert, and the plan never writes `hudLevel`. The **key dump before/after on a device was not possible** |

### P6-T02 — Export and import in the new page — **DONE (built)**

| Field | Value |
|---|---|
| Where | `LayoutsActivity` (P5-T04): EXPORT CURRENT shares `LayoutEnvelope.export` of the pad in use; IMPORT reads through `LayoutTransfer`, validates with `LayoutEnvelope.import` and stores into a free place |
| Rejections | the envelope's own reasons are shown verbatim in a dialog; nothing is applied unless the whole file reads |
| AC status | the envelope round-trip and its rejections are covered by the unmodified `LayoutEnvelopeTest`; the on-device share/import sheet is **not run** (no device) |

### P6-T03 — Upgrade and downgrade evidence — **PARTIAL (tests only)**

| Field | Value |
|---|---|
| Covered here | the migration is additive and idempotent (`ShellMigrationTest`); the layout format and `Prefs` keys are untouched, so an older build reading the same file sees what it did before; `LayoutStore` still migrates a pre-slot `controls.json` on load (existing `LayoutSlotsTest`) |
| Not covered | an actual install-over-the-old-build and downgrade on a phone, which is the task's own evidence and needs hardware. Recorded as open, not claimed |

### P7-T01 — Configurable HUD — **DONE (built)**

| Field | Value |
|---|---|
| New files | `HudSettingsActivity.kt`, `res/layout/activity_hud_settings.xml`, `HudGeometry.kt` (pure: corners, sizes, opacity clamp), `HudGeometryTest.kt` (4 tests) |
| Changed | `Prefs.kt` — additive `shellHudPosition`, `shellHudSize`, `shellHudOpacity`; the P6 keys `shellHudVisible`/`shellHudLevel` now carry the page. `HomeActivity.kt` — the HUD tab opens the page. `AndroidManifest.xml`. `GameActivity.kt` — the readout reads `shellHudVisible`/`shellHudLevel` and `applyHudPlacement()` moves the existing container to the chosen corner with the chosen size and opacity. `res/values*/strings.xml` — 14 keys in all eight languages |
| Why the match was touched here | P8-T02 asks for the HUD *inside* the match. Rather than build a second overlay over the one that already exists (which would duplicate the text logic and add a second click target), the shell's three new geometry keys were applied to the container the match already draws. The text, its 1 Hz tick, its developer card and its non-clickable behaviour are unchanged |
| The level stays in step | the page writes both `shellHudLevel` and the old `hudLevel`; the in-match menu still writes `hudLevel`. Because the match now reads the shell key, a level set in either place shows in the other — the two cannot disagree |
| Tests run | `:app:testDebugUnitTest :app:assembleDebug -PprebuiltNative=/tmp/prebuilt` → **BUILD SUCCESSFUL**; **742 tests in 73 classes, 0 failures** (4 new). apk built with `libpes17.so` = `b67a636a…`; tracked container restored |
| AC status | "config persists" — every control writes a preference, and the geometry arithmetic is unit-tested; **the in-match screenshots and the 1 Hz-outside-match observation need a device and are not run** |
| Rollback | Revert the commit; the shell keys are additive and the match returns to `showStats`/`hudLevel` |

### P7-T04 — Licences screen — **DONE (built)**

| Field | Value |
|---|---|
| New files | `Licences.kt` (the asset name, the components the page must name and the names it must never carry), `LicencesActivity.kt`, `res/layout/activity_licences.xml`, `assets/licences.txt`, `LicencesTest.kt` (4 tests) |
| Changed | `AndroidManifest.xml` (`.LicencesActivity`), `activity_home.xml` + `HomeActivity.kt` (an EXTRAS button), `res/values*/strings.xml` (3 keys in all eight languages), `.gitignore` (one exception: `*.txt` was ignoring the asset) |
| What the page lists | this repository (GPL-3.0-only), XenonRecomp (MIT), the Xenia-derived shader interpreter in `runtime/gpu/xe` (BSD-3-Clause), ffmpeg-xenia, the libraries bundled with XenonRecomp (tomlplusplus, fmt, xxHash, libmspack, simde, tiny-AES-c, TinySHA1), the Barlow fonts (SIL OFL 1.1) and AndroidX/Jetpack/Kotlin (Apache-2.0) |
| What it states | the game is not distributed (the player supplies the disc image and its hash is checked) and community drivers are not distributed |
| Tests run | `:app:testDebugUnitTest :app:assembleDebug -PprebuiltNative=/tmp/prebuilt` → **BUILD SUCCESSFUL**; **746 tests, 0 failures**. The APK contains `assets/licences.txt` (2,243 B) and `lib/arm64-v8a/libpes17.so` = `b67a636a…` (pin intact); tracked container restored |
| AC status | "every shipped third-party component listed" — enforced by `LicencesTest` against the asset, not by memory; "no competitor name used as a component" — the same test fails on `pes 2018`, `efootball` or `1.05`. The screenshot needs a device: **not taken** |
| Rollback | Revert the commit; the manifest entry, the template button and the asset are the only touch points |

### P7-T02 — Launcher background — **DONE (built)**

| Field | Value |
|---|---|
| New files | `LauncherBackground.kt` (gradient or picked clip, and the grant check), `BackgroundSettingsActivity.kt`, `res/layout/activity_background_settings.xml` |
| Changed | `activity_home.xml` — the root is a `FrameLayout` whose first child is `@id/home_backdrop`; the page is transparent over it. `HomeActivity.kt` — the BACKGROUND tab opens the page, `attach` in `onCreate`, `refresh` in `onResume`, `release` in `onPause`. `Prefs.kt` — additive `shellBackgroundMode`, `shellBackgroundUri`, `shellBackgroundSound`. `AndroidManifest.xml`. `res/values*/strings.xml` (10 keys in all eight languages) |
| Defaults | gradient (`MODE_GRADIENT`), built from the theme's own `pesPage`/`pesPanel` colours so Light and Dark Mode both hold. A clip is opt-in, its sound is off unless turned on, and the gradient shows whenever the grant is gone, the file is unreadable or the clip will not open |
| Tests run | built and tested with the P7-T04 commit above; 0 failures |
| AC status | "survives restart" and "revocation handled" are code paths (a persisted read grant, and a `persistedUriPermissions` check before every play), **not device observations**. The 200 ms JOGAR-readiness limit is **not measured**: the gradient is one drawable and a clip only decodes after `setVideoURI`, but no timing was taken here |
| Risk recorded | a clip behind the cards is a battery cost the player chose; it is off by default on every install |
| Rollback | Revert the commit; the three keys are additive and the home layout returns to a single `LinearLayout` |

### P8-T01 — Pause-menu styling alignment — **DONE (built, not viewed)**

| Field | Value |
|---|---|
| Changed | `PesMenu.kt` — the palette constants only: `PANEL` `0xFF0B1420` → `0xFF0A1B45` (`pes_navy`), `PANEL_EDGE` → `0xFF14306B`, `HEADER` `0xFF1D5B93` → `0xFF004D98` (`pes_blue`), `FOOT` → `0xFF071233`; the page title tracks its capitals by 0.06 like the shell's tab strip |
| Not changed | row order, row actions, `releaseEverything()` and every `paused` transition — the task allows colours and typography only |
| Tests run | built with the P7 commits; 746 tests, 0 failures. There is no test for a colour, so the build is the only check |
| AC status | "every row does what it did" rests on the diff being constants; **the menu was not looked at** (no device or emulator), so the before/after screenshots and the walkthrough are outstanding |
| Rollback | Revert the commit; four constants and one line of tracking |

### P7-T03 — Locales: it, de, tr — **DONE** (commits `204ca53`, `f40f9f6`, `74822b6`)

| Field | Value |
|---|---|
| Done (Italian) | `res/values-it/strings.xml` with **all 1,033 keys**, checked against the base by a script: no key missing, none extra, none duplicated, and every `%1$s`/`%1$d`/`%%` in the same place as its English text. The 69 strings marked `translatable="false"` (the capture/debug tool) are copied as they are: they are English on purpose |
| Wired | `"it"` added to `Localization.TAGS` and handled in `normalizeTag` and `label`; `language_name_it` (`Italiano`) in all nine folders including English; `<locale android:name="it" />` in `res/xml/locale_config.xml`; `TranslationsTest`'s own folder set gained `it`, so a missing key there now fails the suite |
| Tests run | `:app:testDebugUnitTest :app:assembleDebug -PprebuiltNative=/tmp/prebuilt` → **BUILD SUCCESSFUL**, **746 tests, 0 failures**; the APK still packages `libpes17.so` = `b67a636a…`; tracked container restored |
| Done (German) | `res/values-de/strings.xml` with **all 1,035 keys** (the base grew by `language_name_de`), the same script check: no key missing, none extra, none duplicated, every placeholder in the same place. `Deutsch` as its own name in all ten folders; `"de"` in `TAGS`/`normalizeTag`/`label`; `<locale android:name="de" />`; `TranslationsTest` gained `de`, and `LocalizationTest`'s unknown-tag probe moved from `de` to `ja` because `de` now ships |
| Done (Turkish) | `res/values-tr/strings.xml` with **all 1,036 keys** (the base grew by `language_name_tr`), the same script check: no key missing, none extra, none duplicated, every placeholder in the same place, no empty value. `Türkçe` as its own name in all eleven folders; `"tr"` in `TAGS`/`normalizeTag`/`label`; `<locale android:name="tr" />` in `locale_config.xml`; `TranslationsTest` gained `tr` in the folder set and in the autonym allow-list |
| Turkish tests run | same commands → **BUILD SUCCESSFUL**, **746 tests, 0 failures**; APK still packages `libpes17.so` = `b67a636a…`; tracked container restored |
| Turkish quality | machine translation (Google translate endpoint); five button labels were corrected by hand afterwards (`Kaydet`, `Kapat`, `İptal`, `Tamam`, `ÇIK`). Everything else is unedited machine output and **must be reviewed by a Turkish speaker before P10** |
| Still open | a Turkish speaker's review of the long hints; no functional gap |
| Why one at a time | `TranslationsTest` refuses a folder that is missing a key, so a locale lands complete or not at all. One language per commit is the smallest change that is honest and testable |
| German tests run | same commands → **BUILD SUCCESSFUL**, **746 tests, 0 failures**; APK still packages `libpes17.so` = `b67a636a…`; tracked container restored |
| Note kept from the plan | these are machine-quality translations of long hints; have a speaker review them before P10 |
| Rollback | Revert a commit; that `values-xx` disappears and the language screen stops offering it |

### P10-T01 — Pin bump and release notes — **PARTLY DONE** (pin and notes; measurements missing because P9 is blocked)

| Field | Value |
|---|---|
| Why it ran early | The engine in the tree is now newer than the pinned one. Shipping an apk whose library the pin does not name is exactly the drift P0-T01 corrected, and the owner's latest instruction puts a rebuilt engine in the shipped apk. The plan's own order (P9-T03 first) cannot be met: P9 needs five phones and none is reachable here. Recorded as a deviation, not hidden |
| Pin | `ENGINE_COMMIT=6a17ec5` (the source commit), `ENGINE_REPO_COMMIT=cf89a9f` (the container commit), `ENGINE_APK_SHA256=24709edd…`, `ENGINE_SO_SHA256=763087fb…`. `ENGINE_TAG=V0.2.5-native` and `ENGINE_SOURCE=tree` unchanged: there is still no GitHub release asset |
| Container | `android/app/build/outputs/apk/debug/app-debug.apk`, 59,051,471 B, SHA-256 `24709edd19bae8ec430c35bf993edbd5d6982404f6366210ad2e8162001a04f7`, versionCode 63 / `V0.2.5-native`, committed (git-ignored path, added with `-f` as the previous container was) |
| Notes | `release/notes-0.2.5-native.md`: engine identity, the three hashes, what was verified, the four known gaps. It states plainly that no phone ran the build |
| Tests run | `tools/fetch_engine.sh /tmp/stage3` with `ANDROID_NDK_ROOT` set: release asset 404 → committed container unavailable before the push → **`libpes17.so sha256 ok (build-android (built here))`**, staged 139,514,160 B `763087fb…`, exit 0 |
| AC status | "fetch reproduces hashes" — met for the library; the container path can only be checked after this commit is pushed. "Log prints all four identifiers" — the fetch log prints tag, commit, apk hash and library hash. The release notes' measurements section is **empty on purpose**: no device data exists |
| Rollback | `git revert` the pin commit; the previous four values are quoted in §11 |

### P10-T01 (2026-12-10, `tfix22`) — the pin moves to the shipped engine — **DONE for the pin**

| Field | Value |
|---|---|
| Why | The tfix21 pin (`763087fb…` in `cf89a9f`) was stale: the commit `c3bbbba` shipped an APK whose engine is `c9e9f427…`, so a build from the pin would package an engine older than the sources beside it |
| Pin | `ENGINE_TAG=V0.2.6-native`, `ENGINE_COMMIT=6a334a9` (the last commit that changed native sources), `ENGINE_REPO_COMMIT=c3bbbba`, `ENGINE_APK_SHA256=7cc76a59…`, `ENGINE_SO_SHA256=c9e9f427…`; `ENGINE_SOURCE=tree` unchanged |
| Container | `android/app/build/outputs/apk/debug/app-debug.apk`, 58,994,653 B, `7cc76a59…`, versionCode 64 / `V0.2.6-native` — byte-identical to the GoFile file `KA0wn2n9` |
| Engine | `lib/arm64-v8a/libpes17.so`, 139,504,560 B, `c9e9f427…` |
| Tests run | `tools/fetch_engine.sh /tmp/pincheck --audit` — release asset 404 → committed container from `c3bbbba`: `apk sha256 ok` and `libpes17.so sha256 ok`, staged library `c9e9f427…`, symbol audit 47 wanted / 52 exported / all present, exit 0 |
| AC status | "fetch reproduces the hashes" — met, from a public raw link to commit `c3bbbba`. The tag still has no release asset |
| Rollback | Previous values: `ENGINE_TAG=V0.2.5-native`, `ENGINE_COMMIT=6a17ec5`, `ENGINE_REPO_COMMIT=cf89a9f…`, `ENGINE_APK_SHA256=24709edd…`, `ENGINE_SO_SHA256=763087fb…` |

### P10-T02 — APK audit and packaging checks — **DONE** (one finding fixed, see below)

| Field | Value |
|---|---|
| Identity | `package com.pes2017.recomp`, versionCode **63**, versionName `V0.2.5-native`, minSdk **26**, targetSdk **35**, label `PES 2017`, `native-code: 'arm64-v8a'` only — no 32-bit ABI, no new package id |
| Native packaging | `lib/arm64-v8a/libpes17.so` = `763087fb…` (the rebuilt engine, not the old prebuilt); the four adrenotools hook libraries beside it; `zipalign -c -P 16 4` passes; `verify_android_libs.sh` reports 16 KB LOAD alignment |
| Contents audit | No `.xex`, `.iso`, `.pk`, `.cpk`, keystore, `.pem` or secret file in the archive; the largest entries are the engine, the two dex files, `resources.arsc` and the launcher artwork. The game is not distributed |
| Competitor vocabulary | `grep -ril -E "efootball\|dream league\|dreamleague\|fifa\|pes 2018\|pes2018\|1\.05"` over dex, `resources.arsc`, assets and res found **one real hit**: `resources.arsc` carried “eFootball” eleven times through `stick_mode_hint`, which every language shipped (“…and follows it, as eFootball does…”). **Fixed**: the hint now describes the two modes without naming another product, translated again in all eleven folders |
| Remaining hits, documented | After the fix only `classes3.dex` still contains the three words, from `Licences.FORBIDDEN = listOf("pes 2018", "efootball", "1.05")` — the app's own blocker list for patch and game-file content, not text shown to a player. Left in place on purpose: it is the check, not the content. `res/drawable/abc_ic_menu_cut_mtrl_alpha.xml` matches only on a vector coordinate (`1.05`), not a version |
| Tests after the fix | `:app:testDebugUnitTest :app:assembleDebug` → **BUILD SUCCESSFUL**, **746 tests, 0 failures**; the container was rebuilt and committed (`cf89a9f`, `24709edd…`) and the pin moved to it |
| AC status | ABI, minSdk, alignment, symbols and contents pass; the competitor grep is clean in user-visible resources. Met for the artifact that exists — which is a debug container, not a signed release (that is P10-T03) |
| Rollback | Revert the fix commit; the old hint returns and the audit finding comes back with it |

### P11-T02 — Rollback rehearsal and runbook — **RUNBOOK DONE, REHEARSAL BLOCKED**

| Field | Value |
|---|---|
| File | `docs/ROLLBACK.md`: engine rollback (the pin and `tools/fetch_engine.sh`, no reinstall) separated from an apk-over-apk downgrade, the same-key rule, `adb install -r -d`, and the explicit warning that uninstall or Clear storage destroys `controls.json` and the saves |
| Data checks it requires | `controls.json` and its backup parse and match the pad on screen; language, frame-rate limit, resolution and stance survive; a match starts; a save loads |
| AC status | "layouts and saves intact after rollback; boot succeeds" — **not met**: the steps have never been executed. The document says so in its first two lines rather than implying a rehearsal happened |
| What unblocks it | Any phone with the debug key installed twice (two versionCodes) and a real save |
| Rollback | Delete the document; nothing else depends on it |

## 5. Blocked tasks

| Task | Blocked on |
|---|---|
| P0-T03 | owner supplying the G95 evidence list in §9 |
| P0-T04 | P0-T03, and a device or emulator for the menu/match runs |
| P1 tasks that need a device (P1-T01 checklist) | a real device / emulator; none in this workspace |
| P7-T01/P7-T02/P7-T04/P8-T01 screenshots, the 200 ms timing, and P8-T02's D2/D3 | a real device / emulator; none in this workspace |
| everything after P0 | P0 completion |

---

## 6. Decisions log (do not reopen without new evidence)

| # | Decision | Rationale | Recorded |
|---|---|---|---|
| D1 | Keep AOT guest execution; no dynamic executor | Competitor advertises static recompilation (`docs/IMPLEMENTATION_HANDOFF.md` §2); Xenia has no ARM64/Android backend; new core = 8–12 engineer-months with compatibility risk | planning |
| D2 | Adopt the competitor's launcher/UX and compatibility layer, not their binaries | No licence; wrong title's guest code | planning |
| D3 | Preserve the touch system by relocation, never rewrite | Requirement; their editor is a strict subset | planning |
| D4 | No title-update machinery, no in-app game download | PES 2017 1.00 target; we do not distribute the game | planning |
| D5 | Layout/prefs formats frozen; shell keys additive | Downgrade safety | planning |
| D6 | Profile data lives in JSON, not code | Data-only emergency updates | planning |
| D7 | P0 gates all measurement-dependent work | Unattributed baselines invalidate later claims | planning |

---

## 7. Validation findings (this session)

Verified against the repository and corrected in the handoff/tasks:

1. **JNI count was wrong.** `grep -c "PES17_NATIVE("` returns 52 because it matches the `#define` at `runtime/android/jni.cpp:261`. The real number is **51**; Kotlin declares **46**; the five C++-only natives are `nativeInviteFriends`, `nativeLanPeers`, `nativeLanPeerNames`, `nativeLanJoinPeer`, `nativeApplyTu6`.
2. **Input count was wrong.** The input block is **14** entry points (jni.cpp:607–713), not 13. **11** belong to the touchscreen system, **3** to physical gamepads.
3. **Test count was wrong.** There are **58** test files in `android/app/src/test/java/com/pes2017/recomp/`, not 61.
4. **Locale arithmetic was wrong.** The app ships 8 languages (`values`, `ar`, `es`, `fr`, `hi`, `id`, `pt-rPT`, `ru`); the competitor ships 9 (pt, en, es, fr, it, de, ru, tr, id). To cover their set we must add **it, de, tr** (P7-T03), reaching **11** total — not 9 or 10. `pt-PT` is European Portuguese; their `pt` is Brazilian and is out of scope unless requested.
5. **Engine pin has six values, not five** (`ENGINE_TAG`, `ENGINE_SOURCE`, `ENGINE_COMMIT`, `ENGINE_REPO_COMMIT`, `ENGINE_APK_SHA256`, `ENGINE_SO_SHA256`). Current pins `1a4e082e…` / `58dc5f88…` / `90785c4`; shipped engine is `b67a636a…` → P0-T01.
6. **U6 resolved in P2-T02 — there is no standalone CAS path.** `upscaler.cpp` builds exactly two passes: EASU (`guest_output_ffx_fsr_easu_ps`) writes `slot.easu`, and RCAS (`guest_output_ffx_fsr_rcas_ps`) samples that image (`s.easuSet`) and writes `slot.rcas`, which the presenter blits. `PES17_UPSCALER` accepts the single word `fsr` and nothing else, and both pipelines are created together in `Initialise()`. Sharpening therefore cannot be run without the upscale, so the IMAGE page labels it "FSR 1 (RCAS)" and offers no CAS switch; a real contrast-adaptive pass is P3-T04's, if ever.
7. **Gradle file is `android/app/build.gradle.kts` (Kotlin DSL), not `build.gradle`.** `BuildConfig.PES_XEX_SHA256` is consumed at `MainActivity.kt:486` and `InstallActivity.kt:503`; P0-T02/P10-T01 must name `build.gradle.kts` accurately.
8. No contradictions found in: architecture vs. objective (competitor engine approach + their app experience + our touch system + PES 2017 1.00), the preservation contract vs. the touch call graph, or the licensing position.

---

## 8. Open questions (unresolved, carried forward)

| # | Question | Blocks | Resolution |
|---|---|---|---|
| U1 | Any dynamic execution path in the competitor binary | nothing (confirmation only) | `readelf`/`strings` on their `libmain100.so` |
| U2 | Their kernel-import coverage | nothing | not actionable |
| U3 | Their shader path / pipeline-cache design | nothing | not needed unless a stutter survives P9 |
| U4 | Which engine/APK produced "7 fps", and on which screen | P0-T03/T04, P3 defaults | G95 evidence list §9 below |
| U5 | G95's real GPU identity (G76 MC4 vs G57/G52) | P3 profile row | `nativeProbeGpu()` output |
| U6 | Standalone CAS vs. FSR RCAS | nothing | **Resolved (P2-T02)**: no standalone CAS exists — RCAS samples EASU's output inside FSR 1. Not offered; see §7.6 |
| U7 | PowerVR/Xclipse real behaviour | two profile rows | hardware needed |
| U8 | Competitor's exact launcher visuals | polish only | view public footage; reproduce structure, not assets |
| U9 | Whether their profiles are data or code | nothing | not actionable |

---

## 9. G95 evidence required before P0 can produce a baseline

1. `game.log` for the 7 fps run (engine tag/commit/`ENGINE_SO_SHA256`, `gpu:`, `fstats:`, `pinning:`, `affinity:`, `PES17_MALI_STATUS`) + matching `logcat`.
2. Exact APK (versionName/versionCode + SHA-256) and `lib/arm64-v8a/libpes17.so` SHA-256.
3. Whether the measurement was menu, pre-match, in-match, replay or cutscene, and the settings in force.
4. Device model + `nativeProbeGpu()` fields (`gpuVendorId`, `gpuDeviceId`, `gpuDriverVersion`, `gpuVulkanApi`, `gpuProbeName`).
5. Performance and thermal logs (`dumpsys thermalservice`, battery temperature before/after, `fps.sh`/`match_fps.sh` output, duration).

Until all five exist, the 7 fps figure is recorded as an **unattributed user report**, not a benchmark.

---

## 10. Session protocol

**Start of session**
1. Read this file fully.
2. `git rev-parse --abbrev-ref HEAD` and `git rev-parse --short HEAD`; compare with §1. If they differ, find out why before doing anything.
3. `git status --porcelain`; a dirty tree that does not match §1 (or the last session's closing note) is a stop-and-report condition.
4. Open `docs/IMPLEMENTATION_TASKS.md` at the task named in §1 (or the last "next task" in §11).
5. Reconcile: does the repository actually contain that task's deliverables? Check files, not memory. If the tracker says done but the files are absent, mark the task **not done** and note the discrepancy.
6. Verify prerequisites of the next task are genuinely complete.
7. Resume only from the first incomplete task.

**During a session**
- One task per commit-sized change. Do not bundle a move with a behaviour change.
- Run the task's own tests/acceptance checks, not a broader suite.
- If a task cannot be completed as written, stop and record why in §11 rather than improvising around a frozen file.

**End of session**
1. Update §1 (phase/task/next), §3 (phase state), §4 (completed + evidence), §5 (blocked), §11 (session log).
2. Record the commit hash(es) produced, or "no commit".
3. Record build/test results actually observed, including failures.
4. Write the next task ID and the first concrete step for it.
5. Never mark a task complete without its evidence recorded.

---

## 11. Session log

### 2026-12-10 — tfix22: the pin names the shipped APK's engine

`tools/engine_pin.sh` named the tfix21 engine (`763087fb…` in container
`cf89a9f`) while the commit `c3bbbba` shipped `c9e9f427…` in a 58,994,653 B APK
(`7cc76a59…`, versionCode 64 / `V0.2.6-native`). The pin now names that engine:
`ENGINE_COMMIT=6a334a9` (last native-source change), `ENGINE_REPO_COMMIT=c3bbbba`,
`ENGINE_APK_SHA256=7cc76a59…`, `ENGINE_SO_SHA256=c9e9f427…`, `ENGINE_TAG`
`V0.2.5-native` → `V0.2.6-native`.

**Evidence.** `tools/fetch_engine.sh /tmp/pincheck --audit` exits 0: the release
asset is 404, the committed container at `c3bbbba` is downloaded, both hashes
match, the staged library hashes to `c9e9f427…`, and the symbol audit reports 47
entry points wanted, 52 exported, every one present. No device run was made.

**Also recorded.** `docs/REMAINING_PLAN_2026-12-10.md` — the ordered plan for
the open phases: W1-W8 in this workspace, D1-D12 device runs, and the owner
decisions (U1-U5, S1-S2).

### 2026-12-09 — tfix21: P10-T01 pin, P10-T02 audit

**The pin now names the rebuilt engine.** `ENGINE_COMMIT=6a17ec5`,
`ENGINE_REPO_COMMIT=cf89a9f` (the committed debug container), `ENGINE_APK_SHA256
= 24709edd…`, `ENGINE_SO_SHA256 = 763087fb…`. `ENGINE_TAG` and
`ENGINE_SOURCE=tree` stay: there is still no GitHub release asset, so
`tools/fetch_engine.sh` falls back to the tree build and refuses anything that
does not hash to `763087fb…` — which it did, exit 0, on the staged copy.
Dependency deviation, recorded not hidden: the plan puts P9-T03 before P10-T01,
and P9 needs five phone measurements that cannot be taken here. Shipping an
apk whose engine the pin does not name is worse than the deviation.

**The audit found something.** `resources.arsc` carried the word “eFootball”
eleven times, through `stick_mode_hint` in every language. That is competitor
branding in shipped UI text, and the plan forbids it. The hint was rewritten
and re-translated in all eleven folders, and only `Licences.FORBIDDEN` — the
app's own content blocker list — still carries the words, in code.

**Evidence.** 746 tests, 0 failures after the fix; `aapt dump badging` shows
arm64-v8a only, minSdk 26, target 35; `zipalign -c -P 16 4` passes; the new
container is `cf89a9f`, 59,051,471 B, `24709edd…`, and its
`lib/arm64-v8a/libpes17.so` is still `763087fb…`.

### 2026-12-09 — tfix21: P0-T02, the native engine rebuilt from the owner's XEX

**The executable.** The supplied Dropbox link returned the real file: 32,493,568 B,
SHA-256 `b914ec9a1abb3a9b42a64255b6aa8ff27312da126f7c18f8c880106b832779e6`,
the recorded hash exactly. It was left untouched and used only as a build input.

**The missing tree.** `ppc/` was generated here for the first time on this branch:
`XenonAnalyse` (1,329 switch tables) then `XenonRecomp`, one converging pass,
1,420 files, 0 jump-table errors, profile `balanced`. GCC 13 cannot compile the
vendored `xbox.h`, so the host recompiler was built with zig 0.13.0's clang 18,
which also needed `-mno-avx512f` for xxHash. `third_party/libadrenotools` came
from `android/fetch_deps.sh`, so the engine carries the same
`PES17_HAVE_ADRENOTOOLS=1` define as the pinned one.

**The library.** NDK r28c, cmake 4.5.1, ninja 1.13.2, 1,681 edges, about 54
minutes on 4 vCPU / 8 GiB. The first link failed the MTE gate on the NDK's
prebuilt libunwind, so `tools/build_libunwind.sh` rebuilt it with the
`getauxval(AT_HWCAP2)` guard and the engine was relinked: stripped
**139,514,160 B, `763087fb…`**. A `ninja -t clean` and a full second build in
the same directory gave the identical unstripped (`8bc25f80…`) and stripped
(`763087fb…`) files.

The machine could not be enlarged: this workspace is fixed at 4 vCPU / 8 GiB
with about 15 GB free, and no other runner is reachable from it. The build fits
that minimum; the requested 8 cores / 16 GiB / 100 GB were **not** available
and are not claimed.

**The APK.** `:app:assembleDebug -PprebuiltNative=/tmp/engine` → 59,051,471 B,
`24709edd…`, packaging `lib/arm64-v8a/libpes17.so` = `763087fb…` plus the four
adrenotools hooks; `zipalign -c -P 16 4` passes. **Not installed, not run:** no
phone or emulator here.

### 2026-12-08 — tfix21: P7-T03, German

**One language, complete.** `res/values-de/strings.xml` carries all 1,035
strings of the base, checked by the same script as Italian: no key missing, no
extra key, no duplicate, every format placeholder in the same place. The
sixty-nine `translatable="false"` strings (the capture tool) are the English
text on purpose. The base and the other nine folders gained `language_name_de`
(`Deutsch`), which is what raised the count from 1,034 to 1,035.

**Wiring.** `"de"` in `Localization.TAGS`, in `normalizeTag` and in `label`;
`Deutsch` as its own name in all ten folders; `<locale android:name="de" />` in
`locale_config.xml`; `TranslationsTest`'s folder set grew by one.
`LocalizationTest` used `de` as its example of a language the app does not
ship, so that probe moved to `ja`.

**Evidence.** BUILD SUCCESSFUL, **746 tests, 0 failures**; `libpes17.so` =
`b67a636a…`; tracked container restored. Commit `f40f9f6`, pushed to
`origin/tfix21`.

**Next.** The same for Turkish — the last of the three.

### 2026-12-08 — tfix21: P7-T03, Italian

**One language, complete.** `res/values-it/strings.xml` carries all 1,033
strings. A script compared it with the base: no missing key, no extra key, no
duplicate, and every format placeholder in the same place. The sixty-nine
strings that are `translatable="false"` (the capture tool) are the English
text on purpose, and the same file also carries them so that a build never
falls back for a missing one.

**Wiring.** `"it"` in `Localization.TAGS`, in `normalizeTag` and in `label`;
`Italiano` as its own name in all nine folders; `<locale android:name="it" />`
in `locale_config.xml` so Android 13+ keeps the choice; `TranslationsTest`'s
folder set grew by one.

**Evidence.** BUILD SUCCESSFUL, **746 tests, 0 failures**; `libpes17.so` =
`b67a636a…`; tracked container restored. Commit `204ca53`, pushed to
`origin/tfix21`.

**Next.** The same for German, then Turkish — one complete folder per commit.

### 2026-12-08 — tfix21: P7-T02, P7-T04, P8-T01

**P7-T04 — licences.** New page whose only source is `assets/licences.txt`,
checked in beside the components it names. `LicencesTest` holds it honest: a
shipped component that stops being listed fails, so does a competitor name or
`1.05`. The asset was invisible to git — the repository ignores `*.txt` — so
`.gitignore` gained one exception, which is the only way that file can be
committed at all.

**P7-T02 — background.** The home screen's root became a `FrameLayout` with a
backdrop behind the cards. `LauncherBackground` draws a gradient from the
theme's own colours (so Light and Dark Mode both work) or plays the clip the
player picked with the system file picker, only while the home screen is in
front: `refresh` on resume, `release` on pause. Three additive keys; a revoked
grant, a deleted file or a clip that will not open all fall back to the
gradient instead of an error.

**P8-T01 — pause menu.** Four palette constants and one tracking value, so the
in-match menu sits in the same navy and blue as the shell. Nothing else in
`PesMenu` moved.

**P7-T03 — not started, and why.** The base set is 1,033 keys and 44,952
characters of English per language. `TranslationsTest` fails on any missing key,
so a locale folder cannot be committed half-done, and a full translation is not
something to improvise. Every service that could have helped is unreachable from
this workspace (Google's endpoint blocked, Lingva behind Cloudflare, MyMemory's
anonymous quota three orders of magnitude too small). The task is recorded as
open with its first step in §4.

**Evidence.** `:app:testDebugUnitTest :app:assembleDebug` → BUILD SUCCESSFUL,
**746 tests, 0 failures** (75 classes); the APK packages `assets/licences.txt`
and `libpes17.so` = `b67a636a…`; tracked container restored. Commits `ea56fbb`
(P7) and `86011d2` (P8-T01), pushed to `origin/tfix21`.


### 2026-12-08 — tfix20: P4-T01

**P4-T01 — four families, and one lock-out avoided.** `DriverVendor` gained
PowerVR (0x1010) and Xclipse; the latter is keyed on its **name** because its
vendor id is AMD's 0x1002, which a desktop Radeon reports too, so
`fromVendorId(0x1002)` deliberately answers null.

The interesting half was a regression the tests raised: recognising a family the
Drivers page has no section for would have disabled both sections on those
phones. `DriverSections.enabled` now treats such a family as "not detected" for
that purpose, while the package guard still refuses the wrong family's folder.

**Evidence.** 723 tests / 0 failures, 69 classes; the compiler caught a
non-exhaustive `when` in `DriverActivity` and the two branches were added. No
PowerVR or Xclipse hardware here, so neither is verified on a device.

**Next.** P4-T02 (`GpuSettingsActivity`: the page that shows the detected facts,
the active profile and the per-field overrides P3-T05 already stores).

### 2026-12-08 — tfix20: P3-T05

**P3-T05 — the router has layers, and phase P3 closes.** `resolve` now applies
four layers least-to-most specific: the stored preference, economy mode (≤ 4 GB
RAM, only ever cheaper), the matched profile, and the player's own per-field
overrides. `Prefs.shellProfileId` and `Prefs.shellProfileOverrides` are additive
and default to empty, so "reset to automatic" is the absence of an override
rather than an undo, and a removed profile id is ignored instead of leaving the
phone with nothing.

**Evidence.** 715 tests / 0 failures, 68 classes; apk with the pinned engine. No
device: the 4 GB threshold and the log line are unverified on hardware.

**Next.** P4-T01 (PowerVR and Xclipse in `DriverVendor`), P4-T02
(`GpuSettingsActivity` — the page that writes those two new keys).

### 2026-12-08 — tfix20: P3-T04

**P3-T04 — the crowd gets a level; FXAA and CAS are refused with reasons.**
`PES17_CROWD_LEVEL` (0/1/2) drops every crowd draw, every second one, or
none; the half level counts per frame so it thins the stands instead of making
them flicker. The IMAGE row is now FULL / HALF / NONE, backed by
`Prefs.crowdLevel` with the old `crowd` key read on upgrade and written on save.
`PES17_COOLER_BIAS` was already done in P2-T02.

FXAA is not added: `renderer_draw.cpp` cannot even be compiled here without the
generated `ppc/` tree, and a new render pass that has never drawn a frame is a
guess. CAS is not added because there is no standalone CAS to switch on (U6).

**Evidence.** 708 tests / 0 failures, 67 classes; apk built with the pinned
engine. The native change is reviewed, not compiled — recorded as such.

**Next.** P3-T05 (per-field overrides, economy mode, reset to automatic).

### 2026-12-08 — tfix20: P3-T03

**P3-T03 — a profile now reaches the engine.** `GpuRouter` resolves the matched
profile against the stored options at start-up and `applyOptions()` sends the
routed values for the nine switches a profile may state, then logs one line:
`gpu: profile=… unverified=… scene=… msaa=… …`. Nothing is written back, so an
override is never mistaken for the player's choice — which is what makes P3-T05's
"reset to automatic" a removal rather than an undo.

The absent-database case is the important one and it is a unit test: no profile,
no asset and no probe answer all leave every stored value exactly as it was.

**Evidence.** 708 tests / 0 failures, 67 classes; apk built with the pinned
`libpes17.so`. The log line itself was not read on a device, and no profile has
been seen to change a run.

**Next.** P3-T04 (the native options a profile still has no switch for:
`PES17_CROWD_LEVEL`, `PES17_FXAA`, a real `PES17_CAS` if one exists).

### 2026-12-08 — tfix20: P3-T01

**P3-T01 — one struct that says what the GPU can do.** `vk::caps::Capabilities`
carries the identity, ASTC (both profiles or none), BC, geometry shader, wide
lines, clip distances, the memory class and whether the device is a software
renderer; `runtime/android/gpu_probe.cpp` fills it during the enumeration it
already does and logs it once as `gpu: vendor=… name=…`. `nativeProbeGpu` gained
a `caps=…` line, so the app sees the same record the log has.

The rules are plain C++ in `capability.cpp`, which is why they can be checked
without a driver: 36 checks, 0 failures. The three changed translation units
compile clean with NDK r28c for `aarch64-linux-android28` — and that check caught
a real mistake: `wideLines` is a `VkPhysicalDeviceFeatures` bit, not a
`VkPhysicalDeviceLimits` field.

**Not verified:** that the values match a real phone (no device), and no link:
the full library still needs the generated `ppc/` tree.

**Next.** P3-T03 (router → engine options), where a matched profile finally
changes a run.

### 2026-12-08 — tfix20: P3-T02

**P3-T02 — the profile database exists and its matcher is pinned.** Schema v1 in
`assets/gpu_profiles.json`, seven profiles (one verified, the rest marked
`unverified` with the source of their numbers named), and a matcher whose order
is device id → device-name substring → vendor → `generic`. Every override is
optional, so the database only ever states what it changes.

The loader fails closed in one direction (an unusable document makes the feature
inert) and open in another (one broken entry costs one profile). Both are tested,
as are the four match branches and the unverified default.

**Evidence.** 702 tests / 0 failures, 66 classes; the asset is packaged in the
apk and the packaged engine is still `b67a636a…`. Not exercised on a device: no
GPU identity has been fed through it, and nothing reads it yet (P3-T03).

**Next.** P3-T01 (native capability struct), then P3-T03 (router → engine
options), which is what makes a profile change a run.

### 2026-12-08 — tfix20: P2-T03

**P2-T03 — the audit, and it found nothing to fix.** `ApplyOptionsCoverageTest`
now fails when a shell control stores a preference no switch carries, when a
preference in the table does not exist, and when the app sends a `PES17_*` name
that appears nowhere under `runtime/`. It also pins `applyOptions()` as the one
place the switches are set, with the driver's vendor/device pair named as the
intentional exception.

The one failing assertion this produced was that driver pair, and the test was
corrected rather than the code: `applyDriverChoice()` is where a driver's
expected identity belongs.

**Evidence.** 690 tests / 0 failures, 65 classes; apk byte-identical to P2-T02's
because this task added only the test.

**Next.** P3-T01 ∥ P3-T02 (capability struct; GPU profile JSON and matcher).

### 2026-12-08 — tfix20: P2-T02

**P2-T02 — the IMAGE tab's second half, and three choices honestly left out.**
Sharpening (FSR 1 plus the sharpness slider), the two dynamic-resolution rules,
30/60 frame rate, the shadow buffer and the crowd are now on the page, each
writing a preference that already had a transport. The shadow buffer is its own
switch instead of a side effect of low-memory mode. Cooler mode is new code:
`dynamic_scale.h` reads its thermal table one Android status earlier when
`PES17_COOLER_BIAS` is set, and `renderer.cpp` reads that switch.

U6 resolved: the runtime has no standalone CAS — RCAS samples EASU's output
inside FSR 1 — so the page says "FSR 1 (RCAS)" and offers no CAS. 120 FPS and an
intermediate crowd level are not offered either, for the reasons in §4.

**Evidence.** 685 tests / 0 failures, 64 classes; `g++` host run of
`tests/dynamic_scale_test.cpp` → 213 checks / 0 failures; apk 58,714,913 B with
`libpes17.so` = `b67a636a…`. Nothing was seen on a screen: no device.

**Next.** P2-T03 (options transport audit, `ApplyOptionsCoverageTest`), which
owns `GameActivity.kt` next.

### 2026-12-08 — tfix20: P2-T01

**P2-T01 — the IMAGE screen exists.** Five named resolutions, the widen/fill
switches, FSR, and the numeric scale behind a disclosure. `ImagePresets` holds
the arithmetic as a pure object so the names are testable, and every control
writes a preference the app already had. 681 tests / 0 failures; apk built with
`libpes17.so` = `b67a636a…`.

**Next.** P2-T02 (dynamic resolution, FPS, sharpening, shadows, crowd).

### 2026-12-08 — tfix20: P1-T04

**P1-T04 — the shell is the launcher.** The log viewer moved into `LogUi` (the
gap P1-T03 recorded), the LAUNCHER filter moved to `HomeActivity`, and
`MainActivity` stays installed and exported with every path intact, opened from
EXTRAS for one release. `aapt2 dump badging` confirms the new launchable
activity; 674 tests / 0 failures; apk carries `libpes17.so` = `b67a636a…`.

Parity table recorded above; the four rows that still route through OLD LAUNCHER
(dark-mode toggle, quit, auto-launch switch, GitHub link) are named rather than
counted as done, and belong to P6/P7.

**Next.** P2-T01 (Image screen).

### 2026-12-08 — tfix20: P1-T03

**P1-T03 — the shell can launch.** JOGAR now checks the installation, copies the
saves and starts the match; SELECT FOLDER runs the same access/permission and
`default.xex` hash checks as the old launcher; auto-detect, the auto-launch
latch, the quit-return guard, `QuickGraphics` relaunch and the driver choice all
run from the shell. The update check moved its screens and download into
`UpdateUi` so both launchers share one implementation rather than two copies.
EXTRAS opens the existing pages.

Build: 674 tests / 0 failures; `app-debug.apk` 58,669,805 B carrying
`libpes17.so` = `b67a636a…`. Device paths unverified — no hardware here.

**Next.** P1-T04, starting with the parity table (the shell still lacks the log
viewer, which must move before the LAUNCHER filter does).

### 2026-12-08 — tfix20: P1-T02

**P1-T02 — the shell exists.** `HomeActivity` + `activity_home.xml` +
`Theme.PES17.Shell`, with the seven-tab strip, the JOGAR card, the build/GPU/
driver header and a section area the later phases fill in. The LAUNCHER filter
stays on `MainActivity` until P1-T04. Eight new strings were added to all eight
shipped languages; `TranslationsTest` caught two Indonesian labels still in
English and they were translated rather than allow-listed.

**Build evidence.** `:app:testDebugUnitTest :app:assembleDebug
-PprebuiltNative=<staged pin>` → BUILD SUCCESSFUL, 674 tests / 0 failures, and
the built `app-debug.apk` (58,662,597 B) carries `libpes17.so` = `b67a636a…`,
which proves the P0-T01 pin is what a build packages. The tracked prebuilt
container was restored afterwards so the commit carries no build output.

**Next.** P1-T03.

### 2026-12-08 — tfix20: P1-T01

**P1-T01 — launcher logic extracted.** `MainActivity` keeps its views and its
comments; the four decisions moved into `GameLocator`, `DriverApplier`,
`PreRunActions` and `UpdatePresenter` with no behaviour change. New
`LauncherLogicTest` (22 tests); the 58 existing test files untouched.
`./gradlew :app:testDebugUnitTest` after provisioning JDK 17 + Android SDK 35
(build-tools 35.0.0): **674 tests, 0 failures**.

Toolchain note: this workspace is capped at 2 vCPUs (`--max-workers=2`), and the
chat exposes no sandbox-resize control; the JVM suite completes in ~2.5 min
anyway. A native/APK build is still impossible here: no NDK and no regenerated
`ppc/` tree.

**Next.** P1-T02 (HomeActivity skeleton).

### 2026-12-08 — tfix20: plan restored, P0-T01

**Setup.** `tfix13` verified at `257934d` (`Add Mali Edition project handoff documentation`),
clean tree, remote `origin` = `https://github.com/typhon-op/pes2017-recomp.git`.
`tfix20` created from that exact commit, pushed, remote verified
(`git ls-remote origin tfix20` → `f4750d13dc2823e60774e1dd705aa9aaaf1fa6a1`).
The plan package was not retrievable from GoFile (the API answers
`error-notPremium` for guest accounts), so the owner supplied it as
`plan.zip` on Dropbox; its three documents were restored as
`docs/IMPLEMENTATION_HANDOFF.md`, `docs/IMPLEMENTATION_TASKS.md`,
`docs/IMPLEMENTATION_PROGRESS.md` and committed.

**Reference files retrieved this session**

| File | Size | SHA-256 |
|---|---|---|
| Our APK `PES2017-tfix11-halfstep.apk` (GoFile `AcolRLrh`) | 58,744,771 B | `5933d3a1a797eb5c696d791ac9a45545641324d77022e489430071a8a6122ef2` |
| Competitor `PES-2018-PORT-ANDROID-VM-GAMEDROID-1.0-06.12.1803.apk` | 134,399,798 B | `2825a342abc49ec3cdc280269c559b5ba9f0a38a44894175d441f8716556a088` |
| Guest `default.xex` (PES 2017 Xbox 360 Europe 1.00) | 32,493,568 B | `b914ec9a1abb3a9b42a64255b6aa8ff27312da126f7c18f8c880106b832779e6` |

`default.xex` matches the hash the plan expects (`b914ec9a…`), so the guest
reference is the right title/version. The competitor APK is retained only as
an architecture/UX reference; no competitor binary, asset or string is copied
into this project.

**P0-T01 — re-pin the engine.** The shipped APK is byte-identical to the
container committed at `b11aaab`, so the pin can name it exactly:
`tools/engine_pin.sh` now carries `ENGINE_COMMIT=b11aaab`,
`ENGINE_REPO_COMMIT=b11aaab9c42035b89e80042b3973406ff6b6a101`,
`ENGINE_APK_SHA256=5933d3a1…`, `ENGINE_SO_SHA256=b67a636a…`.
Evidence: `tools/fetch_engine.sh /tmp/stage2` verifies both hashes from the
committed container (exit 0); `--from` with the shipped library passes;
`--from` with `libc++_shared.so` is refused (exit 1).
Previous pin values, for rollback: `ENGINE_COMMIT=90785c4`,
`ENGINE_REPO_COMMIT=90785c4dc72c8f2478bb459465a1ae286228de33`,
`ENGINE_APK_SHA256=58dc5f8818bd9dddf1128c0acc2fe7b4be6ea01a119f09df16d78c2ba6a7088c`,
`ENGINE_SO_SHA256=1a4e082e1fff702a1680c76949c774cd3e64ab0cda54a07fab308c8b535a294a`.

**Next.** P0-T02 (rebuild and prove reproducibility) cannot run here: no NDK,
no `ppc/` tree. Work continues with the tasks that do not need the native
toolchain, in plan order.

### 2026-12-08 — planning final review and commit
- Final technical review of all three planning documents against the repository.
- Verified JNI 51 (grep 52 incl. `#define`), Kotlin 46, input block 14 (11 touch + 3 gamepad), test files 58, locales 8 (target 11 via it/de/tr), engine pin six values, BuildConfig lines 486/503, upscaler FSR/RCAS.
- Corrected Gradle file path note to `build.gradle.kts`.
- Set project state to `PLAN_READY — AWAITING_USER_IMPLEMENTATION_APPROVAL`.
- Staged, committed and pushed only the three planning documents; no source/build change.
- No task executed; P0 remains blocked on owner approval + G95 evidence.

### 2026-12-08 — planning session
- No code, build, commit or push. No task executed.
- Produced `docs/IMPLEMENTATION_HANDOFF.md` (19 sections, corrected), `docs/IMPLEMENTATION_TASKS.md` (41 tasks, P0–P11), and this tracker.
- Validation findings recorded in §7; eight corrections applied to the plan.
- Owner approval: **not given**. Next action stays blocked on approval.
- Next task when approved: **P0-T01** — obtain the shipped APK and its `lib/arm64-v8a/libpes17.so`, compute both SHA-256 values, and update the six pinned values in `tools/engine_pin.sh`, then verify with `tools/fetch_engine.sh` in a scratch directory.

---

## 12. Handover — state at the end of 2026-12-09

Branch `tfix21`. Everything below is pushed; each task was built and tested
before its commit and §4 carries the evidence.

### Count

| | Tasks |
|---|---|
| Complete | **29** — P0-T01, P0-T02, P1-T01…T04, P2-T01…T03, P3-T01…T05, P4-T01…T03, P5-T01…T04, P6-T01, P6-T02, P7-T01…T04, P8-T01, P10-T02 |
| Partly | **3** — P6-T03 (tests only), P8-T02 (HUD wired, D2/D3 unrun), P10-T01 (pin and notes; no measurements because P9 is blocked) |
| Blocked | **9** — P0-T03, P0-T04, P5-T05, P9-T01…T03, P10-T03, P11-T01, P11-T02 |

29 + 3 + 9 = the plan's 41.

### The engine

Rebuilt here from the owner's `default.xex` (`b914ec9a…`): `ppc/` 1,420 files,
NDK r28c, stripped `libpes17.so` **139,514,160 B, `763087fb…`**, reproduced by a
clean second build. The pin names it and the committed container
(`ENGINE_REPO_COMMIT=cf89a9f`, `ENGINE_APK_SHA256=24709edd…`), and
`tools/fetch_engine.sh` verifies both hashes from GitHub. It has **never run on
a phone**.

### What is left, and exactly what unblocks it

| Task | Needs |
|---|---|
| P0-T03 | the owner's G95 evidence list (§9): `game.log`, `logcat`, apk and engine hashes, `nativeProbeGpu()` fields, settings, thermals, duration |
| P0-T04 | P0-T03 **and** a phone for the menu/match runs and the ablation ladder |
| P5-T05 | a phone: touch parity, the sixteen swipe slots, both stick modes, the wheel |
| P6-T03 | a phone: install over an older build, then downgrade back with layouts and saves intact |
| P8-T02 | a phone: D2 and D3 with the HUD on and off, plus an fps comparison |
| P9-T01…T03 | at least the five devices named in the plan; nothing can be tuned or published without them |
| P10-T03 | a signing key **and** a phone for the upgrade/downgrade run |
| P11-T01 | a staged release and real players' logs |
| P11-T02 | `docs/ROLLBACK.md` is written; a device run must fill in its rehearsal table |

### How to work in this workspace (restored from scratch)

0. **Restore first if a checkpoint exists.** `checkpoint/README.md` and
   `checkpoint/restore.sh` describe the `tfix21` archive: it carries `ppc/`, the
   whole `build-android/` tree, `libppc_recomp.a`, the stripped and unstripped
   `libpes17.so` and the versionCode 63 apk. With it, steps 1–4 below are
   already done. Without it, they cost about 70 minutes.
1. **Toolchain.** `~/toolchain` has JDK 17 and the Android SDK 35 with
   build-tools 35.0.0. The NDK and the host compiler are **not** kept there:
   download `android-ndk-r28c-linux.zip` to `/tmp/tc/ndk`, and zig 0.13.0 to
   `/tmp/tc/zig` (`zigcc`/`zigcxx` wrappers, `-mno-avx512f` for the host build).
   `python3 -m venv /tmp/venv && /tmp/venv/bin/pip install cmake ninja capstone pyelftools`.
2. **Guest sources.** `/tmp/xex/default.xex` (hash-checked), then
   `RECOMPILE_ONLY=1 GAME=/tmp/xex PROFILE=balanced JOBS=4 CMAKE_CC=/tmp/tc/zigcc-host CMAKE_CXX=/tmp/tc/zigcxx-host CXXFLAGS="-include cstdlib" bash build.sh`
   — about 12 minutes, 1,420 files.
3. **Dependency.** `bash android/fetch_deps.sh` (libadrenotools; without it
   `PES17_HAVE_ADRENOTOOLS` is off and the engine differs).
4. **Engine.** `cmake -S . -B build-android -G Ninja -DCMAKE_TOOLCHAIN_FILE=/tmp/tc/ndk/build/cmake/android.toolchain.cmake -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_shared -DPES17_DIAGNOSTICS=OFF -DPES17_USE_SDL=OFF -DCMAKE_BUILD_TYPE=Release -DCMAKE_CXX_FLAGS_RELEASE="-O2 -DNDEBUG"`,
   then `ninja -C build-android -j4 pes17` (**about 55 minutes on 4 cores**), then
   `ANDROID_NDK_HOME=/tmp/tc/ndk tools/build_libunwind.sh` first if the MTE gate
   fails. Strip with `llvm-strip --strip-unneeded`.
5. **App.** `cd android && ./gradlew :app:testDebugUnitTest :app:assembleDebug -PprebuiltNative=/tmp/engine --no-daemon --no-parallel --max-workers=1`
   with `JAVA_HOME`/`ANDROID_HOME` set and the JVM flags in §1. Builds here die
   with the default heap.
6. **Do not commit a build apk by accident.** The tracked container is the pin;
   a new one is committed on purpose with `git add -f` and the pin moved with it.
7. **Long jobs die with the tool call.** Run `build.sh`, `ninja` and Gradle in
   the terminal panel, or with `setsid`, and read their log files.

### Strings

Every user-visible string goes into all eleven `values*/strings.xml`, complete,
with the same placeholders — `TranslationsTest` fails otherwise. No competitor
names in resources (P10-T02 found one and it is fixed); brand names go in
`values/` with `translatable="false"`.

## 13. Artifacts on GoFile (2026-12-09)

| Item | Link | Bytes | SHA-256 of the local file |
|---|---|---|---|
| **Checkpoint archive** `pes17-tfix21-checkpoint-2026-12-09-vc63.tar.zst` | <https://gofile.io/d/TOIzptyM> | 570,046,687 | `5cbe1234446ccbab4559397feb9a21dc0013cd1f86c45ced403e7dab7848b05a` |
| **Debug apk** `app-debug.apk`, versionCode 63 | <https://gofile.io/d/M9T6txq5> | 59,051,471 | `24709edd19bae8ec430c35bf993edbd5d6982404f6366210ad2e8162001a04f7` |

Both uploads were checked against GoFile's reported MD5 for the stored file
(`66b1d96b6452448bbbf04be6b96fb345` and `8dbeded7c6824d0aa1d5188b3bde7670`),
which matched the local files. The apk is a debug build: it carries the rebuilt
engine (`lib/arm64-v8a/libpes17.so`, `763087fb…`) and no device has run it.

What is in the checkpoint, where each part goes, the restore commands and the
one path caveat are in `checkpoint/README.md`. In short:

```bash
git clone https://github.com/typhon-op/pes2017-recomp.git && cd pes2017-recomp
git checkout tfix21
curl -L -o ck.tar.zst https://gofile.io/d/TOIzptyM   # or download in a browser
checkpoint/restore.sh ck.tar.zst .
```

It restores `ppc/` (1,420 generated sources), the whole `build-android/` tree,
`engine/libpes17.so` (stripped, `763087fb…`), `engine/libpes17-unstripped.so`,
`engine/libppc_recomp.a`, `libc++_shared.so` and `apk/app-debug.apk`, checks the
two engine hashes, and installs NDK r28c and zig 0.13.0 to `/tmp/tc` with
`checkpoint/toolchain-setup.sh`. No engine compile is needed after that: the apk
build takes the library with `-PprebuiltNative`.

Caveat, stated because it is the difference between a 2-minute job and a
55-minute one: `build-android/build.ninja` and `.ninja_deps` hold the absolute
path `/workspace/chats/c212292931dea08b795b887f`. At that path ninja resumes with
nothing to do; anywhere else a `ninja` run recompiles all 1,681 edges, which is
the same cost as a fresh build directory. Packaging an apk is unaffected.
