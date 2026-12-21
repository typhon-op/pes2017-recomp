# PES 2017 — Stage 0 Read-Only Diagnostics Report

**Status:** Stage 0 implementation complete on branch `tfix31` (starting from `97a036aeee3b5d286afc16c3a3bcfde53f944a7f`). **STOPPED at Stage 0 boundary.** No optimization, no Stage 1–6 changes, and no rendering/behavior modifications were made. No physical Android device is attached in this environment; no device validation is claimed.

---

## 1. Exact Files Changed and Why

| File | Change | Purpose |
|---|---|---|
| `runtime/gpu/vulkan/stage0_diagnostics.h` *(new)* | Pure header-only diagnostic helper | Fixed-capacity 256-sample frame-time ring buffer (`avg`/`p95`/`p99`/`fps`), strict battery & thermal-zone validity classifiers (never silently maps invalid readings to `0.0 °C`), thermal status labeler, and zero-swap reason classifier. Zero Vulkan/Android dependencies. |
| `runtime/gpu/vulkan/presenter.cpp` *(modified)* | Minimal read-only telemetry hooks | Records `stage0SubmitAttempts`, `stage0LastPresentResult` (`VkResult`), and frame-to-frame interval into `stage0Frames`. Expands `vk::PresenterReport()` with full descriptor limits, `VK_KHR_driver_properties`, BC1–BC5/ASTC 4×4 format feature flags, p95/p99 frame times, and zero-swap classification. |
| `android/app/src/main/java/com/pes2017/recomp/GameActivity.kt` *(modified)* | Bounded 10-second `Trail.note` snapshot | Adds `stage0ThermalSnapshot()` separating battery temp, SoC/CPU thermal zones, GPU thermal zones, and Android `PowerManager.currentThermalStatus`, explicitly labeling missing/invalid sensors as `"unavailable"` or `"invalid"`. Emitted at most once every 10 seconds inside `statsTick` (never per frame). |
| `tests/stage0_diagnostics_test.cpp` *(new)* | Standalone host unit test | 35 checks verifying sensor validation, thermal-status mapping, zero-swap classification, and bounded ring-buffer percentile math. |
| `docs/PES2017_STAGE0_DIAGNOSTICS_REPORT.md` *(new)* | This report | Stage 0 deliverable. |

---

## 2. Confirmation: Rendering and Gameplay Behavior Unchanged

Confirmed by diff inspection:
- **Vulkan device creation (`pipeline.cpp`):** untouched.
- **Descriptor layouts / `kTextureSlots = 32` (`bindings.h`, `pipeline.cpp`):** untouched.
- **BC decoding / ASTC fallback / Mali compatibility (`mali_compat.*`, `texture_cache.cpp`):** untouched.
- **Shaders, pipelines, render passes, synchronization:** untouched.
- **Frame pacing, frames in flight, swapchain creation/selection:** untouched (all new fields in `presenter.cpp` are write-only for `PresenterReport()`).
- **CPU affinity, scheduling, ADPF performance hints (`perf.cpp`):** untouched.
- **FPS limits, dynamic resolution (`dynamic_scale.h`), battery-temp limiting:** untouched.
- **Sustained performance mode (`GameActivity.kt:451`):** untouched.
- **Adreno (`0x5143`) defaults & engine pin (`tools/engine_pin.sh`):** untouched.
- **`tfix30` & recovery checkpoint `d92e832`:** untouched.

---

## 3. GPU / Vulkan Diagnostic Fields Collected (`vk::PresenterReport()`)

- Device name, type, `vendorID`, `deviceID`
- Vulkan API version & packed `driverVersion`
- `VK_KHR_driver_properties`: `driverID`, `driverName`, `driverInfo` (read-only via `vkGetPhysicalDeviceProperties2` when non-null)
- Features: `textureCompressionBC`, `textureCompressionASTC_LDR`, `textureCompressionETC2`, `sampleRateShading`, `independentBlend`
- Full descriptor limits (`stage0.descriptor_limits`):
  - `maxPerStageDescriptorSamplers`
  - `maxPerStageDescriptorSampledImages`
  - `maxDescriptorSetSamplers`
  - `maxDescriptorSetSampledImages`
  - `maxPerStageResources`
  - `maxBoundDescriptorSets`
  - `maxDescriptorSetUniformBuffersDynamic`
  - `maxDescriptorSetStorageBuffersDynamic`
- Texture format feature checks (`stage0.formats`, checking `SAMPLED_IMAGE | SAMPLED_IMAGE_FILTER_LINEAR | TRANSFER_DST`):
  - `BC1` (UNORM/SRGB), `BC2` (UNORM/SRGB), `BC3` (UNORM/SRGB), `BC4` (UNORM), `BC5` (UNORM), `ASTC_4x4` (UNORM/SRGB)
- Surface present modes & full device extension list

---

## 4. Thermal Sensor Fields Collected (`GameActivity.stage0ThermalSnapshot()`)

Emitted once every 10 seconds to `Trail.note("stage0: ...")`:
- **Battery (`batt=`):** `ACTION_BATTERY_CHANGED` `EXTRA_TEMPERATURE`. Marked `unavailable` when intent/extra is absent; marked `invalid` for `Int.MIN_VALUE`, `<= -400`, `<= 0`, or `> 1000` tenths of °C. Valid values logged as `%.1fC`.
- **SoC / CPU (`soc=`):** First valid zone matching `cpu`, `soc`, `ap`, `tsens`, or `mtktscpu` in `/sys/class/thermal/thermal_zone0..19` within `[10.0, 125.0] °C` (handles millidegrees > 1000). Marked `unavailable` if no readable/valid zone exists.
- **GPU (`gpu=`):** First valid zone matching `gpu`, `kgsl`, or `gpuss` in `/sys/class/thermal/thermal_zone0..19` within `[10.0, 125.0] °C`. Marked `unavailable` if unavailable on the device.
- **Android thermal status (`thermal=`):** `PowerManager.currentThermalStatus` (`NONE`, `LIGHT`, `MODERATE`, `SEVERE`, `CRITICAL`, `EMERGENCY`, `SHUTDOWN`), or `unavailable` below API 29 / on error.

No real-device sensor readings were collected in this VM because no Android device is attached.

---

## 5. FPS / Frame-Time / Presentation Measurements Collected

- **Native (`vk::PresenterReport()`):**
  - `stage0.frames`: `samples` (up to 256 in fixed ring buffer), `fps`, `avgMs`, `p95Ms`, `p99Ms` (sorted only on report export — O(1) zero-allocation push).
  - `stage0.swap`: `attempts` (`vkQueuePresentKHR` calls), `presented` (completed presents), `empty`, `lastResult` (`VkResult`), and `reason` (`presenter-not-running`, `swapchain-never-created`, `swapchain-missing`, `submitted-but-0-presented`, `only-empty-presents`, `0-submitted-0-presented`, `ok`).
- **Android (`Trail.note` every 10 s):**
  - `fps`, `ft` (avg ms), `presented` frame count, internal resolution (`resW×resH`), and active render scale (`scaleLabel` from `NativeBridge.scaleReport()`, or `unavailable`).

---

## 6. Host Test Results (`g++ -std=c++20 -Wall -Wextra -I runtime`)

| Test | Result |
|---|---|
| `tests/stage0_diagnostics_test.cpp` *(new)* | **35 checks, 0 failures** |
| `tests/mali_compat_test.cpp` | **all checks passed** |
| `tests/dynamic_scale_test.cpp` | **202 checks, 0 failures** |
| `tests/frame_pacing_test.cpp` | **276 checks, 0 failures** |
| `tests/stick_arrows_test.cpp` | **15 checks, 0 failures** |

---

## 7. Build Result & Diagnostic APK Status

- **Diagnostic APK produced?** **No.**
- **Exact missing dependencies in this environment:**
  - Android NDK r28c is **not installed** under `/opt/android-sdk/` (required to compile `presenter.cpp` / `stage0_diagnostics.h` into `libpes17.so`).
  - Owner's `default.xex` and gitignored `ppc/` generated guest sources are **absent** (required for a full from-source `libpes17.so` rebuild).
  - No physical Android device attached (`adb devices` returned empty list).
- **Available here:** `android-34`/`35`/`36` SDK platforms, `build-tools/35.0.0`, `java`/`javac`, `g++`, `adb`.
- **Risky workarounds avoided:** Did **not** substitute or modify the pinned prebuilt `libpes17.so` (`b67a636a…`) or claim the native C++ diagnostics are present inside `pes-2017-fix.apk`.

---

## 8. Before / After Comparison with Known-Good Baseline

| Item | Baseline (`97a036a` / `pes-2017-fix.apk`) | Stage 0 Working Tree |
|---|---|---|
| Rendering / Vulkan behavior | Working on Snapdragon 8 Elite (user-reported) | **Identical** (zero behavior changes) |
| `libpes17.so` pin (`tools/engine_pin.sh`) | `b67a636a1d775f007e73c9ef60b93eb474b5c361ebc48b9913dfceb69bb37204` | **Unchanged** |
| `pes-2017-fix.apk` SHA-256 | `6f09524b50c9ffd8a43386f9207098b96b0e55d2e7163044a21beb2ba8fd52e2` | **Unchanged (immutable rollback)** |
| Host unit tests | 4 suites passing | 5 suites passing (+35 new checks) |
| Real-device FPS / temp delta | Not measured | Not measured (no device attached) |

---

## 9. Remaining Unknowns and Limitations

1. **No real-device Stage 0 logs yet:** Cannot yet confirm actual Snapdragon 8 Elite battery vs SoC vs GPU thermal zone readings, p95/p99 frame times, or exact Mali/Xclipse/PowerVR descriptor limits.
2. **Native C++ build not compiled with NDK:** `presenter.cpp` was reviewed carefully and `stage0_diagnostics.h` compiled cleanly with `g++ -Wall -Wextra`, but `presenter.cpp` itself requires NDK r28c + Vulkan headers + `ppc/`/`default.xex` for full linkage into `libpes17.so`.
3. **Kotlin build not compiled with Gradle:** Only source-level inspection performed in this step.
4. **Root cause of earlier v71 `pacing: 0 swaps` regression:** Still unproven until a real-device run logs `stage0.swap: ...`.

---

## 10. Recommendation on Stage 1

**Do NOT proceed to Stage 1 implementation yet without first collecting a real-device Stage 0 baseline log** (or confirming you want to prepare the pure host-only `descriptor_limits.h` helper + unit test without changing `pipeline.cpp`).

- Stage 0 is ready to be compiled in your full NDK/Gradle CI environment and run on your Snapdragon 8 Elite phone (plus any Mali/Xclipse/PowerVR device) to capture real descriptor limits, thermal zones, and p95/p99 frame times.
- **Boundary respected:** Stopping here at Stage 0. Awaiting your explicit approval before touching anything from Stages 1–6.
