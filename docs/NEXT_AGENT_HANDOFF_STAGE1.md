# PES 2017 — Next-Agent Handoff (Stage 1 Multi-GPU Compatibility Checkpoint)

Self-contained handover for a fresh agent starting with zero prior conversation history.

> **ABSOLUTE APK DELIVERY POLICY:** The user does **NOT** want intermediate, diagnostic, beta, or milestone APKs. Do **NOT** deliver or link any APK until the **single final optimized APK** is complete, verified, and ready. Internal builds for automated verification are permitted; keep them internal.

---

## 1. Repository & Branch Identity

- **Repository:** `https://github.com/typhon-op/pes2017-recomp`
- **Branch:** `tfix31` (`origin/tfix31`)
- **Stage 1 commit SHA:** The latest commit on `tfix31` with message `feat: add Stage 1 multi-GPU caps and descriptor clamping` (verify with `git rev-parse HEAD` / `git ls-remote --heads origin tfix31`).
- **Previous baseline (Stage 0.1):** `a2acd0a4ea3046a127bcb6a0ed327c19e2d98ffe`
- **Stage 0 baseline:** `b9a396ba2297959d2089f48e42f4249a85697d96`
- **Recovery checkpoint:** `d92e832af4985637c5aca5440ba91a5e8f74656a` (preserve)
- **Forbidden branch:** `tfix30` (`12d5bd604f9fec2ba5bd562a3e3844b024f40702`) — never touch or switch to it.

---

## 2. Current Project State

- Stage 0.2 diagnostic APK was **skipped** per user instruction; focus is now direct multi-GPU compatibility (Stage 1, **complete at source + host-test level**) followed by performance/thermal optimization (Stage 2) and final internal build/validation before producing one final APK.
- All Stage 1 edits are capability-first, minimal, reversible, and preserve existing Qualcomm Adreno (`0x5143`) and ARM Mali (`0x13B5`) defaults verbatim.

---

## 3. Reference Assets & Protected Items

Never modify, overwrite, re-sign, or delete:
- `tools/engine_pin.sh` — `ENGINE_SO_SHA256 = b67a636a1d775f007e73c9ef60b93eb474b5c361ebc48b9913dfceb69bb37204`
- Supplied reference `pes-2017-fix.apk` — `com.pes2017.recomp`, `versionCode=63`, `versionName=V0.2.5-native`, SHA-256 `6f09524b50c9ffd8a43386f9207098b96b0e55d2e7163044a21beb2ba8fd52e2`
- Extracted reference `libpes17.so` — `arm64-v8a`, `139,510,424` bytes, SHA-256 `b67a636a1d775f007e73c9ef60b93eb474b5c361ebc48b9913dfceb69bb37204` (matches `tools/engine_pin.sh`)
- Supplied original `default.xex` — magic `XEX2`, ~30.9 MB, SHA-256 `b914ec9a1abb3a9b42a64255b6aa8ff27312da126f7c18f8c880106b832779e6` (validated read-only outside repo; original preserved)
- Branch `tfix30` and recovery checkpoint `d92e832`

*(No APK download links are included here per delivery policy.)*

---

## 4. Technical Decisions & Files Changed in Stage 1

1. **Descriptor-limit clamping (`runtime/gpu/vulkan/descriptor_limits.h`):**
   - Pure header computing safe Set 1 binding count across `maxPerStageDescriptorSamplers`, `maxPerStageDescriptorSampledImages`, `maxDescriptorSetSamplers`, `maxDescriptorSetSampledImages`, and `maxPerStageResources - 6` (Set 0 has 5 dyn UBOs, Set 2 has 1 dyn SSBO).
   - Returns `32` (`clamped=false`) whenever device limits allow ≥ 32; supports `PES17_FORCE_32_SLOTS=1`.
   - Checks fixed layout limits (`maxBoundDescriptorSets >= 3`, `dynUBOs >= 5`, `dynSSBOs >= 1`, `pushConstants >= 52`).
   - Wired consistently through `pipeline.cpp::CreateSetLayouts()`, `texture_cache.cpp::AddDescriptorPool()`, and `texture_cache.cpp::DescriptorSet()` (never writes past Set 1's binding count), plus a bounded warning in `renderer_draw.cpp`.
2. **Capability-first GPU profile classifier (`runtime/gpu/vulkan/gpu_caps.h`):**
   - Covers Qualcomm Adreno (`0x5143`), ARM Mali (`0x13B5`), Samsung Xclipse (`0x144D`), PowerVR (`0x1010`), and Unknown.
   - `vendorID` always wins; name fallback applies only when `vendorID == 0`.
   - Adreno (`0x5143`) keeps exact working defaults (software BC decode, static depth/stencil state, GPL off when `staticStates`, `mali_compat=auto` inactive).
   - ARM Mali (`0x13B5`) delegates BC1–BC3→ASTC 4×4 directly to existing `vk::mali::Decide()` (no duplicate fallback logic).
   - Xclipse (`0x144D`) and PowerVR (`0x1010`) use capability-driven defaults with no unverified vendor workarounds.
3. **Vulkan 1.0/1.1 `*2` & `VkPhysicalDeviceDriverProperties` legality fixes:**
   - Added `vk::pipeline::SetInstanceApiInfo()` (called from `presenter.cpp::CreateInstance()` and `pipeline.cpp::BringUpHeadless()`).
   - Guarded `vkGetPhysicalDeviceQueueFamilyProperties2`, `vkGetPhysicalDeviceFeatures2`, and `vkGetPhysicalDeviceProperties2` calls inside `pipeline.cpp::CreateDevice()` and `CachePath()`.
   - Guarded `VkPhysicalDeviceDriverProperties` inside `renderer_pipelines.cpp::ShaderCachePath()`.
   - Guarded dynamic function-pointer checks with `#if defined(PES17_VULKAN_DYNAMIC)` to avoid `-Waddress`.
4. **Telemetry integration:**
   - `presenter.cpp::PresenterReport()` now emits `stage1.gpu_profile:` and `stage1.texture_slots:`.

Modified/added files:
- `runtime/gpu/vulkan/descriptor_limits.h` *(new)*
- `runtime/gpu/vulkan/gpu_caps.h` *(new)*
- `runtime/gpu/vulkan/pipeline.h`
- `runtime/gpu/vulkan/pipeline.cpp`
- `runtime/gpu/vulkan/texture_cache.cpp`
- `runtime/gpu/vulkan/renderer_draw.cpp`
- `runtime/gpu/vulkan/renderer_pipelines.cpp`
- `runtime/gpu/vulkan/presenter.cpp`
- `tests/descriptor_limits_test.cpp` *(new)*
- `tests/gpu_caps_test.cpp` *(new)*
- `tests/CMakeLists.txt`
- `docs/PES2017_STAGE1_COMPATIBILITY_REPORT.md` *(new)*
- `docs/NEXT_AGENT_HANDOFF_STAGE1.md` *(new)*

---

## 5. Verification Status (Honest Distinction)

- **Host-tested (`g++ -std=c++20 -Wall -Wextra -I runtime`, zero warnings):**
  - `stage0_diagnostics_test`: 50 checks, 0 failures
  - `mali_compat_test`: passed
  - `descriptor_limits_test`: 28 checks, 0 failures
  - `gpu_caps_test`: 41 checks, 0 failures
  - `dynamic_scale_test`: 202 checks, 0 failures
  - `frame_pacing_test`: 276 checks, 0 failed
  - `stick_arrows_test`: 15 checks, 0 failed
  - `driver_policy_test`: passed
  - `driver_cache_test`: passed
  - `astc_layout_test`: passed
- **Headless compile-checked (`!PES17_HAVE_VULKAN`, zero warnings):**
  - `pipeline.cpp` and `presenter.cpp` compiled cleanly.
- **Native Android build (`libpes17.so`):** **NOT built** yet (NDK r28c, `/usr/include/vulkan/vulkan.h`, and generated `ppc/` not yet set up in this VM; `default.xex` IS available in scratch).
- **Gradle Android APK build:** **NOT built** yet.
- **Emulator / real-device validation:** **NOT performed** (no device attached; intermediate APKs prohibited).

---

## 6. GPU Compatibility Status

- **Adreno (`0x5143`):** Preserved working defaults; host-tested + prior user-reported working baseline APK.
- **Mali (`0x13B5`):** Auto BC1–BC3→ASTC + clamped descriptors + `*2` legality; host-tested only (unverified on device).
- **Xclipse (`0x144D`):** Capability-driven + clamped descriptors + `*2` legality; host-tested only (unverified on device).
- **PowerVR (`0x1010`):** Capability-driven + clamped descriptors + `*2` legality; host-tested only (unverified on device).

---

## 7. Known Problems & Remaining Work

1. Stage 1 Vulkan C++ code has not yet been compiled with NDK r28c + Vulkan headers into `libpes17.so`.
2. Stage 2 performance/thermal items remain to be implemented:
   - ADPF `APerformanceHint_updateTargetWorkDuration` in `runtime/android/perf.cpp`.
   - Opt-in closed-loop battery temperature limit (`PES17_TEMP_LIMIT`, default OFF) with hysteresis/dwell/recovery in `dynamic_scale.h` + `TempSampler.kt` + `NativeBridge.kt` / `jni.cpp`.
   - Opt-in `setSustainedPerformanceMode` preference toggle (default unchanged = `true`).
   - Audit pipeline cache / memory pressure / frame pacing for safe cross-GPU efficiency gains.
3. No real-device testing on Mali, Xclipse, PowerVR, or updated Snapdragon 8 Elite build yet.

---

## 8. Exact Next Steps

1. Verify `tfix31` branch, `git rev-parse HEAD`, and clean working tree.
2. Read this file and `docs/PES2017_STAGE1_COMPATIBILITY_REPORT.md`.
3. Implement **Stage 2** (ADPF `updateTargetWorkDuration`, opt-in `PES17_TEMP_LIMIT` controller + host tests, opt-in sustained-performance toggle, cache/memory audit) keeping all changes focused and reversible.
4. Set up NDK r28c (e.g. via `sdkmanager`) + regenerate `ppc/` via `XenonRecomp` using the verified `default.xex` (keeping original untouched), compile `libpes17.so`, run `find_mte_instructions.py`, `find_lse_instructions.py`, and `verify_android_libs.sh`, and fix any Vulkan/NDK compile issues.
5. Build and verify the **internal** Android APK (package, version, ABI, included `libpes17.so` hash, automated checks). Do **not** deliver intermediate APKs. Only deliver ONE final optimized APK once all work and validation are complete, clearly disclosing any GPU families or device checks that remain unverified.
