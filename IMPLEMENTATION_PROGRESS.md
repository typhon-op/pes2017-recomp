# Implementation progress — T-ST1 onward

Branch `tfix22`. Evidence below is from this workspace only. No device or emulator
exists here: every hardware item is marked **Pending user testing**.

## T-ST1 — Fresh-install startup and white-screen recovery — implemented

App-only. No native file touched, no engine rebuild needed.

| What | Where |
|---|---|
| Destination rule: `installed ? LAUNCHER : SETUP_REQUIRED`; no stored flag can route an uninstalled phone to the launcher | `Startup.kt` (new), used by `MainActivity`, `HomeActivity` |
| `seenWelcome` no longer read or written for routing | `MainActivity`, `HomeActivity` |
| Chosen source kept across exits: `installSourceKind` + `installSourceValue` | `Prefs.kt`, `InstallActivity.remember/restoreSavedSource` |
| Persistable URI permission taken when a document or tree is picked | `InstallActivity.takePersistable`, `uriReadable` |
| A gone or expired source is named, and only that entry is forgotten | `InstallActivity.sourceGone`, `source_unavailable` |
| Back and Exit share one path; a finished install is never stopped | `InstallActivity.confirmExit/stopWork/leaveNow`, `InstallExit` |
| Exit button in the header band, hidden everywhere else, 48 dp, TalkBack name | `view_back_bar.xml`, `activity_install.xml` |
| Existing all-files button reused unchanged; explanation only after a denial | `activity_install.xml` (`access_note`), `InstallActivity` |
| Engine failure: `Try again` and the existing log, page stays usable | `activity_install.xml` (`runtime_actions`), `InstallActivity.prepareRuntime` |
| 5 new strings in all 9 translated locales | `res/values*/strings.xml`, `tools/i18n/*.tsv`, `build_strings.py` |

Tests added: `StartupTest` (4), `InstallSourceTest` (9), `InstallCancellationTest` (8),
`AttentionLabelTest` (3).

**Automated result:** `./gradlew :app:testDebugUnitTest` — BUILD SUCCESSFUL, 850 tests,
0 failures (JDK 17 and Android SDK 35 installed in this workspace for the run).

**Pending user testing (not verified on hardware):** first launch from a clean install;
the all-files settings screen opening from the existing button; deny and retry; Exit and
Back; relaunch after exiting before install; the engine-failure state; TalkBack pass.

## T-L1 — Attack label — implemented

`mentality_atk` now shows `ATTACK` (was `ATTACKING`) in `ControlLayout` and
`BuiltinLayout`; `value` is unchanged (`NativeBridge.UP`). Covered by
`AttentionLabelTest.theAttackButtonSaysAttack`.

## T-L2 — Pass button name — implemented

`ControlLayout.labelFor` returns `X` for id `a` with PlayStation glyphs (was `CROSS`).
B keeps `CIRCLE` and its `CROSS` caption; the Xbox name stays `A`. Covered by
`AttentionLabelTest`.

## T-G1 — BC texture policy — implemented, needs a device

- `vk::bc::DecideRoute` (`runtime/gpu/vulkan/bc_policy.h`, new) is the one rule:
  hardware wherever the driver reports the format, CPU only where it does not or a
  flag asks. Used by `pipeline.cpp` (feature enable) and `texture_cache.cpp`
  (per-format).
- Adreno default inverted: unset `PES17_ADRENO_BC` now keeps hardware BC.
  `PES17_ADRENO_BC=all|cpu` restores the old software decode; `dxt1` unchanged;
  `PES17_FORCE_BC_HW` still wins.
- One diagnostic line: `vulkan: BC sampling …, BC1..5 per-format …, BC decoded on the CPU N`.
- ASTC/Mali path untouched. No ASTC outside it.
- T-G3: ETC2 RGB sampling is now queried and logged beside ASTC (diagnostic only; no
  ETC2 upload path exists).

Host test: `tests/bc_policy_test.cpp` — compiled and run here with
`g++ -std=c++17 -I runtime`; all checks passed. Registered in `tests/CMakeLists.txt` as
`bc-policy`.

**Pending user testing:** one match on a Snapdragon phone; check for the return of the
black BC1-with-alpha flicker, and use `PES17_ADRENO_BC=all` if it does.

## T-F1 — Render-target size validation — implemented, needs a device

`vk::targets::Fits/Reason` (`runtime/gpu/vulkan/target_limits.h`, new) checks a scaled
target against `maxImageDimension2D`, `maxFramebufferWidth` and `maxFramebufferHeight`
before `vkCreateImage`. `renderer.cpp` now records the two framebuffer limits;
`renderer_targets.cpp` refuses with a named reason and a single log line. The chosen
internal resolution is unchanged.

Host test: `tests/target_limits_test.cpp` — compiled and run; all checks passed.
Registered as `target-limits`.

## T-D1 — Highest texture slot in the report — implemented, needs a device

`vk::pipeline::NoteTextureSlots/HighestTextureSlots` record the worst mask a pipeline
asked for; the report now prints
`textures: highest slot wanted N, layout declares M`. Read-only.

**Pending user testing:** one match log answers whether a 16-slot driver would lose draws.

## T-W1 / T-W2 — Free Kick and Corner wheels — implemented, needs a device

- `SetPieceWheel.kt` (new): five 72-degree sectors from the right (the fifth wedge
  centred on 144 degrees), the same quarter-radius deadzone, no centre action. The free
  kick's five are LB+X, LB+A, LB+B, LB+Y, LB+RB; the corner's are the four d-pad
  directions and the fifth is unassigned.
- Two new controls (`wheel_fk`, `wheel_corner`, kind `SET_PIECE`) and one switch
  (`setpiece`, kind `SET_PIECE_SHOW`). All three ship **off**, like the swipe patch, so
  no pad changes until the player turns them on in the editor. Saved layouts gain them at
  their factory positions because parsing builds the defaults first; the JSON format
  stays version 10 and no saved value is reinterpreted.
- The switch arms a 12-second window; a second tap renews it, and a tap inside a live
  window turns it off. No runtime set-piece signal is invented (T-S1).
- `WheelGesture` now takes its direction table, so the skill wheels keep four sectors
  and the set-piece wheels use five, with one gesture per control.
- Commands play through `emitSwipe` -> `SwipeSequence`, which already ends with an
  all-clear; cancel, pause and detach clear both gestures.
- The editor's wheel button now lists a set-piece wheel's five directions in ring order
  (read-only) with the game's own command names.
- New strings in all 9 translated locales.

Tests: `SetPieceWheelTest` (9) covers the direction table, boundaries, deadzone, both
action tables, the unassigned fifth sector, the window, the three new controls being
present and off, and that the skill wheel is still four sectors.

**Automated result:** `./gradlew :app:testDebugUnitTest` — BUILD SUCCESSFUL, 856 tests,
0 failures.

**Pending user testing:** enabling the three controls, the ring's placement at the
chosen spots, the twelve-second window, each of the ten commands in a real free kick and
corner, and that a cancelled hold leaves no button down.

## T-P1 — Native engine relink and APK — done in this workspace, not device-tested

The engine was rebuilt from the recovered checkpoint, not from zero:

| Item | Value |
|---|---|
| Checkpoint build tree reused | 1,406 `ppc_recomp` objects and `libppc_recomp.a` (5897de52…), copied from `/tmp/ckpt/build-android` |
| Recompiled | the 156 runtime units whose sources are newer than the checkpoint's objects (all of `runtime/`), including `pipeline.cpp`, `texture_cache.cpp`, `renderer_targets.cpp`, `renderer.cpp`, `presenter.cpp` |
| Rebuilt | libadrenotools at upstream `8fae8ce` (the pinned revision in `android/fetch_deps.sh` no longer exists) |
| NDK | 28.2.13676358, Clang 19.0.1, Release, `-O3 -g` |
| Built library | `android-build/libpes17.so`, 464,222,016 B unstripped, `f2b004f9…a587fb` |
| Stripped (shipped) | `prebuilt/arm64-v8a/libpes17.so`, 139,601,248 B, `dc9411b6f37c9b80ef6e4fe4fe27ac657b22b80dc952d69a58106ce3bceccec1` |
| APK | `downloads/pes17-tfix22-v69-tst1-wheels.apk`, 59,129,479 B, `d074ec3bcde6379f22acd54a8bd399293776075ae73b69f708db072d64cdc2fd` |
| versionCode | 69 (was 68) |
| Packaged engine | sha256 `dc9411b6…ceccec1` — equals the stripped build output |
| ABI | `arm64-v8a` only, 7 libraries, `libpes17.so` ELF64 AArch64, stripped |

The ppc archive is not recompiled: `build.ninja` was edited in the throwaway build directory to
make `libppc_recomp.a` a phony target, because the checkpoint's object files could not be
reused under the new build path (Ninja's dep files and command log name the old chat
path). That edit lives only in `android-build/`, which is git-ignored; the engine itself is
unchanged ppc code from the checkpoint.

**Pending user testing:** install this APK over v68 on a phone and run the T-ST1 nine
scenarios, the BC log on Snapdragon, the framebuffer refusal at 1.5x/3x, the highest
texture slot line, and the two wheels.


## T-P1b — Driver stack in the v70 apk — inspected, not device-tested

`tools/verify_apk.sh` passes (I3/I3b) and all seven packaged libraries are byte-identical
to the files staged from this build.

| Library | Built here | sha256 |
|---|---|---|
| libpes17.so | yes (relinked) | dc9411b6…ceccec1 |
| libhook_impl.so | yes | 4064f13a12dc32c6d9b8c09e78cd9da18c7fc9dd83b7d5e47ba5671d51ac64be |
| libmain_hook.so | yes | e7f5f36bafb90af0880edf148b240f7c83ed869fa40a8cb8d853114dadfb669a |
| libfile_redirect_hook.so | yes | 173206dda3477a714daf95f1dab6a160067390139277c9c030181baa25ae050a |
| libgsl_alloc_hook.so | yes | 76e0ad7d35d21be9669939a2f6d1f468dce278fafb5625d1d783e80a9dc612cc |
| libc++_shared.so | no (NDK STL) | b17919df…7889bc |
| libarchive-jni.so | no (Maven `me.zhanghai.android.libarchive:1.1.6`) | 92332de4…c669e |

The v69 apk carried the checkpoint's hook libraries; v70 replaces them with the ones this
build produced (`init_hook_param`, `hook_*`, `android_dlopen_ext`,
`android_load_sphal_library`, `fopen`, `gsl_memory_*` all exported and resolved by
`adrenotools_open_libvulkan`).

Driver loading evidence: `android::driver::Open()` runs from `vk::loader::Open()` before
`vkCreateInstance`; three backends are compiled in (`kAdrenotools`, `kIcd`, `kSystem`);
`VerifyCustomDriver` checks the enumerated vendor/device and `ReopenSystem` falls back.
Imported drivers are validated by `DriverInspection` (ELF header plus `NEEDED`) and
`DriverPacket`/`meta.json`, chosen through `DriverActivity` (SAF), and kept in
`Prefs.driverDirectory`/`driverLibrary`.

Not present: `assets/drivers/mali` (the bundled Mali package is optional; `BundledDriver`
seeds nothing without it), and any PowerVR or Xclipse driver. PowerVR and Xclipse are
recognised only to refuse a package for the wrong family; a user-imported ICD is still
tried on any vendor through the `kIcd` path.

## Not started

T-W1/T-W2 (wheels), T-D2 (needs T-D1's answer), T-G2 (opt-in only, needs a device
report), final native relink and APK packaging (T-P1).
