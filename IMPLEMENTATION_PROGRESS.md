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

## Not started

T-W1/T-W2 (wheels), T-D2 (needs T-D1's answer), T-G2 (opt-in only, needs a device
report), final native relink and APK packaging (T-P1).
