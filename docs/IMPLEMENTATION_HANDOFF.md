# PES 2017 Android — Implementation Handoff (plan ready — awaiting approval)

**Status:** PLAN_READY — AWAITING_USER_IMPLEMENTATION_APPROVAL. No implementation, no build, no commit.
**Target:** PES 2017 Xbox 360, Europe, version 1.00 (`default.xex`, 32,493,568 B, SHA-256 `b914ec9a…`).
**Objective:** adopt VM GAMEDROID's technical approach *and* Android application experience, keep our **complete** touchscreen-control system, run **PES 2017 1.00** with original logic and content.

Companion documents: `docs/IMPLEMENTATION_TASKS.md` (task breakdown), `docs/IMPLEMENTATION_PROGRESS.md` (tracker, start every session here).

Evidence tags: **[REPO]** verified in this repository · **[VENDOR]** the competitor's own published statement · **[BINARY]** measured earlier on their shipped binaries (not re-measurable here) · **[INFER]** inference · **[UNKNOWN]** unresolved (see §18).

---

## 1. Final recommended architecture

Five layers, bottom-up:

| Layer | Content | Change |
|---|---|---|
| A | AOT guest: XenonRecomp → `ppc/*.cpp` → `libpes17.so` (PES 2017 1.00) | **unchanged** |
| B | Host runtime: kernel, Xenos→Vulkan, audio, pacing | **+ capability router, GPU profile DB, new image options** |
| C | JNI: 51 `PES17_NATIVE` entry points | **additive only** |
| D | Preserved touchscreen system (Kotlin) | **relocated, not rewritten** |
| E | New Android shell (cards + tabs) | **new** |

The CPU-execution question is settled: the competitor advertises static PPC→C++→ARM64 recompilation with a custom Vulkan renderer **[VENDOR]**, which is the architecture this repository already uses. Therefore: **no dynamic executor, no second backend, no Xenia port, no guest replacement.** The migration is application experience + compatibility layer.

## 2. Competitor architecture: findings and evidence

**Source:** https://vmgamedroid.com.br/2026/12/06/finalmente-lancou-o-pes-2018-port-nativo-definitivo/ (2026-12-06).

> "**Recompilação estática:** o código original do Xbox 360 (PowerPC) foi traduzido para **C++** e compilado como código **ARM 64-bit** nativo do Android."

> "**Motor gráfico próprio (NativeRender):** os gráficos do console (Direct3D) foram reescritos em **Vulkan**…"

| Statement | Status |
|---|---|
| Vendor claims static recompilation + custom Vulkan renderer | **[VENDOR]** directly evidenced |
| `libmain100.so` 118,544,552 B `d08562eb…`; `libmain105.so` 120,577,816 B `cc2f6c51…`; identical 7,194-name dynsym sets | **[BINARY]** measured earlier; not in this repo, not re-runnable here |
| Same XenonRecomp lineage as ours (~97.5 % string overlap) | **[INFER]** |
| "No JIT/interpreter in the binary" | **[VENDOR]** + artefact shape; **not** independently disassembled |
| Kernel coverage, shader path, audio, memory design, profile encoding | **[UNKNOWN]** |

**Falsifier** (needs only their APK): `readelf -lW libmain100.so` for `PF_W|PF_X`; `readelf --dyn-syms` for translator/block-cache symbols; `strings -a | grep -ciE 'jit|block cache|translat'`.

**Why the earlier dynamic-executor proposal is withdrawn:** it rested on "they may have a fast dynamic core we lack". The vendor states the opposite, the artefact shape agrees, Xenia has no production ARM64/Android backend, and a new core costs 8–12 engineer-months before a first match while risking verified 1.00 compatibility. Their genuine differentiators are the launcher, the GPU profile matrix and the image vocabulary — all adoptable without touching guest execution.

## 3. Exact components: reuse / adapt / replace / develop

**Reuse unchanged:** `build.sh`, `CMakeLists.txt`, `config/PES*.toml`, `config/pes_switch_tables.toml`, `tools/{xexdump,xexinfo,fixbounds,find_missed_switches,trim_switch_tables}.py`, `third_party/XenonRecomp/`, `runtime/gpu/{command_processor.cpp,registers.h,arena.cpp,texture.cpp}`, `runtime/gpu/vulkan/{shader_translator.cpp,bindings.h,image_memory.cpp,display_table.cpp,upscaler.cpp}`, `runtime/gpu/xe/`, `runtime/kernel/*`, `third_party/ffmpeg-xenia`, `runtime/{input_merge.h,input_pulses.h,look_scale.h,skill_stick.h,skill_moves.h,stick_pulses.h}`, the touch system (§7), `SaveBackup.kt`, `GameFilesBackup.kt`, `Patch*.kt`, `PatchesActivity.kt`, `PatchImportActivity.kt`, `GameFilesInstallActivity.kt`, `InstallActivity.kt`, `StateCapture.kt`, `CaptureSession.kt`, `CapturesActivity.kt`, `WatchReport.kt`, `Investigation.kt`, `Trail`.

**Adapt:** `MainActivity.kt` + `activity_main.xml`, `SettingsActivity.kt` + `activity_settings.xml`, `DeviceProfile.kt`, `QuickGraphics.kt`, `GraphicsOptions.kt`, `Driver*.kt`, `PesMenu.kt` (chrome only), `GameActivity.kt` stats path, locales.

**Replace:** launcher layout, settings layout, theme extension (`Theme.PES17.Shell`).

**Develop:** `runtime/gpu/capability.{h,cpp}`; `assets/gpu_profiles.json` + `GpuProfiles.kt`; `HomeActivity`, `ImageSettingsActivity`, `GpuSettingsActivity`, `ControlsHubActivity`, `LayoutsActivity`, `HudSettingsActivity` + `HudOverlay`, `LauncherBackground`, `ShellMigration`; FXAA pass; `PES17_CROWD_LEVEL`, `PES17_FXAA`, `PES17_CAS`, `PES17_COOLER_BIAS`.

## 4. Engine migration strategy

Compatibility + image layer only. Capability router reads vendor/device/driver/API/extensions/memory class from Vulkan (never `Build.MODEL`) → selects a profile from versioned data → emits the **existing** `PES17_*` options; profile id logged. Every field overridable; reset-to-automatic restores the profile value. Frozen: kernel, audio, texture formats, shader translator, display table, arena algorithm, pacing control law.

## 5. Competitor UI and settings migration

Card/tab launcher (`HomeActivity`): header (version, GPU, driver, status), **JOGAR** card, tabs **JOGO · IMAGEM · GPU/DRIVER · CONTROLES · HUD · FUNDO · EXTRAS**. In-match pause menu (`PesMenu`) unchanged in behaviour.

**Adopted from their launcher:** card/tab navigation; named resolution presets; dynamic resolution + cooler mode; FPS 30/60/120; sharpening simple/CAS/FSR1; FXAA; shadows; crowd full/reduced/none; per-GPU profiles applied automatically; driver import; configurable performance HUD; launcher background (gradient/animated/player video); diagnostics; licences; language picker.

**Deliberately not adopted:** their 1.05 title-update install/remove (PES 2018 update — forbidden by the PES 2017 1.00 target) and their in-app game download (we install from the player's own files, hash-verified). Their touch editor is a strict subset of ours.

## 6. Complete touchscreen preservation contract

Freeze behaviour in: `TouchOverlayView.kt`, `ControlLayout.kt`, `ControlEditPanel.kt`, `LayoutSlots.kt` (`LayoutStore`), `LayoutEnvelope.kt`, `LayoutTransfer`, `LeftStickActivity.kt`, `LeftStickPreviewActivity.kt`, `LeftStickPreviewView.kt`, `StickPreview.kt`, `LeftStickFeel.kt`, `StickSwitch.kt`, `StickArt.kt`, `RightStick.kt`, `PadGestures.kt`, `SwipeClassifier.kt`, `SwipeCatalogue.kt`, `SwipeLabels.kt`, `HoldSwipe.kt`, `HoldMixer.kt`, `ComboHold`, `SkillCatalog.kt`, `SkillMoves.kt`, `SkillMacro.kt`, `SkillPlayback`, `Macro.kt`, `SkillFamilies.kt`, `SkillConfig.kt`, `SkillTuning.kt`, `WheelLabel.kt`, `TogglePad.kt`, `PlayerPitchSignals.kt`, `PlayerOrientation.kt`, `GamepadInput.kt`, `TouchClaims.kt`, `TouchMath.kt`, `TouchTrace.kt`, `BuiltinLayout.kt`.

Rules: move, never rewrite; all 58 test files pass unmodified; identical in-match screenshots at the same layout/state; additions go into our editor, never around it; layout format and `Prefs` keys frozen (additive only).

## 7. JNI / native input contract

**51** `PES17_NATIVE` entry points in `runtime/android/jni.cpp` (the "52" in an earlier revision was the `#define` line matching the grep). **46** `external fun` in `NativeBridge.kt`; the five C++-only natives are `nativeInviteFriends`, `nativeLanPeers`, `nativeLanPeerNames`, `nativeLanJoinPeer`, `nativeApplyTu6`.

**Input block = 14** (jni.cpp:607–713): `nativeTouchState`, `nativeTouchPulse`, `nativeDpadSynthesis`, `nativeLookDelta`, `nativeLookEnd`, `nativeLookSettings`, `nativeStickSettings`, `nativeSkillStick`, `nativeSkillTouch`, `nativeSkillEnd`, `nativeSkillPlay`, `nativePadState`, `nativePadConnected`, `nativePadEnabled`.

Destinations: `android::input::{SetTouchPad,AddTouchPulse,SetDpadSynthesis,AddLook,ClearLook,SetLookSettings,SetStickSettings,SetSkillStick,SetSkillTravel,EndSkillTouch,PlaySkill,SetHardwarePad,SetHardwarePadConnected,SetHardwarePadEnabled}` (`runtime/android/android.h`, `runtime/android/input.cpp`) → merged pad → `runtime/kernel/input.cpp` `__imp__XamInputGetState` (line 381).

Touchscreen uses 11 of the 14; the last three serve physical gamepads. Rules: additive only; new entry points behind `NativeBridge.answered(...)`; overlay pushes on UI thread, engine samples once per frame; sub-poll presses via `nativeTouchPulse`; app sends pad bits only; every pause/focus/editor/hide path calls `releaseEverything()`/`ComboHold.clear()`.

## 8. Preference and layout migration

Frozen: `getSharedPreferences("pes17")`; `filesDir/controls_slot_<id>.json` (5 numbered + named, `FORMAT_VERSION` 10); `controls_profile_*` legacy fold-in; envelope `pes17-controls` v1 (≤512 KB, ≤64 elements); package id `com.pes2017.recomp`.

Additive shell keys: `shellVersion`, `shellLastTab`, `shellHud*`, `shellBackground*`, `shellProfileId`, `shellProfileOverrides`, `shellGpuProfileVersion`. One idempotent `ShellMigration` guarded by `shellVersion`; never deletes; never overwrites overrides. Downgrade must remain possible.

## 9. GPU and CPU compatibility

Detection from Vulkan (`gpu_probe.cpp`, `nativeProbeGpu`); extend `DriverVendor` with PowerVR (0x1010) and Xclipse (AMD 0x1002 by vendor+name). Starting profiles: Adreno 650, Adreno 7xx/8xx, Mali-G76 MC4 (G95), Mali-G57 MC2 (G200), Mali-G720, Mali-G52/Adreno 610, PowerVR/Xclipse (`unverified`). Rules: Vulkan 1.1 floor with clear refusal; BC→decode; profile-driven `PES17_MALI_COMPAT`; economy mode at ≤4 GB; HUD shows applied scale **and reason**; driver changes reversible; no unmeasured default presented as verified.

## 10. Build environment and dependencies

NDK 28.x (r28c), clang, cmake, ninja, python3, git; `arm64-v8a`, ARMv8.0-A + outlined atomics; 16 KB-aligned LOAD (`tools/verify_android_libs.sh`); minSdk 26; `GAME=`, `PROFILE=safe|balanced|aggressive`, `RECOMPILE_ONLY=1`, `JOBS`, `CCACHE`. Generated `ppc/` is not committed; restore via `_checkpoint/restore.sh` + `patches/uncommitted.patch` (two known compile fixes: undeclared `g.spaceWake` in `presenter.cpp`; `VkPresentTimesInfoGOOGLE` uses `pTimes`).

`tools/engine_pin.sh` pins six values (`ENGINE_TAG=V0.2.5-native`, `ENGINE_SOURCE=tree`, `ENGINE_COMMIT=90785c4`, `ENGINE_REPO_COMMIT=90785c4dc72c…`, `ENGINE_APK_SHA256=58dc5f88…`, `ENGINE_SO_SHA256=1a4e082e…`) while the shipped engine is `b67a636a…` → P0 blocker.

## 11. Licensing and provenance

Repo GPL-3.0-only; XenonRecomp MIT; `runtime/gpu/xe/` BSD-3-Clause; `ffmpeg-xenia` as vendored; community drivers never bundled; **no competitor binary, string, asset, name or branding**; game data never bundled (`BuildConfig.PES_XEX_SHA256` enforced at `MainActivity.kt:486` and `InstallActivity.kt:503`); every new file declares origin; pre-release audit.

## 12. Ordered implementation phases

P0 baseline and pin · P1 shell skeleton · P2 Imagem · P3 capability router + profile DB · P4 GPU/Driver screen · P5 Controles hub and editor in shell · P6 migration · P7 HUD/background/locales/licences · P8 in-match cohesion · P9 device matrix and tuning · P10 packaging · P11 rollout and rollback. Full task-level detail: `docs/IMPLEMENTATION_TASKS.md`. Effort ~12–16 engineer-weeks for one engineer, 6–8 calendar weeks for two.

## 13. Exact repository files and implementation responsibilities

| Area | Files | Responsibility |
|---|---|---|
| Build/packaging | `build.sh`, `CMakeLists.txt`, `tools/engine_pin.sh`, `tools/fetch_engine.sh`, `tools/verify_android_libs.sh`, `android/` Gradle files | build, pin, package, page-size and symbol checks |
| Guest | `config/PES*.toml`, `config/pes_switch_tables.toml`, `third_party/XenonRecomp/`, generated `ppc/` | frozen — no phase may edit |
| Runtime input | `runtime/android/{jni.cpp,android.h,input.cpp}`, `runtime/kernel/input.cpp`, `runtime/{input_merge.h,input_pulses.h,look_scale.h,skill_stick.h,skill_moves.h,stick_pulses.h}` | frozen except additive natives in P3-T04 |
| Runtime GPU | `runtime/gpu/command_processor.cpp`, `runtime/gpu/registers.h`, `runtime/gpu/vulkan/*` (`capability.*` new, `pipeline.*`, `presenter.*`, `dynamic_scale.h`, `upscaler.cpp`, `ffx/*`) | additive capability/image options only |
| Launcher | `HomeActivity.kt`, `activity_home.xml`, extracted `GameLocator`/`PreRunActions`, `AndroidManifest.xml` | P1 |
| Settings UI | `ImageSettingsActivity.kt`, `GpuSettingsActivity.kt`, `ControlsHubActivity.kt`, `LayoutsActivity.kt`, `HudSettingsActivity.kt`, `BackgroundSettingsActivity.kt`, `LicencesActivity.kt` + layouts | P2, P4, P5, P7 |
| Touch system | files listed in §6 | **frozen behaviour**; chrome/entry points only |
| Migration | `ShellMigration.kt`, `Prefs.kt` (additive) | P6 |
| Tests | `android/app/src/test/java/com/pes2017/recomp/*.kt` (58 files) | must pass unmodified (except new tests added in new files) |
| Tools/docs | `tools/{fps,match_fps,ab_window,crowd_windows,device_ab,mali_ab,live,capture}.*`, `docs/*` | measurement and evidence |

## 14. Automated, native and real-device testing

- **JVM:** all 58 existing test files pass with no edits; new tests `GpuProfileMatchTest`, `CapabilityDefaultsTest`, `ShellMigrationTest`, `LayoutMigrationTest`, `HudConfigTest`, `LocaleCoverageTest`.
- **Native/CI:** `build.sh` (or `RECOMPILE_ONLY=1`), `verify_android_libs.sh`, `engine_symbols.sh`, `check_shader_seed.py`, `./gradlew test`, `assembleDebug`.
- **Device gates:** D1 cold boot · D2 match (profile id in log) · D3 touch parity · D4 editor round-trip · D5 upgrade · D6 downgrade · D7 30-min thermal · D8 weak device · D9 failure paths.
- **Measurement discipline:** three interleaved A/B pairs, scene-matched windows (`tools/ab_window.sh`, `tools/crowd_windows.py`); no performance claim without a measurement.

## 15. Acceptance criteria per phase

Each phase's criteria live with its tasks in `docs/IMPLEMENTATION_TASKS.md`; the cross-phase non-negotiables are: no touch test may change; no `Prefs` key or layout format may change; no competitor asset may appear; no PES 2018 or 1.05 vocabulary may appear; no setting may be added that `GameActivity.applyOptions()` does not carry to the engine; no performance number may be published without a device measurement.

## 16. Rollback and recovery procedures

- **Per task:** each task specifies its own reverse (see task list). Phase-level: P1 flip `LAUNCHER` back to `MainActivity`; P3 remove `gpu_profiles.json` (router falls back to `DeviceProfile`); P4 hide GPU card; P5 remove entry points; P6 clear `shell*` keys; P7 HUD off + gradient; P8 revert styling commit.
- **Per release:** previous APK + previous engine pin retained; downgrade must boot (D6).
- **Per setting:** "reset to automatic" without reinstall.
- **Emergency:** data-only profile JSON can mark a profile `unverified`/disabled without an engine rebuild.
- **Session recovery:** `docs/IMPLEMENTATION_PROGRESS.md` §"Resume protocol" is authoritative.

## 17. APK packaging and final delivery

`arm64-v8a` only; minSdk 26; `extractNativeLibs=true`; 16 KB-aligned LOAD verified. Engine pinned by tag + commit + APK SHA-256 + library SHA-256, printed in the run log. APK contains app code, `libpes17.so`, profile JSON, optional background, icons, shipped locales — **never** game data, competitor assets, secrets or driver packages. Monotonic versionCode; `release/notes-<version>.md` states engine identity, profile DB version, known-broken devices and measurements. Delivery: APK + SHA-256 + notes + device-matrix rows for every claimed device.

## 18. Remaining unknowns and risks

| # | Unknown / risk | Resolution | Cost |
|---|---|---|---|
| U1 | Any dynamic path in the competitor binary | `readelf`/`strings` procedure (§2) | 30 min with the APK |
| U2 | Their kernel coverage | Not actionable; drive ours by PES 2017 failures | — |
| U3 | Their shader path / cache design | Not needed unless a stutter survives P9 | — |
| U4 | Engine/APK behind the 7 fps report, and where | P0-T03 evidence list | one log |
| U5 | G95's real GPU identity (G76 MC4 vs G57/G52) | `nativeProbeGpu()` output | one pull |
| U6 | Standalone CAS vs. FSR's RCAS pass | **Resolved in part:** `runtime/gpu/vulkan/ffx/guest_output_ffx_fsr_rcas_ps.h` exists and `upscaler.cpp` reads `PES17_UPSCALER`; confirm whether a standalone CAS toggle is reachable | 30 min, P2-T02 |
| U7 | PowerVR/Xclipse behaviour | hardware needed; ship `unverified` | device |
| U8 | Competitor's exact launcher visuals | view their public footage; reproduce structure/flow, not assets | one session |
| U9 | Their profiles are data or code | not actionable; ours is data by design | — |

Top risks: touch regression during P5 (mitigated by frozen files + screenshots + unchanged tests); launcher logic lost during extraction (mitigated by extract-then-reskin + tests); profile defaults regressing a working device (data-only + A/B + reset); engine-pin drift (P0); licence contamination (audit); accidental PES 2018 vocabulary (string audit).

## 19. Final implementation recommendations

1. Start with **P0-T01 → T02 → T03 → T04**; nothing else begins until the baseline is attributable.
2. Run **P3 (compatibility) and P5 (controls)** as the two workstreams; they touch disjoint files and are the substance of the request.
3. Never bundle a behaviour change into a "move" task. If a task's instructions cannot be followed without touching frozen behaviour, stop and report.
4. Treat the touchscreen tests as the release gate, not as a formality.
5. Publish no number that was not measured on a device, and name the engine in every build.
