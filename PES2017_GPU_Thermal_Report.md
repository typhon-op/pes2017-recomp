# PES 2017 — GPU Compatibility, Samsung Support and Thermal Investigation

**Read-only investigation completed. No repository files were modified. No APK was built. No change was committed or pushed. The `tfix30` baseline APK was not touched. No Android device or emulator was available, so all runtime behaviour below is either user-reported or from earlier project records. This report separates verified facts, user observations, hypotheses and unknowns.**

---

## 1. Executive summary

- The preserved baseline is `baseline/PES2017-tfix30-base-unsigned.apk`: SHA-256 `9ef3852b61b309ede3016e7249849af20e76dbb81ed53a9f3071b3ac1e259182`, size `58,666,939` bytes, package `com.pes2017.recomp`, versionCode `63`, versionName `V0.2.5-native`, unsigned. The repository is clean on `tfix30` at commit `db789cc60c3a56fbdaa5f5d53c85c60c68e4ccae`.
- **Important baseline mismatch:** the baseline APK came from the older `PES2017-tfix11-halfstep...` build. Its native library contains the `PES17_MALI_COMPAT` code strings. The current `tfix30` source tree is based on `main` at `1a34dba` and does **not** contain `runtime/gpu/vulkan/mali_compat.cpp`, `descriptor_limits.h` or `TempSampler.kt`. The source tree and the baseline APK are therefore not the same implementation. This must be resolved before implementation.
- PES 2018 is a **capability-driven Vulkan 1.3 renderer** with a small per-GPU tuning layer. It does not contain four completely separate renderers in the inspected code. It detects vendor and GPU name, selects a profile, checks actual Vulkan features and format support, uses optional descriptor-indexing bindless tables when available, and falls back to per-draw texture descriptor sets.
- PES 2018 recognises Adreno (`0x5143`), Mali (`0x13B5`), Xclipse (`0x144D` and name matching) and PowerVR (`0x1010` and name matching). Recognition is not proof of rendering success. The APK contains no device test results or logs.
- Samsung requires two separate cases: Exynos with Mali uses the normal ARM Mali path; Exynos with Xclipse uses the Samsung/Xclipse vendor and name path. No Samsung-only Mali or Xclipse rendering workaround was found in the inspected disassembly.
- PES 2018's temperature option is real and rootless. The UI default is `"40"` °C. The launcher writes `PES_TEMP_LIMIT`; a battery broadcast reaches JNI `nativeSetBatteryTemperature`; native code also references `/sys/class/power_supply/battery/temp`. The native controller uses the battery temperature with 38/40/42 °C settings, 1.5 °C hysteresis, a 45-call dwell and render-scale steps of 12.5% of base scale, up to three steps. It logs both lowering and recovery.
- PES 2018 also has separate GPU-time dynamic resolution, automatic FPS-limit and ADPF performance-hint paths. The reported 38 °C result therefore probably comes from several effects together, not from the temperature option alone. No Android Thermal API or thermal-headroom API calls were found in the inspected PES 2018 DEX or native strings.
- PES 2017 `tfix30` source has a fixed **32 combined-image-sampler texture layout**. It does not read the device's `maxPerStageDescriptorSamplers` limit when it builds the layout. Vulkan guarantees only 16. This is a verified source gap and a plausible cause of failure on strict drivers, but **it is not a confirmed runtime crash cause**.
- PES 2017 already has a good legacy/dynamic-rendering fallback, BC1–BC5 CPU decoding, an opt-in BC-to-ASTC prototype, per-format format-feature checks and MSAA fallback. Its main compatibility gaps are fixed descriptor capacity, narrow texture-format coverage, an opt-in rather than automatic Mali BC fallback, and incomplete vendor-neutral thermal control.
- PES 2017 thermal control reacts mainly to Android `PowerManager` thermal **status**, not to battery or SoC temperature. `GameActivity` reads battery and thermal-zone temperatures for the HUD only and does not feed them to the native thermal controller. It also enables Android sustained performance mode by default, which is not a cooling mechanism.
- Earlier `tfix20`–`tfix22` attempts added GPU profiles, a descriptor-limit clamp, native BC sampling on Adreno, a target-retire ring, driver import and a temperature-limit controller. Most were verified only by host tests. The v71 engine failed on an Adreno 830: the renderer initialised and created a swapchain, but no frame was presented and the run was paused 1.2–2.3 seconds after surface creation. The v64 engine at commit `6a334a9` ran Kick Off. The exact cause of the v71 failure was never established.
- The correct next step is **diagnostics first**, then small capability-based changes, each isolated and tested on Adreno before Mali, PowerVR or Xclipse enablement. The existing Adreno path must remain the default.

---

## 2. PES 2018 APK architecture

### Verified APK facts

| Item | Value | Evidence |
|---|---|---|
| APK | `PES-2018-PORT-ANDROID-VM-GAMEDROID-1.0-06.12.1803.apk` | File `/tmp/pes2018-investigation/PES-2018.apk` |
| Size | `134,399,798` bytes | `stat` |
| SHA-256 | `2825a342abc49ec3cdc280269c559b5ba9f0a38a44894175d441f8716556a088` | Calculated |
| Package | `com.pes2018.port` | Manifest / APK metadata |
| Version | versionCode `489243`, versionName `1.0-06.12.1803` | Manifest |
| SDK | minSdk `28`, targetSdk `35` | Manifest |
| ABI | `arm64-v8a` only | `lib/arm64-v8a` |
| Required Vulkan | `android.hardware.vulkan.version = 0x00403000` — Vulkan 1.3 | Manifest |
| Signing | APK Sig Block 42 present | Inspection |
| Launcher activity | `com.pes2018.port.LauncherActivity` | Manifest |
| Game activity | `com.pes2018.port.PesActivity`, process `:game` | Manifest |
| Application label | `PES 2018` | `aapt2 dump` |

### Native libraries

All libraries are `arm64-v8a`.

| Library | Size | SHA-256 |
|---|---:|---|
| `libmain100.so` | 118,544,552 | `d08562eb7769ae784e644e6adc48a1bbcc3af053ad3e47e64da944b849a4e502` |
| `libmain105.so` | 120,577,816 | `cc2f6c519aa7a427402b27a5a80e1ed9ad958fe31532b5eb34d751b35b33c2ec` |
| `libarchive-jni.so` | — | `435a83d2…` |
| `libfile_redirect_hook.so` | — | `10b23f4b…` |
| `libgsl_alloc_hook.so` | — | `0ebf8fcf…` |
| `libhook_impl.so` | — | `2a3d841a…` |
| `libmain_hook.so` | — | `be3c452d…` |

The launcher selects `libmain100.so` for version 1.00 and `libmain105.so` for version 1.05. The detailed disassembly below uses `libmain100.so`. `libmain105.so` has the same named `nr::` symbol set, but not every address was re-checked in the second library.

### DEX and JNI

- `classes.dex`: 490,960 bytes, DEX version `039`, 180 classes.
- Many application classes are obfuscated. SDL classes are also present.
- No Java runtime was installed. DEX analysis used `dexdump` and the extracted disassembly in `/tmp/pes2018-investigation/classes_disasm.txt`.
- Important JNI entry: `Java_com_pes2018_port_PesActivity_nativeSetBatteryTemperature`, address `0xe80450` in `libmain100.so`. It receives a float temperature.

### Assets

| Asset | Size | Header |
|---|---:|---|
| `assets/spirv/nr_pipeline_recipes.bin` | 15,613,536 | `NRPR` |
| `assets/spirv/nr_pipeline_recipes_sem_bindless.bin` | 11,616,548 | `NRPR` |
| `assets/spirv/nr_spirv_seed.bin` | 41,739,248 | `NRSV` |

The assets contain `xe_*` Xenos shader functions, render-scale constants and two pipeline-recipe variants: one normal and one explicitly named “without bindless”.

### Graphics API and architecture

- The APK requires Vulkan 1.3 at install time.
- The renderer checks extra Vulkan extensions at runtime. Observed strings include `VK_KHR_swapchain`, `VK_EXT_descriptor_indexing`, `VK_KHR_dynamic_rendering`, `VK_KHR_pipeline_library`, `SPV_EXT_descriptor_indexing`, `VK_KHR_driver_properties`, `VK_EXT_device_fault` and global-priority support.
- No OpenGL ES rendering path was found for the game. The SDL layer is present, but `nr::` is the native Vulkan renderer.

---

## 3. PES 2018 GPU compatibility mechanisms

### 3.1 Vendor and GPU detection

Verified in `nr::GPUDetector::IdentifyVendor` at `0x6cb77bc`:

| Vendor ID | Kind returned | Recognised names |
|---:|---|---|
| `0x5143` | 1 — Adreno | Adreno name checks |
| `0x13B5` | 2 — Mali | Mali name checks |
| `0x144D` | 3 — Samsung/Xclipse | `xclipse` |
| `0x1010` | 4 — PowerVR | `powervr` |
| Other | Additional string checks | `img `, `bxm` and related names |

`nr::GPUDetector::Detect` and `Describe` also exist. `DecodeDriverVersion` exists and formats a driver string, but no driver-version threshold or version-specific rendering branch was found in the inspected profile-selection code.

### 3.2 GPU profile selection

`nr::SelectGPUProfile` at `0x6cb85a0` reads the environment override `NR_GPU_PROFILE`. It matches lowercase substrings `adreno`, `mali`, `xclipse`, `powervr`. If no override matches, it uses vendor ID and GPU name. The generic profile name is `Vulkan generico`. Named profiles include `Mali`, `Adreno`, `Xclipse` and `PowerVR`.

The `DescribeProfile` format string at `0x51972e` is verified as:

`%s%s (driver %s); textura max %u, ASTC %d, aniso %d, shader %u, sombra %u; BC na CPU %d, controles inteiros %d, bindless %d, sem pular draw %d`

The fields verified from disassembly are:

| Profile | `shader` | `sombra` | BC on CPU | Integer controls | Bindless | Do not skip draws |
|---|---:|---:|---|---|---:|---|
| Generic | 1 | 1 | `!caps.BC` | 0 | `caps.bindless` | 0 |
| Adreno | 3 | 3 | inherited from generic | inherited | inherited | inherited |
| Mali | 2 | 2 | 1 | 1 | 0 | 1 |
| Xclipse | 3 | 2 | inherited from generic | 1 | capability-dependent | 0 |
| PowerVR | 2 | 1 | inherited from generic | 1 | 0 | 0 |

**Confidence note:** the numeric values and flags are verified by disassembly. The exact renderer behaviour controlled by `shader`, `sombra`, `controles inteiros` and `sem pular draw` was not fully traced to every consumer.

Environment controls found in strings or referenced code include `NR_GPU_PROFILE`, `NR_NO_BINDLESS`, `NR_NO_BC`, `NR_FORCE_VULKAN_11`, `NR_RENDER_SCALE`, `NR_SCALE`, `NR_STATIC_SCALE`, `NR_MSAA`, `NR_NO_MSAA`, `NR_PACE`, `NR_PACE_MARGIN_US`, `NR_LOAD_PACKETS`, `PES_TEMP_LIMIT`, `PES_DYNAMIC_RES`, `PES_RENDER_SCALE`, `PES_FPS_LIMIT` and `PES_PERF_HINT`.

### 3.3 Capability probing

`nr::GetVulkanCapabilities` at `0x6cb8e38` builds a capability record. Its `Summary` format string shows BC, ASTC, ASTC HDR, ETC2, anisotropy, timeline semaphore, synchronization2, dynamic rendering, fp16, int16, 16-bit storage, bindless, maximum texture size, local memory size and extension list.

The pipeline calls `vkGetPhysicalDeviceFormatProperties` before accepting texture formats. `EffectiveApiVersion` and `NR_FORCE_VULKAN_11` are used to lower the effective API level where needed.

### 3.4 Logical device creation and descriptor indexing

`nr::Device::CreateLogicalDevice` at `0x6cd8f98` performs these steps:

1. Calls `GPUDetector::Detect`.
2. Calls `GetVulkanCapabilities`.
3. Calls `SelectGPUProfile`.
4. Logs `GPU: %s`, `recursos: %s` and `perfil: %s`.
5. Checks for `VK_KHR_swapchain`.
6. Requests `VK_EXT_descriptor_indexing` only when the device capability at offset `0x762` allows bindless, `NR_NO_BINDLESS` is unset, the driver lists the extension, and four required descriptor-indexing feature bits are reported.
7. Removes or refuses descriptor indexing otherwise.
8. Stores a maximum descriptor count from the reported limit at offset `0x468`.
9. Calls `vkCreateDevice`; on failure logs `vkCreateDevice: %d`.

**Bindless is optional.** A driver without descriptor indexing can still take the per-draw texture-set path. Mali and PowerVR profiles have bindless equal to 0. Adreno and Xclipse use it only when the device reports the required capabilities.

### 3.5 Bindless creation and fallback

`nr::Renderer::Impl::CreateBindless` at `0x6cba6e8`:

- Reads the device bindless limit at offset `0x468`.
- Computes table sizes and writes four counts at renderer offsets `0x10c8`, `0x10cc`, `0x10d0`, `0x10d4`.
- Caps the 2D table at `0x4000` entries and other tables at `0x400` entries.
- Fails early when the limit is below `0x200` entries.
- Creates bindless descriptor-set layouts and a pool.
- On success logs: `texturas bindless: tabela 2D %u, 1D/3D/cubo %u`.
- On failure returns false.

`nr::Renderer::Impl::Init` at `0x6cbfde4` calls `CreateBindless` only when device flag `0x464` is set. If creation fails, it logs `texturas bindless nao criadas; set de texturas por draw` and clears the flag. This proves a fallback to per-draw texture descriptor sets.

`nr::Renderer::Impl::CreateResourceLayouts` at `0x6cb9e0c` creates the base resource layouts before bindless creation. `Renderer::BindlessSlots(uint32_t)` is also exported. The exact per-draw descriptor count was not fully decoded.

### 3.6 Texture format handling

Verified strings and symbols include:

- `Renderizador: formato do host {} sem suporte para {} (formato do Xenos {}; faltam 0x{:X})`
- `textura %ux%u formato %d falhou`
- `textura %ux%u formato %d: memoria da GPU nao alocada (...)`
- `UploadTextureData`, `EnsureTextureReady`, `FreeTexture`, `GenerateMips`, `ReadTextureToCpu`, `SetTextures`, `CopyTargetToTexture`.

PES 2018 has capability flags for BC, ASTC, ASTC HDR and ETC2. The Mali profile sets `BC na CPU = 1`, showing that Mali uses a CPU BC path. The exact CPU decode target was not recovered. No explicit BC-to-ASTC transcoder was found in PES 2018 strings.

### 3.7 Rendering path conclusion

PES 2018 uses **one renderer with capability-gated paths**, plus a small per-GPU profile layer. Major switches are vendor/profile selection, bindless or per-draw texture sets, hardware BC or CPU BC, dynamic rendering and pipeline libraries where available, and format-feature checks.

Not verified: the full swapchain, render-pass and memory-allocation policy for every GPU family. The APK contains no device test results. Do not call Mali, PowerVR or Xclipse “supported” solely because PES 2018 recognises them.

---

## 4. PES 2018 Samsung and Mali compatibility analysis

### Exynos with Mali

- Mali is identified by ARM vendor ID `0x13B5` and Mali name matching.
- The Mali profile uses `shader = 2`, `sombra = 2`, `BC na CPU = 1`, `controles inteiros = 1`, `bindless = 0`, `sem pular draw = 1`.
- The no-bindless recipe asset matches this path.
- No separate Samsung-specific Mali branch was found. An Exynos Mali device should take the same path as another Mali device with the same capabilities.
- User report: PES 2018 runs better on Mali devices. This is user-reported runtime evidence, not an APK test result.

### Exynos with Xclipse

- Xclipse is recognised by Samsung vendor ID `0x144D` and/or an `xclipse` GPU-name substring.
- The Xclipse profile uses `shader = 3`, `sombra = 2`, `controles inteiros = 1`, bindless inherited from capability detection and BC on CPU inherited from BC capability.
- Xclipse does not force bindless off. It can use descriptor indexing when reported; otherwise it falls back to per-draw sets.
- No separate Samsung Xclipse driver or rendering workaround was found beyond recognition and profile selection.
- User report: better Samsung GPU compatibility. The report does not separate Exynos Mali from Exynos Xclipse, so it must not be attributed to only one of them.

### Samsung conclusion

Verified Samsung handling is: recognise Samsung/Xclipse vendor and name; select the Xclipse or Mali profile; use runtime feature and format checks; use bindless only if supported; use CPU BC fallback where needed. No Samsung-only driver, thermal rule or hidden rendering path was found.

---

## 5. PES 2018 thermal-limit implementation

### 5.1 UI and configuration

Verified in DEX and strings:

- Setting key: `temp_limit`.
- Labels: `38 °C`, `40 °C`, `42 °C`, `Sem limite: o celular decide.`
- Description: `Mais frio: baixa a resolução antes.`
- SharedPreferences default when reading the setting: `"40"`.
- The launcher appends `PES_TEMP_LIMIT=<value>`, `PES_DYNAMIC_RES=<0 or 1>`, `PES_FPS_LIMIT=<value>`, `PES_RENDER_SCALE=<value>` and supports `PES_PERF_HINT`.
- Native parsing of `PES_TEMP_LIMIT` converts the string to float and defaults to `0.0` when absent. A value less than or equal to zero disables the limit.
- The exact stored string for “Sem limite” was not decoded. It probably converts to 0.

### 5.2 Battery temperature callback

`com.pes2018.port.y2.onReceive` reads the `ACTION_BATTERY_CHANGED` extra `"temperature"`:

- It ignores values `<= -400` and the `INT_MIN` sentinel.
- It converts tenths of a degree Celsius to float by dividing by `10.0f`.
- It calls `PesActivity.nativeSetBatteryTemperature(float)`.
- It catches `UnsatisfiedLinkError`.

The JNI function is `Java_com_pes2018_port_PesActivity_nativeSetBatteryTemperature` at `0xe80450`. Native code references `/sys/class/power_supply/battery/temp` at `0xf11988`. The helper around `0xf1131c` returns a structure with temperature at offset `0x20`, read by the thermal controller. The priority between broadcast and sysfs reads was not fully decoded.

### 5.3 Native temperature controller

Verified function at `0xf382a4` in `libmain100.so`, called from `0xf326ec` once per frame. The temperature section is `0xf383e0`–`0xf386d0`.

Verified behaviour:

- `PES_TEMP_LIMIT` is at global `0x714a0d2c`; step index at `0x714a0d38`; dwell counter at `0x714a0d3c`.
- Initial step index is 0. Step range is 0 to 3.
- The counter increments on each call. Temperature is evaluated when the previous counter is at least `0x2c` (44), i.e. on the 45th call after reset, and only when battery temperature is greater than 0.
- On evaluation, the counter resets to 0.
- If battery temperature is `>= limit` and step is below 3, step increases by 1.
- If battery temperature is `<= limit - 1.5 °C` and step is at least 1, step decreases by 1.
- This gives **1.5 °C hysteresis** and a maximum of **three scale-reduction steps**.
- Step change log: `NativeRender: limite de temperatura ({:.0f} C): bateria em {:.1f} C, degrau {} -> {}`.
- Scale calculation uses base scale from renderer offset `0x48` and a tracked scale at global `0x714a0ce0`. The verified formula computes a target from base scale minus `0.125 × step`, clamped against the tracked scale. Each step is **12.5% of base scale**. Three steps give a maximum reduction of 37.5% of base (0.625× if base is 1.0).
- When the target differs from current scale by more than `0.001`, the renderer calls `nr::Renderer::SetRenderScale(float)` at `0x6ccb878` and logs `NativeRender: resolucao x{:.3f} -> x{:.3f} (limite de temperatura)`.
- Recovery exists at `0xf38674`: when temperature falls and the target rises, it calls `SetRenderScale` and logs `NativeRender: resolucao x{:.3f} -> x{:.3f} (temperatura abaixo do limite)`.

### 5.4 Call frequency

The caller at `0xf326ec` runs once per presented frame. The 45-call dwell is 45 frame updates: about 0.75 seconds at 60 fps and about 1.5 seconds at 30 fps. Exact pause behaviour was not decoded.

### 5.5 Android Thermal API, headroom and ADPF

Verified:

- **No** `getThermalHeadroom`, `THERMAL_HEADROOM`, `OnThermalStatusChangedListener`, `getThermalStatus` or `PowerManager` thermal status callback was found for PES 2018's temperature control.
- PES 2018 uses `BATTERY_CHANGED` and the native sysfs path for the temperature limit.
- PES 2018 uses Android ADPF `APerformanceHint` through `libandroid.so`: `getManager`, `createSession`, `updateTargetWorkDuration`, `reportActualWorkDuration`, `closeSession`, `setThreads`.
- `PES_PERF_HINT=0` disables performance hints. If symbols are unavailable, it logs that Android performance hints are unavailable.
- ADPF is used for performance hints, not as the temperature-limiting mechanism.

### 5.6 Other workload controls

PES 2018 contains additional workload logic:

- `PES_DYNAMIC_RES` enables a GPU-time dynamic resolution path.
- Function `0xf382a4` contains GPU-time and render-busy-time calculations.
- Strings/references exist for `Limite de FPS automatico: 30 (quadro em {:.1f} ms)`, `Limite de FPS automatico: 60 ({:.0f} fps no teste)` and GPU ms reporting.
- `PES_FPS_LIMIT` is present.
- Two recipe assets exist: normal and no-bindless.

The exact interaction between the thermal scale and GPU-load/FPS paths was only partly decoded.

### 5.7 Root and vendor behaviour

- No root requirement exists in the temperature path. A battery broadcast and `/sys/class/power_supply/battery/temp` read are rootless.
- No vendor-specific thermal threshold was found. Thresholds come from the user setting.
- Whether battery temperature rises differently on Adreno, Mali and Xclipse cannot be answered from the APK.
- Default setting: 40 °C. User values: 38, 40, 42 or no limit.

### 5.8 What plausibly explains the heat gap

Verified implementation differences in PES 2018: closed-loop battery temperature control with a default 40 °C limit; up to three 12.5% render-scale reductions with hysteresis and recovery; separate GPU-load dynamic resolution and automatic FPS-limit logic; ADPF hints; and a different renderer/game workload.

The reported 38 °C result is plausibly a combination of **lower workload** and **earlier, temperature-driven workload reduction**. It is not proof of better per-frame efficiency. No FPS, frame-time, draw-call or resolution measurements were supplied.

---

## 6. PES 2017 `tfix30` graphics architecture

### 6.1 Source and baseline mismatch

- `tfix30` commit `db789cc` adds only `baseline/BASELINE.md` and the baseline APK on top of `main` at `1a34dba`.
- `baseline/BASELINE.md` identifies the APK as the older `PES2017-tfix11-halfstep-LS-DPAD-DISABLED-unsigned.apk`.
- Baseline `libpes17.so` contains `PES17_MALI_COMPAT`, `mali compatibility`, `PES17_BC_ASTC`, `PES17_HEAT_SCALE`, `PES17_LOAD_SCALE`, `PES17_DYNAMIC_SCALE`, `PES17_FORCE_BC_HW` and `PES17_FPS_LIMIT` strings.
- The current `tfix30` source tree does **not** contain `runtime/gpu/vulkan/mali_compat.cpp`, `mali_compat.h`, `descriptor_limits.h` or `TempSampler.kt`.
- The source tree does contain `bc_decoder`, `dynamic_scale.h`, the `pipeline.cpp` Adreno workaround and BC/ASTC code.

**Conclusion:** the source at `tfix30` and the preserved baseline APK are not the same build. The project must decide which artifact is authoritative before implementation.

### 6.2 Vulkan device creation — `runtime/gpu/vulkan/pipeline.cpp`

`vk::pipeline::CreateDevice`:

- Requests `robustBufferAccess`, `textureCompressionBC`, `textureCompressionASTC_LDR`, `occlusionQueryPrecise` and `samplerAnisotropy` when supported.
- Disables hardware BC on Adreno vendor `0x5143` by default when the Adreno workaround is active, due to black/missing-geometry flicker.
- Supports `PES17_FORCE_BC_HW=1` and `PES17_ADRENO_BC`.
- Checks ASTC 4×4 UNORM/sRGB sampled, linear and transfer-destination features.
- Checks BC1–BC5 format features individually.
- Adds optional extensions only when reported: image format list, depth/stencil resolve, properties2, maintenance1, non-seamless cubemap, dynamic rendering, extended dynamic state, pipeline library, graphics pipeline library, device fault, global queue priority.
- Supports legacy fallback when dynamic rendering or extended dynamic state is missing.
- Forces static depth/stencil state on Qualcomm by default unless `PES17_DYNAMIC_DEPTH_STATE=1`.
- Calls `vkCreateDevice`; retries without queue priority if priority is refused.

This is a strong, portable device-creation path. It is not Adreno-only.

### 6.3 Descriptor layouts — `pipeline.cpp::CreateSetLayouts`

- Constant set 0: five `VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC` blocks.
- Texture set 1: **32** `VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER` bindings, numbered 0–31.
- Arena set 2: one `VK_DESCRIPTOR_TYPE_STORAGE_BUFFER_DYNAMIC` binding.
- Pipeline layout uses all three sets and two push-constant ranges.
- Shaders declare only the slots they sample, but the layout declares all 32 slots.

No code in `tfix30` reads `maxPerStageDescriptorSamplers`, `maxPerStageDescriptorSampledImages`, `maxDescriptorSetSamplers`, `maxDescriptorSetSampledImages` or `maxPerStageResources` to reduce this number. `presenter.cpp` only prints `maxPerStageDescriptorSamplers` in diagnostics.

### 6.4 Texture format support

Verified in `texture_formats.cpp` and `bc_decoder.cpp`:

- Direct mappings include R8, R8G8, RGBA8, R5G6B5, A2B10G10R10, R4G4B4A4, R16/R16G16/R16G16B16A16, float formats and BC1–BC5.
- Unsupported formats return `VK_FORMAT_UNDEFINED`.
- `texture_cache.cpp::UploadData` fails with “no Vulkan equivalent for the format” when no mapping exists.
- `bc_decoder.cpp` handles BC1–BC5. It does not implement BC6H/BC7, ETC1/ETC2 or direct ASTC source decoding in this path.
- CPU fallback decodes BC textures to RGBA8 by default.
- BC1/BC2/BC3 to ASTC 4×4 exists only when `PES17_BC_ASTC` or `PES17_BC1_ASTC` is set and ASTC sampling is reported. It is a prototype, not default.
- `DecodeInSoftware` selects software decode when `PES17_FORCE_BC_DECOMPRESS` is set, hardware BC is disabled, the specific format is unsupported, or Adreno is in narrow mode for BC1.
- Upload checks image limits; `Initialise` reads `maxImageDimension2D`.

### 6.5 Renderer, render passes and fallback

Verified:

- Dynamic rendering and extended dynamic state are used when supported.
- Legacy Vulkan 1.1 fallback uses classic render passes and static pipeline states when needed.
- `PES17_FORCE_LEGACY_RENDERING` forces legacy.
- `PES17_STATIC_DEPTH_STATE` forces static depth/stencil state; Qualcomm defaults to it.
- MSAA selection checks device support and `PES17_NO_MSAA`; fallback exists.
- Render-target code includes subpass dependencies for tile-based GPUs.
- Pipeline cache keys include vendor, device, driver and cache UUID.
- Queue priority is optional and checked against listed priorities.

### 6.6 PES 2017 thermal and performance control

Verified in `dynamic_scale.h`, `renderer.cpp`, `renderer_frame.cpp`, `renderer_targets.cpp`, `GameActivity.kt`, `jni.cpp` and `perf.cpp`:

- `PES17_DYNAMIC_SCALE` enables both heat and load rules.
- `PES17_HEAT_SCALE` enables heat; `PES17_LOAD_SCALE` enables GPU-pass-time load.
- `Controller::ThermalCeiling()` uses `PowerManager.THERMAL_STATUS_*` values 0–6 with `kQuarters[7] = {0, 0, 1, 2, 4, 4, 4}`:
  - NONE/LIGHT: no cut.
  - MODERATE: quarter of range to floor.
  - SEVERE: half.
  - CRITICAL and above: full range to floor.
- Floor is 8/16 = 0.5; ceiling is player scene scale.
- Heat rule lowers immediately when status is high. Without the load rule, it can step up after two recovery windows.
- Load rule uses 90-frame windows, two-window cooldown, three calm windows before step up, and a fast rule for sudden heavy scenes.
- Thermal status reaches native through `GameActivity.watchThermalStatus()` → `NativeBridge.nativeSetThermalStatus` → `jni.cpp::nativeSetThermalStatus` → `vk::renderer::SetThermalStatus`.
- `PES17_TEMP_LIMIT`, `nativeSetDeviceTemperature` and battery feedback are **not** in `tfix30` source. They were added on the separate `tfix22` branch in commit `6a334a9`.
- `GameActivity.getDeviceTemp()` and `getBatteryStats()` read thermal zones and battery temperature for the HUD only.
- `GameActivity` enables `window.setSustainedPerformanceMode(true)` unless a `no_sustained` marker file exists. This is not a cooling API.
- `runtime/android/perf.cpp` uses ADPF `APerformanceHint` sessions and Android 16 graphics-pipeline support. It does not use `getThermalHeadroom`.
- No `getThermalHeadroom` or `THERMAL_HEADROOM` use exists in current Android/runtime source.

### 6.7 Device profile logic

Verified in `DeviceProfile.kt`:

- High: scene 75%, MSAA on, FSR off, 60 FPS, heat rule on, load rule off.
- Medium: scene 75%, MSAA on, FSR on, 60 FPS, heat rule on.
- Low: scene 60%, MSAA off, FSR on, 30 FPS, low-memory, heat rule on.
- GPU tiers come from GL renderer strings. Mali and Xclipse names are recognised, but a tier is only a starting preset.
- Low/Medium presets are unmeasured, as source comments state.

---

## 7. Exact PES 2017 compatibility gaps

| Gap | Verified evidence | Status |
|---|---|---|
| Fixed 32 combined samplers | `bindings.h::kTextureSlots = 32`; `CreateSetLayouts` creates 32 bindings; no limit query | **Verified source gap.** Runtime crash cause **unconfirmed hypothesis** |
| No descriptor-indexing bindless path | No `VK_EXT_descriptor_indexing` or bindless code in `tfix30` runtime | Verified source gap |
| Narrow texture format coverage | BC1–BC5 plus listed uncompressed formats; no BC6H/BC7/ETC mapping; unsupported returns undefined | Verified; unsupported textures fail upload |
| BC fallback not automatic on all GPUs | Adreno BC off by default; Mali uses hardware BC when supported; ASTC transcode opt-in | Verified |
| `mali_compat` implementation mismatch | Baseline APK has `PES17_MALI_COMPAT` strings; current `tfix30` source lacks `mali_compat.*` | Verified artifact mismatch |
| Thermal rule has no temperature target | `dynamic_scale.h` uses OS thermal status only; battery/thermal zone readings are HUD-only | Verified |
| Sustained performance mode can work against cooling | `GameActivity` enables it by default | Verified source behaviour; effect unmeasured |
| No thermal headroom API | No `getThermalHeadroom` code found | Verified for current source |
| Device limits reported but not used for layout adaptation | `presenter.cpp` prints the limit; `pipeline.cpp` does not clamp | Verified |
| Vendor-specific static-state choice | Qualcomm defaults to static depth/stencil state | Verified |
| Prior engine changes lacked device validation | v71 Adreno 830 failure; most changes host-tested only | Verified from history |

---

## 8. Previous failed attempts and lessons

### Chronological record

| Date / commit | Change | Verification | Classification |
|---|---|---|---|
| Baseline APK `tfix11` | Older native engine with `mali_compat`, dynamic scale, BC ASTC prototype | Preserved baseline; user reports works only on Snapdragon/Adreno | Verified working on user Adreno; **verified not working** on user Mali/PowerVR/Xclipse |
| `04c3006` | Read GPU capabilities into one struct | Host tests | Source work verified; no device evidence |
| `a434492` | GPU profile database and matcher | Host tests | Inconclusive on device |
| `4432fa3` | Route matched GPU profile to engine options | Host tests | Inconclusive on device |
| `55ab589` (`tfix20`) | Recognise PowerVR and Xclipse; GPU page | Unit tests | Recognition verified; **not rendering proof** |
| `e458627` | Wider profile database and universal driver import | Host tests | Inconclusive; device-untested |
| `6a334a9` | `TempSampler.kt`, `PES17_TEMP_LIMIT`, native temperature ceiling; UI Off/42/40/38 | 247 host checks; **no device run** | Inconclusive; source only on tfix22 line |
| `78dd925` | `descriptor_limits.h`; clamp slots from device limits; refuse excess shader slots | Native tests 34/34; build passed | Verified source fix; **no device validation** |
| `096f0ee` | Adreno uses native BC by default; old software decode becomes opt-in | Host tests; no device | **Suspected risky regression candidate** |
| `1b4c873` | Deferred render-target retire ring | Host tests 21 checks | Inconclusive; high-risk lifetime change |
| `559c600` | Crowd atlas protection; sun-shadow skip switch | Host tests | Inconclusive on device |
| `c36acb0` | GPU profile improvements; Adreno fallback fix; Mali-G52 correction | 822 Android tests; 33/33 native; APK `7285e34e…` | Host-tested only; values mostly unmeasured |
| `418f0dd`, `d93c9c2`, `ebdf75c`, `61467f3` | Driver loader restore, engine relink, v69/v70/v71 packaging | Host tests; APK artifacts | **v71 later failed on Adreno 830** |
| `31899fd` | v72 ships v64 engine (`6a334a9`), removes 120 FPS | Commit message: v64 runs Kick Off; v71 stops presenting frames | **v64 success / v71 failure** documented |
| `4f696d4` | Restores v71 build and 120 FPS option | Revert of v72 packaging | State restored to failing v71 engine |
| `bf134ca` (`artifact-apk`) | APK artifact `PES2017-debug-7285e34e.apk` | Artifact only | No device evidence in repository |
| `cf1b302`, `7be7b0b` (v73/v74) | Diagnostics only: lifecycle, per-process logs, logcat snapshot, heartbeat | 874 unit tests; no device | Cause still not established |

### The Adreno 830 failure

Earlier handoff and diagnostics records state:

- Four Kick Off runs on Adreno 830 started the engine fully: Vulkan instance, Adreno 830 renderer, swapchain `2510x1156`, 384 MB arena, pipeline prewarm `41 → 48 of 174`.
- No frame was presented: `pacing: 0 swaps`.
- Each run paused 1.2–2.3 seconds after surface creation.
- No `VK_ERROR`, no device-lost line, no crash, no `fail` event.
- Status stayed at `Loading`. Engine log ended with `android: paused`, written only by the activity's `onPause`.
- Earlier reports filtered `logcat` to the exporting process, so the `:game` process logcat was missing.
- The v72 commit states that the pinned v64 engine at `6a334a9` runs Kick Off on the same Adreno 830, while v71 stops presenting frames.
- The exact cause was **not established**. v74 added logging but no fix.

### Candidate causes between v64 and v71

The runtime diff from `6a334a9` to `61467f3` touched 31 files and added about 1,576 lines. Changes include native BC default flip on Adreno (`096f0ee`), descriptor limit clamp (`78dd925`), render-target retire ring (`1b4c873`), crowd/sun-shadow changes (`559c600`), driver loader restore (`418f0dd`), engine relink (`c3bbbba`, `74e24d7`, `d93c9c2`), pipeline/presenter/target/JNI changes, and 120 FPS/output-rate changes.

Each is a **hypothesis**. None is a confirmed root cause.

### Why these changes were unsafe

1. Several independent engine changes landed before one was proven on a device.
2. The engine was relinked from regenerated sources in the same build.
3. Adreno's known BC workaround was reversed by default.
4. Descriptor, target-lifetime, presenter and output-rate changes were combined.
5. No game-process lifecycle or logcat capture existed to attribute the failure.
6. Most GPU profile and driver changes had no measured device values.
7. Rollback existed at APK level, not single-change level.

**Lesson:** keep the working Adreno path, make one isolated change per build, add diagnostics before changing rendering, and reject any build that fails Snapdragon startup or first-frame presentation.

---

## 9. GPU compatibility matrix

| GPU family | PES 2017 current status | PES 2018 reported status | Verified APK evidence | Priority |
|---|---|---|---|---|
| Qualcomm Adreno / Snapdragon | Works on user's Snapdragon 8 Elite; other models not listed | Works on Snapdragon | Adreno profile; descriptor indexing if supported; hardware BC default in PES2018; feature checks | **Preserve existing behaviour** |
| ARM Mali — non-Samsung | Does not work per user | “Runs better on Mali devices” per user | Mali vendor `0x13B5`; profile: BC on CPU, integer controls, no bindless, do not skip draws; no-bindless recipe asset | Very high |
| Samsung Exynos with Mali | Does not work per user | Included in Samsung report, not separated | Same ARM Mali path; no Samsung-only Mali code | Very high |
| Samsung Exynos with Xclipse | Does not work per user | Better Samsung compatibility reported; Xclipse-specific result not separated | Vendor `0x144D` / `xclipse`; Xclipse profile; bindless optional | Very high |
| Imagination PowerVR | Does not work per user | Actual PES 2018 support not established | Vendor `0x1010` / `powervr`; PowerVR profile; no vendor-specific renderer found | Very high |
| Unknown/other Vulkan GPU | Unknown | Unknown | `Vulkan generico` profile; feature checks; bindless optional | Medium |

**Rule:** do not mark a GPU family supported because its vendor or name is recognised. Support needs successful instance, device, resource, shader, pipeline, swapchain, first frame and sustained play on real hardware.

---

## 10. Thermal/performance comparison

### Verified comparison

| Topic | PES 2017 tfix30 | PES 2018 |
|---|---|---|
| Temperature source | Android `PowerManager` thermal status only | Battery broadcast and sysfs battery temperature |
| Temperature target | None in tfix30 source | UI setting; default `"40"` °C |
| Thresholds | Thermal-status levels; `kQuarters` table | Compare at setting; +1 at `>= limit`; −1 at `<= limit - 1.5 °C` |
| Hysteresis | Status-level/window rules | 1.5 °C; 45-call dwell |
| Resolution control | Scene scale 0.5–1.0 in sixteenths; floor 8/16; ceiling by thermal status | Render scale 0.125-of-base steps, step 0–3; max 3-step cut; separate GPU-load path |
| Recovery | Controller windows and status drop | Step down after cooling; `SetRenderScale` recovery log |
| FPS control | Player limit 30–60; no automatic FPS limiter in tfix30 | `PES_FPS_LIMIT` and automatic FPS-limit strings/paths |
| ADPF | `APerformanceHint` sessions; Android 16 graphics-pipeline session | `APerformanceHint` work-duration reporting; `PES_PERF_HINT` |
| Thermal headroom | Not used | Not used in inspected code |
| Sustained performance mode | Enabled by default unless marker file | Not found in inspected DEX |
| Root | No root needed | No root needed |

### User-reported observations

- PES 2017 reaches about 57–65 °C on the user's Snapdragon 8 Elite phone.
- PES 2018 rarely exceeds about 38 °C on the same phone.
- No FPS, frame time, resolution, draw-call, memory or GPU-frequency numbers were provided.

### Interpretation

- **Verified:** PES 2018 has a direct battery-temperature loop with default 40 °C target and up to 37.5% base-scale reduction. PES 2017 does not.
- **Verified:** PES 2017 waits for OS thermal status. PES 2018 has extra dynamic-resolution and automatic-FPS logic.
- **Hypothesis:** the gap likely comes from earlier intervention, lower resolution/FPS and different game workload.
- **Unknown:** how much is true efficiency improvement. Matched measurements are needed.

---

## 11. Proposed architecture

### Design principles

1. **Adreno first:** existing working Adreno behaviour stays default.
2. **Capabilities before names:** rendering features come from limits, extensions and format queries.
3. **Diagnostics before behaviour:** first build records state without changing rendering.
4. **One change per build:** each change is isolated and revertible.
5. **No universal hard-coded CPU frequencies:** no Snapdragon-specific clock/core controls.
6. **No root:** use public Android APIs and app-visible thermals.

### Components

1. **Capability report:** vendor/device/driver/API, extensions, features, limits, format support, descriptor limits, selected path, swapchain, pipeline failures, thermal status/source/value, ADPF availability, FPS/frame time/CPU load.
2. **Pure descriptor policy:** compute slot capacity from all relevant limits; keep 32 on capable devices; do not change Adreno default; refuse only excess shader slots.
3. **Pure texture policy:** decide hardware BC, CPU BC, ASTC or unsupported per format; keep ASTC opt-in until Mali validation; add diagnostics.
4. **Thermal controller:** keep OS thermal-status rule; add optional temperature limit with hysteresis, dwell, bounded steps and recovery; use Android headroom/ADPF where available; no vendor-specific clocks.
5. **Vendor test gates:** Adreno first, then Mali, Xclipse, PowerVR.

---

## 12. Staged implementation plan

### Stage 1 — Regression protection

- Preserve `tfix30` baseline commit and APK hash.
- Record source-tree and native-library hashes.
- Resolve the baseline mismatch and choose the authoritative artifact.
- Startup smoke tests: install, launch, engine load, Vulkan instance/device/swapchain/renderer, KICK OFF first presented frame.
- Snapdragon tests: primary Snapdragon 8 Elite/Adreno 830 and at least one older Adreno.
- Rollback conditions: no first frame; `pacing: 0 swaps`; early pause; `vkCreateDevice`/swapchain failure; crash/device lost; hash mismatch; any Adreno startup regression.

### Stage 2 — Diagnostics only

Add read-only diagnostic mode that records vendor/device/driver/API, extensions, features, limits, format support, descriptor limits, texture route, render path, swapchain, pipeline failures, thermal status/temperature source/value, FPS/frame time/CPU load. Diagnostics must not alter rendering.

### Stage 3 — GPU capability architecture

- Move shared decisions into pure, testable helpers.
- Keep current Adreno path default.
- Add descriptor-limit handling only after diagnostics.
- Log and safely skip shaders above the allowed slot count.

### Stage 4 — Cross-GPU compatibility

- **Mali:** verify descriptor limits, dynamic/legacy rendering, BC/ASTC detection, CPU BC fallback; no unmeasured performance presets.
- **PowerVR:** verify device creation, formats and render-pass path; neutral profile until measured.
- **Xclipse:** verify detection/capabilities; bindless optional; per-draw fallback.
- Each behind a switch/capability check; Adreno tests first.

### Stage 5 — Thermal optimization

- Keep thermal-status controller.
- Add optional temperature-limit setting, default off until validated.
- Use PES 2018 pattern: fixed dwell, down at threshold, recover at limit minus hysteresis, cap reductions, log both.
- Add thermal-headroom/ADPF hints where available; no vendor clock tables.
- Keep FPS limit, dynamic resolution, frame pacing and worker scheduling separate.
- Tune recovery to avoid oscillation/stutter.

### Stage 6 — Validation

Use the real-device matrix in section 16. Do not merge a cross-GPU path until one device of that family passes startup, first frame, match loading and sustained gameplay.

---

## 13. Exact source files and functions likely to change

| File | Function / area | Use | Stage |
|---|---|---|---|
| `runtime/gpu/vulkan/pipeline.cpp` | `CreateDevice`, `CreateSetLayouts`, `Initialise`, format checks | Descriptor capacity, BC/ASTC checks, diagnostics | 2–4 |
| `runtime/gpu/vulkan/bindings.h` | `kTextureSlots`, layout constants | Only if descriptor count/layout changes | 3–4 |
| New `descriptor_limits.h` | limit selection | Proposed; exists on earlier `tfix22`, not `tfix30` | 3 |
| `runtime/gpu/vulkan/texture_cache.cpp` | `UploadData`, `DecodeInSoftware`, `DecodeBc`, `AstcWanted`, descriptor pool/writes | BC/ASTC fallback, diagnostics | 3–4 |
| `runtime/gpu/vulkan/texture_formats.cpp` | `VulkanFormatFor`, `SrgbFormatFor`, `HostSwizzleFor` | Format coverage/diagnostics | 3–4 |
| `runtime/gpu/vulkan/bc_decoder.cpp/.h` | `Decompress`, `TranscodeToAstc` | CPU BC and optional ASTC | 3–4 |
| `runtime/gpu/vulkan/renderer_pipelines.cpp` | pipeline creation/shader validation | Refuse/log excess texture slots | 3 |
| `runtime/gpu/vulkan/renderer.cpp/.h` | init, dynamic-scale setup | Temperature setup/diagnostics | 2, 5 |
| `runtime/gpu/vulkan/renderer_state.h` | thermal/scale state | Add temperature state | 5 |
| `runtime/gpu/vulkan/renderer_frame.cpp` | per-frame update | Feed temperature/status | 5 |
| `runtime/gpu/vulkan/renderer_targets.cpp` | `ApplySceneScale`, target lifetime | Scale changes, safe retirement | 5 |
| `runtime/gpu/vulkan/dynamic_scale.h` | `Controller::ThermalCeiling`, `Frame`, `Note` | Temperature ceiling/hysteresis/recovery | 5 |
| `runtime/gpu/vulkan/renderer_draw.cpp` | draw filtering/sun-shadow switch | Only if approved later | Future |
| `runtime/gpu/vulkan/presenter.cpp` | device/swapchain diagnostics | Capability report | 2 |
| `runtime/android/jni.cpp` | `nativeSetThermalStatus`, new temperature setter | Pass values to native | 2, 5 |
| `runtime/android/perf.cpp` | ADPF hint session/scheduling | Hints, no hard-coded clocks | 5 |
| `runtime/android/driver.cpp`, `gpu_probe.cpp` | driver/probe reporting | Diagnostics only | 2 |
| `GameActivity.kt` | `watchThermalStatus`, `applyOptions`, lifecycle | Temperature sampling/settings/diagnostics | 2, 5 |
| `Prefs.kt`, `DeviceProfile.kt` | graphics/thermal prefs | Temperature setting/defaults | 5 |
| `NativeBridge.kt` | JNI declarations | Temperature setter | 5 |
| New `TempSampler.kt`-style helper | temperature source selection | Rootless sampling | 5 |
| `ImageSettingsActivity.kt`, layouts, strings | temperature UI | 38/40/42/off | 5 |
| `tests/` and Android JVM tests | pure logic tests | Descriptor/thermal/format/profile coverage | 1–6 |
| `tools/verify_apk.sh` | package verification | Hash/library checks | 1, 6 |

The earlier `tfix22` branch has useful reference implementations in `descriptor_limits.h`, `TempSampler.kt`, `dynamic_scale.h`, `mali_compat.h` and `GpuProfiles.kt`. They are not in `tfix30` and must be re-reviewed.

---

## 14. Regression and rollback strategy

- Keep `baseline/PES2017-tfix30-base-unsigned.apk` unchanged forever.
- Record baseline SHA-256, size, package and version in every build report.
- Keep every new build as a separate output with its own hash.
- Freeze the native engine for diagnostic stages unless authorised.
- Use a separate switch per new path; default to existing Adreno path.
- Land one isolated change per build.
- Compare `libpes17.so` and assets against the source tree.
- Keep previous working APK/config for immediate rollback.
- Roll back if Snapdragon shows: startup failure, no first frame, early pause/return, Vulkan device/swapchain failure, device lost/crash, zero swaps, baseline/package mismatch.
- For thermal changes, roll back if recovery fails, scale oscillates, or FPS stability worsens past the agreed threshold.

---

## 15. Automated testing plan

### Native host tests

- **Descriptor policy:** 32 kept when all limits >=32; 16 when each of five limits is 16; `maxPerStageResources - 6`; zero slots; Adreno 32-slot default unchanged.
- **Thermal controller:** disabled at 0/absent; step down; hysteresis band; dwell; max three steps; recovery; invalid/zero temperature; interaction with thermal-status ceiling.
- **Texture policy:** hardware BC; CPU decode; ASTC only when enabled/supported; unsupported format; BC1–BC5 mapping; max image dimension.
- **Capability/profile:** vendor IDs, Xclipse/PowerVR names, profile flags, no Adreno default change.

### Kotlin/JVM tests

- Temperature preference defaults/values.
- Environment string construction.
- Battery temperature conversion and invalid filtering.
- Thermal source selection.
- Settings persistence.
- Existing graphics presets unchanged.

### Build/package checks

- Native compile succeeds.
- Host tests pass.
- APK built only when stage allows.
- Package/native hashes recorded.
- Baseline hash unchanged.
- No Adreno default changed unless test enables it.

**Pass criteria:** all new pure-logic and existing tests pass; no Adreno default change; reproducible build; baseline hash unchanged.

---

## 16. Real-device testing plan

No device was available.

### Devices

1. Snapdragon 8 Elite / Adreno 830 — primary regression device.
2. Other Adreno 6xx/7xx if available.
3. Non-Samsung ARM Mali.
4. Samsung Exynos Mali.
5. Samsung Exynos Xclipse.
6. PowerVR if accessible.

### Steps

1. Install and verify package/version/hash.
2. Launch and reach engine start.
3. Confirm Vulkan instance, physical/logical device, renderer, swapchain, pipeline prewarm.
4. Start Kick Off and confirm `swaps > 0`.
5. Load a match and play at least 5 minutes.
6. Run at least 30 minutes sustained with same settings.
7. Run a cool-start thermal session until limit acts.
8. Cool and verify scale recovery.
9. Record temperature, FPS, frame time, memory, scale and logs.
10. Repeat with limit on/off where possible.

### Pass/fail criteria

- **Startup:** first presented frame without crash/forced pause. Fail on `pacing: 0 swaps`.
- **Match:** Kick Off and match load without device lost/renderer error.
- **Sustained:** 30 minutes without crash, device lost, black-frame sequence or unbounded memory growth.
- **Frame stability:** proposed targets: 60 FPS target p99 below 25 ms; 30 FPS target p99 below 40 ms; no regular stalls above 250 ms.
- **Thermal:** battery temperature settles near configured limit within hysteresis band.
- **Recovery:** after cooling below limit minus hysteresis, scale recovers within bounded calls without oscillation.
- **Snapdragon regression:** any startup/first-frame failure on primary Adreno is an automatic fail.

---

## 17. Expected performance and thermal trade-offs

| Change | Expected benefit | Cost/risk |
|---|---|---|
| Descriptor limit clamp | Prevents strict-driver layout rejection; keeps 32 slots on capable Adreno | Shaders above limit refused/skipped until slot compaction; possible missing draws |
| Optional bindless | Fewer descriptor updates on capable GPUs | Needs descriptor-indexing checks; descriptor memory; fallback must stay tested |
| CPU BC decode | Works without hardware BC | CPU cost and memory traffic; RGBA8 uses more memory; may add heat |
| BC-to-ASTC | Less memory/bandwidth than RGBA8 on ASTC-capable Mali | Transcode time/cache cost; prototype; unvalidated on Mali |
| Dynamic resolution | Large GPU-load reduction, roughly with pixel area | Lower sharpness; shimmer if changed often; needs hysteresis/recovery |
| FPS limit | Proportional GPU/CPU work reduction | Less smooth motion; possible input-latency cost at 30 FPS |
| Temperature limit | Earlier cooling before OS throttling | Lower resolution/possible lower FPS; needs hysteresis/recovery |
| ADPF hints | Better scheduler awareness | Not a cooling mechanism; may improve performance and power |
| Sustained performance mode | Steadier clocks on some devices | Can hold clocks high and work against cooling; test/possibly optional |
| Vendor driver imports | Could add missing compatibility | High risk; not a substitute for renderer fixes; keep out of default path |

No speedup or temperature improvement is claimed. No measurements were taken.

---

## 18. Dependencies and tooling

### Existing project stack

- C++ native runtime with Vulkan and SDL integration.
- Android NDK/CMake native build.
- Kotlin Android application with Gradle.
- Existing native tests under `tests/` and Android JVM tests.
- Existing switches such as `PES17_DYNAMIC_SCALE`, `PES17_HEAT_SCALE`, `PES17_LOAD_SCALE`, `PES17_FORCE_LEGACY_RENDERING`, `PES17_FORCE_BC_HW` and `PES17_ADRENO_BC`.

### Investigation tools

Read-only analysis used `dexdump`, `aapt2`, `readelf`, `strings`, Python with `capstone` and `pyelftools` under `/tmp/pycap`, helper scripts in `/tmp/pes2018-investigation`, and the bare history clone `/tmp/pes2017-history.git`. Java was not available. No new runtime dependency is required.

### External references

- Android ADPF: `https://developer.android.com/games/optimize/adpf`
- ADPF thermal: `https://developer.android.com/games/optimize/adpf/thermal`
- Android NDK thermal: `https://developer.android.com/ndk/reference/group/thermal`

### Device tooling for later validation

`adb`, `logcat`, `dumpsys thermalservice`, `dumpsys power`, app diagnostics export, `/sys/class/thermal/thermal_zone*/type` and `temp`, battery temperature broadcast or `/sys/class/power_supply/battery/temp`.

---

## 19. Confidence level for every major finding

| Finding | Confidence | Evidence | Remaining uncertainty |
|---|---|---|---|
| Baseline APK hash, size, package, version | **High** | Calculated against preserved file and `BASELINE.md` | None |
| `tfix30` source and baseline APK are different implementations | **High** | Baseline strings vs source tree; `BASELINE.md` names older build | Which artifact is authoritative |
| PES 2018 metadata, hashes, libs, assets | **High** | Direct extraction and hashing | None |
| PES 2018 vendor/name detection and profiles | **High** | Disassembly of `IdentifyVendor`, `SelectGPUProfile`, `DescribeProfile` | Some profile field meanings partly traced |
| PES 2018 optional bindless + per-draw fallback | **High** | `CreateLogicalDevice`, `CreateBindless`, `Init`, logs, `NR_NO_BINDLESS` | Exact per-draw slot count |
| No Samsung-only rendering path in inspected code | **Medium–High** | Vendor/name checks and profiles only | Obfuscated/unlabelled code may exist |
| PES 2018 actual rendering on Mali/PowerVR/Xclipse | **Low/unknown from APK** | No device logs in APK | User reports better Mali/Samsung performance but no models/settings |
| PES 2018 UI default `"40"`, options 38/40/42/off | **High** | DEX `getString("temp_limit", "40")` and label strings | Exact “Sem limite” stored value |
| PES 2018 battery callback to JNI | **High** | DEX `y2.onReceive`, JNI symbol | Priority vs sysfs |
| PES 2018 thresholds, hysteresis, dwell, scale steps | **High** disassembly; **Medium** timing | Region `0xf383e0`–`0xf386d0`, logs | Pause cadence |
| No Thermal API/headroom in inspected PES 2018 code | **Medium–High** | DEX/native string and symbol search | Vendor libs/unlabelled code |
| PES 2018 uses ADPF performance hints | **High** | `APerformanceHint_*`, `PES_PERF_HINT` | Full scheduling policy |
| PES 2017 fixed 32 combined samplers without clamp | **High** | `bindings.h`, `pipeline.cpp::CreateSetLayouts` | Runtime effect unverified |
| 32-slot layout can break a 16-slot driver | **Hypothesis/Medium** | Vulkan minimum 16 | No device failure observed here |
| PES 2017 texture coverage BC1–BC5; ASTC opt-in | **High** | `texture_formats.cpp`, `bc_decoder.cpp`, `texture_cache.cpp` | Frequency of affected textures not measured |
| PES 2017 thermal rule uses OS status, not battery temp | **High** | `dynamic_scale.h`, `GameActivity.kt`, `jni.cpp` | Temperature per status unmeasured |
| PES 2017 sustained performance mode on by default | **High** | `GameActivity.kt` | Effect on 57–65 °C unmeasured |
| Earlier temp implementation device-unverified | **High** | Commit `6a334a9` records host tests, no phone | None |
| v71 failed on Adreno 830 with no presented frame | **Medium–High** | Handoff/diagnostics records from `31899fd`, `cf1b302`, `7be7b0b` | Original device report not in workspace |
| v64 at `6a334a9` ran Kick Off on Adreno 830 | **Medium** | Stated in commit `31899fd` and handoff | Raw device log not re-examined |
| Exact cause of v71 Adreno 830 failure unknown | **High** | Diagnostics records say cause not established | Candidate changes are hypotheses |
| Capability-based fixes can preserve Adreno default | **Design hypothesis/Medium** | Source evidence | Needs staged device tests |
| Proposed staged plan is safe | **Planning proposal** | Based on verified failures/gaps | No implementation/runtime validation yet |

### Main unresolved unknowns

1. Which GPU families PES 2018 truly renders on, beyond user reports.
2. PES 2018's exact CPU texture format for “BC na CPU”.
3. Full interaction between temperature limit, GPU-load dynamic resolution and automatic FPS limit.
4. Exact cause of the Adreno 830 v71 failure.
5. Whether fixed 32 slots actually cause PES 2017 startup failure on Mali, PowerVR or Xclipse.
6. Real performance/heat difference at equal FPS, resolution and quality.
7. Which artifact is the future baseline: tfix30 source tree or native engine inside baseline APK.

**No implementation should start until the baseline mismatch is resolved, diagnostics are added, and the working Adreno 830 path is protected by a startup/first-frame gate.**
