# Plan audit — Revision 8, 2026-12-11

Audit only. No source code, build, APK or test was changed. No commit or push.

Plan audited: `PES2017_ANDROID_COMPLETE_IMPLEMENTATION_PLAN.md`, Revision 8
(consolidated), 233,586 B.

## 1. Repository state at audit time

| Field | Value |
|---|---|
| Remote | `origin` = https://github.com/typhon-op/pes2017-recomp.git |
| Branch | `freebuff/605ccb25728da10a1a903b47` |
| HEAD | `02dfe49` ("Record the post-rebuild validation results") |
| Working tree | clean except untracked, git-ignored `downloads/` |
| Pushed | `02dfe49` is on `origin/freebuff/605ccb25728da10a1a903b47` |
| Not pushed to | `tfix22` (remote head `72fe6e4`); no commit of this work is on it |
| Plan in repo | **absent** (only attached to the chat) |
| Local reference APK | `reference/engine-reference-apk/app-debug.apk` **absent**; only `reference/competitor.apk` exists |

## 2. Task table

Status: **DONE-V** done and verified; **DONE-U** implemented, runtime or visual
proof missing; **PART** partly done; **NOT** not started; **BLOCK** blocked;
**UNK** evidence not sufficient.

| ID | Requirement | Status | Implementation evidence | Test/verification evidence | Missing |
|---|---|---|---|---|---|
| B1 | Record branch, HEAD, tree, tests | DONE-V | this table | `git status`, `git log`, test XML 802/0 | — |
| B2 | Reference APK record + recheck | PART | Part 3 hashes; `downloads/app-debug-7.apk` present (ignored) | hash recorded; local `reference/engine-reference-apk` gone | re-hash at rebuild; restore reference copy |
| B3 | Pin names the reference engine | DONE-U | `tools/engine_pin.sh`: `ENGINE_COMMIT=6a334a9`, `ENGINE_SO_SHA256` = `c9e9f427…` | not run: `tools/fetch_engine.sh --check` | run the check; no network-free proof |
| A1 | Parity table, appearance list, manifest difference | DONE-V (docs) | `docs/MAIN_MENU_PARITY.md` | reference APK hash `5933d3a1…` recorded | pixels not compared (no device) |
| A2 | Old menu is LAUNCHER, landscape | DONE-U | `AndroidManifest.xml:143-153` Luauncher on `.MainActivity`, `sensorLandscape`; `.HomeActivity` `exported=false` (:67) | `MainMenuReachabilityTest.theMainMenuIsTheLauncherAndIsLandscapeOnly` | U23 open (`layout-port/activity_main.xml` still present); appearance not seen |
| A14 | Remove Background option | PART | tab and branch gone; `BackgroundSettingsActivity`, `LauncherBackground`, layout, 2 keys still in tree | `MainMenuReachabilityTest.noRouteToTheBackgroundPageRemains` | U22 unanswered (plan recommends delete); dead code remains |
| A3 | IMAGE, GPU, CONTROLS, HUD rows | DONE-V | 15 `MenuEntry` rows in `activity_main.xml`; ids `gpu_settings`, `controls_hub`, `hud_settings`; no Background row | `MainMenuReachabilityTest.bothMenuLayoutsCarryEveryRow`, `everyNewRowIsWiredInCodeAndOpensItsPage` | inflate on device |
| A4 | SETTINGS: temperature, crowd, 120, Stretch, shadow row | PART | `SettingsActivity.kt:196-219` crowd + temperature; `GraphicsOptions.FPS_LIMIT` has 120; Stretch at `:103` | `activity_settings.xml` temperature ids `temp_off/42/40/38` (749-777); tests green | **shadow row absent** from `activity_settings.xml`; 120 has no offer rule |
| A5 | Reachability test: every setting once, both menus, one key | PART | `MainMenuReachabilityTest` (95 lines) | 5 tests on rows/wiring/background/launcher | no test that every setting is reachable once, nor that main menu and `QuickGraphics` name the same key |
| A16 | Remove Indonesian | DONE-U | `Localization.TAGS` ten tags (:48); no `values-id`; `locale_config.xml` ten | `LanguageSupportTest`, `TranslationsTest` green; 0 `values-id` in APK | device switch not seen |
| A6 | Economy mode must not empty the stand | DONE-U | `GpuRouter.cheaper()` no crowd write (:64, :86) | `CapabilityDefaultsTest`, `ActiveSettingsTest` | U9 unanswered; no device |
| A9 | Translation tests + all strings | DONE-U | `tools/i18n/*-extra.tsv`; ten locales | 802 tests / 0 failures; tables reported 963/963 | not re-run in this audit |
| A10 | Scale reason row (app side) | PART | `NativeBridge.scaleReport()`; in-match overlay shows applied and asked (`GameActivity.kt:408-412`) | none dedicated | no settings row showing the drawn value/reason from `nativeScaleReport` |
| A11 | 120 FPS, both menus, one key, offer rule, listener | PART | 120 in `GraphicsOptions`, `Prefs.fpsLimit`, `ImageOptions.FRAME_RATES` | `GraphicsOptionsTest`, `ImageOptionsTest` | no 120 Hz offer rule; no `DisplayManager.DisplayListener`; `nativeSetRefreshRate` has no caller; `requestedRefresh`/`matchFrameRateHint` unchanged |
| A12 | Pause menu parity: crowd, temp, 120, Stretch, glow, no Background | PART | `QuickGraphics.kt:211-232` crowd + temperature rows | tests green | **no Stretch to Screen row, no sprint-glow row**; 120 only via the ladder, no gating |
| A13 | Ten sprint colours, preview, persistence | PART | `SprintGlow.kt`, `StickArt.draw(glowColor)`, `Prefs.sprintGlow`; swatches in `activity_settings.xml:847-866` | `SprintGlowTest`, mapping/feel tests | row is on the SETTINGS/Controls page, not the Left Stick page the plan names, and not in the pause menu |
| A15 | Second panel on the **main menu** | PART | `ActiveSettings.kt` through `GpuRouter.resolve`; panel `image_active` added to `activity_image_settings.xml:111` | `ActiveSettingsTest` (9 cases) | panel is on the IMAGE page; `activity_main.xml` has only `detail_title/detail_text/status`; no inflate test at 320 dp |
| A7 | GPU profile coverage + order | DONE-V | `assets/gpu_profiles.json` 15 profiles; specific before generic | `GpuProfileMatchTest`, `GpuProfileCoverageTest` | U7 (BC) open |
| UD1 | Family-neutral store, legacy, limits | DONE-V | `DriverStore.kt`: `imported/` (:522), 200/512 MB (:527-531), legacy read (:48) | `DriverInspectionTest`, `DriverVerdictTest` | migration of a real legacy package not exercised |
| UD2 | Package inspection, `meta.json` fields | DONE-V | `DriverInspection.kt`: ELF64/ET_DYN, LOAD align, `DT_NEEDED`, glibc, Vulkan symbol | `DriverInspectionTest` (synthetic ELFs) | U14/U15/U16 owner decisions open |
| UD3 | `DriverVerdict` + pure `verify` | DONE-V | `DriverVerdict.kt:24-218` | `DriverVerdictTest` (11 cases, five families) | U12/U13 open |
| UD4 | Page rework: one System row, one Import, tags, download reason | DONE-U | `DriverActivity.kt`, `activity_driver.xml` | built; **no `DriverPageTest`, no inflate test** | the G2a page evidence and five-family matrix are missing |
| UD5 | Run-status reader with stamp | DONE-V | `DriverStatus.kt:60-85`; stale `requested` = NOT_RUN | `DriverStatusTest` (6 cases) | contract checked against code, not a delivered run |
| UD6 | Select only VERIFIED/UNKNOWN, removal clears | DONE-V | `Driver.selectable`, `DriverActivity.select` | `DriverStatusTest`, `DriverVerdictTest` | — |
| UD7 | Strings in ten locales | DONE-U | 28 new strings; `tools/i18n` tables | `TranslationsTest` | not re-run |
| UD8 | Reason for every disabled control; import not active | PART | code paths in `DriverActivity` | covered partly by `DriverVerdictTest` | no test enumerates every disabled control or the import-not-active rule |
| UD9 | Turn off without deleting | DONE-V | `DriverStore.setEnabled` (:434), `enabled` in `meta.json` | `DriverStore*`, `DriverStatusTest` | no on-device toggle |
| E1 | `PES17_SCALE_NO_HALFSTEP`, failure log | DONE-V | `scale_selection.h:70-113`; `renderer.cpp:236-242`; `renderer_targets.cpp` log | `scale_selection_test` | not run on a device |
| E2 | `ScaleReason` through report | DONE-V | `scale_selection.h:36-58`; `renderer_state.h:287`; `jni.cpp:912-914` (7th float) | `scale_selection_test` | app does not show the reason (A10) |
| E3 | Half Crowd = fewer spectators | NOT | old rule only: `renderer_draw.cpp:64-88,785`; no `crowd_skip.h`, no `PES17_CROWD_FRAMES` | none | the four hashes not separated; U18 open; needs device dumps |
| E4 | Deferred destruction ring | NOT | no `RetiredTarget` anywhere | none | design + device run |
| E5 | Shadow skip switch | NOT | no switch in `renderer_draw.cpp` | none | needs D9 evidence to separate shadow draws |
| E6 | Start-up log `abi/lse/adrenotools`; fix docs | DONE-V | `jni.cpp:337-343`; docs corrected (one historical `armv8.2-a` mention remains at `docs/RECOMP_RESEARCH.md:85`, inside the "not" sentence) | instruction gates on shipped engine | — |
| E7 | 120 output receiver, guard, counter | DONE-V (source) | `runtime/output_rate.h`; `presenter.cpp:735-790,1562`; counters in `perf:` | `frame_pacing_test` | no push rate from the app (A11); no device |
| E8 | Driver status record fields | DONE-V | `driver_status.h:124-164`; `driver.cpp:226-301,507`; `game.log` line | `driver_status_test` | no real run |
| E9 | Probe API versions, swapchain, extensions | DONE-V | `gpu_probe.cpp:207-224`; `gpu_probe_report.h`; `jni.cpp:403-415` | `gpu_probe_report_test` | — |
| E10 | One cap, winning ceiling, combination test | DONE-V | `dynamic_scale.h:139-150`; `renderer.cpp:421-450` | `dynamic_scale_test` sweep (50 lines added) | U19 open; no device |
| E11 | Backend resolved before first `vkCreateInstance` | DONE-V | `driver.cpp:60,324-457`; `loader.cpp:63` calls `Open` before `vkCreateInstance` (:94) | `driver_status_test` | no driver was loaded |
| V1 | Full Gradle suite | DONE-V | — | test XML: 802 tests, 84 classes, 0 failures | — |
| V2 | Full host suite, 0 failures | PART | — | `/tmp/all-ctest.log`: 29/30, `bc` Not Run | host lacks `vulkan/vulkan.h` |
| V3 | Static: alignment, hooks, loader strings, entry points | DONE-V | — | all seven libs `0x4000`; `engine_symbols.sh` 47/52; loader string ×1, "no libadrenotools" ×0 | not re-run in this audit |
| V4 | Build inputs (deps, ppc, NDK, libunwind) | DONE-V (recorded) | `fetch_deps.sh` cloned; `ppc/` 1,420 files reused | tracker §0e | no scripted exit-per-line run |
| V5 | All decisions answered | NOT | U6–U23 mostly open | — | owner decisions |
| V6 | Difference audit against `6a334a9` | DONE-V | `git diff --stat`: 20 files, +1,078/−50 | command output | — |
| V7 | Driver-library inventory before build | PART | tracker table; one backend, four hooks | no scripted table | the plan requires a script; plain-ICD/Mali/PowerVR/Xclipse components not inventoried |
| W0 | One rebuild with loader and changes | PART | `build-android/libpes17.so` 464,503,936 B unstripped; strings loader present; hooks built | 247 edges; loader string; alignment; symbols | pin not moved to the new engine; no reference comparison table; no device |
| I1 | Package the rebuilt engine | DONE-V | APK contains the five new libs | `assembleDebug` succeeded | — |
| I2 | Packaged = build outputs | DONE-V | APK libs hash equal `/tmp/prebuilt` (`libpes17` `b8261731…`) | `unzip -p` + `sha256sum` re-run here | staged files are stripped copies of `build-android` output |
| I3 | APK verification, V7 set, no stale, zipalign | PART | 7 `arm64-v8a` libs, `values-id` 0, `gpu_profiles` 7,620 B | `zipalign -c -P 16 4` passes (recorded) | no script; no version/badging re-check here |
| I3b | Loader in delivered APK | DONE-V (static) | APK `libpes17.so` has `adrenotools_open_libvulkan`; four hooks present | string and list checks | loading not run |
| I4 | App suite against shipping build | DONE-V | — | 802/0 | — |
| I5 | APK hash + size in handoff | DONE-V | `docs/IMPLEMENTATION_PROGRESS.md` §0e | record | — |
| Phase 7 | Commit, push, link | PART | commits `418f0dd`, `02dfe49` | pushed to `freebuff/…`, not `tfix22` | no public APK link; G15 not met |
| D1–D20 | Owner device runs | NOT | — | — | all 20 runs; no device exists |

## 3. Native build facts

- Sources compiled: the existing `build-android` tree was resumed; the rebuild
  relinked 247 edges (engine, four hooks, `libadrenotools.a`, final link).
- Reused: 1,420 generated `ppc/` files, `libppc_recomp.a` 705,882,678 B, object
  files, `CMakeCache.txt`.
- Link completed: `build-android/libpes17.so`, 464,503,936 B (unstripped).
- ABI: `arm64-v8a`, `android-26`, `-march=armv8-a -moutline-atomics`.
- Loader: integrated, `PES17_HAVE_ADRENOTOOLS=1`; string present once,
  "this build has no libadrenotools" absent.
- Hooks: `libmain_hook`, `libhook_impl`, `libfile_redirect_hook`,
  `libgsl_alloc_hook` built and packaged; all `0x4000`.
- Packaged hashes equal staged files (`/tmp/prebuilt/arm64-v8a`), all re-hashed
  in this audit.
- Runtime: never run. Validated statically only.

## 4. Competitor reference use

Reproduced: one driver page/one Import; `.zip` or bare `.so` + `meta.json`;
ELF64/AArch64/ET_DYN, glibc refusal, Vulkan entry symbol; `.off`-style disable;
universal import for every family; loader and four hooks packaged; 16 KB
alignment. Not reproduced: per-family download feeds (U6/U20 open); crowd
cadence control; a real 120 Hz request from the app. Inferred only: that
non-Qualcomm packages load, and the competitor's crowd semantics. No
performance or parity claim has direct evidence.

## 5. Gate status

G0a partial · G1a partial (suite + new classes, but no `QuickGraphicsTest`) ·
G2a partial (no five-family matrix, no page test) · G3a not met (`bc` Not Run) ·
G4a not met (V2, V5, V7) · G12 partial · G11a partial · G15 not met.

## 6. Exact remaining work

Sequential, dependency order: V5 (owner decisions U6–U23, S1, S2) → A11 receiver
+ listener and offer rule → A12 rows (Stretch, glow, 120 rule) → A15 main-menu
panel or an approved change of its place → A10 drawn-value row → A4 shadow row →
A5 reachability scope → UD4 page test + five-family matrix → UD8 test → E3
(after U18 + D17 dumps) → E4, E5 (E5 after D9) → V2 (`bc` environment), V7
script → W0 pin/reference table → I3 script → Phase 7 push to `tfix22` and a
public link. Independent: E3 investigation, E4, A13 row placement, A14 delete,
U23 port layout, B2 reference restore. All D-runs need the owner's phones.
