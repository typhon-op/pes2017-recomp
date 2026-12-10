# Remaining work plan — after `V0.2.6-native` (2026-12-10)

**Baseline.** Branch `tfix22`, HEAD `c3bbbba`. APK `app-debug.apk`, 58,994,653 B,
SHA-256 `7cc76a59…fc98`, versionCode 64, versionName `V0.2.6-native`. Packaged
engine `lib/arm64-v8a/libpes17.so`, 139,504,560 B, SHA-256 `c9e9f427…c53f`, and
`tools/engine_pin.sh` now names it.

**Purpose.** This document turns the open phases of
`docs/TEMPERATURE_AND_GRAPHICS_PLAN_2026-12-09.md` (part 5, P0–P11) into ordered
work. It lists what can be built and checked in this workspace, and what needs a
phone. Nothing here is done yet; the state table is what was verified on
2026-12-10.

**Two rules.**

1. A phase is finished only when its gate has evidence, not a code state.
2. No claim about picture, frame rate or temperature is made without a device run.

## 1. Where the plan stands

| Phase | State at `c3bbbba` | What is missing |
|---|---|---|
| P0 Baseline | Host half done (ctest 27/27, Android 750/752) | Device cells, noise band, baseline table |
| P1 Rendering proof | Not started | Diagnostic switch, 8-scale matrix, black-scene evidence |
| P2 Black textures, scale honesty | Not started | Reason field, half-step removal, "Native" entry |
| P3 Deferred destruction | Not started | `RetiredTarget`, `retiring`, caps, tests |
| P4 ABI + GPU compatibility | Partly (probe, profiles, BC fallback exist) | ARMv8.0 build, `PES_ARMV82` absent from build files, Mali run |
| P5 Temperature limit | Code done; host tests 247 checks | 38 C decision, all device gates |
| P6 Install screen | Not started | Landscape layout, drawables, manifest, tests |
| P7 Dashboard, themes | Not started | Six sections, theme tokens, `values-night` |
| P8 Real shadows | Not started | Rename, real shadow switch, captures |
| P9 Touch, locales, RTL | Partly (11 locales) | 2 failing translation tests, RTL and pad device pass |
| P10 Integrated regression | Not started | One-commit device run |
| P11 Delivery | Partly (APK on GoFile) | Release asset, signing decision, install test |

## 2. Work in this workspace (no phone)

These items can be written, built and tested here. Each one ends with a command
result, and each one is a separate commit.

### W1 — P1 diagnostic switch and failure log (size S)

- Add `PES17_SCALE_NO_HALFSTEP` to `runtime/gpu/vulkan/scale_selection.h`
  (`SelectScale`), read once, default off. Off must behave byte-identically.
- Add a `MakeImage` failure log in `renderer.cpp` that prints the requested size
  and `maxImageDimension2D`.
- Extend `tests/scale_selection_test.cpp`: with the switch unset the choice is
  the same as today; with it set the half step is refused.
- Check: `ctest -R scale`, plus a full build of the engine target.

### W2 — P2 scale reason field (size M)

- Add `ScaleReason { none, half_step, image_limit }` beside `ScaleInfo`
  (`renderer_state.h`), set where the selection is made, and report it through
  the existing `nativeScaleReport` JNI (`runtime/android/jni.cpp`).
- Show it in the app's scale row (`NativeBridge.kt`, `GraphicsOptions.kt`,
  `ImageSettingsActivity.kt`) and in the log line.
- Do not remove the half step in this task. Removal needs the per-scale
  screenshots from W9 first.
- Check: `ctest`, `./gradlew testDebugUnitTest`, and `tools/engine_symbols.sh`
  still reports every entry point.

### W3 — P3 deferred destruction (size L)

- `RetiredTarget` + `retiring` list in `renderer_state.h`; retire by copying
  handles and erasing the map entry, never by destroying in the draw path.
- Flush at the top of `BeginFrame`, after `WaitForSlot`, for finished
  submissions only, inside the existing 500 us slice.
- Bounds: 32 entries, `max(64 MB, 1.5 x live bytes)`, 512 MB ceiling. No blocking
  fallback: postpone and log.
- Counters: `RetireBeforeDestroy` count, flush count, high-water bytes; print
  them in the `perf:` line.
- New `tests/retirement_test.cpp`: entry cap, byte cap, ordering, oversized
  record, pending-scale cancel, no second move inside the cooldown.
- Check: `ctest` full suite, engine build, one static check that no
  `vkDeviceWaitIdle` remains on the frame path.

### W4 — P4 second ABI (size M)

- The plan names `PES_ARMV82`; the build files do not contain it. Add an option
  to `CMakeLists.txt`/`build.sh` that selects `-march=armv8-a` when off and
  keeps today's `-march=armv8.2-a+fp16+dotprod` when on (default on, as today).
- Build both variants and run `tools/find_lse_instructions.py` on the v8.0
  output; it must stay LSE-free.
- Add the variant name to the start-up log, so a bug report says which ABI ran.
- Check: both libraries build, both pass `find_lse_instructions.py` and
  `find_mte_instructions.py`.

### W5 — P6 landscape installer (size L)

- `res/layout-land/activity_install.xml` (new) with the same ids and focus
  order; a responsive column capped at 640 dp.
- Drawables: `bg_install_primary`, `bg_install_primary_pressed`,
  `bg_install_disabled`, `bg_install_inset`, `bg_install_status`.
- Manifest: `InstallActivity` and `FileBrowserActivity` to
  `sensorLandscape`, keeping `configChanges`.
- Window insets on the page root; the disabled INSTALL state must have a second
  cue, not only colour.
- Layout tests: inflate at 320 dp, 411 dp and 800 dp heights; assert `begin` and
  `cancel` are inside the window and no child is wider than its parent.
- Check: `./gradlew testDebugUnitTest` and a debug APK build.

### W6 — P7 dashboard and theme tokens (size L)

- Six sections (Game, Image, Performance, Controls, System, Support) in the
  shell; every existing page becomes a deep link, not a copy.
- Add a lookup audit test in the style of the existing layout audit: every
  setting reachable exactly once.
- One token set (background, panel, button, highlight, accent, text), persisted
  theme choice, and a contrast test that rejects a theme below the plan's
  thresholds.
- `values-night` only if the owner approves Dark Mode (open item U4).
- Check: unit tests, APK build.

### W7 — P8 real shadow switch (size M)

- Rename the memory row to "Vertex shadow buffer" in every locale; keep it
  writing `PES17_NO_SHADOW`.
- Add a separate start-up-only switch that skips the shadow caster passes and
  clears the map to far depth (plan option A). Engine side: one read in
  `renderer_draw.cpp`, one skip test at the draw site, no shader variant.
- Refuse a mid-match change, like the other pipeline-level switches.
- Check: host tests, engine build, symbol audit.

### W8 — P9 the two failing translation tests (size S)

- `TranslationsTest.everyLanguageHasEveryString` and
  `everyShippedLanguageHasAResourceFolderWithEveryString` fail today. Fill the
  missing `background_*`, `gpu_*`, `home_*`, `hud_*` keys for `values-es`,
  `values-ar`, `values-hi`, `values-ru` and the other short locales.
- Check: `./gradlew testDebugUnitTest --tests '*TranslationsTest'` green, then
  the full unit suite.

### W9 — Screenshots and captures we cannot take

Not done here: every item below needs a phone. It is listed so the code tasks
above do not assume the pictures exist.

## 3. Work that needs a phone (owner-run)

Each run returns: the log file, the screenshots, the device name, the driver
version, and the starting and ending temperature. Runs start from the same
resting temperature.

| # | Run | Feeds |
|---|---|---|
| D1 | Baseline cells: one Snapdragon, one Mali, 3 runs each, `tools/ab_window.sh` | P0 gate G0 |
| D2 | Eight scales (50–300 %) with screenshots and `nativeScaleReport` rows | P1/G1, P2/G2 |
| D3 | Black scene at 0.5 and 1.5 with `PES17_DUMP_TARGETS` and traces | P1 cause |
| D4 | Forced scale move every 3 s, `PES17_STUTTERS=1`, memory high-water | P3/G3 |
| D5 | Both ABIs on their own vendor; Linux `.so` import refusal; BC-heavy capture | P4/G4 |
| D6 | Temperature limit off vs 42/40/38, cool and hot, plus zone-hidden run | P5/G5 |
| D7 | Installer: full ISO install, folder install, cancel and resume, 8 languages, RTL, font scale 2.0 | P6/G6 |
| D8 | Dashboard: four window sizes, theme restart, RTL | P7/G7 |
| D9 | Shadows on/off with `PES17_GPU_TIMING` pass times | P8/G8 |
| D10 | Pad screenshot against the baseline, Indonesian and Arabic pass | P9/G9 |
| D11 | One-commit regression of G0–G9, install-over-install | P10/G10 |
| D12 | Install of the delivered APK on a clean device | P11/G11 |

## 4. Order and dependencies

```
W1 (P1 switch) ──> D2, D3 ──> W2 (P2 reason, half-step removal) ──> D2 again
W3 (P3 deferred) ──────────────> D4
W4 (P4 ABI) ───────────────────> D5
W5 (P6 installer) ─────────────> D7
W6 (P7 dashboard) ─────────────> D8
W7 (P8 shadows) ───────────────> D9
W8 (P9 strings) ───────────────> D10
all gates ─────────────────────> D11 ──> D12 ──> publish
```

- P3 (W3) must land before P5's thermal gates can mean anything: a scale move
  must not idle the GPU.
- P2's half-step removal waits for D2, one scale at a time, each with its own
  screenshot.
- P5's 38 C entry is decided from D6, not from reasoning. If 38 C sits below idle
  SoC temperature on the test phone, keep the button and say so in its hint, or
  remove it.
- P6 and P7 have no engine dependency. They can run beside the rendering track.

## 5. Owner decisions this plan needs

| # | Question | Blocks |
|---|---|---|
| U1 | Accent blue hex | W5, W6 |
| U2 | Italic button labels | W5 |
| U3 | Informational rail in the installer | W5 |
| U4 | Dark Mode in or out of this round | W6 (`values-night`) |
| U5 | New glyph set | W5 |
| S1 | Signing: debug or release key for P11 | D12, publish |
| S2 | Publish the engine container as the `V0.2.6-native` release asset | clean CI rebuild |

## 6. Definition of done for this round

- All W tasks committed, each with its checks in the commit message.
- Every gate G0–G11 has a row of real numbers, or is listed as open with the
  reason.
- The APK that ships is the one P10 measured, with its SHA-256 in
  `PROJECT_HANDOFF.md`.
- No document says a device behavior was seen unless a run produced it.

## 7. Honest limit of this plan

The code half of W1–W8 is between two and five focused sessions of work, and it
changes the engine in three places (scale selection, retirement, shadow skip)
plus the app in four (installer, dashboard, shadows row, strings). The device
half is entirely on the owner, and it is the longer half: eleven runs, two
vendors, and at least one cool phone per thermal run. The plan cannot close P0,
P1's cause, P5's gates, P10 or P11 without those runs.
