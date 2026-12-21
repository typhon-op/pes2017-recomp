# PES 2017 — Next-Agent Handoff (Stage 0.1 Checkpoint)

This document is a self-contained handoff for a fresh agent starting with zero prior conversation history.

> **HARD STOP RULE:** **Do NOT start Stage 1 or any GPU optimization until diagnostic APK / real-device logs containing Stage 0.1 output have been collected and reviewed.**

---

## 1. Repository & Branch Identity

- **Repository URL:** `https://github.com/typhon-op/pes2017-recomp`
- **Working branch:** `tfix31`
- **Stage 0.1 commit SHA:** *The commit on `tfix31` with message `fix: clarify stage0 Vulkan diagnostics and handoff` (this document is part of that commit; verify via `git rev-parse HEAD` / `git log -n 1 tfix31`).*
- **Previous confirmed baseline SHA (Stage 0):** `b9a396ba2297959d2089f48e42f4249a85697d96`
- **Earlier pre-Stage-0 commit:** `97a036aeee3b5d286afc16c3a3bcfde53f944a7f`
- **Recovery checkpoint:** `d92e832` (`d92e832af4985637c5aca5440ba91a5e8f74656a`) — **must be preserved**
- **Forbidden old baseline:** `tfix30` (`12d5bd604f9fec2ba5bd562a3e3844b024f40702`) — **do NOT switch to or touch it**

---

## 2. Project Objective

Native Android port of PES 2017 Xbox 360 code (`com.pes2017.recomp`). Long-term goal: reliable performance and compatibility across GPU families (Adreno, Mali, Xclipse, PowerVR) while preserving existing working Snapdragon 8 Elite behavior.

Current phase: **Stage 0.1 diagnostics-only checkpoint.** Zero rendering, pipeline, descriptor, texture, swapchain, present-mode, synchronization, frame-pacing, CPU-affinity, FPS-limit, dynamic-scale, thermal-policy, ADPF, Adreno, or Mali behavior changes have been authorized or made.

---

## 3. Stage 0 Implementation Overview (`b9a396b`)

Stage 0 added bounded, read-only diagnostics:
- `runtime/gpu/vulkan/stage0_diagnostics.h`: zero-dependency helper for battery/thermal-zone classification, thermal-status naming, swap diagnostic classification, and a fixed-capacity 256-sample ring buffer (`O(1)` push, sort only on `Snapshot()`).
- `runtime/gpu/vulkan/presenter.cpp`: expanded `vk::PresenterReport()` with descriptor limits (`stage0.descriptor_limits`), driver properties (`stage0.driver`), BC1–BC5 / ASTC 4×4 optimal-tiling format flags (`stage0.formats`), timing stats, and swap diagnostics.
- `android/app/src/main/java/com/pes2017/recomp/GameActivity.kt`: bounded 10-second `Trail.note("stage0: ...")` snapshot separating battery temp, SoC/CPU thermal zones, GPU thermal zones, and Android `PowerManager.currentThermalStatus`.
- `tests/stage0_diagnostics_test.cpp`: standalone host unit test (originally 35 checks).

---

## 4. Stage 0.1 Corrections (This Checkpoint)

1. **Present-attempt counter & queue submits (`presenter.cpp`):**
   - Renamed `stage0SubmitAttempts` → `stage0PresentAttempts` (incremented immediately before `vkQueuePresentKHR()`).
   - Added separate `stage0SuccessfulPresents` (incremented **only** when `vkQueuePresentKHR()` returns `VK_SUCCESS` or `VK_SUBOPTIMAL_KHR`).
   - Added separate `stage0QueueSubmitAttempts` / `stage0HasQueueSubmitResult` / `stage0LastQueueSubmitResult` strictly around the presenter's primary `vkQueueSubmit()` call inside `SubmitAndPresent()`.
   - Added `stage0HasPresentResult` so `lastPresentResult` and `lastQueueSubmitResult` log `"unavailable"` instead of misleadingly printing `0` (`VK_SUCCESS`) before any call occurs.
   - Left existing `g.presented` unchanged and explicitly documented/labeled it as `presentPathCompletions` (it increments regardless of `VkResult`).
2. **Zero-swap classification (`stage0_diagnostics.h`):**
   - Updated `SwapDiagnosticReason(running, hasSwapchain, swapchainsMade, successfulPresents, presentAttempts, emptyPresents)` to return only evidence-supported states:
     - `presenter-not-running`
     - `no-swapchain-never-created`
     - `no-swapchain`
     - `no-present-attempts`
     - `present-attempts-but-0-succeeded`
     - `presentations-succeeded`
     - `unknown-insufficient-evidence` (for inconsistent/ambiguous snapshots: `hasSwapchain && swapchainsMade == 0`, `successfulPresents > presentAttempts`, or `emptyPresents > 0` with `presentAttempts == 0 && successfulPresents == 0`).
3. **Present-path timing terminology (`stage0_diagnostics.h`, `presenter.cpp`, `GameActivity.kt`, `tests/stage0_diagnostics_test.cpp`):**
   - Renamed `FrameStats::fps` → `FrameStats::presentPathRateHz` and `stage0LastPresentNs` → `stage0LastPresentPathNs`.
   - `vk::PresenterReport()` emits `stage0.present_path: samples ..., derivedRate .../s, avg ... ms, p95 ... ms, p99 ... ms`.
   - `GameActivity.kt` emits `stage0: presentPathRate=.../s presentPathEst=...ms presentPathCount=... win=...x... scale=... batt=... soc=... gpu=... thermal=...`.
4. **Vulkan driver-properties query legality (`stage0_diagnostics.h`, `presenter.cpp`):**
   - Added `DriverPropsQueryPath`, `DriverPropsQueryPathName()`, and `SelectDriverPropsQuery()`.
   - Recorded `stage0InstanceApiVersion` and `stage0HasGetProps2Ext` (read-only) in `CreateInstance()` without changing `app.apiVersion` or extensions.
   - Gated `VkPhysicalDeviceDriverProperties` on physical-device API ≥ 1.2 or `VK_KHR_driver_properties` advertised, AND legal instance `properties2` entry point (`vkGetPhysicalDeviceProperties2` for instance ≥ 1.1; `vkGetPhysicalDeviceProperties2KHR` via `vkGetInstanceProcAddr` for instance 1.0 with `VK_KHR_get_physical_device_properties2` enabled).
   - Guarded dynamic pointer checks with `#if defined(PES17_VULKAN_DYNAMIC)` to prevent `-Waddress` on static builds.
   - Falls back safely to `stage0.driver: unavailable (...)` when not legally queryable.

---

## 5. Files Changed in Stage 0.1

- `runtime/gpu/vulkan/stage0_diagnostics.h`
- `runtime/gpu/vulkan/presenter.cpp`
- `android/app/src/main/java/com/pes2017/recomp/GameActivity.kt`
- `tests/stage0_diagnostics_test.cpp`
- `docs/PES2017_STAGE0_DIAGNOSTICS_REPORT.md`
- `docs/NEXT_AGENT_HANDOFF_STAGE0.md` *(new)*

---

## 6. Exact Host Test Commands & Results

```bash
SCRATCH=/tmp/pes17_stage0_tests  # or conversation scratch dir
mkdir -p "$SCRATCH"
for t in stage0_diagnostics_test mali_compat_test dynamic_scale_test frame_pacing_test stick_arrows_test; do
    g++ -std=c++20 -Wall -Wextra -I runtime "tests/${t}.cpp" -o "$SCRATCH/$t" && "$SCRATCH/$t"
done
```

Verified results on 2026-12-21 (zero warnings):
- `stage0_diagnostics_test`: **50 checks, 0 failures**
- `mali_compat_test`: **mali compatibility: all checks passed**
- `dynamic_scale_test`: **202 checks, 0 failures**
- `frame_pacing_test`: **276 checks, 0 failed**
- `stick_arrows_test`: **15 checks, 0 failed**

---

## 7. Android Build Prerequisites & Physical-Device Status

Checked 2026-12-21:
- **Present:** `cmake`, `ninja`, `g++`, `clang++`, `java`, `javac`, `gradle`, `adb`, Android SDK `android-34`/`35`/`36`, `build-tools/33.0.2`/`34.0.0`/`35.0.0`.
- **Missing:**
  - Android NDK r28c (`/opt/android-sdk/ndk` absent).
  - System Vulkan headers (`/usr/include/vulkan/vulkan.h` absent).
  - Generated `ppc/` guest sources (gitignored, absent).
  - Owner's `pes/default.xex` (absent).
  - Physical Android device (`adb devices` empty).
- **Build status:** Full Android/NDK/Gradle build was **NOT** performed.
- **Physical-device validation:** **NOT** performed.

---

## 8. Authoritative Reference APKs (Read-Only)

Use **only** these two Dropbox references. Do **not** introduce unrelated Gofile links or older builds.

### A. Latest PES 2017 Project Build — `pes-2017-fix.apk`
- **Dropbox:** `https://www.dropbox.com/scl/fi/rb6r17pzv5ei7sfd8wo3a/pes-2017-fix.apk?rlkey=iv00m1isd777h49fq2jm5njzw&st=e7xms1u8&dl=0`
- **Verified on 2026-12-21 (read-only download to scratch, outside repo):**
  - Size: `58,723,454` bytes
  - SHA-256: `6f09524b50c9ffd8a43386f9207098b96b0e55d2e7163044a21beb2ba8fd52e2` *(matches previously recorded hash)*
  - Package: `com.pes2017.recomp`
  - Version: `versionCode=63`, `versionName=V0.2.5-native`
  - SDK: `minSdkVersion=26`, `targetSdkVersion=35`, `compileSdkVersion=35`
  - ABIs: `arm64-v8a`
  - Native libraries: `libarchive-jni.so`, `libc++_shared.so`, `libfile_redirect_hook.so`, `libgsl_alloc_hook.so`, `libhook_impl.so`, `libmain_hook.so`, `libpes17.so` (139,510,424 B; SHA-256 `b67a636a1d775f007e73c9ef60b93eb474b5c361ebc48b9913dfceb69bb37204`, matches `tools/engine_pin.sh`)
  - Required graphics feature: `android.hardware.vulkan.version` = `0x00400000` (Vulkan 1.0, `required=true`)

### B. PES 2018 Competitor Comparison — `PES-2018-PORT-ANDROID-VM-GAMEDROID-1.0-06.12.1803.apk`
- **Dropbox:** `https://www.dropbox.com/scl/fi/9ckegkfgz2sbhq8m3mvf0/PES-2018-PORT-ANDROID-VM-GAMEDROID-1.0-06.12.1803.apk?rlkey=pkaw31zc75l7nk6yzz3cr09nj&st=ztb4muy9&dl=0`
- **Verified on 2026-12-21 (read-only download to scratch, outside repo):**
  - Size: `134,399,798` bytes
  - SHA-256: `2825a342abc49ec3cdc280269c559b5ba9f0a38a44894175d441f8716556a088`
  - Package: `com.pes2018.port`
  - Version: `versionCode=489243`, `versionName=1.0-06.12.1803`
  - SDK: `minSdkVersion=28`, `targetSdkVersion=35`, `compileSdkVersion=37`
  - ABIs: `arm64-v8a`
  - Native libraries: `libarchive-jni.so` (2,406,200 B), `libfile_redirect_hook.so` (3,720 B), `libgsl_alloc_hook.so` (4,032 B), `libhook_impl.so` (277,648 B), `libmain100.so` (118,544,552 B), `libmain105.so` (120,577,816 B), `libmain_hook.so` (3,936 B)
  - Required graphics feature: `android.hardware.vulkan.version` = `0x00403000` (Vulkan 1.3, `required=true`)
  - Optional features: `touchscreen`, `gamepad`, `bluetooth`, `usb.host` (`required=false`)

---

## 9. Protected Items & Rules

Never modify, delete, overwrite, re-sign, or rewrite:
- `tools/engine_pin.sh` (pinned `ENGINE_SO_SHA256 = b67a636a1d775f007e73c9ef60b93eb474b5c361ebc48b9913dfceb69bb37204`)
- `pes-2017-fix.apk` (immutable rollback build; `6f09524b50c9ffd8a43386f9207098b96b0e55d2e7163044a21beb2ba8fd52e2`)
- `PES-2018-PORT-ANDROID-VM-GAMEDROID-1.0-06.12.1803.apk` (reference only)
- Recovery checkpoint `d92e832`
- Branch `tfix30`
- Original game assets (`default.xex`, `ppc/`, data files)

Never reset, rebase, cherry-pick, revert, rewrite history, or force-push on `tfix31`.

---

## 10. How to Collect Diagnostic Logs (Once Built on NDK r28c Machine)

1. Build `libpes17.so` + diagnostic APK from `tfix31` in an environment with **NDK r28c**, generated **`ppc/`**, **`pes/default.xex`**, and Gradle/Android SDK. (Do **not** overwrite `pes-2017-fix.apk` or `tools/engine_pin.sh`.)
2. Install the diagnostic APK on the target device(s) (Snapdragon 8 Elite baseline first; Mali/Xclipse/PowerVR if available).
3. Run a reproducible match / menu session (e.g., 5–10 minutes) while capturing:
   - Logcat filtered for `PES17` / `Trail` / `stage0` / `vulkan` / `pacing` / `report`.
   - The app's `Trail` log file and the output of `vk::PresenterReport()`.
   - Record device model, SoC/GPU, Android version, driver version, graphics preset, render scale, FPS limit, pacing mode, and ambient conditions.

Example ADB capture:
```bash
adb logcat -c
adb logcat -v time | grep -iE "stage0|vulkan|presenter|pacing|report|mali|thermal" > stage0_device.log
```

---

## 11. Correct Interpretation Rules

### Present Attempts vs. Queue Submits vs. Successful Presentations
- `queueSubmitAttempts` / `lastQueueSubmitResult`: presenter's primary `vkQueueSubmit()` call only (does not include renderer submissions or the error-recovery empty submit).
- `presentAttempts`: number of times `vkQueuePresentKHR()` was called. **Not** a queue submission and **not** a successful presentation.
- `successfulPresents`: number of `vkQueuePresentKHR()` calls returning `VK_SUCCESS` or `VK_SUBOPTIMAL_KHR`.
- `presentPathCompletions` (`g.presented`): legacy counter incremented after `vkQueuePresentKHR()` returns **regardless of `VkResult`**. Never equate it alone with successful display presentation.
- `lastQueueSubmitResult` / `lastPresentResult`: `"unavailable"` means no call has occurred yet.
- `reason`: trust only what the counters prove; `"unknown-insufficient-evidence"` means do not guess a cause.

### Present-Path Timing Limitations
- `stage0.present_path` (`avg`, `p95`, `p99`, `derivedRate`) measures intervals between consecutive CPU completions of `SubmitAndPresent()`. It does **not** measure actual display scan-out / VSync delivery, compositor drops, or confirmed physical display FPS.
- `GameActivity.kt`'s `stage0:` line logs smoothed `nativeStats()` values (`0.6 * prev + 0.4 * measured` from `vk::PresentedFrames()`), `1000.0 / smoothedRate`, and `android::WindowSize()` (not internal render resolution; check `scale=` for applied render scale).

---

## 12. Remaining Unknowns

1. No real-device Stage 0.1 logs yet (thermal zones, descriptor limits, BC/ASTC flags, `stage0.driver`, `stage0.present_path`, `stage0.swap`).
2. `presenter.cpp` has not been compiled with NDK r28c + Vulkan headers yet.
3. `GameActivity.kt` has not been compiled with Gradle yet.
4. Earlier zero-swap regression root cause remains unproven until real-device `stage0.swap` output is captured.
5. Runtime performance/implementation differences between our PES 2017 build and the PES 2018 competitor APK are unmeasured (manifest metadata only).

---

## 13. Exact Next Steps for the Next Agent

1. Recover repo on `tfix31`, check `git status`, `git rev-parse HEAD`, and read this file + `docs/PES2017_STAGE0_DIAGNOSTICS_REPORT.md`.
2. **First obtain and inspect real diagnostic APK / device logs** containing `stage0.descriptor_limits`, `stage0.driver`, `stage0.formats`, `stage0.present_path`, `stage0.swap`, and `GameActivity` `stage0:` thermal lines.
3. If an NDK r28c build environment with `ppc/` and `default.xex` is available, compile `tfix31` first and fix only any compile errors in the Stage 0.1 diagnostics code (preserving zero behavior changes).
4. **Do NOT propose or start Stage 1 implementation or GPU optimization until diagnostic APK / device logs have been reviewed and confirmed with the user.**
