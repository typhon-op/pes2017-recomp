# PES 2017 — Snapdragon-Safe Implementation Plan

**Status:** Engineering proposal awaiting user approval. **No source code changes have been made.** Every proposed modification below is isolated, capability-driven, preserves the working `tfix31` Snapdragon/Adreno (`0x5143`) baseline by default, and requires passing every regression gate before the next change starts.

---

## 1. Known-Good Baseline & Immediate Rollback Procedure

| Asset | Value | Role |
|---|---|---|
| Mandatory branch | `tfix31` | Only branch for development and reports |
| Checkpoint commit | `d92e832af4985637c5aca5440ba91a5e8f74656a` | Clean recovery baseline |
| Engine source commit | `b11aaab9c42035b89e80042b3973406ff6b6a101` | Prebuilt `libpes17.so` source |
| Engine `libpes17.so` SHA-256 | `b67a636a1d775f007e73c9ef60b93eb474b5c361ebc48b9913dfceb69bb37204` | Pinned in `tools/engine_pin.sh` |
| Immutable rollback APK | `pes-2017-fix.apk` (`SHA-256: 6f09524b50c9ffd8a43386f9207098b96b0e55d2e7163044a21beb2ba8fd52e2`) | Always installable rollback target |
| Untouched branch | `tfix30` | Never modify |

### Rollback Procedure (For Every Stage)
1. Never overwrite `pes-2017-fix.apk` or previous passing APKs; give every candidate build a distinct filename + recorded SHA-256.
2. If any Snapdragon Regression Gate (Section 4) fails:
   - Stop immediately — do not stack another change on top.
   - Revert the single offending commit on `tfix31` (no force-push, no rebase/reset of shared history) or disable via its runtime env flag for A/B confirmation.
   - Re-install the last known-good APK (starting with `pes-2017-fix.apk`) and verify Launch → First Frame → Kick Off succeeds.

---

## 2. Architecture for Multi-GPU Compatibility (Snapdragon-Safe)

Adopt PES 2018's proven **single renderer + capability-gated paths** pattern instead of separate renderers:

1. **Preserve Adreno (`0x5143`) untouched as the default path:**
   - Software BC decode remains default (no silent flip of `pipeline.cpp:301`).
   - Static depth/stencil state remains default (`pipeline.cpp:481–483`).
   - 32 texture descriptor slots remain unchanged on every device reporting ≥ 32 samplers.
   - `vk::mali::Mode::kAuto` continues returning inactive on `0x5143`.
2. **Capabilities before vendor names:** query actual Vulkan limits (`maxPerStageDescriptorSamplers`, `maxPerStageDescriptorSampledImages`, `maxDescriptorSetSamplers`, `maxDescriptorSetSampledImages`, `maxPerStageResources`), format properties, and extension features.
3. **Pure, host-testable policy headers:** isolate descriptor limits, GPU capability classification, and thermal temperature ceiling logic in header-only pure C++ units with `g++` tests in `tests/`.
4. **Opt-in runtime flags for every new behavioral path**, so any regression can be A/B tested on-device without rebuilding.

### Key Files Affecting Adreno (High-Caution Zone)
- `runtime/gpu/vulkan/pipeline.cpp` (`CreateDevice`, `CreateSetLayouts`)
- `runtime/gpu/vulkan/bindings.h` (`kTextureSlots`)
- `runtime/gpu/vulkan/texture_cache.cpp` (`BcAsAstc`, `DecodeBc`, `DecodeInSoftware`)
- `runtime/gpu/vulkan/renderer_frame.cpp` / `renderer_targets.cpp`
- `runtime/gpu/vulkan/dynamic_scale.h`
- `runtime/android/perf.cpp`
- `android/app/src/main/java/com/pes2017/recomp/GameActivity.kt`

---

## 3. Ordered, One-Change-at-a-Time Implementation Plan

> Each change is **one separate PR/commit, one separate APK, one full regression gate pass**.

### Stage 0 — Read-Only Diagnostics & Baseline Measurement (`RISK: LOW`)
1. **Problem solved:** No controlled sensor/limit telemetry exists to distinguish battery vs SoC vs GPU heat or verify which Vulkan limits Mali/Xclipse/PowerVR hit.
2. **Evidence:** Original & revised reports lack matched FPS/frame-time/temperature logs; `presenter.cpp:1944` logs only `maxPerStageDescriptorSamplers`.
3. **Files & functions:** `runtime/gpu/vulkan/presenter.cpp` (diagnostic dump), `runtime/gpu/vulkan/pipeline.cpp` (log descriptor limits & format summary), `GameActivity.kt` (log battery + thermal zone + `THERMAL_STATUS_*` separately).
4. **Can it affect Adreno?** Logging only — zero rendering or behavior change.
5. **Adreno protection:** No branching changes; read-only queries.
6. **Testing:** Compile + run existing host tests; verify on Snapdragon 8 Elite that logs show GPU limits, separate thermal sensors, FPS, and frame times across a 5-min match.
7. **Rollback:** Revert single logging commit / reinstall `pes-2017-fix.apk`.
8. **Acceptance criteria:** Same FPS/rendering as baseline; complete capability + thermal dump captured from Snapdragon 8 Elite (and any available Mali/Xclipse/PowerVR device).

---

### Stage 1 — Pure Descriptor-Limit Helper & Safe Clamp (`RISK: LOW` on Adreno, `MEDIUM` on <32-slot GPUs)
1. **Problem solved:** `CreateSetLayouts` unconditionally creates 32 combined-image-sampler bindings even though Vulkan guarantees only 16.
2. **Evidence:** `runtime/gpu/vulkan/bindings.h:30` (`kTextureSlots = 32`), `pipeline.cpp:720–752`.
3. **Files & functions:**
   - New pure header `runtime/gpu/vulkan/descriptor_limits.h`
   - `runtime/gpu/vulkan/pipeline.cpp` (`CreateSetLayouts`)
   - `runtime/gpu/vulkan/renderer_pipelines.cpp` (skip/log shaders exceeding active slot limit)
   - New host test `tests/descriptor_limits_test.cpp`
4. **Can it affect Adreno?** **Only if** an Adreno driver reports < 32 samplers. On Snapdragon 8 Elite (≫ 32), computed limit equals `32` (identical to baseline).
5. **Adreno protection:** Clamp formula caps at `kTextureSlots = 32` and returns `32` whenever all queried limits ≥ 32; add guard `PES17_FORCE_32_SLOTS=1` escape hatch.
6. **Testing:** Host test covering `limit=32`, `limit=16`, `maxPerStageResources - 6`, zero-slot edge cases; full Snapdragon regression gates.
7. **Rollback:** Revert commit or set `PES17_FORCE_32_SLOTS=1`.
8. **Acceptance criteria:** Adreno logs `texture slots: 32 (clamped: no)` and passes all gates; <32-slot drivers no longer reject `vkCreateDescriptorSetLayout`.

---

### Stage 2 — Expanded Non-Adreno Capability Profiles (Xclipse `0x144D`, PowerVR `0x1010`, Mali `0x13B5`) (`RISK: LOW`)
1. **Problem solved:** `mali_compat.h` recognizes only `0x13B5` (ARM Mali). Xclipse (`0x144D`) and PowerVR (`0x1010`) have no explicit capability record or fallback policy.
2. **Evidence:** `runtime/gpu/vulkan/mali_compat.h:44`, compared to PES 2018's `nr::GPUDetector::IdentifyVendor` (`0x5143`, `0x13B5`, `0x144D`, `0x1010`).
3. **Files & functions:**
   - New/extended pure capability classifier (e.g., `runtime/gpu/vulkan/gpu_caps.h`)
   - `runtime/gpu/vulkan/pipeline.cpp` (populate & log capability struct)
   - Host unit test verifying `0x5143` resolves to unchanged Adreno defaults.
4. **Can it affect Adreno?** **No**, if `0x5143` explicitly keeps exact current flags.
5. **Adreno protection:** Unit test pinning `vendorID == 0x5143` decision bits to baseline; ASTC auto-fallback remains disabled on `0x5143`.
6. **Testing:** Host tests for all 4 vendor IDs + unknown GPU; full Snapdragon gates; real-device validation required before claiming support for Mali, Exynos Mali, Xclipse, or PowerVR.
7. **Rollback:** Revert single commit.
8. **Acceptance criteria:** Adreno behavior unchanged; each non-Adreno GPU gets capability-driven BC/ASTC/legacy flags logged cleanly.

---

### Stage 3 — Opt-In Sustained Performance Mode Toggle (`RISK: LOW`)
1. **Problem solved:** `GameActivity.kt:451` forces `window.setSustainedPerformanceMode(true)` by default, which can hold clocks at a fixed elevated floor on some Snapdragon devices and counteract cooling.
2. **Evidence:** `android/app/src/main/java/com/pes2017/recomp/GameActivity.kt:450–451`.
3. **Files & functions:** `GameActivity.kt`, `Prefs.kt` (expose UI/pref toggle, default **unchanged** until A/B data proves improvement).
4. **Can it affect Adreno?** Only when toggled off for A/B measurement.
5. **Adreno protection:** Default stays `true` until matched 30-min Snapdragon 8 Elite thermal test demonstrates lower heat without worse frame pacing.
6. **Testing:** Matched A/B run (ON vs OFF) on Snapdragon 8 Elite measuring battery temp, SoC temp, FPS, and p99 frame time.
7. **Rollback:** Toggle setting back to ON / revert commit.
8. **Acceptance criteria:** Evidence-backed decision recorded before changing default.

---

### Stage 4 — Rootless Closed-Loop Temperature Limit (`PES17_TEMP_LIMIT`, default **OFF**) (`RISK: LOW–MEDIUM`)
1. **Problem solved:** PES 2017 currently waits for OS `PowerManager.THERMAL_STATUS_*` (`MODERATE`/`SEVERE`/`CRITICAL`) instead of backing off proactively at a user-selected battery temperature target (`38/40/42 °C`) like PES 2018.
2. **Evidence:** `dynamic_scale.h` (`ThermalCeiling`) uses only `THERMAL_STATUS_*`; PES 2018 uses `ACTION_BATTERY_CHANGED` + `/sys/class/power_supply/battery/temp` with `1.5 °C` hysteresis, 45-call dwell, up to 3 steps of `12.5%` base-scale reduction, and recovery.
3. **Files & functions:**
   - New `TempSampler.kt` (rootless `BATTERY_CHANGED` broadcast + validation ignoring `<= -400` / `INT_MIN`)
   - `NativeBridge.kt` & `runtime/android/jni.cpp` (`nativeSetBatteryTemperature`)
   - `runtime/gpu/vulkan/dynamic_scale.h` (pure temperature-ceiling state machine with hysteresis, dwell, bounded steps, and recovery)
   - `runtime/gpu/vulkan/renderer_frame.cpp` (feed battery temperature)
   - `tests/dynamic_scale_test.cpp` (expand coverage)
4. **Can it affect Adreno?** When disabled (`PES17_TEMP_LIMIT=0`, initial default): **zero effect**. When enabled: smoothly steps scene render scale down/up within `[floor, ceiling]`.
5. **Adreno protection:** Ships **default OFF** (`0`) until validated on Snapdragon 8 Elite; reuses existing `SetThermalStatus` / `Controller` path with no shader/Vulkan changes.
6. **Testing:** Host unit tests for off, step-down, `1.5 °C` hysteresis, dwell, 3-step cap, invalid reading (`<=0`), and recovery. Device test: cool-start 30-min match on Snapdragon 8 Elite with `40 °C` and `38 °C` limits, verifying smooth recovery after cooling.
7. **Rollback:** Set limit to Off / revert commit.
8. **Acceptance criteria:** Zero oscillation/stutter, measurable thermal reduction, recovery verified on real phone.

---

### Stage 5 — ADPF `APerformanceHint_updateTargetWorkDuration` (`RISK: LOW`)
1. **Problem solved:** `runtime/android/perf.cpp` creates ADPF hint sessions but never updates target work duration when FPS limit changes (30 ↔ 60 FPS), unlike PES 2018.
2. **Evidence:** `runtime/android/perf.cpp:198–221` (loads 5 symbols, omits `APerformanceHint_updateTargetWorkDuration`).
3. **Files & functions:** `runtime/android/perf.cpp` (dynamically load and call `APerformanceHint_updateTargetWorkDuration` behind `PES17_PERF_HINT` check).
4. **Can it affect Adreno?** Minor scheduler hint change only; guarded behind `dlsym` null check and opt-out flag.
5. **Adreno protection:** Falls back cleanly if symbol absent or session inactive.
6. **Testing:** Host compile check + Snapdragon 8 Elite 60 FPS and 30 FPS p99 frame-time comparison.
7. **Rollback:** Revert commit or disable perf hint flag.
8. **Acceptance criteria:** Equal or improved frame pacing, no crashes or regressions.

---

### Stage 6 — Deferred / High-Risk Experiments (ONLY After Stages 0–5 Pass)
| Experiment | Risk | Why Deferred |
|---|---|---|
| Optional `VK_EXT_descriptor_indexing` bindless path | **HIGH** | Touches pipeline layout, shader translator, and descriptor writes; requires non-bindless fallback parity |
| Re-testing Adreno hardware BC (`PES17_ADRENO_BC=dxt1` / `PES17_FORCE_BC_HW=1`) | **HIGH** | Previously caused black/missing-geometry flicker on Snapdragon; test via **env flag only** first, never change default without visual proof |
| Automatic 30/60 FPS limiter under thermal pressure | **MEDIUM** | Separate UX policy; should be opt-in after Stage 4 temperature scaling is measured |
| Enabling Graphics Pipeline Libraries on Adreno / pre-shipped pipeline recipes | **HIGH** | `pipeline.cpp:504` disabled GPL on Qualcomm due to Adreno 740 tile corruption (`staticStates`) |
| TBDR depth-store-none (`NR_DEPTH_STORE_NONE` equivalent) | **HIGH** | Requires full render-pass hazard/depth-resolve audit across all match passes |

---

## 4. Mandatory Snapdragon Regression Gates

**Every candidate build must pass ALL gates before moving to the next stage:**

- [ ] App installs and launches cleanly.
- [ ] Vulkan instance and physical/logical device creation succeed.
- [ ] Swapchain creation succeeds.
- [ ] First rendered frame appears (`swaps > 0`, **fail immediately** on `pacing: 0 swaps` or early pause).
- [ ] Main menu renders correctly and accepts input.
- [ ] Kick Off loads into a playable match.
- [ ] No rendering corruption, flicker, or missing textures.
- [ ] No `VK_ERROR_DEVICE_LOST` or unexplained pipeline failures.
- [ ] FPS average/p1 and p95/p99 frame times recorded.
- [ ] Separate battery, SoC, and GPU thermal readings recorded under matched conditions.

---

## 5. Build & Environment Limitations (Honest Disclosure)

In the current cloud VM environment:
- **Available:** `git`, `g++`, `python3`, `java`/`javac`, `/opt/android-sdk/build-tools/35.0.0` (`aapt2`, `apksigner`, `dexdump`), `nm`, `strings`, `readelf`.
- **Unavailable / missing for full device validation:**
  - No physical Android device / `adb` connection (Snapdragon 8 Elite, Mali, Exynos Mali, Xclipse, PowerVR).
  - Full from-source `libpes17.so` rebuild requires owner's `default.xex`, gitignored `ppc/` generated guest sources, Android NDK r28c, CMake 3.22.1+, and Ninja (documented in `docs/PES2017_TFIX31_BASELINE_RECOVERY.md`).
  - No signing keystore for installable release APKs.

**No GPU family will be marked "supported" and no thermal/FPS target will be claimed "achieved" without real-device test evidence.**

---

## 6. Approval Request

Awaiting your approval to proceed starting with **Stage 0 (Read-Only Diagnostics)** only. No game/renderer/thermal code has been modified.
