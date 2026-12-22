# Stage 2 handoff: battery temperature limit (2026-12-22)

Read NEXT_AGENT_HANDOFF_STAGE1.md first: its repository rules, protected items and
final-APK-only policy still apply. Base of this work: 67aef27.

## PES 2018 reference, as read from its code
- Launcher setting "Limite de temperatura": None / 42 / 40 / 38 C, default 40,
  saved in SharedPreferences, passed to the engine as PES_TEMP_LIMIT.
- Source: ACTION_BATTERY_CHANGED temperature (battery, not CPU/GPU).
- Native code (libmain105.so): counts one-second windows of rendering; every 45th,
  with a reading above 0: at or above the limit, one step down (max 3); at or below
  limit - 1.5 C, one step up. A step is 0.125 of render scale. Floor 0.5 (0.375 if
  the chosen scale is already 0.5 or less); its PES_DYNAMIC_MIN can override it.
- Over the cap the scale drops at once; with dynamic resolution off it also
  returns at once.

## PES 2017 implementation
- runtime/gpu/vulkan/temp_limit.h (policy), tests/temp_limit_test.cpp
- dynamic_scale.h SetLimit(); renderer*.cpp; jni.cpp nativeSetBatteryTemperature
- Settings > thermal section, Prefs.tempLimit, strings in all 8 locales, env PES17_TEMP_LIMIT

Differences from PES 2018: steps apply to the scene scale (above 1x internal
resolution a step is a larger share of pixels); no PES_DYNAMIC_MIN; the setting is in
the launcher's Settings and the in-game quick graphics menu; applies from the next start.

## Verification
- Host tests: 30/30 pass (g++, Khronos Vulkan headers).
- Syntax check with PES17_HAVE_VULKAN: renderer, renderer_frame, renderer_targets,
  pipeline, texture_cache, renderer_pipelines, presenter clean. renderer_draw needs
  generated ppc/.
- NOT yet verified: Kotlin compile, engine build with these changes, any device.

## Build environment
The agent session cannot reach Dropbox or dl.google.com. Builds run in GitHub Actions
in the owner's private repo typhon-op/sonnet1 (ci/, .github/workflows/); text reports
land on its ci-reports branch. All three supplied files downloaded and were checked
there. default.xex SHA-256 starts b914ec9a; reference libpes17.so matches engine_pin.sh.

## Next
1. Confirm the baseline engine build in sonnet1, then the app build.
2. Build the engine with these changes; run the MTE/LSE gates.
3. Remaining performance items (ADPF target updates, sustained-performance toggle,
   pipeline cache and memory audit).
4. Final APK only after the above. Settle the signing key first: an APK signed with
   another key cannot install over the one on the owner's phone.

## Non-Adreno compatibility mode (unproven on device)
Owner reports that the game does not run well outside Snapdragon. The installed reference
engine predates Stage 1, so none of the Stage 1 changes had reached a phone.
Extension strings in PES 2018's engine lack graphics_pipeline_library and
extended_dynamic_state (it does require dynamic rendering). Non-Adreno GPUs now use static
states and no pipeline libraries, the path Adreno already takes. PES17_GPU_COMPAT=0 (via
files/env_override) restores the old path for A/B. Expect more first-use shader stutter.
The cause is a hypothesis: get pes-recomp.log, the phone model and symptom from the owner.

## Performance items
- Sustained performance mode is now a setting (default on, unchanged behaviour).
- ADPF updateTargetWorkDuration not added: the target follows the FPS limit, which is fixed for a run.
- Pipeline cache: already saved atomically and keyed to device and driver; not persisted on Mali
  by design. Memory trimming already exists (perf.cpp). No change. No FPS or heat was measured.

## Report comparison (owner's tfix30 investigation report)
- Mali now waits for a pipeline instead of skipping the draw, as PES 2018's Mali profile does.
  Costs stutter on first use. Off with PES17_GPU_COMPAT=0. Untested on device.
- The report says PES 2018 checks temperature every 45 frames. Both libmain100 and libmain105
  call the routine once a second, so it is 45 s; the implementation here is correct.
- Not adopted: forcing CPU BC on Mali (ours already transcodes to ASTC where BC is missing),
  bindless, automatic FPS limit, dynamic resolution on by default. All need device measurements.
