# PES 2017 — GPU Compatibility, 60 FPS and Thermal Optimization Report (REVISED)

**Status:** Read-only investigation completed on branch `tfix31` (commit `d92e832af4985637c5aca5440ba91a5e8f74656a`). No source code, renderer, Vulkan implementation, GPU profile, texture system, frame-pacing, or thermal controller files were modified. No APK was built, committed, or pushed. No physical Android device was attached in this environment; all runtime performance and temperature numbers reported by the user are treated as unmeasured user observations, clearly separated from verified static/binary facts.

---

## 1. Executive Summary

This revision replaces the earlier `tfix30`-based investigation (`PES2017_GPU_Thermal_Report.md`) with verified facts from the recovered **`tfix31`** branch, the latest supplied **`pes-2017-fix.apk`**, and the exact **`PES-2018-PORT-ANDROID-VM-GAMEDROID-1.0-06.12.1803.apk`** competitor benchmark.

### Major Corrections Over the Original Report

1. **Baseline mismatch is RESOLVED on `tfix31`:** The original report audited `tfix30` (`db789cc6…`) and concluded that `mali_compat.cpp`, `mali_compat.h`, and `MaliCompat.kt` were missing from source. On **`tfix31`** (`d92e832af4985637c5aca5440ba91a5e8f74656a`, cut from `b11aaab9c42035b89e80042b3973406ff6b6a101`), **all three files exist and are active**, and `tests/mali_compat_test.cpp` passes.
2. **Latest PES 2017 APK matches the `tfix31` engine pin:** The supplied `pes-2017-fix.apk` (`SHA-256: 6f09524b50c9ffd8a43386f9207098b96b0e55d2e7163044a21beb2ba8fd52e2`, signed `CN=typhon`) contains `lib/arm64-v8a/libpes17.so` with `SHA-256: b67a636a1d775f007e73c9ef60b93eb474b5c361ebc48b9913dfceb69bb37204` — a **byte-for-byte match** to `ENGINE_SO_SHA256` in `tools/engine_pin.sh`. Its `classes3.dex` carries a newer timestamp (`2026-12-20 00:01`), consistent with the recovered D-pad patch documented in `docs/PES2017_TFIX31_BASELINE_RECOVERY.md`.
3. **Automatic Mali BC-to-ASTC fallback ALREADY exists in `tfix31`:** Contrary to the original report's claim that ASTC transcoding is strictly opt-in, `runtime/gpu/vulkan/pipeline.cpp` (`CreateDevice`, line 364) calls `vk::mali::Configure(...)` in `Auto` mode by default. On ARM Mali (`0x13B5`) when BC sampling is missing or incomplete and ASTC 4x4 is supported, `texture_cache.cpp` (`BcAsAstc`, line 171) automatically transcodes BC1–BC3 to ASTC 4x4 via `vk::mali::UseAstcFor(...)`, while leaving Adreno (`0x5143`) untouched.
4. **Still absent from `tfix31`:** `descriptor_limits.h` (querying/clamping `kTextureSlots = 32` against device descriptor limits), `TempSampler.kt` / `PES17_TEMP_LIMIT` (closed-loop battery temperature limiting), `APerformanceHint_updateTargetWorkDuration` in `runtime/android/perf.cpp`, and optional `VK_EXT_descriptor_indexing` bindless rendering.

### Core Technical Findings

- **PES 2018 is a capability-driven Vulkan 1.3 renderer** (`nr::`), not four separate renderers. It combines vendor/name detection (`0x5143` Adreno, `0x13B5` Mali, `0x144D` Samsung Xclipse, `0x1010` PowerVR), capability probing, optional bindless descriptor indexing (`NR_NO_BINDLESS` + per-draw fallback), pre-shipped pipeline recipes (`nr_pipeline_recipes.bin` and `nr_pipeline_recipes_sem_bindless.bin`), `nr_spirv_seed.bin`, tile-friendly render-target options (`NR_DEPTH_STORE_NONE`), dynamic scale without full pipeline rebuilds (`ScaleFree` / `ScalePushEnabled`), and ADPF with `APerformanceHint_updateTargetWorkDuration`.
- **PES 2018's thermal advantage is multi-layered and rootless:** It pairs a closed-loop battery temperature controller (`PES_TEMP_LIMIT`, UI default `40 °C`, options `38/40/42/Sem limite`, `1.5 °C` hysteresis, 45-call dwell, up to 3 steps of `12.5%` base-scale reduction, with recovery) with separate GPU-peak dynamic resolution (`NativeRender: pico de GPU ...`), automatic FPS limiting (`Limite de FPS automatico: 30/60`), and ADPF hints (`PES_PERF_HINT`).
- **PES 2017's remaining verified gaps on `tfix31`:**
  1. Fixed **32 combined-image-sampler descriptor bindings** (`bindings.h::kTextureSlots = 32`, `pipeline.cpp::CreateSetLayouts`) with no clamping to `maxPerStageDescriptorSamplers` / `maxPerStageDescriptorSampledImages` / `maxDescriptorSetSamplers` / `maxPerStageResources` (Vulkan guarantees only 16).
  2. No `VK_EXT_descriptor_indexing` bindless path (higher CPU descriptor update overhead on draws).
  3. **No closed-loop temperature target** — `dynamic_scale.h` reacts only to OS `PowerManager.THERMAL_STATUS_*` (`NONE`→`SHUTDOWN`), while `GameActivity.getDeviceTemp()` / `getBatteryStats()` are HUD-only.
  4. `GameActivity.kt:451` calls `window.setSustainedPerformanceMode(true)` by default (unless `files/no_sustained` exists), which can hold clocks at a fixed level rather than letting the device shed heat efficiently.
  5. `runtime/android/perf.cpp` loads ADPF symbols but omits `APerformanceHint_updateTargetWorkDuration`.
  6. **Adreno software BC decode** (`pipeline.cpp:301`): `tfix31` intentionally disables hardware BC on Qualcomm `0x5143` by default to prevent BC1 black/missing-geometry flicker. That **must be preserved** on Adreno unless proven clean on real hardware — decoding BC in software uses extra CPU cycles and memory bandwidth, which is a plausible contributor to CPU/SoC heat (hypothesis, unmeasured).
  7. Texture format coverage is BC1–BC5 plus standard uncompressed formats; BC6H/BC7/ETC1/ETC2 return `VK_FORMAT_UNDEFINED`.

---

## 2. Verified Repository and APK Provenance

### 2.1 Git Repository (`tfix31`)

| Field | Verified Value |
|---|---|
| Repository | `typhon-op/pes2017-recomp` |
| Active branch | `tfix31` (tracking `origin/tfix31`) |
| Current HEAD | `d92e832af4985637c5aca5440ba91a5e8f74656a` (`Update tfix31 recovery doc with checkpoint details`) |
| Recovered source baseline | `b11aaab9c42035b89e80042b3973406ff6b6a101` (`Draw the two half steps of the internal scale at the quarter step beside them`) |
| Working tree before report | Clean (no uncommitted modifications) |
| `tools/engine_pin.sh` `ENGINE_COMMIT` | `b11aaab` (`b11aaab9c42035b89e80042b3973406ff6b6a101`) |
| `tools/engine_pin.sh` `ENGINE_APK_SHA256` | `5933d3a1a797eb5c696d791ac9a45545641324d77022e489430071a8a6122ef2` |
| `tools/engine_pin.sh` `ENGINE_SO_SHA256` | `b67a636a1d775f007e73c9ef60b93eb474b5c361ebc48b9913dfceb69bb37204` |
| `tfix30` touched? | **No** (not checked out or modified) |

### 2.2 Latest PES 2017 APK (`pes-2017-fix.apk`)

| Field | Verified Value |
|---|---|
| Filename | `pes-2017-fix.apk` |
| SHA-256 | `6f09524b50c9ffd8a43386f9207098b96b0e55d2e7163044a21beb2ba8fd52e2` |
| Package / Version | `com.pes2017.recomp`, `versionCode=63`, `versionName=V0.2.5-native` |
| SDK | `minSdkVersion=26`, `targetSdkVersion=35`, `compileSdkVersion=35` |
| Architectures | `arm64-v8a` |
| Signer | `CN=typhon` (`SHA-256: 0842fbb149629416ed8d8da8fb135f35ec7e0dd914b847e26f55fa058d277084`) |
| `libpes17.so` size / SHA-256 | `139,510,424` bytes / `b67a636a1d775f007e73c9ef60b93eb474b5c361ebc48b9913dfceb69bb37204` (**matches `ENGINE_SO_SHA256`**) |
| `libc++_shared.so` SHA-256 | `cd61762848882a16c8244c964a6f396c0caa0b440588a210ce9cc4ab0e6d9f0c` |
| `libarchive-jni.so` SHA-256 | `92332de41e661c2a5ce05df65c8a0a6367a99a2cb201e3b3eec7039c9cbc669e` |
| `libhook_impl.so` SHA-256 | `e3d93a129a520db083b4a8f3821fa3387a01866c2184f3beb5e8a8b208432f14` |
| `libmain_hook.so` SHA-256 | `e462d6b30dd208e9091cd8f8254dcacc0552485a71722c86972fbb22a2fa49e5` |
| `libfile_redirect_hook.so` SHA-256 | `479a7d4ec305ddbdc442420fe4d6b04472dcd653815db2858af572db3121f211` |
| `libgsl_alloc_hook.so` SHA-256 | `acff52a9de02b096e16bda7fba36a2edeb0a12b54a5c276fb4d01d728edf9fc8` |
| DEX files | `classes.dex` (`ccc9fda6…`), `classes2.dex` (`3dd010ea…`), `classes3.dex` (`00b5349c…`, timestamp `2026-12-20 00:01`) |
| Confirmed `libpes17.so` env strings | `PES17_MALI_COMPAT`, `PES17_BC_ASTC`, `PES17_ADRENO_BC`, `PES17_FORCE_BC_HW`, `PES17_DYNAMIC_DEPTH_STATE`, `PES17_FORCE_LEGACY_RENDERING`, `PES17_DYNAMIC_SCALE`, `PES17_HEAT_SCALE`, `PES17_LOAD_SCALE`, `PES17_FPS_LIMIT` |
| Source correspondence | **High confidence** — `libpes17.so` is byte-identical to `b11aaab` (`tools/engine_pin.sh`). `classes3.dex` is newer than the `1981-01-01` archive baseline, matching the documented `tfix31` D-pad patch. |

### 2.3 PES 2018 Competitor APK

| Field | Verified Value |
|---|---|
| Filename | `PES-2018-PORT-ANDROID-VM-GAMEDROID-1.0-06.12.1803.apk` |
| Expected SHA-256 | `2825a342abc49ec3cdc280269c559b5ba9f0a38a44894175d441f8716556a088` |
| Actual SHA-256 | `2825a342abc49ec3cdc280269c559b5ba9f0a38a44894175d441f8716556a088` (**EXACT MATCH**) |
| Package / Version | `com.pes2018.port`, `versionCode=489243`, `versionName=1.0-06.12.1803` |
| SDK | `minSdkVersion=28`, `targetSdkVersion=35`, `compileSdkVersion=37` |
| Architectures | `arm64-v8a` |
| Required Vulkan feature | `android.hardware.vulkan.version = 4206592` (`0x00403000`, Vulkan 1.3) |
| Signer | `CN=VM GAMEDROID, OU=UN5 Port` (`SHA-256: 7d168ffc5be866f643371a90e55b11697cb4273f094b4793cbd85a5179f93471`) |
| `libmain100.so` size / SHA-256 | `118,544,552` bytes / `d08562eb7769ae784e644e6adc48a1bbcc3af053ad3e47e64da944b849a4e502` |
| `libmain105.so` size / SHA-256 | `120,577,816` bytes / `cc2f6c519aa7a427402b27a5a80e1ed9ad958fe31532b5eb34d751b35b33c2ec` |
| Other native libs | `libarchive-jni.so` (`435a83d2…`), `libfile_redirect_hook.so` (`10b23f4b…`), `libgsl_alloc_hook.so` (`0ebf8fcf…`), `libhook_impl.so` (`2a3d841a…`), `libmain_hook.so` (`be3c452d…`) |
| `classes.dex` SHA-256 | `0c740dc5cc15a32a327aaf317610d376868dcbf025dbf3c34177e40cd928247c` (490,960 bytes) |
| Precompiled shader/pipeline assets | `assets/spirv/nr_pipeline_recipes.bin` (15,613,536 B), `nr_pipeline_recipes_sem_bindless.bin` (11,616,548 B), `nr_spirv_seed.bin` (41,739,248 B) |

### 2.4 Host Baseline Test Verification (`tfix31`, unmodified)

Compiled and executed directly with `g++ -std=c++20 -I runtime` in this environment:

| Test | Result |
|---|---|
| `tests/mali_compat_test.cpp` | Passed (`mali compatibility: all checks passed`) |
| `tests/dynamic_scale_test.cpp` | Passed (`202 checks, 0 failures`) |
| `tests/frame_pacing_test.cpp` | Passed (`276 checks, 0 failures`) |
| `tests/stick_arrows_test.cpp` | Passed (`15 checks, 0 failures`) |

---

## 3. PES 2017 (`tfix31`) Architecture

### 3.1 Vulkan Device & Feature Selection (`runtime/gpu/vulkan/pipeline.cpp`)
- `CreateDevice` (lines 230–594):
  - Requests `robustBufferAccess`, `textureCompressionBC`, `textureCompressionASTC_LDR`, `occlusionQueryPrecise`, and `samplerAnisotropy` when supported.
  - **Qualcomm Adreno (`0x5143`) BC workaround** (lines 300–316): disables `textureCompressionBC` by default to prevent BC1 black/missing-geometry flicker. Overridable via `PES17_FORCE_BC_HW=1` or `PES17_ADRENO_BC=dxt1|hw`.
  - Queries ASTC 4×4 UNORM/sRGB and per-format BC1–BC5 features (`SAMPLED_IMAGE | SAMPLED_IMAGE_FILTER_LINEAR | TRANSFER_DST`).
  - **Calls `vk::mali::Configure(vendorID, supported.textureCompressionBC, bcAllSampled, g.astcSampled)`** (line 364).
  - Enables optional extensions only when reported: `VK_KHR_image_format_list`, `VK_KHR_depth_stencil_resolve` (<1.2), `VK_KHR_get_physical_device_properties2` & `VK_KHR_maintenance1` (<1.1), `VK_EXT_non_seamless_cube_map`, `VK_KHR_dynamic_rendering`, `VK_EXT_extended_dynamic_state`, `VK_KHR_pipeline_library`, `VK_EXT_graphics_pipeline_library`, `VK_EXT_device_fault`, `VK_KHR_global_priority` / `VK_EXT_global_priority`.
  - Falls back cleanly to legacy Vulkan 1.1 (`VkRenderPass` + static pipeline state) when dynamic rendering or extended dynamic state is unavailable (or forced via `PES17_FORCE_LEGACY_RENDERING`).
  - **Qualcomm static depth/stencil state** (lines 481–483): enabled by default on `0x5143` (fixes Adreno 740 tile corruption). Overridable via `PES17_DYNAMIC_DEPTH_STATE=1`.
  - Note: `g.pipelineLibraries` is disabled whenever `g.staticStates` is true (line 504), meaning **Adreno currently does not use graphics pipeline libraries**.

### 3.2 Descriptor Layouts (`runtime/gpu/vulkan/bindings.h`, `pipeline.cpp::CreateSetLayouts`)
- Set 0: 5 × `VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC`.
- Set 1: **32** × `VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER` (`bindings::kTextureSlots = 32`).
- Set 2: 1 × `VK_DESCRIPTOR_TYPE_STORAGE_BUFFER_DYNAMIC` (frame arena).
- Push constants: 52 bytes across vertex/fragment stages (includes `kScaledPushOffset` = 32, 20 bytes for scale factors).
- **Verified gap:** `CreateSetLayouts` (lines 720–752) **never queries** `maxPerStageDescriptorSamplers`, `maxPerStageDescriptorSampledImages`, `maxDescriptorSetSamplers`, or `maxPerStageResources`. Only `presenter.cpp:1944` prints `maxPerStageDescriptorSamplers` for diagnostics.

### 3.3 Mali Compatibility & Texture Pipeline (`mali_compat.h/.cpp`, `texture_cache.cpp`)
- `vk::mali::Mode`: `kAuto` (default), `kOff`, `kOn` (`PES17_MALI_COMPAT`).
- `vk::mali::Decide(...)`:
  - On ARM Mali (`0x13B5`): automatically activates full BC-to-ASTC 4×4 transcoding (`active=true`) if `!bcSampled && astcSampled`, or per-format transcoding (`perFormat=true`) if `bcSampled && !bcAllSampled && astcSampled` (e.g., PanVK).
  - On non-Mali GPUs (Adreno `0x5143`, Samsung Xclipse `0x144D`, PowerVR `0x1010`): `kAuto` returns `{false, false, "Auto: not an ARM Mali GPU"}`.
- `texture_cache.cpp::BcAsAstc` (line 171) checks `vk::mali::UseAstcFor(...)` and caches transcoded ASTC 4×4 blocks in `vk::texstore`.
- Supported decoded formats: BC1–BC3 → ASTC 4×4 (when active) or RGBA8; BC4–BC5 → software decode (no ASTC path). BC6H/BC7/ETC1/ETC2 return `VK_FORMAT_UNDEFINED`.

### 3.4 Thermal, Dynamic Scale & ADPF (`dynamic_scale.h`, `GameActivity.kt`, `perf.cpp`)
- `vk::dynscale::Controller`:
  - Scale in sixteenths (`4..16`, floor `8` = `640×360`, ceiling player-selected).
  - Heat rule: driven **exclusively** by `PowerManager.THERMAL_STATUS_*` (`kQuarters = {0, 0, 1, 2, 4, 4, 4}`).
  - Load rule: 90-frame window, 2-window cooldown, 3 calm windows for step-up, plus fast spike rule (`8` frames > `1.5×` budget).
  - **Missing:** No `PES17_TEMP_LIMIT` / battery temperature feedback loop (exists only on old unmerged `tfix22` commit `6a334a9`). `GameActivity.getDeviceTemp()` and `getBatteryStats()` feed the HUD only.
- `GameActivity.kt:451`: `window.setSustainedPerformanceMode(!noSustained)` enables sustained performance mode by default.
- `runtime/android/perf.cpp:198–221`: dynamically loads `APerformanceHint_getManager`, `createSession`, `reportActualWorkDuration`, `closeSession`, `setThreads`, and Android 16 `createSessionUsingConfig` / `getMaxGraphicsPipelineThreadsCount`. **Omits `APerformanceHint_updateTargetWorkDuration`.**

---

## 4. PES 2018 Competitor Architecture (Verified from `libmain100.so`)

Confirmed via direct `strings` and `nm -DC` inspection of the hash-verified `libmain100.so` (and cross-checked with original disassembly findings):

- **Unified capability-driven renderer (`nr::`):**
  - Detection: `nr::GPUDetector::IdentifyVendor` (`0x5143` Adreno, `0x13B5` Mali, `0x144D` Samsung Xclipse, `0x1010` PowerVR + string matching), `Detect`, `Describe`, `DecodeDriverVersion`.
  - Profiles: `nr::SelectGPUProfile` (`NR_GPU_PROFILE` override), `nr::DescribeProfile` — Generic (`Vulkan generico`), Adreno (`shader=3, sombra=3`), Mali (`shader=2, sombra=2, BC na CPU=1, controles inteiros=1, bindless=0, sem pular draw=1`), Xclipse (`shader=3, sombra=2, controles inteiros=1, bindless=cap-dependent`), PowerVR (`shader=2, sombra=1, controles inteiros=1, bindless=0`).
  - Bindless + fallback: `nr::Renderer::Impl::CreateBindless`, `BindlessIndexFor`, `NR_NO_BINDLESS`; falls back cleanly to per-draw texture descriptor sets when bindless is unsupported or fails creation.
  - Pre-shipped shader/pipeline acceleration: `nr_pipeline_recipes.bin` (bindless), `nr_pipeline_recipes_sem_bindless.bin` (non-bindless), `nr_spirv_seed.bin`, `nr::PipelineCache::Prewarm`, `nr::PipelineCache::ScaleFree`, `ScalePushEnabled`, `DynamicDepthBias`, `ReadyAtOtherScale`.
  - Frame pacing & workload tuning: `nr::Display::UpdatePaceN`, `PaceBrake`, `TakePace`, `NR_PACE`, `NR_PACE_MARGIN_US`, `NR_FRAMES_IN_FLIGHT`, `NR_DEPTH_STORE_NONE` (tile-GPU bandwidth saving!), `NR_MSAA` / `NR_NO_MSAA`, `NR_FORCE_VULKAN_11`, `NR_NEVER_SKIP_DRAWS`, `NR_EXP_UBO_RANGE`.
  - Thermal & dynamic resolution:
    - Closed-loop battery temp (`PES_TEMP_LIMIT`, default `40 °C`, options `38/40/42/Sem limite`, `1.5 °C` hysteresis, 45-call dwell, `12.5%` base-scale steps, max 3 steps, recovery via `nr::Renderer::SetRenderScale(float)`).
    - Separate GPU-spike resolution controller (`NativeRender: pico de GPU ...`, `NativeRender: fim do pico ...`).
    - Automatic FPS limit (`Limite de FPS automatico: 30/60`, `PES_FPS_LIMIT`).
    - Full ADPF lifecycle including `APerformanceHint_updateTargetWorkDuration` (`PES_PERF_HINT`).
    - No `getThermalHeadroom` or `PowerManager.OnThermalStatusChangedListener` found in inspected code.

---

## 5. Side-by-Side Comparison

| Area | PES 2017 (`tfix31`) | PES 2018 (`libmain100.so`) | Classification |
|---|---|---|---|
| Renderer architecture | Single Vulkan renderer + legacy 1.1 fallback | Single Vulkan 1.3 renderer (`nr::`) + `NR_FORCE_VULKAN_11` | Architectural difference |
| GPU vendor detection | Adreno (`0x5143`), Mali (`0x13B5`) in `mali_compat.h`; names only in `DeviceProfile.kt` | Explicit `0x5143`, `0x13B5`, `0x144D`, `0x1010` + string match | **Confirmed gap** (Xclipse/PowerVR capability policy) |
| Descriptor layout | Fixed `32` combined samplers, **no limit query/clamp** | Optional bindless (`CreateBindless`, capped by device limit) + per-draw fallback | **Confirmed source gap** |
| Texture BC/ASTC handling | Hardware BC (off on Adreno default); **auto BC1–BC3→ASTC 4×4 on Mali (`0x13B5`)**; RGBA8 fallback | Capability-gated BC/ASTC/ETC2; Mali sets `BC na CPU=1` | Partly solved on `tfix31`; Adreno CPU decode is a thermal cost hypothesis |
| Pipeline caching / prewarm | Runtime cache keyed by vendor/device/driver/UUID; GPL disabled on Adreno due to `staticStates` | Ships `nr_pipeline_recipes*.bin` + `nr_spirv_seed.bin` + `ScaleFree` | Architectural difference; plausible hitch/heat factor |
| Tile-GPU optimizations | Subpass dependencies exist; no `NR_DEPTH_STORE_NONE`-style toggle | `NR_DEPTH_STORE_NONE`, `NR_FRAMES_IN_FLIGHT` | Possible optimization (needs profiling) |
| Thermal source | `PowerManager.THERMAL_STATUS_*` only; battery/SoC temp is HUD-only | `ACTION_BATTERY_CHANGED` + `/sys/class/power_supply/battery/temp` | **Confirmed gap** |
| Temperature limit | None in `tfix31` | `PES_TEMP_LIMIT` (default `40 °C`, `1.5 °C` hysteresis, 45-call dwell, 3×12.5% steps, recovery) | **Confirmed gap** |
| GPU-peak & auto-FPS | Fast spike rule in `dynamic_scale.h`; manual FPS limit only | Separate GPU peak controller + automatic 30/60 FPS limiter | **Confirmed gap** |
| ADPF | Missing `APerformanceHint_updateTargetWorkDuration` | Uses `APerformanceHint_updateTargetWorkDuration` | Minor confirmed gap |
| Sustained performance mode | **Enabled by default** (`GameActivity.kt:451`) | Not found in inspected DEX | Possible thermal contributor (unmeasured) |

---

## 6. Confirmed Problems vs Hypotheses

### Confirmed Problems (Verified in `tfix31` Source / APK)
1. **Unclamped 32-sampler descriptor layout** (`bindings.h:30`, `pipeline.cpp:720–752`).
2. **No closed-loop battery temperature target** (`dynamic_scale.h`, `GameActivity.kt:2346`).
3. **No automatic FPS step-down/step-up** under thermal/GPU pressure.
4. **Missing Xclipse (`0x144D`) and PowerVR (`0x1010`) native capability handling** (neither is explicitly handled by `mali_compat.h`).
5. **Adreno static-state setting disables Graphics Pipeline Libraries** (`pipeline.cpp:504`).
6. **`APerformanceHint_updateTargetWorkDuration` not called** in `perf.cpp`.
7. **Unsupported texture formats** (BC6H/BC7/ETC1/ETC2 return `VK_FORMAT_UNDEFINED`).

### Hypotheses (Require Real-Device Measurement)
1. Fixed 32-sampler layout actually causes crashes/failures on specific Mali, Xclipse, or PowerVR drivers.
2. Software BC decoding on Adreno 830 (`pipeline.cpp:301`) significantly raises CPU/SoC power and drives the reported `57–65 °C`.
3. `setSustainedPerformanceMode(true)` worsens thermals on Snapdragon 8 Elite.
4. Earlier intervention via `PES_TEMP_LIMIT` (`40 °C`) + GPU-peak scaling accounts for most of PES 2018's reported `32–38 °C` temperature advantage.
5. `NR_DEPTH_STORE_NONE` equivalent reduces memory bandwidth/heat on TBDR GPUs.

---

## 7. Updated GPU Compatibility Matrix (`tfix31`)

| GPU Family | Vendor ID | PES 2017 `tfix31` Code Status | Real-Device Proof | Priority |
|---|---|---|---|---|
| Qualcomm Adreno / Snapdragon | `0x5143` | Default working path: software BC decode, static depth/stencil state, dynamic rendering, `mali_compat=auto` inactive | User-reported working on Snapdragon 8 Elite (with heat/60 FPS gaps) | **P0 — Preserve** |
| ARM Mali (non-Samsung) | `0x13B5` | **Auto BC1–BC3→ASTC 4×4 in `mali_compat.h`**, legacy 1.1 fallback; **32-sampler layout still unclamped** | Not device-verified on `tfix31` | P1 — Validate & clamp descriptors |
| Samsung Exynos with Mali | `0x13B5` | Same ARM Mali path as above | Not device-verified on `tfix31` | P1 — Validate separately |
| Samsung Exynos with Xclipse | `0x144D` | Uses generic Vulkan path; `mali_compat=auto` inactive; **32-sampler layout unclamped** | Not device-verified | P1 — Probe & add capability profile |
| Imagination PowerVR | `0x1010` | Uses generic Vulkan path; `mali_compat=auto` inactive; **32-sampler layout unclamped** | Not device-verified | P2 — Probe & add capability profile |

---

## 8. Previous Failed Attempts & Lessons

- Earlier `tfix20–tfix22` changes (untested on real hardware) bundled multiple risky edits together: flipping Adreno's BC workaround off by default (`096f0ee`), descriptor clamping (`78dd925`), deferred render-target retire ring (`1b4c873`), driver loader changes (`418f0dd`), and regenerated engine relinks.
- The resulting v71 engine reportedly initialized and created a swapchain on Adreno 830 but presented `0 swaps` and paused after `1.2–2.3 s`, whereas v64 (`6a334a9`) ran Kick Off.
- **Key lesson carried into `tfix31`:** Never flip Adreno's software BC default, never bundle multiple renderer changes into one build, add read-only diagnostics before behavior changes, and gate every build on Snapdragon 8 Elite first-frame + Kick Off + match verification.

---

## 9. Fair Measurement Protocol

The user-reported **32 °C** (PES 2018) vs **57–65 °C** (PES 2017) figures are **not controlled measurements** and may even reflect different sensors (battery vs SoC vs GPU thermal zone). Future comparisons must record:
- Same device, ambient temperature, battery level (not charging), and cool-down start.
- Same match scene, duration (5 min short-term + 30 min sustained), FPS target, and internal resolution/scale.
- Separate sensor readings: battery (`/sys/class/power_supply/battery/temp`), SoC/GPU thermal zones (`/sys/class/thermal/thermal_zone*/temp`), and `dumpsys thermalservice` status.
- Both FPS average/p1 and frame-time p95/p99 alongside active render scale.

---

## 10. Unresolved Questions & Confidence Levels

| Topic | Confidence | Remaining Uncertainty |
|---|---|---|
| Repo `tfix31` state & `pes-2017-fix.apk` engine hash match | **High** | None — SHA-256 verified byte-for-byte |
| PES 2018 APK hash match & `nr::` symbol/flag inventory | **High** | Exact internal logic of `NR_DEPTH_STORE_NONE` / `controles inteiros` not fully decompiled |
| `mali_compat` exists and is active on `tfix31` | **High** | Real-device rendering result on Mali/Exynos hardware |
| Fixed 32-sampler layout is an unclamped source gap | **High** | Whether real drivers actually reject it at runtime |
| Real-device cause of 57–65 °C vs 32 °C gap | **Low (Hypothesis)** | No matched sensor/frame-time logs from Snapdragon 8 Elite |
| Adreno 830 v71 zero-swap regression root cause | **Low** | Remains undetermined from repository history |
