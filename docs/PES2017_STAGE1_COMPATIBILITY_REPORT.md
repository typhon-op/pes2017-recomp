# PES 2017 — Stage 1 Multi-GPU Compatibility Report

**Status:** Stage 1 multi-GPU compatibility foundation complete on branch `tfix31` (starting from Stage 0.1 commit `a2acd0a4ea3046a127bcb6a0ed327c19e2d98ffe`). **No intermediate APK was delivered** (per absolute APK delivery policy). Real-device testing and full NDK r28c Android rebuild have **not** been performed in this environment.

---

## 1. Reference Assets Verified (Read-Only, Unmodified)

| Asset | Identity | Notes |
|---|---|---|
| Supplied `default.xex` | Magic `XEX2`, SHA-256 `b914ec9a1abb3a9b42a64255b6aa8ff27312da126f7c18f8c880106b832779e6` (~30.9 MB) | Downloaded read-only to scratch directory outside repo; preserved unmodified. |
| Reference APK `pes-2017-fix.apk` | `com.pes2017.recomp`, `versionCode=63`, `versionName=V0.2.5-native`, SHA-256 `6f09524b50c9ffd8a43386f9207098b96b0e55d2e7163044a21beb2ba8fd52e2` | Immutable rollback reference; untouched. |
| Extracted reference `libpes17.so` | `arm64-v8a`, `139,510,424` bytes, SHA-256 `b67a636a1d775f007e73c9ef60b93eb474b5c361ebc48b9913dfceb69bb37204` | Exact match to `ENGINE_SO_SHA256` in `tools/engine_pin.sh`. Untouched. |

---

## 2. Stage 1 Audit Findings & Implemented Improvements

### A. Descriptor-Limit Safety & Fixed-Layout Validation (`descriptor_limits.h`)
- **Gap found:** `pipeline.cpp::CreateSetLayouts()` unconditionally declared `kTextureSlots = 32` combined-image-sampler bindings in Set 1, and `texture_cache.cpp` unconditionally allocated pools and wrote 32 bindings via `vkUpdateDescriptorSets()`. Vulkan guarantees only `16` per-stage samplers/sampled images.
- **Fix implemented:**
  - Added pure header `runtime/gpu/vulkan/descriptor_limits.h` with `ComputeTextureSlots()`, `CheckFixedLayoutLimits()`, and `MaskExceedsActiveSlots()`.
  - Clamps Set 1 binding count to the minimum of `32`, `maxPerStageDescriptorSamplers`, `maxPerStageDescriptorSampledImages`, `maxDescriptorSetSamplers`, `maxDescriptorSetSampledImages`, and `maxPerStageResources - 6` (reserving Set 0's 5 dynamic UBOs + Set 2's 1 dynamic SSBO).
  - Returns `32` (`clamped = false`) whenever all queried limits allow ≥ 32 — preserving Snapdragon 8 Elite / high-end GPUs identically.
  - Supports `PES17_FORCE_32_SLOTS=1` escape hatch.
  - Propagated `vk::pipeline::ActiveTextureSlots()` to `pipeline.cpp::CreateSetLayouts()`, `texture_cache.cpp::AddDescriptorPool()`, and `texture_cache.cpp::DescriptorSet()` (never writing `dstBinding >= layoutBindingCount`).
  - Added bounded warning in `renderer_draw.cpp` if a translated shader's `textureMask` references a slot beyond the clamped Set 1 count.
  - Validated non-texture fixed layout requirements (`maxBoundDescriptorSets >= 3`, `maxDescriptorSetUniformBuffersDynamic >= 5`, `maxDescriptorSetStorageBuffersDynamic >= 1`, `maxPushConstantsSize >= 52`).

### B. Capability-First Multi-GPU Profile Classifier (`gpu_caps.h`)
- **Gap found:** `mali_compat.h` recognized only ARM Mali (`0x13B5`), Adreno (`0x5143`) defaults were scattered inline across `pipeline.cpp`, and Samsung Xclipse (`0x144D`) and Imagination PowerVR (`0x1010`) had no explicit capability profile.
- **Fix implemented:**
  - Added pure header `runtime/gpu/vulkan/gpu_caps.h` (`IdentifyVendor`, `CanQueryPhysicalDevice2`, `BuildProfile`, `FormatProfileSummary`).
  - Identifies by PCI/Vulkan `vendorID` first; uses device-name fallback only when `vendorID == 0`.
  - **Qualcomm Adreno (`0x5143`):** preserves **exact** existing defaults (software BC decode unless `PES17_FORCE_BC_HW=1` or `PES17_ADRENO_BC!=all`, static depth/stencil state unless `PES17_DYNAMIC_DEPTH_STATE=1`, GPL off when `staticStates`, `mali_compat=auto` inactive).
  - **ARM Mali (`0x13B5`):** delegates BC1–BC3→ASTC 4×4 strictly to existing `vk::mali::Decide()` (audited, **not** duplicated).
  - **Samsung Xclipse (`0x144D`), PowerVR (`0x1010`), and Unknown:** capability-driven defaults only — no speculative vendor hacks invented.
  - Wired into `pipeline.cpp::CreateDevice()` and exposed via `vk::pipeline::GpuProfileSummary()` / `vk::PresenterReport()` (`stage1.gpu_profile:`, `stage1.texture_slots:`).

### C. Vulkan 1.0 / 1.1 `*2` & `VkPhysicalDeviceDriverProperties` Legality Fixes
- **Gaps found:**
  - `pipeline.cpp` called `vkGetPhysicalDeviceQueueFamilyProperties2`, `vkGetPhysicalDeviceFeatures2`, and `vkGetPhysicalDeviceProperties2` without checking instance API version / extension / pointer availability.
  - `pipeline.cpp::CachePath()` and `renderer_pipelines.cpp::ShaderCachePath()` chained `VkPhysicalDeviceDriverProperties` without verifying physical-device API ≥ 1.2 or `VK_KHR_driver_properties`.
- **Fixes implemented:**
  - Added `vk::pipeline::SetInstanceApiInfo()` (called from `presenter.cpp::CreateInstance()` and `pipeline.cpp::BringUpHeadless()`).
  - Added `CanUseCoreProps2()`, `CanUseCoreFeatures2()`, `CanUseCoreQueueProps2()` in `pipeline.cpp` (with `#if defined(PES17_VULKAN_DYNAMIC)` guards to avoid `-Waddress`).
  - Gated `VkPhysicalDeviceDriverProperties` in both `pipeline.cpp::CachePath()` and `renderer_pipelines.cpp::ShaderCachePath()` on `apiVersion >= 1.2 || DeviceHasExtension(VK_KHR_DRIVER_PROPERTIES_EXTENSION_NAME)` plus valid `properties2` availability.

### D. Existing BC1–BC3 → ASTC 4×4 Audit
- Audited `mali_compat.h`, `mali_compat.cpp`, and `texture_cache.cpp::BcAsAstc()`.
- Confirmed single-source-of-truth decision (`vk::mali::UseAstcFor()`), per-format PanVK support, ASTC 4×4 layout validation on cache load (`gpu::IsAstc4x4Layout`), and Adreno safety (`Auto` returns inactive on `0x5143`). No duplicate fallback introduced.

---

## 3. Files Changed

| File | Type | Summary |
|---|---|---|
| `runtime/gpu/vulkan/descriptor_limits.h` | New | Pure descriptor-limit clamping & fixed-layout checker |
| `runtime/gpu/vulkan/gpu_caps.h` | New | Pure capability-first GPU profile classifier (Adreno, Mali, Xclipse, PowerVR, Unknown) |
| `runtime/gpu/vulkan/pipeline.h` | Modified | Added `SetInstanceApiInfo`, `ActiveTextureSlots`, `ClampedTextureSlots`, `GpuProfileSummary` |
| `runtime/gpu/vulkan/pipeline.cpp` | Modified | Wired `gpu_caps.h`, descriptor clamping in `CreateSetLayouts()`, `*2`/driver-properties legality guards, profile logging |
| `runtime/gpu/vulkan/texture_cache.cpp` | Modified | Aligned `AddDescriptorPool()` and `DescriptorSet()` with `ActiveTextureSlots()` |
| `runtime/gpu/vulkan/renderer_draw.cpp` | Modified | Added bounded warning when shader `textureMask` exceeds clamped Set 1 slots |
| `runtime/gpu/vulkan/renderer_pipelines.cpp` | Modified | Gated `VkPhysicalDeviceDriverProperties` in `ShaderCachePath()` |
| `runtime/gpu/vulkan/presenter.cpp` | Modified | Forwarded instance API info to `vk::pipeline`; added `stage1.gpu_profile` and `stage1.texture_slots` report lines |
| `tests/descriptor_limits_test.cpp` | New | 28 host checks for descriptor clamping, edge cases, escape hatch, and fixed-layout checks |
| `tests/gpu_caps_test.cpp` | New | 41 host checks pinning Adreno defaults, Mali delegation, Xclipse/PowerVR capability profiles, and `*2` legality |
| `tests/CMakeLists.txt` | Modified | Registered `descriptor-limits-test` and `gpu-caps-test` |

---

## 4. Test Results (Verification Level Clearly Distinguished)

### Host-Tested (`g++ -std=c++20 -Wall -Wextra -I runtime`, zero warnings)
| Test | Result |
|---|---|
| `tests/stage0_diagnostics_test.cpp` | **50 checks, 0 failures** |
| `tests/mali_compat_test.cpp` | **mali compatibility: all checks passed** |
| `tests/descriptor_limits_test.cpp` *(new)* | **28 checks, 0 failures** |
| `tests/gpu_caps_test.cpp` *(new)* | **41 checks, 0 failures** |
| `tests/dynamic_scale_test.cpp` | **202 checks, 0 failures** |
| `tests/frame_pacing_test.cpp` | **276 checks, 0 failed** |
| `tests/stick_arrows_test.cpp` | **15 checks, 0 failed** |
| `tests/driver_policy_test.cpp` | **driver policy: all checks passed** |
| `tests/driver_cache_test.cpp` | **driver cache key: all checks passed** |
| `tests/astc_layout_test.cpp` | **astc layout: all checks passed** |

### Headless Compile-Checked (`!PES17_HAVE_VULKAN`, zero warnings)
- `runtime/gpu/vulkan/pipeline.cpp` — **PASS**
- `runtime/gpu/vulkan/presenter.cpp` — **PASS**

### Not Yet Executed
- **Full NDK r28c Android native build (`libpes17.so`):** Not run (NDK r28c, `/usr/include/vulkan/vulkan.h`, and generated `ppc/` not yet built/installed in this VM).
- **Android Gradle build:** Not run in this session.
- **Emulator / real-device tests:** Not performed (no device attached; intermediate APKs prohibited by user policy).

---

## 5. GPU Compatibility Status Matrix

| GPU Family | Vendor ID | Code Status | Verification Level |
|---|---|---|---|
| Qualcomm Adreno / Snapdragon | `0x5143` | Preserved working defaults (software BC, static depth/stencil, GPL off, 32 slots when ≥32) | Host-tested + prior user-reported working baseline APK |
| ARM Mali | `0x13B5` | Auto BC1–BC3→ASTC 4×4 (`mali_compat.h`) + safe descriptor clamp + `*2` legality guards | Host-tested only (**unverified on device**) |
| Samsung Xclipse | `0x144D` | Capability-driven profile + safe descriptor clamp + `*2` legality guards | Host-tested only (**unverified on device**) |
| Imagination PowerVR | `0x1010` | Capability-driven profile + safe descriptor clamp + `*2` legality guards | Host-tested only (**unverified on device**) |

---

## 6. Next Steps (Toward Final Optimized APK)

1. Proceed to **Stage 2 — Performance & Thermal Optimization** (focused, reversible, host-tested):
   - Add `APerformanceHint_updateTargetWorkDuration` to `runtime/android/perf.cpp` (behind null check and existing `PES17_PERF_HINT` flag).
   - Add opt-in closed-loop battery temperature scaling (`PES17_TEMP_LIMIT`, default **OFF** = `0`, hysteresis + dwell + recovery) reusing `dynamic_scale.h`.
   - Expose opt-in `setSustainedPerformanceMode` toggle in `Prefs.kt` / `GameActivity.kt` (default **unchanged** = `true`).
   - Audit shader/pipeline cache efficiency and memory pressure helpers without altering visual quality or Adreno defaults.
2. Set up **NDK r28c + XenonRecomp (`ppc/` from supplied `default.xex`) + Vulkan headers** in the build environment to compile `libpes17.so` (passing `find_mte_instructions.py`, `find_lse_instructions.py`, and `verify_android_libs.sh` gates) and run an **internal** Android APK build/validation pass.
3. Deliver **ONLY ONE final optimized APK** after all development, internal build checks, and validation are complete.
