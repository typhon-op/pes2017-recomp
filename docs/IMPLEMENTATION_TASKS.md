# PES 2017 Android — Task Breakdown (P0–P11)

**Status:** PLAN_READY — AWAITING_USER_IMPLEMENTATION_APPROVAL. No task executed; P0 blocked on owner approval.

Every task is resumable on its own: it names its files, its prerequisite, its acceptance test and its evidence. Work through `docs/IMPLEMENTATION_PROGRESS.md`; that file names the current task.

**Global rules (apply to every task)**
- No behaviour change in the touch files listed in `docs/IMPLEMENTATION_HANDOFF.md` §6.
- No `Prefs` key rename, no layout-format change, no package-id change.
- No competitor binary, string, asset or branding; no PES 2018 content or 1.05 vocabulary.
- Every new setting must be carried to the engine by `GameActivity.applyOptions()`.
- Performance claims require a device measurement (three interleaved pairs, scene-matched).
- Record evidence in the tracker before marking a task done.

**Shared-file serialisation** (never edit these two tasks at once): `GameActivity.kt` (P2-T03 → P3-T03 → P8-T02), `Prefs.kt` (P3-T05 → P6-T01), `AndroidManifest.xml` (P1-T02 → P5-T01 → P7-T04), `res/values*/strings.xml` (whichever phase adds strings; final pass P7-T03), `runtime/android/jni.cpp` + `CMakeLists.txt` (P3-T04 only), `tools/engine_pin.sh` (P0-T01 then P10-T01).

---

## Phase P0 — Baseline, pin, attribution

### P0-T01 — Re-pin the engine to the shipped build
- **Objective:** make `tools/engine_pin.sh` name the engine actually packaged.
- **Files:** `tools/engine_pin.sh`, `tools/fetch_engine.sh` (read-only check).
- **Prereq:** none.
- **Steps:** obtain SHA-256 of the shipped APK and of `lib/arm64-v8a/libpes17.so` inside it; set `ENGINE_TAG`, `ENGINE_COMMIT`, `ENGINE_REPO_COMMIT`, `ENGINE_ASSET`, `ENGINE_APK_SHA256`, `ENGINE_SO_SHA256`; run `tools/fetch_engine.sh` in a scratch dir and confirm both hashes.
- **Deliverable:** six correctly pinned values; fetch succeeds.
- **Tests/AC:** fetch reproduces the APK hash and the library hash; a deliberately wrong hash is refused.
- **Evidence:** `sha256sum` output for both files; fetch log; diff of the pin file.
- **Risk/rollback:** wrong asset published under the tag — verify by hash, not name. Revert = restore previous pin values.
- **Next:** P0-T02.

### P0-T02 — Restore, rebuild, and prove reproducibility
- **Objective:** a build from this tree that matches the pin.
- **Files:** `build.sh`, `_checkpoint/restore.sh`, `_checkpoint/check-sources.sh`, `patches/uncommitted.patch`, `CMakeLists.txt` (read-only).
- **Prereq:** P0-T01.
- **Steps:** restore; apply the two known fixes (`g.spaceWake` in `presenter.cpp`; `VkPresentTimesInfoGOOGLE` `pTimes`); `./build.sh` with `GAME=<own copy>`; run `tools/verify_android_libs.sh` and `tools/engine_symbols.sh`.
- **Deliverable:** `libpes17.so` + its SHA-256.
- **Tests/AC:** build completes; scanners pass; two builds produce the same library hash (or the difference is explained).
- **Evidence:** build log tail, library hash, scanner output.
- **Risk/rollback:** kit drift — record every local fix applied. Rollback = discard the build tree.
- **Next:** P0-T04 (after T03 intake).

### P0-T03 — G95 evidence intake and attribution
- **Objective:** turn the "7 fps" report into an attributable measurement or label it unverified.
- **Files:** none (analysis); output to tracker.
- **Prereq:** none (runs in parallel with T01/T02).
- **Steps:** collect `game.log`, `logcat` for the same run, APK versionName/versionCode + SHA-256, `libpes17.so` SHA-256, `nativeProbeGpu()` fields, whether menus or in-match, settings in force, `dumpsys thermalservice`, battery temperature, run duration.
- **Deliverable:** one table row per claim with source.
- **Tests/AC:** every number traceable to a log line; if any item is missing, the claim is recorded as **unverified**, not as a benchmark.
- **Evidence:** the log excerpts themselves.
- **Risk/rollback:** none (read-only).
- **Next:** P0-T04.

### P0-T04 — Baseline and ablation ladder
- **Objective:** a baseline table every later claim compares against.
- **Files:** new `docs/BASELINE-P0.md`; `tools/fps.sh`, `tools/match_fps.sh`, `tools/ab_window.sh`.
- **Prereq:** P0-T01, T02, T03.
- **Steps:** menus and in-match runs; ablation of scale, MSAA, crowd, mali-compat; three interleaved pairs per comparison.
- **Deliverable:** baseline doc with settings, fps, thermals, engine identity.
- **Tests/AC:** each comparison has three pairs and a scene-matched window; variance reported, not hidden.
- **Evidence:** raw logs + summary table.
- **Risk/rollback:** thermal drift — alternate pairs, record temperatures. Rollback = none needed.
- **Next:** P1-T01.

---

## Phase P1 — Shell skeleton

### P1-T01 — Extract launcher logic into testable classes
- **Objective:** get `MainActivity`'s logic out of `onCreate` before any reskin.
- **Files:** `MainActivity.kt`, new `GameLocator.kt`, `PreRunActions.kt`, `DriverApplier.kt`, `UpdatePresenter.kt`, test files.
- **Prereq:** P0-T04.
- **Steps:** move folder pick/permission/auto-detect, install verification, driver application, update check, save-backup-before-run, auto-launch latch, quit guard; keep comments with the code; unit-test the pure parts.
- **Deliverable:** `MainActivity` reduced to view wiring; logic callable from a new activity.
- **Tests/AC:** `./gradlew test` green; device: cold start, folder-pick, auto-detect, auto-launch, quit-return guard all behave as before.
- **Evidence:** test run; per-path device checklist with screen recording or notes.
- **Risk/rollback:** latent logic lost — checklist is the guard. Rollback = revert commit.
- **Next:** P1-T02.

### P1-T02 — HomeActivity skeleton, layout, theme
- **Objective:** the card/tab shell exists and navigates.
- **Files:** new `HomeActivity.kt`, `res/layout/activity_home.xml`, `res/values/styles.xml`, `AndroidManifest.xml`.
- **Prereq:** P1-T01.
- **Steps:** header (version/build/GPU/driver/status), JOGAR card, tab strip (JOGO · IMAGEM · GPU/DRIVER · CONTROLES · HUD · FUNDO · EXTRAS), empty destination screens; add `Theme.PES17.Shell` without altering `Theme.PES17`/`Theme.PES17.Game`.
- **Deliverable:** navigable shell.
- **Tests/AC:** every tab opens and returns; rotation and back behave; no crash on missing game/GPU/Vulkan.
- **Evidence:** screenshots of each tab; logcat clean.
- **Risk/rollback:** theme bleed into game/editor — verify game theme unchanged. Rollback = remove activity + manifest entry.
- **Next:** P1-T03.

### P1-T03 — Wire the real launcher paths
- **Objective:** the shell does everything the old launcher did.
- **Files:** `HomeActivity.kt`, extracted classes, `activity_home.xml`.
- **Prereq:** P1-T02.
- **Steps:** JOGAR → verify installed → save backup → `GameActivity.start`; status line from `nativeGameInstalled`/`nativeStatus`; auto-detect; relaunch via `QuickGraphics.takeRelaunch`; update check.
- **Deliverable:** playable from the shell.
- **Tests/AC:** each path in P1-T01's checklist passes from the shell; run log names engine.
- **Evidence:** device run logs + checklist.
- **Risk/rollback:** double-start of `:game` — respect `startGameWhenPreviousRunIsGone`. Rollback = flip `LAUNCHER` to `MainActivity`.
- **Next:** P1-T04.

### P1-T04 — Launcher parity audit and retirement
- **Objective:** prove nothing was lost, then make the shell the launcher.
- **Files:** `AndroidManifest.xml`, `MainActivity.kt` (kept on disk).
- **Prereq:** P1-T03.
- **Steps:** side-by-side audit of old vs. new for every string/action; switch `LAUNCHER`; keep `MainActivity` reachable for one release as a fallback toggle.
- **Deliverable:** parity table in the tracker; launcher switched.
- **Tests/AC:** zero missing actions; D1 cold boot passes.
- **Evidence:** parity table + screenshots.
- **Risk/rollback:** flip back in one line.
- **Next:** P2-T01.

---

## Phase P2 — Imagem screen

### P2-T01 — Image screen scaffold, resolution and format
- **Objective:** the Imagem tab with the first controls.
- **Files:** new `ImageSettingsActivity.kt`, `activity_image_settings.xml`, strings.
- **Prereq:** P1-T04.
- **Steps:** named presets 360/540/720/native/screen (mapping to `PES17_SCALE`/`SurfaceSizing`), picture format/fill (`PES17_ASPECT`, `stretchToScreen`, `widescreen`); advanced numeric slider behind a disclosure.
- **Deliverable:** working screen.
- **Tests/AC:** each control writes the same key it writes today (log-verified); restart applies.
- **Evidence:** before/after diff of `PES17_*` log lines.
- **Risk/rollback:** duplicate state — shell must not own values. Rollback = hide card.
- **Next:** P2-T02.

### P2-T02 — Dynamic resolution, FPS, sharpening, shadows, crowd
- **Objective:** parity with their image vocabulary.
- **Files:** `ImageSettingsActivity.kt`, strings; `runtime/gpu/vulkan/dynamic_scale.h` (cooler bias only); confirm RCAS/CAS reachability in `runtime/gpu/vulkan/upscaler.cpp` + `ffx/`.
- **Prereq:** P2-T01.
- **Steps:** expose dynamic-res on/off + cooler mode; FPS 30/60/120; sharpening simple/CAS/FSR1 (resolve U6 first: RCAS shader exists — determine whether a standalone CAS path is reachable, otherwise mark "CAS = FSR sharpening" honestly); shadows toggle (decouple from low-memory); crowd full/reduced/none.
- **Deliverable:** full Imagem tab.
- **Tests/AC:** each option changes its `PES17_*` value; crowd reduced/none visibly differ on device.
- **Evidence:** log lines + screenshots per option.
- **Risk/rollback:** mislabelled sharpening — do not claim CAS if it is FSR's RCAS. Rollback = hide the option.
- **Next:** P2-T03.

### P2-T03 — Options transport audit
- **Objective:** guarantee the shell never invents state.
- **Files:** `GameActivity.kt` (`applyOptions`), `Prefs.kt` (read-only audit), new test.
- **Prereq:** P2-T02.
- **Steps:** enumerate every `PES17_*` the engine reads vs. every `Prefs` key the shell writes; add a test that fails when a shell key has no transport.
- **Deliverable:** `ApplyOptionsCoverageTest`.
- **Tests/AC:** test green; no orphan keys.
- **Evidence:** test output + coverage table.
- **Risk/rollback:** touching `GameActivity` collides with P3-T03/P8-T02 — serialise. Rollback = revert commit.
- **Next:** P3-T01 ∥ P3-T02.

---

## Phase P3 — Capability router and GPU profile DB

### P3-T01 — Native capability detection
- **Objective:** one struct that says what the GPU can do.
- **Files:** new `runtime/gpu/capability.h`, `capability.cpp`, `CMakeLists.txt`, `runtime/android/gpu_probe.cpp`.
- **Prereq:** P2-T03.
- **Steps:** collect vendor/device/driver/API/name, ASTC, BC, `maxClipDistances`, geometry shader, wide lines, memory class; log once.
- **Deliverable:** populated profile struct + log line.
- **Tests/AC:** values match `vulkaninfo`/`nativeProbeGpu` on two devices; no crash without Vulkan.
- **Evidence:** log excerpt per device.
- **Risk/rollback:** wrong extension checks — verify each against a known device. Rollback = compile out the module.
- **Next:** P3-T03.

### P3-T02 — GPU profile database and matcher
- **Objective:** versioned data + deterministic matching.
- **Files:** new `assets/gpu_profiles.json`, `GpuProfiles.kt`, `GpuProfileMatchTest.kt`.
- **Prereq:** P2-T03 (parallel with P3-T01).
- **Steps:** schema v1; matching order deviceID → name substring → vendor → generic; `unverified` flag; malformed-JSON tolerance.
- **Deliverable:** loader + tests.
- **Tests/AC:** all matcher branches covered; unknown GPU → `generic`.
- **Evidence:** test output.
- **Risk/rollback:** bad JSON bricks settings — loader must fall back silently. Revert = delete asset.
- **Next:** P3-T03.

### P3-T03 — Router → engine options
- **Objective:** profile drives a run.
- **Files:** `runtime/gpu/capability.cpp`, `GameActivity.kt`, `GpuProfiles.kt`.
- **Prereq:** P3-T01, P3-T02.
- **Steps:** map profile fields onto existing `PES17_*`; log `gpu: profile=<id>`; keep every value overridable by command line.
- **Deliverable:** profile-driven run.
- **Tests/AC:** with DB present, log shows profile + resulting values; with DB absent, behaviour equals today.
- **Evidence:** two run logs (with/without DB).
- **Risk/rollback:** collision in `GameActivity` — serialise with P2-T03/P8-T02.
- **Next:** P3-T04.

### P3-T04 — New native options (crowd level, FXAA, CAS, cooler bias)
- **Objective:** the options the profile needs.
- **Files:** `runtime/android/jni.cpp` (additive), `runtime/gpu/vulkan/{presenter,pipeline,dynamic_scale,upscaler}.*`, `CMakeLists.txt`.
- **Prereq:** P3-T01.
- **Steps:** `PES17_CROWD_LEVEL` (0/1/2, 0 maps to `NO_CROWD`), `PES17_FXAA` (single full-screen pass), `PES17_CAS` (only if a real path exists), `PES17_COOLER_BIAS`; all absent-safe.
- **Deliverable:** four options, each individually testable.
- **Tests/AC:** each option changes output/behaviour on device; unset = today's behaviour; no new mandatory native.
- **Evidence:** screenshots fps/quality per option; log lines.
- **Risk/rollback:** FXAA pass breaking the presenter chain — gate behind default-off. Rollback = remove option.
- **Next:** P3-T05.

### P3-T05 — Overrides, economy mode, reset
- **Objective:** player control over the router.
- **Files:** `Prefs.kt` (additive), `GpuProfiles.kt`, `GpuSettingsActivity` (later screen).
- **Prereq:** P3-T03.
- **Steps:** persist `shellProfileId`/`shellProfileOverrides`; economy mode at ≤4 GB; "reset to automatic".
- **Deliverable:** override + reset behaviour.
- **Tests/AC:** overriding one field leaves others profile-driven; reset restores; downgrade unaffected.
- **Evidence:** `CapabilityDefaultsTest` + device check.
- **Risk/rollback:** `Prefs.kt` serialisation with P6-T01.
- **Next:** P4-T01 ∥ P4-T02.

---

## Phase P4 — GPU / Driver screen

### P4-T01 — Vendor recognition for PowerVR and Xclipse
- **Objective:** four families identified.
- **Files:** `DriverVendor.kt`, `GpuProbe.kt`, `DriverVendorTest.kt`.
- **Prereq:** P3-T05.
- **Steps:** add `POWERVR(0x1010)`; Xclipse via AMD vendor `0x1002` + name match; keep store-path guard.
- **Deliverable:** enum + tests.
- **Tests/AC:** ids parsed from text and vendor; mismatch refused.
- **Evidence:** test output.
- **Risk/rollback:** misclassifying an Adreno as Xclipse — vendor first, name second.
- **Next:** P4-T03.

### P4-T02 — GpuSettingsActivity
- **Objective:** one page: what GPU, what profile, what to override.
- **Files:** new `GpuSettingsActivity.kt`, `activity_gpu_settings.xml`, strings.
- **Prereq:** P3-T05 (parallel with P4-T01).
- **Steps:** detected facts, active profile + `unverified` badge, per-field overrides, reset, link to driver import.
- **Deliverable:** screen.
- **Tests/AC:** shows the same values the log reports; no Vulkan → clear message.
- **Evidence:** screenshots + log comparison.
- **Risk/rollback:** showing stale cached GPU info — refresh on app update (existing mechanism).
- **Next:** P4-T03.

### P4-T03 — Driver import, validation, revert
- **Objective:** their driver flow, ours.
- **Files:** `DriverActivity.kt` (moved into card), `DriverStore.kt`, `DriverPackage.kt`, `DriverDownloader.kt`.
- **Prereq:** P4-T01, P4-T02.
- **Steps:** import `.zip`/`.so`, validate family and library, apply on next run, one-tap system driver, refusal reasons.
- **Deliverable:** import flow in the shell.
- **Tests/AC:** wrong family refused; system restore offline; failed load falls back with a message.
- **Evidence:** device run with an imported driver and a refusal case.
- **Risk/rollback:** GPU hang — safe-mode/next-launch system driver.
- **Next:** P5-T01.

---

## Phase P5 — Controles hub, editor, left stick, layouts

### P5-T01 — ControlsHubActivity
- **Objective:** one place for every control surface.
- **Files:** new `ControlsHubActivity.kt`, `activity_controls_hub.xml`, `AndroidManifest.xml`.
- **Prereq:** P1-T04.
- **Steps:** cards for Edit Controls, Left Stick, Layouts, Gesture guide; in-match pause menu keeps its own entries.
- **Deliverable:** hub.
- **Tests/AC:** every card opens the existing activity; back stack correct.
- **Evidence:** screenshots.
- **Risk/rollback:** manifest collision with P1-T02/P7-T04 — serialise.
- **Next:** P5-T02 ∥ T03 ∥ T04.

### P5-T02 — Editor in shell chrome (no behaviour change)
- **Objective:** the editor looks part of the app.
- **Files:** `ControlsEditorActivity.kt`, `edit_panel.xml`, `res/values/styles.xml`.
- **Prereq:** P5-T01.
- **Steps:** top bar with title/BACK/save indicator in shell theme; pad canvas keeps `Theme.PES17.Game`; no change to `ControlEditPanel` logic.
- **Deliverable:** restyled frame.
- **Tests/AC:** every editor action unchanged; touch tests unmodified and green.
- **Evidence:** before/after screenshots + test run.
- **Risk/rollback:** styling touching behaviour — restrict to layouts/styles. Rollback = revert.
- **Next:** P5-T05.

### P5-T03 — Left Stick screens in the shell
- **Objective:** same settings, new entry.
- **Files:** `LeftStickActivity.kt`, `LeftStickPreviewActivity.kt`, layouts.
- **Prereq:** P5-T01.
- **Steps:** entry from hub; chrome only; verify every control still writes its `Prefs` key.
- **Deliverable:** integrated screens.
- **Tests/AC:** all stick settings round-trip; preview identical.
- **Evidence:** screenshots + key dump before/after.
- **Risk/rollback:** none (chrome only).
- **Next:** P5-T05.

### P5-T04 — LayoutsActivity over LayoutStore
- **Objective:** a page for saved pads.
- **Files:** new `LayoutsActivity.kt`, layout, strings.
- **Prereq:** P5-T01.
- **Steps:** list numbered + named slots via `LayoutStore.list`, rename, delete, duplicate, export, import; reuse `ControlEditPanel`'s slot actions where possible.
- **Deliverable:** page.
- **Tests/AC:** five slots always listed; named layouts sorted; rename keeps file id.
- **Evidence:** screenshots + file listing.
- **Risk/rollback:** second storage scheme — forbidden; use `LayoutStore` only.
- **Next:** P5-T05.

### P5-T05 — Touch parity evidence
- **Objective:** prove requirement 3.
- **Files:** none (evidence); tracker entry.
- **Prereq:** P5-T02, T03, T04.
- **Steps:** exercise every §6 subsystem on device at a fixed layout and match state; capture screenshots; run all 58 tests.
- **Deliverable:** parity report + screenshots.
- **Tests/AC:** every row in the preservation matrix demonstrated; tests unmodified.
- **Evidence:** screenshot set + test log.
- **Risk/rollback:** a failed row blocks the phase.
- **Next:** P6-T01.

---

## Phase P6 — Preference and layout migration

### P6-T01 — Additive shell keys and ShellMigration
- **Objective:** new state without touching old.
- **Files:** `Prefs.kt` (additive), new `ShellMigration.kt`, `ShellMigrationTest.kt`.
- **Prereq:** P5-T05.
- **Steps:** `shellVersion` guard; seed HUD defaults from `showStats`/`hudLevel` without overwriting; set `shellProfileId` only if no override exists; idempotent.
- **Deliverable:** migration class + tests.
- **Tests/AC:** running twice changes nothing; old keys untouched.
- **Evidence:** test output + key dump before/after.
- **Risk/rollback:** deleting/overwriting old keys — forbidden.
- **Next:** P6-T02.

### P6-T02 — Export/import in the new page
- **Objective:** sharing works from the shell.
- **Files:** `LayoutsActivity.kt`, `LayoutEnvelope.kt` (read-only), `LayoutTransfer`.
- **Prereq:** P6-T01.
- **Steps:** wire export (share sheet) and import (validator rejections surfaced).
- **Deliverable:** working sharing.
- **Tests/AC:** envelope round-trip; rejections show reasons; no format change.
- **Evidence:** LAYOUT export/import on device.
- **Risk/rollback:** silently accepting a foreign file — must reject.
- **Next:** P6-T03.

### P6-T03 — Upgrade and downgrade evidence
- **Objective:** data survives both directions.
- **Files:** none (evidence).
- **Prereq:** P6-T02.
- **Steps:** author layout in slot 3 pre-upgrade (renamed profile, compound swipe, skill assignment); upgrade; verify; install old APK; verify boot and layout.
- **Deliverable:** D5/D6 evidence.
- **Tests/AC:** layout identical; old build boots.
- **Evidence:** `run-as ... cat files/controls_slot_3.json` diffs.
- **Risk/rollback:** contaminating real data — use a test device or a backed-up profile.
- **Next:** P7-T01 ∥ T02 ∥ T04.

---

## Phase P7 — HUD, background, locales, licences

### P7-T01 — Configurable HUD
- **Objective:** their configurable performance counter.
- **Files:** new `HudSettingsActivity.kt`, `HudOverlay.kt`, strings; `GameActivity` hook in P8-T02.
- **Prereq:** P6-T03.
- **Steps:** items, position, size, opacity, format; feed from `nativeStats`/`nativeScaleReport`.
- **Deliverable:** HUD.
- **Tests/AC:** config persists; 1 Hz outside match; shows scale + reason.
- **Evidence:** screenshots.
- **Risk/rollback:** polling cost — 1 Hz default, off outside match.
- **Next:** P8-T02.

### P7-T02 — Launcher background
- **Objective:** their Fundo options.
- **Files:** new `LauncherBackground.kt`, `BackgroundSettingsActivity.kt`, optional asset.
- **Prereq:** P6-T03.
- **Steps:** gradient default; bundled muted loop; player-chosen video via SAF; audio optional; disabled by default on entry profiles.
- **Deliverable:** background feature.
- **Tests/AC:** no more than 200 ms added to JOGAR readiness; survives restart; revocation handled.
- **Evidence:** timing + screenshots.
- **Risk/rollback:** battery/stutter — opt-in only.
- **Next:** P7-T03.

### P7-T03 — Locales: it, de, tr (and coverage test)
- **Objective:** cover their language set honestly.
- **Files:** new `res/values-it`, `values-de`, `values-tr`, `res/xml/locale_config.xml`, `LocaleCoverageTest.kt`.
- **Prereq:** all string-adding tasks done.
- **Steps:** translate every key (no fallback-only screens); add three locales to `locale_config.xml`; note pt-PT is European Portuguese (their pt is Brazilian — out of scope unless requested).
- **Deliverable:** 11 languages total (en, ar, es, fr, hi, id, it, de, pt-PT, ru, tr).
- **Tests/AC:** coverage test green; no missing translation in lint.
- **Evidence:** test + lint output; language switch screenshots.
- **Risk/rollback:** machine-quality translation shipped — review strings with a speaker if possible.
- **Next:** P7-T04.

### P7-T04 — Licences screen
- **Objective:** provenance visible.
- **Files:** new `LicencesActivity.kt`, `assets/licences.txt` (generated from a checked-in list), `AndroidManifest.xml`.
- **Prereq:** P6-T03.
- **Steps:** list repo GPL-3.0, XenonRecomp MIT, BSD-3 Xenia-derived shader interpreter, ffmpeg-xenia; state that community drivers and the game are not distributed.
- **Deliverable:** screen.
- **Tests/AC:** every shipped third-party component listed; no competitor name used as a component.
- **Evidence:** screenshot.
- **Risk/rollback:** stale list — generate from source of truth in CI.
- **Next:** P8-T01.

---

## Phase P8 — In-match cohesion

### P8-T01 — Pause-menu styling alignment
- **Objective:** one app, not two.
- **Files:** `PesMenu.kt` (colours/typography only), styles.
- **Prereq:** P7-T04.
- **Steps:** align palette/type with shell; row order, actions and `paused` transitions untouched.
- **Deliverable:** restyled menu.
- **Tests/AC:** every row does what it did; `releaseEverything()` fires on every pause path.
- **Evidence:** before/after screenshots + menu walkthrough.
- **Risk/rollback:** input release path — restrict to styling. Rollback = revert commit.
- **Next:** P8-T02.

### P8-T02 — HUD wiring and match verification
- **Objective:** HUD inside the match.
- **Files:** `GameActivity.kt` (HUD hook only), `HudOverlay.kt`.
- **Prereq:** P7-T01, P8-T01.
- **Steps:** create/attach overlay in the game process; respect pause/editor; no effect when disabled.
- **Deliverable:** HUD in match.
- **Tests/AC:** D2 + D3 still pass; HUD off = zero overhead.
- **Evidence:** in-match screenshots + fps comparison.
- **Risk/rollback:** overlay intercepting touch — must be non-touchable. Rollback = disable.
- **Next:** P9-T01.

---

## Phase P9 — Device matrix and tuning

### P9-T01 — Matrix run
- **Objective:** measured data, not claims.
- **Files:** `tools/{fps,match_fps,device_ab,mali_ab,ab_window,crowd_windows}.*`; new `docs/DEVICE-MATRIX.md` (draft).
- **Prereq:** P8-T02.
- **Steps:** Adreno 650, Adreno 610/7xx, Mali-G76 MC4, Mali-G57 MC2, Mali-G720, one 4 GB device, PowerVR/Xclipse if available; three resolutions; menus + match + replay; thermals.
- **Deliverable:** raw data table.
- **Tests/AC:** every row has device identity, engine identity, settings, fps, temperature, duration.
- **Evidence:** logs per run.
- **Risk/rollback:** thermal drift — alternate configurations.
- **Next:** P9-T02.

### P9-T02 — Profile tuning
- **Objective:** defaults derived from P9-T01.
- **Files:** `assets/gpu_profiles.json`, `docs/DEVICE-MATRIX.md`.
- **Prereq:** P9-T01.
- **Steps:** adjust per-family values; mark anything untested `unverified`; keep a rollback copy of the previous JSON.
- **Deliverable:** tuned profiles.
- **Tests/AC:** each changed value justified by a measurement row; no device regressed.
- **Evidence:** before/after table.
- **Risk/rollback:** data-only revert.
- **Next:** P9-T03.

### P9-T03 — Publish the matrix
- **Objective:** honest compatibility documentation.
- **Files:** `docs/DEVICE-MATRIX.md`.
- **Prereq:** P9-T02.
- **Steps:** per device: profile, settings, fps, thermal verdict, known issues.
- **Deliverable:** published table.
- **Tests/AC:** every claimed device has a row; unverified devices labelled.
- **Evidence:** the document itself.
- **Next:** P10-T01.

---

## Phase P10 — Packaging and delivery

### P10-T01 — Pin bump and release notes
- **Objective:** shipped APK names its engine.
- **Files:** `tools/engine_pin.sh`, `release/notes-<version>.md`, Gradle versionCode.
- **Prereq:** P9-T03.
- **Steps:** new tag/commit/hashes; notes state engine identity, profile DB version, known-broken devices, measurements.
- **Deliverable:** pinned release.
- **Tests/AC:** fetch reproduces hashes; log prints all four identifiers.
- **Evidence:** fetch log + run log.
- **Risk/rollback:** previous pin retained.
- **Next:** P10-T02.

### P10-T02 — APK audit and packaging checks
- **Objective:** nothing forbidden ships.
- **Files:** packaging scripts; `tools/verify_android_libs.sh`.
- **Prereq:** P10-T01.
- **Steps:** ABI, minSdk, page alignment, symbols; contents audit (no game data, no competitor asset, no secret, no driver package); grep for competitor name/package; grep for "1.05"/PES 2018 vocabulary.
- **Deliverable:** audit report.
- **Tests/AC:** all checks pass; grep results empty.
- **Evidence:** report + command outputs.
- **Risk/rollback:** block release.
- **Next:** P10-T03.

### P10-T03 — Signed build, upgrade and downgrade
- **Objective:** releasable artifact.
- **Files:** release pipeline.
- **Prereq:** P10-T02.
- **Steps:** sign; install over previous release; verify layouts/saves/prefs; downgrade back.
- **Deliverable:** signed APK + SHA-256 + notes.
- **Tests/AC:** D5, D6 pass; hashes recorded.
- **Evidence:** install logs + file diffs.
- **Risk/rollback:** previous APK retained.
- **Next:** P11-T01.

---

## Phase P11 — Rollout and rollback

### P11-T01 — Staged rollout
- **Objective:** controlled exposure.
- **Files:** release feed / `UpdateCheck` metadata.
- **Prereq:** P10-T03.
- **Steps:** stage the release; collect logs; watch the known-broken list.
- **Deliverable:** rollout record.
- **Tests/AC:** crash-free sessions and reported fps within the matrix's expectation.
- **Evidence:** rollout log.
- **Risk/rollback:** pause the feed.
- **Next:** P11-T02.

### P11-T02 — Rollback rehearsal and runbook
- **Objective:** one documented way back.
- **Files:** new `docs/ROLLBACK.md`.
- **Prereq:** P11-T01.
- **Steps:** execute a real rollback on a device with layouts and saves; document every step and the data-verification checks.
- **Deliverable:** runbook + rehearsal evidence.
- **Tests/AC:** layouts and saves intact after rollback; boot succeeds.
- **Evidence:** runbook + screenshots.
- **Risk/rollback:** n/a.
- **Next:** none — project complete; tracker updated.

---

## Parallelism summary

- **P0:** T01 ∥ T03, then T02, then T04.
- **P1:** strictly sequential (shared manifest/activity).
- **P2:** sequential.
- **P3:** T01 ∥ T02; T03 after both; T04 after T01; T05 after T03.
- **P4:** T01 ∥ T02; T03 after both.
- **P5:** T01 first; T02 ∥ T03 ∥ T04 (disjoint files); T05 last.
- **P6:** sequential.
- **P7:** T01 ∥ T02 ∥ T04; T03 last (strings).
- **P8:** sequential.
- **P9:** sequential.
- **P10:** sequential.
- **P11:** sequential.
