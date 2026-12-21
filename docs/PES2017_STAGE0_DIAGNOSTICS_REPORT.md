# PES 2017 — Stage 0 / Stage 0.1 Read-Only Diagnostics Report

**Status:** Stage 0.1 diagnostics corrections complete on branch `tfix31` (baseline `b9a396ba2297959d2089f48e42f4249a85697d96`; recovery checkpoint `d92e832af4985637c5aca5440ba91a5e8f74656a`). **STOPPED at Stage 0.1 boundary.** No Stage 1 work, no GPU optimization, and no rendering/gameplay behavior changes were made. No physical Android device is attached in this environment; no device validation or Android APK rebuild is claimed.

---

## 1. Exact Files Changed in Stage 0.1 and Why

| File | Stage 0.1 Change | Purpose |
|---|---|---|
| `runtime/gpu/vulkan/stage0_diagnostics.h` *(modified)* | Clarified diagnostics helper | Updated `SwapDiagnosticReason()` to distinguish only evidence-supported states (including inconsistent/ambiguous snapshots) without inventing a root cause; renamed `FrameStats::fps` to `FrameStats::presentPathRateHz` and updated comments to describe present-path completion intervals (not physical display FPS); added `DriverPropsQueryPath`, `DriverPropsQueryPathName()`, and `SelectDriverPropsQuery()` for legal Vulkan driver-properties query gating. |
| `runtime/gpu/vulkan/presenter.cpp` *(modified)* | Minimal read-only counter/query corrections | Renamed `stage0SubmitAttempts` → `stage0PresentAttempts` (incremented before `vkQueuePresentKHR`) and `stage0LastPresentNs` → `stage0LastPresentPathNs`. Added separate read-only `stage0SuccessfulPresents` (`VK_SUCCESS` or `VK_SUBOPTIMAL_KHR` from `vkQueuePresentKHR`), `stage0HasPresentResult`, `stage0QueueSubmitAttempts` / `stage0HasQueueSubmitResult` / `stage0LastQueueSubmitResult` (incremented/recorded strictly at the presenter's primary `vkQueueSubmit` call), and `stage0InstanceApiVersion` / `stage0HasGetProps2Ext` (recorded read-only in `CreateInstance()`). Gated `VkPhysicalDeviceDriverProperties` through `SelectDriverPropsQuery()` with safe fallback to `"unavailable"`. Updated `stage0.frames:` → `stage0.present_path:` (`derivedRate`) and expanded `stage0.swap:`. |
| `android/app/src/main/java/com/pes2017/recomp/GameActivity.kt` *(modified)* | Accurate `Trail.note` labels | Updated the 10-second `stage0:` line from `fps=/ft=/presented=/res=` to `presentPathRate=/presentPathEst=/presentPathCount=/win=` with comment clarifying values come from smoothed `nativeStats()` (`vk::PresentedFrames()`, not confirmed physical display FPS) and `android::WindowSize()`. |
| `tests/stage0_diagnostics_test.cpp` *(modified)* | Expanded host unit test | Updated swap-classification tests (including ambiguous/inconsistent states), added `SelectDriverPropsQuery()` legality tests, and updated ring-buffer tests to use `presentPathRateHz` and present-path terminology. Now **50 checks, 0 failures** (previously 35). |
| `docs/PES2017_STAGE0_DIAGNOSTICS_REPORT.md` *(modified)* | Updated report | Documents Stage 0.1 corrections, verified reference APK metadata, current test results, prerequisites, and remaining unknowns. |
| `docs/NEXT_AGENT_HANDOFF_STAGE0.md` *(new)* | Fresh-agent handoff | Self-contained handoff document for the next session. |

---

## 2. Confirmation: Rendering and Gameplay Behavior Unchanged

Confirmed by diff inspection against `b9a396ba2297959d2089f48e42f4249a85697d96`:
- **Vulkan instance API version & extension selection (`presenter.cpp::CreateInstance`):** unchanged (only records `app.apiVersion` and whether `VK_KHR_get_physical_device_properties2` was already pushed).
- **Physical device selection & device creation (`PickDevice`, `CreateDevice`, `pipeline.cpp`):** untouched.
- **Descriptor layouts / allocation / limits (`bindings.h`, `pipeline.cpp`):** untouched.
- **BC decoding / ASTC fallback / Mali compatibility (`mali_compat.*`, `texture_cache.cpp`):** untouched.
- **Shaders, pipelines, render passes, synchronization, queue submission behavior:** untouched (`stage0QueueSubmitAttempts` / `stage0PresentAttempts` / `stage0SuccessfulPresents` are write-only relaxed atomics read solely by `PresenterReport()`).
- **Swapchain policy, present mode (`FIFO`), frame pacing, `g.presented` behavior:** untouched.
- **CPU affinity, scheduling, ADPF hints (`perf.cpp`), FPS limits, dynamic resolution (`dynamic_scale.h`), thermal policy, sustained performance mode:** untouched.
- **Adreno (`0x5143`) defaults & engine pin (`tools/engine_pin.sh`):** untouched.
- **`tfix30`, recovery checkpoint `d92e832`, and original game assets:** untouched.

---

## 3. Stage 0.1 Corrections Explained

### A. Present-Attempt Counter vs. Queue Submissions & Successful Presentations
- Previously, `stage0SubmitAttempts` incremented immediately before `vkQueuePresentKHR()` and was misleadingly named as if it measured GPU queue submissions.
- **Corrected in Stage 0.1:**
  - `stage0PresentAttempts` — incremented immediately before `vkQueuePresentKHR()`. Never interpreted as a queue submission or a successful presentation.
  - `stage0SuccessfulPresents` — incremented **only** when `vkQueuePresentKHR()` returns `VK_SUCCESS` or `VK_SUBOPTIMAL_KHR` (Vulkan's presentation-accepted results).
  - `g.presented` (`presentPathCompletions` in `stage0.swap:`) — existing counter left unchanged; note that it increments unconditionally after `vkQueuePresentKHR()` returns regardless of `VkResult`, so it must **not** be treated as proof of a successful presentation on its own.
  - `stage0QueueSubmitAttempts` / `lastQueueSubmitResult` — incremented and recorded strictly around the presenter's primary `vkQueueSubmit()` call inside `SubmitAndPresent()`. Does not include renderer-thread submissions or the error-recovery empty submit.
  - `lastQueueSubmitResult` and `lastPresentResult` now print `"unavailable"` when no corresponding call has occurred yet (previously initialized to `int(VK_SUCCESS)` = `0`, which falsely looked like `VK_SUCCESS` before the first call).

### B. Zero-Swap Classification (`vk::stage0::SwapDiagnosticReason`)
Distinguishes strictly what the observed counters support, without inventing root causes:
- `presenter-not-running` — `!running` (presenter thread stopped or failed bring-up).
- `no-swapchain-never-created` — `running && !hasSwapchain && swapchainsMade == 0`.
- `no-swapchain` — `running && !hasSwapchain && swapchainsMade > 0`.
- `no-present-attempts` — `running && hasSwapchain && swapchainsMade > 0 && presentAttempts == 0 && successfulPresents == 0 && emptyPresents == 0`.
- `present-attempts-but-0-succeeded` — `presentAttempts > 0 && successfulPresents == 0`.
- `presentations-succeeded` — `successfulPresents > 0` (and `successfulPresents <= presentAttempts`).
- `unknown-insufficient-evidence` — inconsistent/ambiguous counter combinations (`hasSwapchain && swapchainsMade == 0`, `successfulPresents > presentAttempts`, or `emptyPresents > 0` with zero `presentAttempts` and zero `successfulPresents`).

### C. Present-Path Timing Terminology
- `stage0Frames` measures intervals between consecutive completions of `SubmitAndPresent()` (CPU present-path completions), **not** confirmed physical display scan-out / display FPS.
- `vk::PresenterReport()` now emits:
  `stage0.present_path: samples <N>, derivedRate <R>/s, avg <A> ms, p95 <P95> ms, p99 <P99> ms`
  (present-path intervals, present-path average, present-path p95/p99, present-path-derived rate `1000.0 / avgMs`).
- `GameActivity.kt`'s 10-second `Trail.note` line now emits:
  `stage0: presentPathRate=<R>/s presentPathEst=<E>ms presentPathCount=<C> win=<W>x<H> scale=<S> batt=... soc=... gpu=... thermal=...`
  reflecting that `nativeStats()` (`runtime/android/jni.cpp:812`) returns a smoothed rate derived from `vk::PresentedFrames()` (`0.6 * prev + 0.4 * measured`), `1000.0 / smoothedRate`, and `android::WindowSize()` (not confirmed physical display FPS and not internal render resolution).

### D. Vulkan Driver-Properties Query Legality
- Previously, `presenter.cpp` called `vkGetPhysicalDeviceProperties2` with `VkPhysicalDeviceDriverProperties` unconditionally whenever the pointer was non-null, without verifying:
  - Physical-device API ≥ 1.2 or `VK_KHR_driver_properties` extension support,
  - Instance API ≥ 1.1 (core `vkGetPhysicalDeviceProperties2`) vs. instance API 1.0 + `VK_KHR_get_physical_device_properties2` enabled (`vkGetPhysicalDeviceProperties2KHR`),
  - Function pointer availability (and `#if defined(PES17_VULKAN_DYNAMIC)` guards to avoid `-Waddress` on static builds).
- **Corrected in Stage 0.1:**
  - `vk::stage0::SelectDriverPropsQuery()` enforces those spec requirements before chaining `VkPhysicalDeviceDriverProperties`.
  - When legal, logs `stage0.driver: id <id>, name '<name>', info '<info>' (via core-1.1+|khr-properties2-ext)`.
  - When not legally queryable, falls back safely and logs `stage0.driver: unavailable (instanceApi ..., deviceApi ..., hasDriverPropsExt ..., hasProps2Core ..., hasProps2Ext ...)`.
  - Instance API version was **not** raised and physical-device selection / device creation were **not** changed.
  - Note: per the Vulkan spec, querying `VkPhysicalDeviceDriverProperties` on a `VkPhysicalDevice` via `vkGetPhysicalDeviceProperties2` does not require enabling `VK_KHR_driver_properties` on a `VkDevice`; it requires physical-device support (API ≥ 1.2 or extension advertised) plus a legal `properties2` query path on the instance.

---

## 4. GPU, Thermal, and Format Fields Collected (Unchanged from Stage 0)

- **Native (`vk::PresenterReport()`):** device name/type/vendor/device IDs, API & packed driver version, `stage0.descriptor_limits` (8 descriptor limit fields), `stage0.driver` (now legally gated), `stage0.formats` (BC1–BC5 & ASTC 4×4 optimal tiling feature checks), features, surface present modes, device extensions, `stage0.present_path`, and `stage0.swap`.
- **Android (`GameActivity.stage0ThermalSnapshot()`, max once per 10 s):** `batt=` (`ACTION_BATTERY_CHANGED` `EXTRA_TEMPERATURE`), `soc=` (first valid `cpu`/`soc`/`ap`/`tsens`/`mtktscpu` zone in `[10.0, 125.0] °C`), `gpu=` (first valid `gpu`/`kgsl`/`gpuss` zone in `[10.0, 125.0] °C`), `thermal=` (`PowerManager.currentThermalStatus`), labeling missing/invalid values explicitly as `unavailable` or `invalid`.

---

## 5. Host Test Results (Current Session)

Command run in `/home/antigravity/typhon-op/pes2017-recomp`:
`g++ -std=c++20 -Wall -Wextra -I runtime tests/<test>.cpp -o <scratch>/<test> && <scratch>/<test>`

| Test | Result | Warnings |
|---|---|---|
| `tests/stage0_diagnostics_test.cpp` | **50 checks, 0 failures** | None |
| `tests/mali_compat_test.cpp` | **mali compatibility: all checks passed** | None |
| `tests/dynamic_scale_test.cpp` | **202 checks, 0 failures** | None |
| `tests/frame_pacing_test.cpp` | **276 checks, 0 failed** | None |
| `tests/stick_arrows_test.cpp` | **15 checks, 0 failed** | None |

---

## 6. Android Build Prerequisites & Verification Status

Checked in this environment on 2026-12-21:

| Prerequisite | Status | Notes |
|---|---|---|
| `cmake` | Present | `/usr/bin/cmake` |
| `ninja` | Present | `/usr/bin/ninja` |
| `g++` / `clang++` | Present | `/usr/bin/g++`, `/usr/bin/clang++` |
| `java` / `javac` / `gradle` | Present | `/usr/bin/java`, `/usr/bin/javac`, `/usr/share/gradle/bin/gradle` |
| Android SDK platforms & build-tools | Present | `android-34`, `android-35`, `android-36`; `build-tools/33.0.2`, `34.0.0`, `35.0.0` |
| `adb` | Present (no device) | `/opt/android-sdk/platform-tools/adb`; `adb devices` returned empty list |
| Android NDK r28c | **Missing** | `/opt/android-sdk/ndk` does not exist |
| System Vulkan headers (`vulkan/vulkan.h`) | **Missing** | `/usr/include/vulkan/vulkan.h` absent |
| Generated `ppc/` sources | **Missing** | Absent from repository root |
| `pes/default.xex` | **Missing** | Absent from repository root |

- **Android build status:** **Not built** (cannot compile `presenter.cpp` or `libpes17.so` without NDK r28c, Vulkan headers, `ppc/`, and `default.xex`).
- **Kotlin/Gradle build status:** **Not built** in this session (source-level inspection only).
- **Physical-device validation:** **Not performed** (no Android device attached).
- **Diagnostic APK produced:** **No.** Neither `tools/engine_pin.sh` nor `pes-2017-fix.apk` was modified.

---

## 7. Authoritative Reference APK Verification (Read-Only)

Both Dropbox reference APKs were accessible and downloaded to the session scratch directory (outside the repository), inspected read-only with `aapt2` and `unzip`, and hashed with `sha256sum`:

| Field | Our Latest PES 2017 Build (`pes-2017-fix.apk`) | Competitor Reference (`PES-2018-PORT-ANDROID-VM-GAMEDROID-1.0-06.12.1803.apk`) |
|---|---|---|
| Size | `58,723,454` bytes | `134,399,798` bytes |
| SHA-256 | `6f09524b50c9ffd8a43386f9207098b96b0e55d2e7163044a21beb2ba8fd52e2` *(matches prior record)* | `2825a342abc49ec3cdc280269c559b5ba9f0a38a44894175d441f8716556a088` |
| Package | `com.pes2017.recomp` | `com.pes2018.port` |
| `versionCode` / `versionName` | `63` / `V0.2.5-native` | `489243` / `1.0-06.12.1803` |
| `minSdk` / `targetSdk` / `compileSdk` | `26` / `35` / `35` | `28` / `35` / `37` |
| Launchable activity | `com.pes2017.recomp.MainActivity` | `com.pes2018.port.LauncherActivity` |
| ABIs | `arm64-v8a` | `arm64-v8a` |
| Native libs (`lib/arm64-v8a/`) | `libarchive-jni.so`, `libc++_shared.so`, `libfile_redirect_hook.so`, `libgsl_alloc_hook.so`, `libhook_impl.so`, `libmain_hook.so`, `libpes17.so` (139,510,424 B; SHA-256 `b67a636a1d775f007e73c9ef60b93eb474b5c361ebc48b9913dfceb69bb37204`, matches `tools/engine_pin.sh`) | `libarchive-jni.so`, `libfile_redirect_hook.so`, `libgsl_alloc_hook.so`, `libhook_impl.so`, `libmain100.so` (118,544,552 B), `libmain105.so` (120,577,816 B), `libmain_hook.so` |
| Required Vulkan feature | `android.hardware.vulkan.version` `0x00400000` (Vulkan 1.0, `required=true`) | `android.hardware.vulkan.version` `0x00403000` (Vulkan 1.3, `required=true`) |
| Optional features (`required=false`) | `touchscreen`, `gamepad` | `touchscreen`, `gamepad`, `bluetooth`, `usb.host` |

---

## 8. Remaining Unknowns and Limitations

1. **No real-device Stage 0.1 logs yet:** Actual Snapdragon 8 Elite, Mali, Xclipse, or PowerVR `stage0.*` reports, thermal-zone readings, and `stage0.present_path` intervals have not been collected.
2. **`presenter.cpp` not compiled with NDK r28c:** Carefully reviewed for Vulkan legality, types, and `-Waddress` safety, but requires NDK r28c + Vulkan headers + `ppc/` + `default.xex` to compile and link into `libpes17.so`.
3. **`GameActivity.kt` not compiled with Gradle** in this session.
4. **Root cause of earlier zero-swap regression** remains unknown until real-device logs report `stage0.swap: ...`.
5. **PES 2018 competitor internals/performance** cannot be determined from manifest metadata alone; no runtime benchmarking was performed.

---

## 9. Next Step Gate (No Stage 1 Yet)

**Stage 1 and GPU optimization remain prohibited until real diagnostic APK/device logs have been collected and inspected.** See [NEXT_AGENT_HANDOFF_STAGE0.md](NEXT_AGENT_HANDOFF_STAGE0.md) for full fresh-agent recovery and log-collection instructions.
