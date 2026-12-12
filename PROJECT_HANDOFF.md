# PES 2017 Android — Project Handoff

Last updated: 2026-12-10 (the engine pin names the shipped APK's engine;
remaining work: `docs/REMAINING_PLAN_2026-12-10.md`)

## Repository and branch

- Repository: `typhon-op/pes2017-recomp`
- Continuation branch: `freebuff/938b1b2d294d57d7251b2bb3`
- Previous baseline: `29d4c391a6c1348325ea1ca248bab9b2c73198a2`
- Implementation checkpoint: `0ac04d5` (present locally and on the remote branch)
- Later commits on this branch: the fake-shot / stick / sprint corrections and
  the touch-controls documentation (see `git log` on the branch)
- `docs/touch-controls.md` is the reference for every control and all sixteen
  swipe slots.

Nothing was reset, reverted or discarded. The signing key (`PES17_KEYSTORE`,
external, never in the repository) was not touched and no key was generated.
ISO importing and the Bluetooth/USB gamepad path were not modified.

## Implementation status

| Requirement | Status |
|---|---|
| Move-mode floating joystick (socket under the thumb, fixed base, knob relative to it) | Implemented; arithmetic unit-tested; not device-tested |
| Fixed-mode joystick (layout socket, knob inside it, centres on release) | Implemented; same shared arithmetic; not device-tested |
| Sprint from the rim, press 0.92 / release 0.82, R1/RB, rim glow, reset on cancel | Implemented; latch unit-tested; mapping RB = sprint matches the PES 2017 manual; not device-tested |
| Four-direction swipes on all four action buttons (16 independent slots) | Slots and classification unit-tested; every slot now ships with a PES 2017 default (modifier + button or double tap); editor binds all forms; not device-tested |
| Compound swipes: modifier + button, double tap, plain bit | Implemented (`SwipeAction`, `SwipeSequence`, `ComboHold`); timing unit-tested; every cancellation clears them; not device-tested |
| Fake shot, Shoot → drag → Pass, cancelling the shot | Corrected to PES 2017's actual cancel rule (pass pressed while shoot is held); arming unit-tested; **not device-verified** |
| Visible arrows and live direction feedback | Implemented; not device-tested |
| Camera / LOOK region with sensitivity, smoothing, saturation, invert | Input path traced to the right stick; not device-tested; no separate user deadzone (see docs) |
| Layout editor: move, resize, opacity, visibility, toggle, snap, keep-apart, reset, arrangement, per-button swipes | Implemented, plus binding picker, display-name editing, per-stance defending copy, add/remove from the factory palette, 20-step undo/redo and named profiles |
| Visual theme: glass surfaces, accent rims, short press glow/scale, draw-time safeguard, effects off switch | Implemented; pure timing helpers; **not device-profiled** |
| Swipe corridors and collision-free spacing | 64 dp retune + nearest-centre hit testing + corridor checker and editor warning; geometrically unit-tested |
| Failsafe: schema v7 migration, backup, repair-on-load, Restore defaults / Restore backup | Implemented; migration and reset unit-tested |
| D-Pad auto-hide: four idle seconds in a match, 280 ms fade, instant wake, Settings switch | Implemented; timing unit-tested (`DpadAutoHideTest`); not device-tested |
| Manual attacking/defending pads | Implemented (editor arrangement, Settings and pause-menu switch); automatic switching is **not** implemented and must not be claimed |
| Skill palette and flick skill stick with native capability probes | Previously implemented; palette kept, hidden by default |
| Skill wheel (hold, 8 sectors, native playback) | Implemented; pure geometry unit-tested; not device-tested |
| Stance chip, dual defensive labels, near-thumb switch | Implemented; defaults and clearance unit-tested; not device-tested |
| Dribbling: close control, dummy, 2x RB speed burst, stop and face | Mapped onto existing controls; no new buttons; only the tap cadence is new code |
| Multitouch and cancellation safety | Counted claims, per-pointer gestures, `ACTION_CANCEL`/pause clearing; unchanged and extended for the fake shot |
| Bluetooth/USB controller | Previously implemented; unchanged |

## Corrections made in the verification pass

1. **Fake shot.** The checkpoint sent shoot, released it (a real shot), then a
   pass pulse. PES 2017's own manual lists cancel pass/shot as **B/X/Y then A**:
   pass must go down while the shot's gauge is showing. The gesture now arms
   during the drag, presses and holds pass while shoot is still down, sends
   nothing at the lift, and suppresses the button's swipe bit for that gesture.
   Pure rule in `PadGestures.kt` (`FakeShotGesture`).
2. **Floating stick.** The checkpoint dragged the socket along with the thumb.
   The spec is a fixed base at the touch-down point with the knob moving
   relative to it; the base no longer follows. Shared vector in `TouchMath.kt`
   (`StickVector`).
3. **Sprint.** Was a single 0.92 threshold with the glow from a shaped value.
   Now a latch (`SprintLatch`): press 0.92, release 0.82, on the raw throw, glow
   only while latched, reset from every cancellation path.
4. **Compound swipes and defaults.** A slot can now be a modifier + button
   (LB/LT/RB/RT held before the bit) or a double tap, and all sixteen slots
   ship with the requested PES 2017 default. The modifier leads by 30 ms, the
   pair is held 120 ms, a double tap is 90 ms apart, and every sequence ends
   clear. `releaseEverything` (lift of the next swipe, ACTION_CANCEL, pause,
   window focus loss, editor) clears the combo, so no modifier or trigger can
   stick. The fake shot keeps strict priority over the Shoot swipe towards
   Pass (`SwipePriority`).
5. **Skill wheel, eight moves and the real rainbow.** The palette was five
   hidden buttons; the default is now one wheel control: hold 120 ms, slide to
   one of eight sectors, lift to play, with a quick tap doing nothing. The
   native table grew from five moves to eight (step over, Ronaldo chop,
   elastico appended at 5-7), indices 0 and 4 were made distinct scripts
   (double touch flicks up, body feint down), and the rainbow is the sheet's
   **2x R3** via a new frame-based `skill::ButtonSeq` rather than a stick flick.
   The wheel only chooses an index: the runtime still owns the stick, and the
   left stick is always the player's exit.

## Defending without possession detection

The title does not report possession, so the defending pad
is the player's call. The match phase itself is known now: the title's procedure
switch names each flow it enters, and `Match/...` is a match (see
`runtime/game_phase.h`), which is what the app's `onGamePhase` follows. Possession
is still absent. It is now one tap away: a **stance chip** above the action
diamond (`ControlKind.STANCE`, no bit of its own) flips the pad, writes
`Prefs.defendingPad`, and toasts which pad is out. The four action buttons carry
their defensive names in `sub2` (PRESS / TEAM / SLIDE / GK), and the defending pad
has its own near-thumb LB switch while the far top-left LB belongs to attack.
The labels are presentation only -- the title reads the same bits by possession --
and the slide-tackle button (X per the official Xbox manual, B per one 2017
guide) still needs an in-title check. See `docs/touch-controls.md`.

## Touch-controls overhaul (2026-11-15)

- **Look.** `ControlTheme` gives the pad one palette: near-black glass, a rim
  in each family's accent, a specular arc on the face buttons, and a short
  press light (4 % settle over 90 ms, 140 ms fade). SUBTLE is the default;
  FULL adds an expanding ring; OFF is flat. Frames are only requested inside
  the press window, and the overlay turns its own effects off for the session
  if its draw averages over 6 ms for three samples.
- **Spacing.** Actions are 64 dp and pushed 4 dp outward: diagonals now clear
  by 7.5 dp (was 1-2 dp). Switch moved to `-212, -45`. `PROFILE_CLASSIC`
  restores the old pad exactly. Hit testing is nearest-centre, not list order.
  `GestureCorridor` checks every bound direction for edge room and neighbours;
  the editor reports it.
- **Safety.** Stick and sprint latch still write only their own axes/bits;
  swipes are local to the button; the fake shot now keys off `ControlRole`
  (`SHOOT`) rather than the printed `sub`, so renaming cannot move it.
- **Customization.** Editor "More…": change binding, rename, defending-pad
  copy, add/remove control, undo/redo, profiles (Modern, Classic, named).
- **Failsafe.** `controls.json` is v7; older files are migrated instead of
  deleted; every save rotates `controls.backup.json`; unreadable files are
  copied to `controls.broken.json` and the session starts on defaults;
  Settings has Restore defaults and Restore last backup.
- **Guide.** `ControlGuideActivity` from the launcher and the pause menu, with
  cards built from the player's current layout (wheel sectors, defending
  labels, bound swipes).
- **D-pad auto-hide.** The d-pad now also ships on the match pad at `200, 120`
  and clears the stick by 37 dp and the near LB by 5.2 dp. In a match it fades
  after four idle seconds over 280 ms, wakes instantly on a tap within a
  generous ring (that tap is consumed), refuses to fade while an arm is held,
  and is skipped by hit testing once hidden. Menus never fade it, the editor
  always shows it, and Settings → Controls → Auto-hide D-Pad (default on)
  disables the behaviour. Timing lives in the pure `DpadAutoHide`.

## Tests actually executed

Host C++ checks, compiled directly with `g++ -std=c++20 -I runtime` (the repo's
checks are standalone `main()` programs, so no CMake is needed here):

| Check | Result |
|---|---|
| `dynamic_scale_test` | 50 checks, 0 failures |
| `game_phase_test` | 12 checks, 0 failed |
| `input_merge_test` | 9 checks, 0 failed |
| `input_pulses_test` | 9 checks, 0 failed |
| `log_repeat_test` | 19 checks, 0 failures |
| `look_scale_test` | 7 checks, 0 failed |
| `skill_moves_test` | 79 checks, 0 failed (fifteen moves, distinct feints, R3 rainbow, button sequencer, exit hints and ability gates) |
| `skill_stick_test` | 47 checks, 0 failed |
| `stick_arrows_test` | 15 checks, 0 failed |
| `stick_curve_test` | 25 checks, 0 failed |
| `stick_pulses_test` | 62 checks, 0 failed |
| `texture_volume_test` | 196 checks, 0 failures |
| `texture_store_test` | all checks passed |
| `version_test` | 97 checks passed |

That is the previous 281 checks plus 196 + 97 and the texture store, with
`skill_moves_test` re-run at 40 checks after the wheel work. Not run:
`bc_decoder_test` (needs Vulkan headers, absent here), `durable_test` (pulls in
`ppc_recomp_shared.h`, which only the recompiled guest build generates), and
every Kotlin/JUnit test, including the new `PadGesturesTest`,
`StickVectorTest`, `SwipeBindingsTest`, `SkillWheelTest`, `DefensiveLayoutTest`,
`TouchGeometryTest`, `LayoutSerializationTest` and `DpadAutoHideTest`, and the existing
`TouchClaimsTest`, `SwipeClassifierTest`, `TouchMathTest`,
`ControlLayoutPhaseTest` and `GamepadInputTest` -- this workspace has no JDK 17
and no Android SDK, and large downloads were deliberately not started. The two
new test classes compile only by inspection here and have **not been run**.

Static checks done: every modified Kotlin file balances its delimiters; every
`res/**/*.xml` parses; `R.string`/`R.id` references resolve.

## Not verified — needs a device or CI

1. `android/gradlew :app:assembleRelease` (JDK 17 + Android SDK) and
   `android/gradlew :app:testDebugUnitTest`.
2. Fake shot on a real match: shot swing cancels, no shot and no pass leave the
   player, ordinary shoot and pass taps unchanged.
3. Both stick modes on 16:9 and 20:9 screens; base does not move during a push;
   simultaneous stick and buttons; lift/cancel resets.
4. Sprint at 0.92 on, 0.85 held on, 0.82 off; no stuck R1 after pause or focus
   loss; physical pad sprint unaffected.
5. Swipes: confirm each of the sixteen default combinations (modifier lead,
   trigger axis, low cross double tap), each arrow, and that a plain tap is
   unchanged.
6. The compound timing on a real title poll: 30 ms modifier lead, 120 ms hold,
   90 ms double-tap gap; adjust `SwipeSequence` from what the match does.
7. The wheel on a real thumb: 120 ms hold opens it reliably without opening on
   ordinary presses, 25% deadzone is comfortable, and each of the eight moves
   is recognised by the title. Adjust `TrickWheel` and `skill_moves.h` from
   what the match does, not from the sheet.
8. Close control with RT held while steering, the RB dummy with the stick
   centred, and the 2x RB speed burst (two taps must read as two presses).
9. Camera region turns the view and does not steal touches.
10. The defending pad appears from Settings and from the pause menu.

## Suggested next steps

1. Run the two Gradle commands on CI (it has the SDK and the signing secret) and
   fix any compile findings; the Kotlin here was written without a compiler.
2. Device-test items 2-10 above and record the results here.
3. Tune the compound and wheel timings if the title misses a modifier, a double
   tap or a move; they live in two places (`SwipeSequence`/`TrickWheel` in
   `PadGestures.kt`, and the frame counts in `runtime/skill_moves.h`).

## tfix4 (2026-11-24)

### Engine

`libpes17.so` was taken from the engine APK at
`https://files.catbox.moe/wg3gha.apk` and unpacked into
`libpes17_prebuilt/arm64-v8a/` (git-ignored, `-PprebuiltNative` layout). Its
SHA-256 is `1133fa0b...8eb69`, exactly `ENGINE_SO_SHA256` in
`tools/engine_pin.sh`, and the APK's own hash is `f06290eb...66c02`, exactly
`ENGINE_APK_SHA256`: the catbox file and the pinned `V0.2.4` `pes17native.apk`
are the same build, so no pin change was needed. The planned
`pes2017native.apk` release will need the five values in `engine_pin.sh`
updated when it is published.

### Auto MATCH/MENU switch in the title's in-match menu

The engine keeps naming the flow `Match/...` while Game Plan, Substitutions or
the START pause sheet is open, so the phase cannot tell that a menu is up.
`TouchOverlayView.noteStartPressed()` now follows the START key: a press in a
running match latches the title's in-match menu and puts the switch on MENU; the
next START (the title's own resume) releases it. The latch is cleared on a
phase change and is kept across the app's own pause menu, because carrying on
from it returns to the title's menu. Both the on-screen START and a pad's Start
(`GameActivity.dispatchKeyEvent`) feed it; a START bound to a swipe or sent by a
macro is not followed. `StickSwitch.stage`/`key` take the new source, and
`StickSwitchTest` covers it. Edge case: resuming the title's menu with the
"Resume Match" row or a Back/Circle press instead of START leaves the switch on
MENU until the next START or phase change; the app cannot see that resume from
the engine.

### Dark Mode for the wrapper

`Prefs.darkMode` (SharedPreferences, default off) is read by `WrapperTheme`,
which sets `Theme.PES17` or `Theme.PES17.Dark` before a wrapper activity inflates
its layout. The neutral palette moved to theme attributes (`attrs.xml`:
`pesPage`, `pesPanel`, `pesPanelSurface`, `pesCard`, `pesCardBorder`,
`pesDivider`, `pesRowTop`, `pesRowBottom`, `pesText`, `pesMuted`,
`pesAccentText`, `pesInfoText`, `pesTicker`, `pesTickerText`, `pesScrimStart`),
used by layouts, styles and the four shared drawables, so both modes share one
layout. The launcher entry sits under PATCHES; pressing it saves and recreates
the launcher. Settings, Graphics & performance, Controls & sound, Advanced, Game
Files, Patches, Graphics driver, Captures, Install, Install patch, Game files
install, the file browser and their dialogs all take the same theme; the
in-game pause overlay (`PesMenu`) and the pad editor keep their own dark match
surfaces and were not changed. The launcher artwork is faded in Dark Mode
because it is drawn on a white sheet, and the footer strip becomes a dark band
with silver text instead of the light blue one. Light Mode's values are the
originals.

### Verification

Built with the extracted engine (`:app:assembleDebug -PprebuiltNative=...`) and
`StickSwitchTest` run on the JVM. No device was available: the title's menu
transition, the dark/light look on a phone and dialogs at large font sizes were
not viewed on a device.

## tfix5 (2026-11-24): the 53 skill mappings

### Engine in the linked APK

The APK at `https://files.catbox.moe/pwdg20.apk` (58,671,890 bytes) was
downloaded and unpacked. Its `lib/arm64-v8a/libpes17.so` is SHA-256
`1133fa0b9309b802fbaa8e074b1decde8f5a7912599be409937807ac6478eb69`, byte-identical
to `ENGINE_SO_SHA256` in `tools/engine_pin.sh`. The container's own hash
(`05930d89...d8140`) is not `ENGINE_APK_SHA256`, but the engine inside it is the
pinned one, so the pin was left alone: it names the GitHub release that
`tools/fetch_engine.sh` downloads, and this branch already packages exactly that
engine. The supplied `default.xex` is 32,493,568 bytes, SHA-256
`b914ec9a...779e6`.

### What was verified

The 53 proposed mappings were checked against PES 2017's own command list (the
skill tutorials transcribed in the Steam guide *Tutorial - All skills*), the
official Xbox 360 manual's control scheme, and the PES 2016 skill list where the
2017 list is silent. `docs/skill-moves.md` is the result: a 53-row verification
table with a verdict per row, the timings as macro timelines, the ability and
context gates, the corrections, and the removed names with reasons.

Result after the executable pass: 24 correct, 11 partly, 6 duplicates
(identical right-stick half), 8 wrong (input, step count, control name or
category), 4 not in 2017 / not in this build. The main
errors in the proposal were systematic: *Scissors Feint* and *Cross Over Turn*
are abilities/later-game names, not 2017 commands; *Hold RS 360* is a rotation,
not a hold; the sombrero/juggling family is **R3** (stick click), not a stick
direction; the Ronaldo Chop is one RS input, not two; and several names (In and
Out, Out and In, Elastico to Diagonal, McGeady Spin, the sombrero variants, the
stationary fake shot, Riquelme's nutmeg) are the same press as another name with
a different left stick.

### Primary source: the executable itself

The first pass leaned on the 2017 tutorial-list transcript for both names and
inputs. That is now backed by the title's own binary: the supplied
`default.xex` was decompressed (XEX2, retail AES, LZX normal compression) to a
34,471,936-byte image with the vendored XenonRecomp LZX path and searched for
its internal identifiers. That recovered the `FEINT_KIND_*` enumeration and the
player-skill entry points, and it changed seven verdicts:

- **Real, not absent:** High Speed Scissors (`SCISSORS_OUT_HIGHSPEED` /
  `_LOOP_HIGHSPEED`), Scissors/Reverse Scissors (the `SCISSORS_OUT/IN` family
  that the English list calls Step Over / Reverse Step Over), and Draw and Open
  (`PLAY_DATA_DRAW_OPEN`, `FEINT_KIND_DRAWOPENCLOSE`).
- **Absent from this build:** Cross Over Turn (no `CROSSOVER` kind; a 2019
  skill), Flick Up (`FLICK_UP`), Drag Back Dummy (no `DUMMY`/`DRAG_BACK` kind),
  and Scoop Turn (only the goalkeeper `ANIME_KP_SCOOP_OUT`).
- **Reclassified:** "Dummy Through the Legs / Dummy Burst" is a conflation —
  `FEINT_KIND_BURST` is the RB ×2 speed burst, and "through the legs" is the
  pre-reception RB hold. "Dummy Fake Shot" is the shot cancel
  (`FEINT_KIND_KICKCANCEL`), i.e. the Fancy Fake Shot.

The executable proves existence, not input order or timing; those still come
from the command list and remain provisional. The full internal-name-to-row
table is in `docs/skill-moves.md`.

### Metadata in the log and the editor

`Move::exitHint` and `Move::ability` are now used rather than inert:
`PlaySkill` writes both to the runtime log (the left-stick half the player owes
and the ability gate, on the `touch:` line), and
`ControlEditPanel.pickSkillMove` shows them beside the move name. `SkillMoves.kt` mirrors the two arrays for the picker; the C++
table stays authoritative and the host test pins its values.

### What changed in code

- `runtime/skill_moves.h`: the catalogue grew from 8 to 15 entries (appended,
  never reordered: a saved layout stores indices). New: inside feint (RS left,
  covering inside bounce / drag and close / draw and close / L-feint / Scotch),
  hocus pocus, reverse elastico, reverse step over, multiple step overs,
  sombrero (R3 hold) and nutmeg (RB twice). Each entry gained `exitHint` and
  `ability`. The drag back was corrected from a 10-frame hold with no exit to a
  flick with the LS left that the title actually asks for.
- `SkillMoves.kt`: COUNT 15, the names/short labels and the exit flags.
- `tests/skill_moves_test.cpp`: 79 checks, 0 failed, run on the host
  (`g++ -std=c++20 -I runtime`), covering each verified direction, continuity
  of the circles, the sombrero hold, the nutmeg double press, the exit hints and
  ability gates, and the lockout.
- `SkillWheelTest`: updated to fifteen named moves and the new exit flags (JVM
  not available here, so it was not executed).
- `docs/touch-controls.md`: the wheel section points at the verification table
  and the new counts.

### Not verified

No macro was played inside the title: this workspace has no Android device and
no Vulkan runtime, so the timings are provisional. The device checklist at the
end of `docs/skill-moves.md` is what turns each entry into "working"; nothing
here should be described as fully functional before that run.

## tfix5 (2026-11-26): the analogue RS, a derived wheel, the preview page, pacing at every limit

The RS d-pad this branch carried is **removed**: the control, its `RsDpad`
class, its test, its default placement and its editor/serialisation hooks are
gone. A layout saved while it existed still loads -- the reader skips
`"id": "rs_dpad"` and any d-pad marked `"axes": true` -- so nobody's saved pad
is reset by the removal.

### The RS stick itself

The right stick had been routed only through `nativeSkillPulses` whenever
`flickSkillStick` was on (the default): `pushState` skipped its analogue axes
while a flick was being classified (`flicked`), so the title never saw a held
right-stick deflection, only short pulses. The stick is now always analogue --
`stickPositions[id]` is written to `rightX`/`rightY` for every right-stick
element, every frame, while the flick classifier rides along and still plays
its pulses. Left-stick arithmetic is untouched (`LeftStickFeel`, the sprint
latch and the two-stage throw all still run exactly as before), and nothing
presses a button on the RS path. Per-pointer claims already made LS and RS
independent; releasing one stick writes only that stick's axes, and
`ACTION_CANCEL`, pause, focus loss and the editor clear both.

### The wheel that vanished while rolling

The ring used a stored `open` flag set by a posted runnable. Anything that
removed that callback -- a second thumb landing, a redraw, a cancelled
message -- could leave the ring gone while the thumb was still moving through
sectors. Visibility is now **derived** by `WheelGesture.isOpen(now)`: the owner
pointer plus the hold clock, with no timer able to close it. The posted tick is
only a redraw; a second finger cannot steal an open wheel, a non-owner lift
closes nothing, and a cancel clears everything.

### Left stick preview: its own fixed page

The settings page keeps its ScrollView; the embedded 220 dp preview is gone.
A **Preview** button opens `LeftStickPreviewActivity`, a page that does not
scroll, with the stick centred at the largest radius that fits the window. The
drawing is the pad's own: `TouchOverlayView.drawStick`'s body was moved into
`StickArt` and both call it, so socket, notches, cap, dish and grip dots are the
same code at a larger radius. A thumb there goes through `StickVector` and the
selected `LeftStickFeel` profile (deadzone, curve, sensitivity, smoothing) and
the sprint latch, so the live percentage and the walk/run state, and the ring's
on/off points, are the numbers a match would receive. The page never calls
NativeBridge; Back returns to the settings page.

### The repository link

Under "Kick off straight away when the app opens" (`direct_launch`) both main
layouts gained a row with a small GitHub mark and a link to the repository the
Git remote names, `https://github.com/typhon-op/pes2017-recomp`. The whole row
is tappable; a device with no browser gets a toast.

### Frame pacing at all seven limits

`runtime/pacing.h` now schedules every limited rate (30, 35, 40, 45, 50, 55,
and 60 stays on the display's blank), not 30 alone: an exact frame timeline
(`origin + n / fps`, no 33.333 or 28.571 ms rounding), placed on the display's
measured boundary, with the one-/two-refresh alternation for limits that do not
divide the panel. `frame_rate.h` and the Vulkan presenter use that timeline;
the queue and in-order rules key off `Limited()` rather than a 30 comparison.
The whole frame-rate list stays available in both menus, the setting lives in
`Prefs` across restarts, and the in-game Apply & restart re-reads it. The
Settings text no longer says 35-55 judder; Smooth is no longer "Smooth 30 FPS".

### Engine provenance, and what is honestly in the APK

- Source APK (supplied):
  `https://www.dropbox.com/scl/fi/7ltef4cuuppbfvoe8nbjzn/pes2017-recomp-tfix5-adrenotools.apk?rlkey=bafohx1mfjn33u3f18ghdosfu&st=9xqauz92&dl=0`
  -- downloaded via `dl.dropboxusercontent.com`, 52,153,211 bytes, SHA-256
  `2d2a005690a26a39726066f9ed7d18b07a9cc3933cb85edde00157c5155c92c6`.
- ABI: `arm64-v8a` only.
- Extracted engine: `/tmp/srcapk/lib/arm64-v8a/libpes17.so`, 139,430,000
  bytes, SHA-256 `480d50af78bb3228ee8c02e10e27c45f496e63610c42f81f3e6a63a4e6913327`.
  It is **not** the `1133fa0b...` engine `tools/engine_pin.sh` names: this APK
  was built from a newer tree, and its strings already carry
  `pacing: mode %s, strategy %s, limit %u...`.
- Rebuild: **not possible in this workspace**. `libpes17.so` is the recompiled
  guest (`ppc/`, `ppc_recomp_shared.h`, ~1,600 generated units, `build.sh`),
  and neither the generated tree nor the NDK exists here. The engine packaged
  is therefore byte-identical to the extracted one; the native pacing sources
  in this tree were compiled and exercised on the host (below), not into this
  `.so`. No claim is made that the APK's engine contains the new pacing code.
- `default.xex` (supplied): 32,493,568 bytes, SHA-256
  `b914ec9a1abb3a9b42a64255b6aa8ff27312da126f7c18f8c880106b832779e6`, matching
  `BuildConfig.PES_XEX_SHA256`. It is the game data the installer expects; the
  APK does not embed it and this build does not need it.

### Tests actually run

- `g++ -std=c++20 -O1 -I runtime tests/frame_pacing_test.cpp`: **276 checks, 0
  failed**. Covers 30/35/40/45/50/55/60 on 60/59.94/90/120 Hz panels, no drift,
  the one-refresh bound, the alternating gaps for 35/45/55, queue policy,
  strategies and grid divisors.
- `stick_curve_test`: 30 checks, 0 failed. `stick_pulses_test`: 62 checks, 0
  failed -- its one intermittent failure was a single-core scheduling race (the
  reader could finish 20,000 samples before the writer thread first ran); the
  test now waits (bounded) for the writer's first write, and three consecutive
  runs are clean.
- `:app:testDebugUnitTest` (JDK 17, Android SDK 35): **371 tests, 0 failures**.
  Includes the new `WheelGestureTest` (hold boundary, two laps of continuous
  rolling asserted at every sample, direction changes, deadzone, a second
  thumb, owner lift, tap, cancel, re-press, long roll) and the existing suite.
  `RsDpadTest` was deleted with its subject.

### Build

    ./gradlew :app:assembleRelease -PprebuiltNative=/tmp/pes17-engine \
      --no-daemon --max-workers=2 \
      -Dorg.gradle.jvmargs="-Xmx2560m -XX:+UseSerialGC"

Exit 0, `BUILD SUCCESSFUL in 4m 53s`.
`android/app/build/outputs/apk/release/app-release.apk`: **50,181,941 bytes**,
SHA-256 `40364bc2b1dbf49a27f0bcfa73bc0fa27be1fe01ccd5e06a3e6afdceb61fedab`,
debug key, `native-code: 'arm64-v8a'` only.

Verified inside the APK: `lib/arm64-v8a/libpes17.so` hashes to the extracted
engine above (unmodified); `LeftStickPreviewActivity` is in the manifest;
`resources.arsc` carries the new strings (the all-limits pacing hint, "Smooth
(every limit)", "GitHub · typhon-op/pes2017-recomp", the preview readout and
ring strings); `rs_dpad` is no longer referenced.

### Remaining issues and the device gap

- **The packaged engine predates the native pacing work**, for the reason
  above. A full rebuild needs the generated guest tree and the NDK; only then
  can `PES17_TRACE_PACING` be checked in a match. The JVM/UI changes (RS
  path, wheel, preview, GitHub link, all seven limits selectable) are in this
  APK.
- **No Android device or emulator was available.** The RS fix, the wheel under
  continuous rolling, the preview on real screen sizes, and pacing smoothness
  were not run in-game. The APK was not installed. What is verified is source,
  unit tests, host timing tests, the build, and the APK's contents.

### This pass

Commit `dcddc23` ("Fix the analogue RS, the rolling skill wheel, the stick
preview and pace every FPS limit") on `tfix5`; working tree clean after it. The
built APK was uploaded to GoFile: <https://gofile.io/d/sKnLytFB> (50,181,941
bytes, md5 `d280909ff62409980ede33fe1d44a983`, the same file named
`app-release.apk` in `android/app/build/outputs/apk/release/`).

### Engine check: does the packaged `libpes17.so` already pace every limit?

**No.** The supplied engine has the 30-only pacing from `e309841`, not this
tree's all-limits schedule.

How it was checked: the packaged library has no `.symtab`, but it does keep a
725,819-entry `.dynsym`, which exports `frame_rate::PresentInOrder()`
(`0x38506b8`, 252 bytes) and `frame_rate::PaceSwap()` (`0x38f0ff4`, 560 bytes).
Those two functions are the whole decision, so they were decoded from the
`.so` in place (Capstone, ARM64):

- `PresentInOrder`: `cmp w19, #2` / `ccmp w8, #0x1e, #0, ne` / `cset w0, eq`
  -- i.e. `mode != Compatibility && Limit() == 30`. That is exactly the
  pre-`dcddc23` `pacing::PresentInOrder(PacingMode(), Limit() == 30)`. The
  all-limits code asks `Limited()` (`limit != 0 && limit < 60`) instead, so a
  build of this tree contains no `#0x1e` there.
- `PaceSwap`: `sub w8, w19, #0x3c` / `cmn w8, #0x3b` / `b.lo` (return for 0 or
  >= 60), `bl PresentInOrder`, then the in-order branch computing
  `DivisorForPeriod` (float divide, `fcvtas`, `fcmul` of period and limit) and
  `NextBoundary`; every other limit falls through to the independent clock
  `udiv 0x000f4240, limit` x 1000 ns. A build of this tree's `PaceSwap` has
  `FrameDeadline`/`FramesElapsed` (integer division of the frame index by the
  limit) and calls `NextBoundary(..., 1)`.

Consequence: 30 FPS is tied to the display's boundary in the shipped engine;
35/40/45/50/55 keep the free-running `1000/limit` clock and drift against the
panel. The Settings pages and the app-side wiring offer all seven, and the host
test pins the new arithmetic, but the `.so` in the APK is the old one -- a
rebuilt engine is needed for all-limits pacing in a match.

### RS regression test, and a small extraction

The right-stick arithmetic `pushState` and `sendSkill` already did (the sum of
the fingers on the stick, the clamp to -1..1, the flick's capped travel and its
Y sign) now lives in `RightStick.kt`, and `RightStickTest` (6 tests) pins it:
with flick-skill on, a press plus a flick still sends a throw on RS in the
flick's direction; a resting stick sends nothing; two fingers clamp; travel
past the rim keeps the knob on it while the runtime gets the full travel; a new
push starts from zero. Suite: **377 tests, 0 failures** (was 371). This is JVM
coverage of the arithmetic; the View itself still needs a phone.

The APK on GoFile predates this extraction -- behaviour is unchanged, only
moved code -- so that binary is not a build of this exact commit.


### Native engine rebuilt from the resume kit (second pass, 2026-11-26)

The engine in the APK from the previous pass was the one extracted from the
supplied package. This pass rebuilt `libpes17.so` from source and packaged
**that**, so the .so in the APK below is not the supplied binary.

**What was restored.** `pes17-resume-kit-tfix5-adrenotools.tar.zst`
(377,034,221 bytes, SHA-256 `c415832ce00eb054fcc4c0069f19d7949f69064510e2389f4fd59625818610af`,
zstd -t clean; 2,291,824,640 bytes of tar, 15,087 entries) into `_kit/resume-kit`.
It carries the generated `ppc/` tree (1,420 files, 478 MB), the configured
`build-android/` with 1,290 cached guest objects, `pes/default.xex`, the
`third_party/libadrenotools` submodule content, the supplied engine as
`payload/engine/` (SHA-256 `480d50af…`, byte-identical to the .so in the
supplied APK), and `patches/uncommitted.patch`. Nothing tracked was overwritten:
`ppc/`, `build-android/`, `pes/` and `third_party/libadrenotools` were absent
from this checkout and were copied in; the payload copies of `third_party/`
are byte-identical to the tracked trees (`diff -rq`, no output).

**The resume point.** Objects cached from the kit build of 2026-11-26 06:10;
`libpes17.so` itself was not in the kit, so the link and everything after it
was the work of this pass. The kit's `build.ninja` is keyed to
`/workspace/chats/81946bcbd8e89e75f282d199` and `/workspace/homes/81946bcbd8e89e75f282d199`;
`_kit/nsbuild.sh` bind-mounts this checkout at the first path inside a private
user namespace, so every cached command line stays byte-identical.

**Making Ninja trust the cache.** A fresh checkout stamps every file with the
checkout time, which is newer than the cached objects and rebuilds all 1,415
guest units (the first two attempts did exactly that, 1,676 edges). Two
corrections, both mechanical and both verified by `ninja -d explain`:

* every tracked file unchanged between `e18265c` (the last commit before the
  kit was made) and `HEAD` was given the mtime `2026-11-25 18:00Z`, older than
  both object sets;
* the NDK copied to the baked path `/tmp/tc/android-ndk-r28c` (r28c,
  28.2.13676358, clang 19.0.1) was given the same mtime, because its sysroot
  headers are inputs of every guest unit.

Without the second one 1,251 guest units still rebuilt. With both, the build
was 153 edges.

**Two source fixes the checkout was missing**, both from the kit's
`patches/uncommitted.patch` (the kit's engine was built with them applied, so
they are part of the supplied engine's behaviour):

* `runtime/gpu/vulkan/presenter.cpp` used `g.spaceWake` in four places but never
  declared it -- the file did not compile at all on this branch;
* `VkPresentTimesInfoGOOGLE` has `pTimes`, not `pPresentTimes`, so the
  display-timing path did not compile either.

**Builds.** `cmake` 4.4.5 and `ninja` 1.13.2 (pip `--user`), NDK r28c, JDK 17,
SDK 35. `ninja -j3 pes17` on the 4-core/8 GiB container: peak RSS 2,355 MiB,
link 1.5 GB. The engine builds clean.

**What is in the rebuilt engine.** `frame_rate::PresentInOrder()` disassembles
to `cmp w19,#2` / `mov w9,#0x3b` / `sub w8,w8,#1` / `ccmp w8,w9,#2,ne` /
`cset w0,lo` -- `mode != Compatibility && 1 <= limit <= 59`, i.e. the
all-limits schedule. The supplied engine's copy of the same function tests
`ccmp w8,#0x1e` (`limit == 30`) in the same place, so the APK's pacing is new
code, not the package's.

| | bytes | SHA-256 |
|---|---|---|
| rebuilt, unstripped `build-android/libpes17.so` | 459,006,976 | `c38fa6e2b0ae88e9d365bc0d7640240c92ae12c714c7b54ac253137147948dd3` |
| built, stripped `engine-tfix5/arm64-v8a/libpes17.so` | 139,432,888 | `cb1ba5639438d0c98e34780cf41bae2520407534731cf26c97698b0895ba4289` |
| supplied engine (previous APK, kept at `_kit/engine-previous/`) | 139,430,000 | `480d50af78bb3228ee8c02e10e27c45f496e63610c42f81f3e6a63a4e6913327` |

**Game-state signals.** `runtime/match_state.h` turns the title's own flow
names (`Match/MatchSetup`, `Match/MatchIdle`, `Match/MatchPostPause`, anything
else = menus) into `Unknown/Menus/Loading/InPlay` plus one event per change and
a lifecycle pause flag, in one atomic word. Pushed as
`NativeListener.onMatchState(state, event)`, readable as
`nativeMatchState()` / `nativeMatchPaused()`, reset in `nativeStart`, paused
from `nativeSetPaused`. Not signalled, deliberately: possession, loose ball,
half-time, full time, post-match, next match -- none of them are in the flow
name and this build has no address for the title's match state machine
(`T_DATA_ClientStates` is still 0). See `docs/game-state-signals.md`.

**This pass's checks.** `tests/match_state_test.cpp` 43 checks, 0 failures;
`tests/game_phase_test.cpp` 19, 0; `:app:testDebugUnitTest` 377 tests, 0
failures; release APK built; the packaged
`lib/arm64-v8a/libpes17.so` hashes to the stripped engine above and contains
`nativeMatchState`/`nativeMatchPaused` and the new pacing code.

**APK this pass.** `android/app/build/outputs/apk/release/app-release.apk`,
**50,225,395 bytes**, SHA-256
`2380b0aac406ca5fca885ee72a454f1dd07d8cf05341ba80ca80dec12f519397`, arm64-v8a
only, debug key. The previous APK (50,181,941 bytes, `40364bc2…`) is unchanged
in the repository's history and on GoFile; this one supersedes it.

**Still not verified.** No phone or emulator here: the pacing schedule, the
guest-unique parts, the flow names in a real match, and the new callback in
Java were not run. `PES17_TRACE_PACING` has not been seen on a device, and the
game-state enumeration was not confirmed against a live title. The `.so` builds
and its code is present and correct by disassembly, which is not the same as a
match running at 35 FPS.

**Rebuilt from the checkpoint (2026-11-27).** Same source and the same engine,
packaged again in a scratch copy of `repo/` with
`-PprebuiltNative=<checkpoint>/engine` (no native compile): **50,225,395
bytes**, SHA-256
`81e34bf303337d25d2476136c264e83e50681a2cf1f0a7c200b9dede14cb7a83`, md5
`7a8092a08643684583175c3463ba37ff`, versionCode 44 / 0.2.4, minSdk 26 /
target 35, arm64-v8a only, debug key, and `lib/arm64-v8a/libpes17.so` inside it
still hashes to `cb1ba563…`. It differs from `2380b0aa…` only through zip/AAPT
timestamps. On GoFile: <https://gofile.io/d/cQkBVqTP> -- 50,225,395 bytes, md5
matching the local file. This is the file to hand out.

**Uploaded.** <https://gofile.io/d/k8EBBOZ7> --
`pes2017-recomp-tfix5-rebuilt-engine.apk`, 50,225,395 bytes, md5
`134bfc52caa40fd183d5d7dae92f7d23` (the file named `app-release.apk` in
`android/app/build/outputs/apk/release/`). This replaces the previous pass's
link <https://gofile.io/d/sKnLytFB>, which served the APK with the supplied
engine. `_kit/` holds the downloads and the extracted kit and is not tracked.

## Native engine build checkpoint (tfix5)

**Archive.** `_checkpoint/pes17-native-engine-checkpoint-tfix5.tar.zst`,
**504,092,073 bytes**, SHA-256
`f1d80b5d2aea442cfaacd6f86c6163e977de35636d80d3fc7543e5b88e0e7a4c`
(zstd -6, uncompressed 2,771,712,000 bytes), 15,303 files in
`MANIFEST.sha256`. On GoFile: <https://gofile.io/d/F9IpsNRc> -- same filename
and size, md5 `a69940a31d8a04e686b153c83a95f92e`, matching the local file.
This supersedes <https://gofile.io/d/XpNRrEZe> (504,091,231 bytes, `7768046b…`),
which restored correctly but still carried the earlier mtime and
`build.ninja` settle steps; and that one superseded
<https://gofile.io/d/DcXI2BPk>, whose restore rebuilt 231 objects and relinked a
different library.

**What is inside.** `repo/` (git archive of `4e2a680` plus
`third_party/libadrenotools`, which `.gitignore` excludes and CMake needs for
`-DPES17_HAVE_ADRENOTOOLS=1`), the generated and
reconstructed `ppc/` source with its 1,414 objects, `pes/` (the
`default.xex`, 32,493,568 bytes, `b914ec9a…`), `build-android/` (every object,
depfile, `_deps`, `.ninja_log`, `.ninja_deps`, `libppc_recomp.a`, the
unstripped `libpes17.so` `ccb831dd…`), `engine/arm64-v8a/libpes17.so`
(`cb1ba563…`, the verified 139,432,888-byte stripped engine), `toolchain/`
(sources + `toolchain.sh`, no NDK binaries), `patches/`, `logs/`, `README.md`,
`BUILD-INFO.txt`, `restore.sh`, `check-sources.sh`, both manifests. No
credentials, no `.git`, no APK, no previous kit.

**Guarding the gitignored source.** `third_party/libadrenotools` is the one part
of the source tree `git archive` drops and CMake does not miss: it configures
anyway, omits `-DPES17_HAVE_ADRENOTOOLS=1` and 94 units come out different.
`check-sources.sh` names every missing build input and exits non-zero;
`restore.sh` runs it on the restored tree and then refuses a configured
`build.ninja` without that define, and the README tells a future pack to run it
over `repo/` before tarring. A repack that loses the tree now fails instead of
producing a library that no longer matches.

**Restore.** `_checkpoint/` is untracked (2.6 GB). Extract anywhere, then
`bash <ck>/restore.sh <ck> <workdir>`, which flattens `repo/` into the build
root, stamps the NDK, writes the bind-mount shim that maps the baked path
`/workspace/chats/81946bcbd8e89e75f282d199`, configures CMake and runs
`ninja -j3 pes17`.

**Restore test (fresh extraction of this archive).** `sha256sum -c
MANIFEST.sha256` passes over all 15,303 files, CMake configures with the same
compile command lines, and `ninja -j3 pes17` answers `ninja: no work to do.` in
**11 s**: nothing is compiled and `build-android/libpes17.so` comes back as
`ccb831dd…`, identical to the archived link output, with
`engine/arm64-v8a/libpes17.so` at `cb1ba563…`. What that needs is now three
things and nothing else: shipping the gitignored `third_party/libadrenotools`;
`-DCMAKE_SUPPRESS_REGENERATION=ON`, which leaves the generated `build.ninja`
with no `RERUN_CMAKE` or glob-verify edge, so Ninja never reruns CMake; and the
archived mtime put back on the single generated file a compile edge reads,
`third_party/ffmpeg-xenia/portable/config.h` (configure rewrites 27 files on
every run; the other 26 are CMake's own and feed no edge). The earlier loop that
re-stamped every regenerated file and the final `touch build.ninja` are gone --
measured unnecessary once regeneration is suppressed. After editing a
`CMakeLists.txt` the configure command has to be run by hand. Touching one
source still gives exactly one recompile and one link.

## tfix6 (2026-11-28): CPU Pinning -- the engine's measured modes, not invented core counts

**What the row was, and why it is gone.** `aa75d885` added a Performance row
called CPU Thread Limit with Auto / 2 / 3 / 4 / All, pushed as a new option
`PES17_THREAD_LIMIT`, with a native block that narrowed the guest's affinity
mask to N cores. Nothing in the repository had measured 2, 3 or 4 cores on any
device: the numbers that exist are for the engine's own pinning modes, and they
say the opposite of a narrow mask -- on the POCO X7 Pro (Dimensity 8400,
1+3+4) the title's sixty-odd threads share the three performance cores and "the
busy ones waited about as long as they ran", which is why the runtime has a
wide mode in the first place. A menu that invents a core count next to a
measured set of modes invites exactly the slower configuration the feature was
meant to avoid. `e2c7f117` removes the option, the native block and the row.

**The row now.** "CPU Pinning" (`CpuPinning.kt`, `Prefs.cpuPinning`), two
choices, both of them modes `runtime/platform.cpp` already has:

- **Automatic** -- the default, and first in `VALUES` -- sends *no* value for
  `PES17_PINNING`, so the engine does the same role pinning it does with no
  setting at all: the main recompiled loop on the prime core, the title's own
  threads on the performance cluster, audio and file I/O on the worker cluster,
  the presenter and ring consumer off the prime core on Mali. Every measurement
  in `docs/PORTING.md` and `docs/performance.md` was taken under it: it is what
  took the POCO's match load from a 45 s run-queue stall (1-3 fps for the
  minute and a half after kick-off) to about twenty seconds and 45-55 fps, and
  what held 60 fps on the S20 FE.
- **Wide: every core but the main one** sends `PES17_PINNING=wide` (the
  runtime's own spelling, `wide`/`split`): the title's threads may also use the
  worker cluster, which is the engine's answer to the contention above.

Not offered, each for a measured reason: `shared` (the consumer inherits the
prime core: 45 s of 58 waiting, 1-3 fps), `big` (the performance cores ~80 %
busy while the prime core sat ~55 % idle, consumer queued longer than it ran),
`render` on Adreno (43-53 fps against a steady 60; the engine already forces it
on Mali inside the default), `off` (gives up the placement that was the fix).
The hint names what it pins and says it applies at the next game start, because
`PES17_PINNING` is read once, when the runtime starts. Strings in all six
languages; the row sends its value through the same `nativeSetOption` channel
as the rest of the Performance page and is not a quality preset setting.

**Migration.** `Prefs.cpuPinning` normalises everything except `WIDE` to
`AUTO`, and the obsolete `cpuThreadLimit` key is deleted the first time the new
one is read, so a stored 0/2/3/4/-1 can never be taken for a mode. (1 is Wide's
own value now and is not treated as stale; the old key is a separate key and
goes away.)

**The runtime is the checkpoint's source plus one log line.**
`runtime/thread_limit.h` is deleted and `platform.cpp` /
`renderer_libraries.cpp` are back to the checkpoint's source; the pinning code
itself is unchanged. What was added is one line, once per process, when the
runtime takes its mode:

    pinning: PES17_PINNING="wide" taken as wide; clusters prime 0x80 perf 0x70 worker 0xf

-- the value received, how it was read (`auto` for the empty value the row
sends for Automatic; `off`/`shared`/`big`/`render` as themselves; `unknown` for
anything else), and the cluster masks the ordering was built from. The
per-thread `Cpus_allowed_list` that `tools/ab_window.sh` dumps still shows the
result; the line says what was asked for and what the topology made of it, so an
A/B run proves its own configuration instead of trusting the harness. Rebuilt
with the checkpoint's kit -- one recompile (`platform.cpp`) and one link,
`3eb5cdd2...` unstripped. No new affinity strategy, and no claim here that
either mode changes fps or heat.

**Checks actually run.** `:app:testDebugUnitTest` 405 tests, 0 failures,
including the new `CpuPinningTest` (6): only the two measured modes are
offered; the default is `AUTO` and maps to `""`; every offered value is a mode
`PES17_PINNING` parses (`{"" , "wide"}`); 2/3/4/-1/5/64/-7/`Int.MIN_VALUE`/
`Int.MAX_VALUE` all read as Automatic; the two labels differ; storage
round-trips. The test also caught that 1 now means Wide, so it cannot sit in
the stale list. Release APK versionCode 49 / 0.2.9, arm64-v8a, signed,
50,286,735 bytes, SHA-256
`349ae51111b1dee6c0b7d38b8f4527ba9b63ff7567401e791250473da15c6d66`; inside it
`lib/arm64-v8a/libpes17.so` hashes to
`d34c04d2e0cfb86bd5843f1bcc11d779b9594ce183d456f6edf810ebbb41c92d`, contains
`PES17_PINNING`, `wide` and the `pinning:` line, and has no
`PES17_THREAD_LIMIT`; the dex carries `PES17_PINNING` and no
`PES17_THREAD_LIMIT`; the `cpu_pinning*` strings are in all six languages.

**Still not verified.** No device has run this build and the `pinning:` line has
not been seen in a real `game.log`. Whether Wide helps, hurts or does nothing on
a MediaTek phone is unmeasured -- the option exists only because the engine's
notes locate the contention. The repeatable plan, with the log line, the
affinities, temperatures and run-queue numbers to record, is
[docs/performance.md](docs/performance.md) section "CPU Pinning: Automatic vs
Wide (MediaTek, not yet measured)". If Wide does not tie or win there, it
should be deleted rather than kept as a guess.

### Frame times against Winlator Mali (0.3.0, 2026-11-28)

A player reports this port's FPS is less stable than the same title in
Winlator Mali Bionic 1.2.1. Nothing was measured on a phone in this pass; the
work is the audit, the instrumentation that turns the report into numbers, and
one lever to test the mechanism it points at. The full text, with the
comparison and its decision rule, is
[docs/performance.md](docs/performance.md) section "Frame times against Winlator
Mali".

**What the audit found.** Presentation is FIFO and nothing else
(`presenter.cpp`, `info.presentMode`), with `minImageCount = max(caps
.minImageCount, 2)` and `kFramesInFlight = 2`: a frame that misses its refresh
waits a whole one, so work that sits *at* the panel's rate is shown as 60 and 30
alternating. Every present is also placed on the panel's measured boundary
(`pacing.h`, `NextBoundary`) and at 60 the guest's blank follows the panel
through `VK_KHR_present_wait`. Winlator Mali's own commit history did the
opposite of both: it **reverted** "Frame pacing: with an FPS limit, game frames
are presented on an even vsync-aligned beat (eglPresentationTimeANDROID)" and
kept "releases spaced 1/limit apart, late frames released at once". That is the
closest thing to evidence available without the phone, and it is a hypothesis,
not a result.

The rest of the pipeline came out clean, in the order a frame goes: the
renderer waits on `vk::WaitUntilTaken` for the presenter's copy, bounded at
250 ms, so it never draws into an image being read and never waits on a hidden
window; there is one full-frame GPU blit per present and no CPU-side frame copy
anywhere on the hot path (the overlay's `memcpy` is press-time only); the
`vkAcquireNextImageKHR(UINT64_MAX)` and the slot fence wait are on the
presenter's own thread, which the guest does not wait on; every
`vkDeviceWaitIdle` is lifecycle (surface change, teardown, texture-cache
eviction, upscaler/framegen init), never per frame. Streaming, audio and input
were measured before (`PES17_STREAM_TRACE`): the loader is paced by the title,
not the disk or core starvation, and `stutters.h` already attributes every
>25 ms world-frame gap to shader translation, pipeline builds, texture reads,
GPU waits, occlusion reads or ring batches.

**What was added.** `runtime/frame_stats.h` (a window of intervals answering
mean, p50/p90/p99, worst, the 1% low and the counts over 1.5x and 2x the run's
own target) and its check `tests/frame_stats_test.cpp`, 29 checks; one
`fstats:` line per 600 presents in `game.log` carrying those plus the
resolution, the limit, the present mode, duplicated blanks, dropped frames and
the phone's thermal status, with a gap over 500 ms restarting the window rather
than becoming its worst frame; `PES17_PRESENT_MODE=fifo|mailbox|immediate`,
checked against the surface's own list and logged with that list at swapchain
creation, **unset still FIFO**; and `vk::renderer::ThermalStatus()` for the
line. No frame generation, affinity or "performance mode" was touched.

The engine's own source is not tracked in this repository. The change as a
patch against the checkpoint's tree (engine commit `4e2a680`) is
`patches/tfix6-frame-stats-and-present-mode.patch`: six files, and it applies
with `patch -p1` from the engine tree's root -- the dry run against the
pristine checkpoint source is clean.

**Checks actually run.** `ctest` over the native checks: 20 of 20 pass,
including the new `frame-stats`; `bc-test` cannot be configured on this machine
(no Vulkan headers outside the Android toolchain) and is the only one not run.
The engine rebuilt from the checkpoint's source (`presenter.cpp`,
`renderer.cpp`, plus the 16 units that include `renderer.h`) with no errors, and
the packaged engine contains `fstats:`, `PES17_PRESENT_MODE` and
`surface present modes`. Release APK versionCode 50 / 0.3.0, arm64-v8a, signed,
50,288,271 bytes, SHA-256
`cf7608858d7fc6a382b3995b95e6f275c7e5fd221524a00df8a2c6058aa929f5`; its
`lib/arm64-v8a/libpes17.so` hashes to
`0f23d706edc36ecbd0173fd410a9489079482edd31cb56957817b5a185635e68`.

**Still not verified.** No phone ran this: the `fstats:` line has not been seen
in a real `game.log`, and whether FIFO is the instability's cause is exactly
what the on-device A/B (fifo against mailbox, 60 first, then every supported
limit) is for. No claim is made that frame times improved.

### Graphics preset "Lowest" (0.3.1, 2026-11-28)

A fourth preset, for the Helio G85 class of phone (Mali-G52 MC2, 2x A75 + 6x A55,
4-6 GB) at a 30 FPS target. It is **offered, never detected**:
`DeviceProfile.Tier.LOWEST` sits at the bottom of the enum, where
`classify`'s `minOf` still works, and nothing in the classifier maps to it -- so
a G85 that detected Low before this build still detects Low, and no phone is
moved onto a new preset by installing an update.

| Setting | Lowest | Low | Reaches the runtime as |
|---|---|---|---|
| Scene resolution | 50% | 60% | `PES17_SCENE_SCALE=0.5000` |
| Internal resolution | 1x | the player's | `PES17_SCALE=1` |
| Multisampling | off | off | `PES17_NO_MSAA=1` |
| FSR | off | off | `PES17_UPSCALER=""` |
| Anisotropic filtering | 1x | 2x | `PES17_MAX_ANISO=1` |
| Vertex shadow buffer | skipped | kept | `PES17_NO_SHADOW=1` |
| Crowd | off | the player's | `PES17_NO_CROWD=1` |
| Frame limit | 30 | 30 | `PES17_FPS_LIMIT=30` |
| Heat rule (dynamic scale) | on | on | `PES17_HEAT_SCALE=1` |
| Load rule | on | on | `PES17_LOAD_SCALE=1` |

**Where the two scene-size switches act.** `PES17_SCENE_SCALE` and `PES17_HEAT_SCALE`
are read only at 1x internal resolution and below (`runtime/gpu/vulkan/renderer_state.h`,
`SceneScaleFor`: `g.scale <= 1.0f`); above 1x the multiplier sets the scene's drawn size
itself, and `SceneScaleFor` keeps full-size surfaces. On those settings both controls used
to look live while the runtime ignored them. Settings now dims and disables Match render
quality and Lower quality when hot, and Quick graphics shows them as `At 1x only`, with the
reason printed under the slider (`GraphicsOptions.sceneScaleApplies`, pinned in
`GraphicsOptionsTest`). Turning internal resolution back to 1x or below restores them with
the saved values. The internal multiplier itself is offered in percent -- 50 to 300, a quarter
step at a time -- and `PES17_SCALE` takes it as a number rather than a whole one.

Every value is one the pages already offer (`GraphicsOptions.SCENE_PERCENT`,
`INTERNAL_SCALE`, `MAX_ANISO`, `FPS_LIMIT`), not a new number: 50% is the
smallest scene, 1x the smallest internal scale and the smallest anisotropy, 30
the lowest limit. The 30 FPS limit is the one the pacing system already treats
specially (`pacing.h`: presents in order, every second boundary), and the preset
touches neither `PES17_PACING` nor `PES17_PINNING` -- both stay the player's.

**Why each cut, and why not more.** The scene at 50% and the internal scale at
1x are the two that remove the most fragments; MSAA off removes the multisample
attachments as well as their resolve; the vertex shadow buffer is the largest
single buffer a low-RAM phone gives up; the crowd is thousands of draws; 1x
anisotropy halves the pitch's texture samples. Nothing essential is removed --
the scene pass, its depth buffer, the resolve and the present are untouched, so
the picture is smaller and flatter, not wrong. **Not** set: the texture budget
(`PES17_TEXTURE_BUDGET_MB`) stays on auto, because the engine already sizes it
from MemTotal and forcing the slider's smallest value would evict and re-upload
textures -- spending frame time to save memory the preset has already saved
elsewhere. No engine change was needed: every lever above already existed and
was already pushed by `GameActivity`.

**What changed in code.** `DeviceProfile.Preset` gained `crowd: Boolean?` (null =
not this preset's to set) and `renderScale: Int` (0 = leave the player's
multiplier alone); both default so High, Medium and Low write exactly what they
wrote before, and `DeviceProfileTest` asserts that field by field. The tier is in
`SettingsActivity` (a fourth button), `QuickGraphics` (the in-match page builds
its rows from `Tier.values()`), and `preset_lowest` is in all six languages.

**Checks actually run.** `:app:testDebugUnitTest` **414 tests, 0 failures**,
including the new `DeviceProfileTest` (9): tier ordering, the three existing
presets unchanged value by value, Lowest no more expensive than Low on every
lever, every preset value an option the pages offer, the 30 FPS limit present and
the pacing keys untouched, the scene at the slider's floor, a G85 still detecting
Low, no spec combination ever detected as Lowest, and the preset being
vendor-free. Release APK versionCode 51 / 0.3.1, arm64-v8a, signed, 50,289,291
bytes, SHA-256
`970aefed84ea8d05b6c01394bc52b430d8212e888b84be6afc4a813645314e58`, carrying the
same engine as 0.3.0 (`0f23d706...`); `LOWEST` is in the dex and `preset_lowest`
in `resources.arsc`.

**Still not verified.** No Helio G85 (or any phone) ran this. Whether the preset
holds 30 FPS on a G85 is unmeasured and is not claimed; what it is is every
GPU-cost lever this port has, at the cheapest value the app already allows, with
the heat and load rules left on to absorb what the phone cannot hold. The
comparison: same match, same macro, Lowest against Low at 30, reading the
`fstats:` line (p50/p99, 1% low, spikes over 1.5x and 2x) plus
`dumpsys thermalservice`, three interleaved pairs, and the preset kept only if
its p99 and 1% low are better at the same limit.

**Preset switching (0.3.2).** The first cut of Lowest left two settings behind
when a player chose Medium or High afterwards: the crowd stayed off and the
internal multiplier stayed at Lowest's 1x. `Preset.crowd` was nullable and
`renderScale` 0 meant "leave alone" -- right for not clobbering a player's
choice, wrong once a preset had set one. Now every preset states the crowd (the
three say on, Lowest says off), and the multiplier moves only when a preset pins
it: `DeviceProfile.scaleShift` remembers the player's own value the first time a
pin overrides it (`Prefs.renderScaleBeforePin`), and the next preset that does
not pin restores it and forgets it. Both pages run the same helper, so switching
in the launcher and switching in the pause menu behave alike; the in-match page
writes that one key immediately, the same small write its pacing rows already
do.

`DeviceProfileTest` grew to 14 checks: the reported switch (a 2x player takes
Lowest, which pins 1x and remembers 2; Medium then restores 2x and the crowd), a
preset that does not pin leaving a chosen 3x alone, pressing Lowest twice not
remembering its own 1x, a fresh install having nothing to restore, and every
restored value being one the page offers. **419 tests, 0 failures.** Release APK
versionCode 52 / 0.3.2, 50,289,555 bytes, SHA-256
`c77efc2830f582fb166a3b5720cf2a55ef538c92b56773311c8cdf59e18b88ec`. The
Lowest-versus-Low comparison, in the same shape as the CPU Pinning plan, is
[docs/performance.md](docs/performance.md) section "Lowest preset against Low at
30 FPS".

**Lowest hint (0.3.3).** The Graphics page now says what the button is for,
under the preset row: "Lowest targets Helio G85-class phones at 30 FPS. Not yet
verified on a device." (`preset_lowest_hint`, all six locales). Release APK
versionCode 53 / 0.3.3, 50,290,823 bytes, SHA-256
`31a62aabcd663891533e77297207133ed3270b3a0058f9720515d3029cc6f3a8`.

**Device isolation (no runtime change).** Nothing low-end was added to the
runtime: the Lowest preset is a table of existing switches, written by a button,
never detected, and the renderer's own vendor branches (Adreno BC decode off,
Qualcomm `staticStates`, Mali pipeline-cache persistence, `IsMali()`) are as they
were. What did change is the checking: `DeviceProfileTest` now locks the
Snapdragon column of the GPU table model by model, asserts a high-end Adreno
(650/740/750) still detects as High with the High preset's values, that only
Lowest turns the crowd off, and that an unknown GPU still falls back to Medium.
**423 tests, 0 failures.** The rule for anything Mali-specific from here: gate on
`VkPhysicalDeviceProperties.vendorID` (ARM 0x13B5) **and** the detected tier, do
not touch the Adreno path, and measure on both.

## Session checkpoint (tfix6)

- **Branch / commit:** `tfix6` @ `df1ff6cbd933207e4edf390771a2e8e87aababe1` (pushed to `origin/tfix6`).
- **Checkpoint archive:** `_checkpoint/pes17-recomp-tfix6-session-checkpoint.tar.zst` — engine source and
  its incremental `build-android/` tree, `engine6`–`engine9` prebuilt libs, the Gradle `android/app/build/`
  tree, the portable kit (`kit.tar.zst`, scripts), the 0.3.4 APK, a `git bundle` of every ref, the working
  tree, and `CHECKPOINT-RESUME.md` with the exact resume commands.
  - size **2,230,853,059 B (2.23 GB)**, SHA-256 `ff0d347cb6ee333f50c129824fc681d36cbda6c310166c6951cc7c0d2a7113a3`,
    21,270 entries. Stays in the workspace at `_checkpoint/pes17-recomp-tfix6-session-checkpoint.tar.zst`.
  - **GoFile:** GoFile refused the single 2.2 GB PUT (curl timeout, twice), so the archive was split into
    five byte-exact parts (`_checkpoint/ck-split-aa` … `-ae`, 450 MiB each except the last at 327.5 MiB) and
    each part uploaded and md5-verified against the local file:

    | part | bytes | md5 | link |
    |---|---|---|---|
    | aa | 471,859,200 | `50b10de8c79823063806b27792e75656` | https://gofile.io/d/yDDGyMCI |
    | ab | 471,859,200 | `fd212fa1f456fdbfe48875a0a2606f8a` | https://gofile.io/d/80YbDgpM |
    | ac | 471,859,200 | `119a2d11c91671218aa3420d15f479ea` | https://gofile.io/d/WCVn4Fik |
    | ad | 471,859,200 | `3f47b12eec5c23fdebebbc6513002fd1` | https://gofile.io/d/zHcBs4vu |
    | ae | 343,416,259 | `46e22d02b2a7547b178f84501bcb30a1` | https://gofile.io/d/BWNLqoRZ |

    Reassemble with `cat ck-split-aa ck-split-ab ck-split-ac ck-split-ad ck-split-ae >
    checkpoint.tar.zst` — the concatenation re-hashes to the SHA-256 above (checked). All five pages answer
    HTTP 200. Rebuild the parts from the archive with `split -b 450M` if they are ever lost.
  - `CHECKPOINT-RESUME.md` and the archive's own `./CHECKPOINT-RESUME.md` carry the restore, build and test
    commands verbatim.
- **Build directory (still on disk, never cleaned):** `_checkpoint/pes17-native-engine-checkpoint-tfix5/build-android/`
  for the engine, `android/app/build/` for Gradle.
- **Incremental engine resume:** `ninja -C _checkpoint/pes17-native-engine-checkpoint-tfix5/build-android`
  (re-configure only if the CMake cache is lost; the command is in `CHECKPOINT-RESUME.md`).
- **Progress:** Lowest preset + switch fix + preset hint + frame-stats patch committed and pushed; the last
  commit is test-only (Snapdragon/Adreno regression checks, 423 tests green). No device measurement exists.

## tfix6 (2026-11-28): first-install language, a readable install popup, a permanent SKILL button, the RS that pushes

**Reference build.** `pes2017-recomp-tfix6-0.3.4-snapdragon-regression.apk`
(<https://gofile.io/d/emMhAT7d>), downloaded and unpacked:
versionCode 54 / 0.3.4, arm64-v8a. Its `lib/arm64-v8a/libpes17.so` is 139,437,904
bytes, SHA-256
`0f23d706edc36ecbd0173fd410a9489079482edd31cb56957817b5a185635e68` (the engine
0.3.0-0.3.3 packaged), and that directory is the `-PprebuiltNative` input this
pass built with. It exports `nativeSkillStick` and `nativeMatchState` and carries
`PES17_PRESENT_MODE` / `fstats:`.

The GoFile *contents API* answers `error-notPremium` to guest tokens and this
VM's egress times out against `api.gofile.io`/`gofile.io`, while the `store-*.gofile.io`
hosts answer. The APK was fetched through the cloud browser's own download URL,
and this pass's upload used the store host's `contents/uploadfile` endpoint.

### 1. Language before the game files

`activity_install.xml` has a LANGUAGE row above the source: a 56 dp card whose
left side is the translated label and hint and whose right side is the current
language's own name. `InstallActivity` initialises `Prefs` and calls
`Localization.ensure` before `WrapperTheme.apply`, so the installer itself opens
in the saved language; tapping the row opens the same `LanguagePicker` the
launcher uses, the row is disabled while a copy or install runs (the locale
change rebuilds the activity), and the chosen source is saved in
`onSaveInstanceState` so that rebuild does not lose it. New strings
`install_language_hint`, `install_complete_title`, `install_complete_hint` are
in all six languages (`tools/i18n/*-extra.tsv` plus the `values-*` files;
`TranslationsTest` pins them).

### 2. The install popup's two invisible buttons

The popup was an `AlertDialog` with `setPositiveButton(play)` /
`setNegativeButton(close)`. Its labels are drawn by AppCompat's alert button
bar, which resolved the theme's `buttonStyle` (`PanelButton`: white ink,
`pes_on_dark`) without that style's blue page background, so two white labels
sat on nothing. Both fixes are in: the wrapper themes now set
`alertDialogTheme` to `Theme.PES17.Dialog` / `.Dark`, which define a
theme-following surface (`bg_dialog_surface`) and a `buttonBarButtonStyle`
(`DialogTextAction`, theme ink) for every dialog; and the install popup is now
`InstallCompleteDialog`, a card the app owns (`dialog_install_complete.xml`,
`bg_install_card`, `bg_button_kickoff`, `bg_button_close`): deep-navy card,
KICK OFF white inside a 2 dp crystal-blue outline with a halo, CLOSE crystal
blue (`#6FE9FF`) on a dark chip, both opaque, 54 dp minimum height, equal
weight, wrapping labels, width 92 % of the screen capped at 520 dp, and Back =
CLOSE. The buttons read `R.string.play` ("KICK OFF") and `R.string.close`
("CLOSE"), so they are translated in the other five languages.

### 3. The SKILL button that vanished

The wheel is `ControlElement("trick", TRICK, shownWhen = MATCH)` and
`shownIn` consulted `phase.shows(...)`, so every menu the engine named
(`MatchState.MENUS`: the in-match pause sheet, substitutions, the walk-out)
took the button off the pad. `ControlElement.shownIn` now ignores the phase and
match state for `ControlKind.TRICK` only; `visibleIn` (the player's switch)
still applies, and the default mask is `ALWAYS`. Layouts saved with
`"when": "MATCH"` load unchanged and show the wheel. No other control's phase
rule moved. `ControlLayoutPhaseTest` pins all phases/states/stances, a saved
MATCH layout and that LOOK still hides in menus; `SkillWheelTest` now expects
ALWAYS.

### 4. RS is the right stick, pushed every sample

The flick path (`flicking`, the default) handles an RS thumb in
`ACTION_MOVE`: it sends the flick travel (`nativeSkillTouch`) and writes the
same travel into `stickPositions` for the analogue axes — but the branch
returned without `changed = true`, so `pushState()` was never called for those
moves and the held deflection never left the app: RS arrived at the title only
as the runtime's short skill pulses. The branch now marks the change, so the
summed right axes go out exactly as they do for a non-flick sample
(`rightStick.add` -> `rightX/rightY` -> `nativeTouchState` -> `pad.rightX/Y` ->
`thumbRX/thumbRY`). The left stick, the look region, the sweep and every button
mapping are untouched; `RightStickTest` still pins the axes arithmetic.

### 5. The language submenu under Dark Mode

`LanguagePicker` was `AlertDialog.Builder(...).setSingleChoiceItems(...)`, i.e.
a stock AppCompat list on the stock dialog surface: grey under the navy main
menu, and it did not follow the mode. It is now an `AppCompatDialog` on
`Theme.PES17.Dialog` or `.Dark` (chosen from `Prefs.darkMode` when it opens)
with `dialog_language.xml` and rows built in code: card `?attr/pesCard`, ink
`?attr/pesText` / `?attr/pesMuted`, the chosen row on `?attr/pesRowTop` with a
2 dp `?attr/pesInfoText` edge, a tick and bold-italic, 48 dp rows, and a
scrolling list so six rows plus CLOSE fit a landscape phone. Light Mode gets the
light card from the same code.

### Checks actually run

- `./gradlew :app:assembleDebug -PprebuiltNative=<0.3.4 lib dir>
  -PES17_VERSION_NAME=0.3.5 -PES17_VERSION_CODE=55`: **BUILD SUCCESSFUL**
  (3 m 13 s), JDK 17 / SDK 35 / build-tools 35.0.0.
- `./gradlew :app:testDebugUnitTest`: **424 tests, 0 failures** (after updating
  `SkillWheelTest`'s `shownWhen` expectation; the new
  `ControlLayoutPhaseTest.theSkillWheelIsNeverHiddenByTheEnginesPhaseOrMatchSignal`
  and the three new keys in `TranslationsTest` are included).
- Every `res/**/*.xml` parses; `aapt2 dump resources` shows
  `install_complete_title` in `()`/ar/fr/es/ru/pt-rPT; the packaged
  `lib/arm64-v8a/libpes17.so` hashes to `0f23d706…`.

### APK this pass

`android/app/build/outputs/apk/debug/app-debug.apk` (copied to
`pes2017-recomp-tfix6-0.3.5-language-kickoff-skill-rs.apk`): **58,202,322
bytes**, SHA-256
`32ef9113ca1778731f004e0cdc8f939984be732e87946fc96b645e9fb8a32206`, md5
`f7f67132d4cf5c562cb74c8a1ae5677f`, versionCode 55 / versionName 0.3.5,
minSdk 26 / target 35, arm64-v8a, **debug build, not release-signed** (the debug
keystore only, as built; no signing step was run). On GoFile:
<https://gofile.io/d/lvE7MgKA> (58.2 MB, md5 matching the local file; the
round-trip download re-hashes to the same SHA-256).

### Still not verified

No Android device or emulator here: the install page's language row, the
popup's two buttons, the wheel through an in-match pause sheet, the language
dialog in both modes, and RS in a real match were not viewed or played. What is
verified is the sources, the JVM suite, the build, and the APK's contents.

## tfix6 (2026-11-28): the skill system, app-side

**What changed.** The wheel's `nativeSkillPlay` path is replaced by timed macros
built in Kotlin: the packaged engine cannot play a left-stick exit, a button
sequence or a two-part RS gesture, so `SkillCatalog` (50 skills and combos),
`SkillMacro` (milliseconds to guest frames at 30-60 fps) and `SkillPlayback`
(one macro at a time, with the input lock) now own the whole move. `docs/skill-macros.md`
has the catalogue, timings, lock, migration and the list of what is unverified.

**Two buttons.** `trick` and `trick2`, four sectors each (right, up, left, down),
independent geometry, switch and mapping, with every catalogue entry available
on both. The editor edits whichever is selected. `controls.json` is version 10;
the migration folds the old eight-sector ring into four cardinals, borrowing an
unused diagonal where an axis was empty, and renames native indices onto the
catalogue.

**The disappearing button.** Root cause was `ControlElement.shownIn` consulting
the engine phase/match state against the shipped `MATCH` mask; the exemption for
`ControlKind.TRICK` (both buttons now) keeps them up through every menu the
engine names.

**The lock.** `pushState()` returns early while a macro plays, the physical pad is
sent neutral, a second macro cannot start, and pause/cancel/focus-loss/detach/
phase change/release all stop it and reset the wheel, flick, tap and latch
classifiers.

**Checks actually run.** `:app:testDebugUnitTest` **440 tests, 0 failures**
(`SkillMacroTest` new, `SkillWheelTest` rewritten, `WheelGestureTest`,
`PadGesturesTest`, `LayoutEnvelopeTest` updated for four sectors and version 10);
`:app:assembleDebug -PprebuiltNative=…` **BUILD SUCCESSFUL**, JDK 17 / SDK 35.
The packaged `lib/arm64-v8a/libpes17.so` is `0f23d706…`, i.e. the same engine as
0.3.0-0.3.5: nothing in the runtime was rebuilt or patched.

**APK.** `android/app/build/outputs/apk/debug/app-debug.apk`, versionCode 56 /
0.3.6, debug (debug keystore only), 58,217,014 bytes, SHA-256
`73a1d6179a49b4d379247b202329fe081e9d46551f56fc1d13c72103ae2cd8d6`, md5
`9c05bc98f08aca73e3384786868df966`, arm64-v8a. On GoFile:
<https://gofile.io/d/hkquDtPw>.

**Still not verified.** No device or emulator: no macro was played in the title,
no sequence was tuned against it, and the buttons were not seen on a phone. The
mappings follow the supplied sheet; the timings are its initial ranges.

## tfix6 (2026-11-28, later): engine re-check, signature, input-path fixes — 0.3.7

**Reference re-checked.** `lvE7MgKA` re-downloaded (58,202,322 B, SHA-256
`32ef9113…a32206`); its `libpes17.so` is `0f23d706…` — identical to 0.3.6, so
there was no newer engine to integrate.

**Signature.** Debug variant signed by AGP with the Android debug key
(`CN=Android Debug`, cert SHA-256 `313c8625…69d0`), v2 only, no release key.
An unsigned copy (`app-debug-unsigned.apk`) is produced by stripping the signing
block; it is zip-valid but not installable.

**Input-path fixes.** Native flick pulses could overwrite the macro's RS in
`android::input::Poll`; the flick sequencer is now cleared at macro start and RS
touch travel is ignored while it plays. Physical-pad state held down before the
macro was merged into every frame; `GamepadInput.muteAll()` now runs at macro
start. Ticker scheduling is absolute rather than cumulative.

**Checks.** 442 JVM tests, 0 failures (two combo/order tests added);
`:app:assembleDebug` BUILD SUCCESSFUL. No device (`adb devices` empty) and no
`/dev/kvm`, so in-game behaviour remains unverified.

**APK 0.3.7.** versionCode 57, debug-signed, 58,217,314 B, SHA-256
`f639dd7c…3035`, md5 `0af589e11236e481dd38b2e05f2d3620`; unsigned copy
58,213,218 B, SHA-256 `c4adc80a…9650`. Engine `0f23d706…` in both.

## tfix6 (2026-11-28, later again): the preview's sprint halo — 0.3.8

**The change.** The Left stick customization preview (`LeftStickPreviewView`) now
passes `sprintHalo = touched && sprintLatch.active` to the shared `StickArt.draw`,
so a run lights the preview's rim with the same two blue rings the MATCH stick
wears in the touchscreen layout. It is the one drawing routine and the one
condition; the pad, its geometry, its throw and every other control are
untouched, and the flag is read only by that call. `docs/touch-controls.md`
records it.

**Checks.** 442 JVM tests, 0 failures; `:app:assembleDebug` BUILD SUCCESSFUL
(JDK 17, SDK 35). No device (`adb devices` empty) and no `/dev/kvm`, so the halo
was not seen on a phone: the drawing path and the condition it passes are what
was verified.

**APK 0.3.8.** versionCode 58, debug-signed (Android debug key, v2), 58,217,290
B, SHA-256 `7532693954b4e8c92bba5e6c3049627a530663553c06f26def4935b308ad59b3`,
md5 `65dd751ec02fb24ee724ae26bdaa68e4`; unsigned copy 58,213,194 B, SHA-256
`f676e17ca00a4e32b96a7a15f0d05d835d24a8fff082ffe8edd4f9f63027cb61`. Engine
`0f23d706…` in both.

## tfix6 (2026-11-28, 0.3.9 debug): short skill labels, one stick-switch owner

**Skill labels.** A label was the move's name plus its execution: `pickSkillMove`
appended every note and ability, and a sector row read `Right: SHIELD -> DRAG
BACK -> TURN UP`. `SkillCatalog` now carries a compact `label` per id (Double
Touch Up, Reverse Elastico, Fake Shot → Chop Up, …; the label and ring-fit checks
are in `SkillWheelTest`), used by the sector list and the picker. The ring's own `short` codes were trimmed to 8 characters so a wedge
holds them. The whole mapping and the timed sequence moved to a new **Skill
details** page in the same editor (`SkillCatalog.describe`), so no instruction
was dropped, only moved. No macro, timing, mapping or layout index changed.

**The switch.** The auto MATCH/MENU switch had three owners: the overlay's sheet
latch, a kick-off heuristic (`kickOffPending`, two probes, a 60 s window) and
`StickSwitch`. The heuristic is what ate the second START: every re-entry into
the Match phase restarted the window, and a press with a neutral stick was read
as the pre-match skip, so the pause sheet never moved the switch. `StickSwitch`
is now a class with one state and one `decide()`, fed press edges, the engine's
named flow, the phase and the pause; it reports only real transitions, a named
flow that is not the match closes the pad's sheet, and only `MatchSetup`
(`MatchState.LOADING`) is the pre-match skip. The overlay's own override field,
`StickSheet`, `sheetAfter`, `inMatchFlow` and the kick-off probes are gone.
`setStickStage` also drops the movement stick's deflection with the run, so
neither half leaks into the other. `StickSwitchTest` drives the nine required
sequences (MATCH→Start→MENU, MENU→Start/Cross→MATCH, both fast pairs, a real
menu's START, repeats, auto off, and a navigated sheet) and asserts the mode and
the order of the stages, not that a callback ran.

**Checks.** 443 JVM tests, 0 failures (`:app:testDebugUnitTest`, JDK 17, SDK
35); `:app:assembleDebug` BUILD SUCCESSFUL with the 0.3.8 engine
(`-PprebuiltNative`, `libpes17.so` `0f23d706…`). No device (`adb devices` empty)
and no `/dev/kvm`: the fast transitions are covered by the unit tests and by
nothing else yet, so they still need a phone.

**APK 0.3.9.** versionCode 59, versionName `0.3.9-tfix6-debug`, debug-signed
(cert SHA-256 `cf2f99f9…b1455f`), 58,219,294 B, SHA-256
`75cbee598316cf3272b496f53e9a24acf269b6ac76da1f07059fc009e34b2ddd`, md5
`ce8bde6e194a6b1c7c941334d161ff3f`; engine `0f23d706…`. The debug key generated
on this machine is not the one that signed 0.3.8 (`313c8625…`), so Android
refuses it as an update: uninstall 0.3.8 first, which also clears its saved
layout and settings. Uploaded as a new guest page, `https://gofile.io/d/oHGGXyLn`
(not added to the `DgDYjpTS` folder: writing into that account needs its own
session token, which was left in the browser).

**APK 0.3.10.** Everything above, plus the guide's removal and the disabled
scene-quality controls on 2x/3x. versionCode 60, versionName
`0.3.10-tfix6-debug`, debug-signed with the same key as 0.3.9
(`cf2f99f9…b1455f`), 58,176,098 B, SHA-256
`cf42a11e83fa1b03818e154b43baaec17dc064c6e20ac73a5d60cff2634d1654`, md5
`c027781ec7d7ae1e026292865e019428`; engine `0f23d706…`, byte-identical to the
`libpes17.so` in the 0.3.8 APK, packaged with `-PprebuiltNative` (nothing of the
runtime was compiled). Built from `tfix6` `71f0a92`, `:app:assembleDebug`
BUILD SUCCESSFUL in 1 m 5 s after 444 JVM tests with 0 failures; `aapt2 dump
badging` reads the version, `apksigner verify` the debug certificate, and
`ControlGuideActivity` is absent from the APK while `quality_needs_1x` is in its
`resources.arsc`. On GoFile: <https://gofile.io/d/IH2CxQHI>. Still not verified
on a phone: the dimmed controls, the guide being gone, and the fast
Start/Start menu pairs.

## V0.2.4 release (tfix6): unsigned release apk, default pad from the reference

**APK V0.2.4.** versionCode 61 (over the 0.3.10 debug build's 60, so it installs
as an update), versionName `V0.2.4`, **unsigned** on purpose:
`app-release-unsigned.apk`, 50,288,456 B, SHA-256
`b0a40a47769ccbef77be004a8d5b23ffcb560ae1234b109c0c29b1818a7c49f5`.
`:app:assembleRelease` BUILD SUCCESSFUL in 1 m 15 s with
`-PprebuiltNative=libpes17_prebuilt` (nothing of the runtime was compiled);
455 JVM tests, 0 failures (BuiltinLayoutTest checks the shipped pad parses to
the reference fractions, StickSwitchTest that a fresh install is Manual and
that Auto still follows when it is switched on). `apksigner verify` says
`DOES NOT VERIFY — Missing META-INF/MANIFEST.MF`, which is what an unsigned apk
is. R8 ran (`minifyReleaseWithR8`, 79,315-line `mapping.txt`, 20,567-line
`usage.txt`) and the dex went from 7.9 MB to 1.2 MB; the manifest's own
components and the JNI bridge are kept by name in `proguard-rules.pro`.

Engine: `0f23d706edc36ecbd0173fd410a9489079482edd31cb56957817b5a185635e68`,
taken from the supplied `pes2017-recomp-tfix6-0.3.10-debug.apk`
(SHA-256 `585ccf7b…56b705`) and byte-identical to the engine 0.3.8/0.3.9/0.3.10
shipped. Binary only: that apk carries no sources, so no engine source was
recovered, and nothing of the recompiled tree was rebuilt. `tools/engine_pin.sh`
now pins this engine; `ENGINE_APK_SHA256` is the supplied container and must be
re-cut from the signed `pes17native.apk` when it is uploaded.

What changed on the Android side: the pass button's down swipe is LB alone
(`Switch Player`), its tap is still the pass and is held back until the lift so
the two can never fire together; ATTACK / DEFENSE are `ALWAYS` instead of
`MATCH`; the Stick Switch row is gone from the pause menu and the Left Stick
mode defaults to **Manual** (`Prefs.DEFAULT_STICK_AUTO = false`, a saved choice
still wins, Auto works whenever it is set); the shipped pad is the reference
`controls-slot_1.json` (sizes,
positions, stick placement) so a fresh install and Reset to default both give
it. Not verified: any on-device claim — there is no phone or emulator here, so
the new pad, the swipe, the hidden row and the release apk itself are untested
on a device.
## tfix8: the sixteen-point round (Stretch kept, palette removed, X left swipe is a real R2 hold)

Branch `tfix8`, on top of `264cc44` ("Add Stretch to Screen, game-file backups,
stick mapping and real wheel names"). Built 2026-12-01.

**Environment.** This session had **4 cores, 8 GB RAM, 20 GB `/workspace`,
10 GB `/`, no root** -- twice the previous session (2/4/8) but still well under
the 8 cores / 16 GB the round asked for. The portable toolchain lives in
`~/toolchain`: Adoptium JDK 17, Android cmdline-tools with platform-35 and
build-tools 35.0.0, and pip `cmake 4.5.1` / `ninja 1.13.2` / `ziglang 0.17.1`
(clang 22.1.8) behind the `~/toolchain/zigcc` and `~/toolchain/zigcxx`
wrappers. No NDK is installed.

**The supplied XEX.** `default.xex`, 32,493,568 B, SHA-256
`b914ec9a1abb3a9b42a64255b6aa8ff27312da126f7c18f8c880106b832779e6`, which is
the `PES17_XEX_SHA256_SP` value `build.sh` already expects. It was not
committed and is not in the checkpoint archive.

**The latest release, inspected rather than assumed.** The newest GitHub
release is tag **V0.2.4** on `tfix6`, asset `pes17-V0.2.4.apk` 50,337,823 B.
Its `lib/arm64-v8a/libpes17.so` is **139,437,904 B, SHA-256
`0f23d706edc36ecbd0173fd410a9489079482edd31cb56957817b5a185635e68`** --
the same engine 0.3.8 through V0.2.4 shipped, and *not* the `cb1ba563...`
engine an earlier handoff entry mentions. `libc++_shared.so` is 1,253,544 B,
SHA-256 `cd61762848882a16c8244c964a6f396c0caa0b440588a210ce9cc4ab0e6d9f0c`.
The reference engine is kept in the checkpoint archive under
`engine/reference/`, apart from anything built here.

**The native engine was not rebuilt in the first pass of this round, then was
rebuilt later the same session** -- see "The engine, rebuilt from the XEX"
below, which supersedes this paragraph. The first APK of the round was a
packaging build with the V0.2.4 reference engine (`0f23d706...`) and has been
replaced by one carrying the fresh build (`cf336cf9...`).

**What changed in the Kotlin and JNI code.**

* **Stretch to Screen** (already on `264cc44`, verified here): the option sits
  directly below 16:9 in `activity_settings.xml`, is its own `Prefs` key
  defaulting to `false`, and is applied by `SurfaceSizing` / `GameActivity`.
  16:9 and every other display option keep their order and meaning.
* **Backups** (already on `264cc44`, kept): `GameFilesBackup.kt` still owns the
  SAF document tree, manifests, hashes and path validation. No defect was
  found in it this round, so nothing in it was changed.
* **Removed for good**: Roulette, D.touch, Rainbow, Drag BK and BODY FNT are
  gone from `BuiltinLayout.JSON` and from `ControlLayout.defaults()`. A saved
  pad cannot bring them back, because a layout only accepts ids its defaults
  still know. `SkillWheelTest` now pins the removal instead of the old palette.
* **X's left swipe is a true R2 hold**: `SwipeAction.hold(modifier)` (a
  `holdThrough` action) sends no button of its own, schedules no steps, and is
  never read as the player switch. `applyDefaultSwipes` binds it to X / LEFT
  (it was LT + shoot); `BuiltinLayout.JSON` matches. `TouchOverlayView` presses
  the modifier when the gesture is recognised, owns the bit so the button's own
  press is suppressed, and releases on lift / cancel / focus loss via
  `finishSwipe` and `clearLiveSwipe` -- one release path, so it cannot stick.
  An ordinary X tap is untouched, and the other three directions keep their
  tapped pairs. The hold is saved as `"h": true` in `swipeActions`, and a file
  without that field loads as a plain tap (the `swipes` reader also clears the
  hold flags, so an old pad cannot inherit it).
* **Possession / pitch signals**: `runtime/ball_state.h` defines the contract
  (`Possession`, `Field` bits, `Snapshot`, `UnavailableReason()`), `ball::Read`
  in `runtime/player.cpp` fills player position and yaw only when the address
  chain is derived, and `nativePitchSignals()` (12 floats) plus
  `nativePossession()` in `runtime/android/jni.cpp` expose it to
  `NativeBridge` / `PlayerPitchSignals`. **Possession reports UNKNOWN, not a
  guess**: `runtime/title.h` still has the client-state table at `0`, so no
  real ball-carrier id can be read. No offset or id was invented.
* **Defensive lanes**: `LeftStickMapping` documents that the title exposes one
  stick mapping, not a separate defensive lane table. The behaviour is
  preserved as-is rather than faked with a second mapping.
* **Skill names, favourites and the Auto Pick hint** (already on `264cc44`,
  verified): both wheels read `SkillCatalog` through `WheelLabel`, favourites
  and config load unchanged, and the Auto Pick the Best hint is the row
  directly after Frame Pacing in all six locales.
* `translations`: `swipe_group_holds` added to `values`, `-ar`, `-es`, `-fr`,
  `-pt-rPT`, `-ru`.

**Checks actually run.** `:app:testDebugUnitTest` with
`-PprebuiltNative=/tmp/prebuilt-engine`: **518 tests, 0 failures** (including
the new `HoldThroughTest` and the 11 native-contract checks in
`tests/ball_state_test.cpp`). Native suite:
`ctest --test-dir /tmp/build-tests -E '^bc$'` -> **20/20 passed**. `bc-test`
is excluded because it needs Vulkan headers that are not installed; that
exclusion is the project's own documented command, not a skip of a failing
test.

**APK.** `app-debug.apk`, versionCode **61**, versionName **V0.2.4**,
debug-signed, **58,221,056 B**, SHA-256
`afced93435054c589b929c84b6d72972b72162305913936ac29961ab121f77e0`. Packaged
`lib/arm64-v8a/libpes17.so` is the reference engine (`0f23d706...`). Not tested
on a device: there is no phone or emulator here, so the hold's feel, the
removed buttons on screen and the option's picture are unverified.

**Delivery for this round.** Debug APK (unsigned build variant, versionCode 61,
V0.2.4, SHA-256 `afced934...`): <https://gofile.io/d/Oy8rtHgC>. Checkpoint
archive `pes17-tfix8-checkpoint-2026-12-01.tar.zst`, 55,988,978 B, SHA-256
`c61fe99ed2c1dd47a60de0d1e7115b26020863cbe9eb6e834e3e41c638fb4495`:
<https://gofile.io/d/QYP9CgE5>. Neither file is on GitHub. The XEX is not
distributed at all.
## The engine, rebuilt from the XEX (same session, after the packaging build)

Item 12 is now done, on this machine, from `default.xex`. The APK that ships with
this entry carries the engine built here, and the V0.2.4 reference engine is kept
beside it, unchanged.

**Toolchain actually used.** Android NDK **r28c (28.2.13676358)**, installed to
`~/toolchain/android-ndk-r28c` (688 MB download, ~4.4 GB extracted). The host
recompiler (`third_party/XenonRecomp`) was built with the portable zig clang,
because GCC 13 rejects the vendored `XenonUtils/xbox.h` (anonymous union members
with constructors) and zig's libc++ needs `-include cstdlib` for the bundled fmt.
No vendored source was edited.

**The four stages, each one resumable.**

1. **Decrypt + analyse.** `RECOMPILE_ONLY=1 GAME=~/dl/xex ./build.sh` decrypts
   the XEX to `pes/default.pe`, runs `XenonAnalyse`, trims the switch tables
   (1,327 read, 3 trimmed), finds 2 missed `bctr` dispatches, writes 1,329
   tables and the helper map. Re-running it is cheap and idempotent.
2. **Recompile.** The same run generated `ppc/` in **one pass** (bounds
   converged, no `fixbounds` change), 0 jump-table errors, 44 undecodable words,
   723,212 definitions vs 361,887 references, 281 kernel imports (212
   implemented, 69 stubbed). Result: **1,420 files, 478 MB**. Kept in the
   checkpoint archive; `ppc/` is gitignored because it is machine output.
3. **Cross-compile.** Configured against the NDK toolchain
   (`android-26`, `arm64-v8a`, `c++_shared`, `PES17_DIAGNOSTICS=OFF`,
   `PES17_USE_SDL=OFF`, Release `-O2 -DNDEBUG`) and built with `ninja -j3`:
   **1,663 targets, 0 errors, one benign warning, about 50 minutes**, peak RSS
   about 1.3 GB. Ninja is incremental, so an interrupted run resumes where it
   stopped; the object tree stays in `build-android/`.
4. **Verify + package.** `tools/verify_android_libs.sh` reports LOAD segments at
   `0x4000` (16 KB) like the reference; `llvm-strip --strip-unneeded` cuts the
   library for packaging; Gradle packs it with `-PprebuiltNative`.
   `zipalign -c -P 16 4` passes on the APK.

**The build, in numbers.**

| | New engine | V0.2.4 reference |
|---|---|---|
| Unstripped | 463,181,936 B, SHA-256 `e53b8fa93d16c98cd0a2355d80b00631d34befd4e3a2854741351e5beef6c590` | -- |
| Packaged (stripped) | 139,422,208 B, SHA-256 `cf336cf90bcd9d32382ad1c128a269c655f6810b1fbecf76628d569e16700987` | 139,437,904 B, `0f23d706...` |
| `.text` | 0x4709ec4 | 0x470caf8 (11,316 B larger, 0.015%) |
| `.rodata` | 0x0dddfc | 0x0de2ec (1,264 B larger) |
| `FUNC` dynsyms | 725,395 | 725,413 |

The two are not the same file -- a different compiler version and flags cannot
reproduce a binary bit for bit -- but they are the same build in shape: text
within 0.015%, 18 fewer functions in the dynamic table, identical alignment,
SONAME and `NEEDED` list. That is the comparison asked for: a rebuild of the
same sources, not a copy of the reference.

**APK (this engine).** `app-debug.apk`, versionCode **62**, versionName
**`V0.2.5-native`**, debug-signed (certificate SHA-256
`820e606e3638f2b67ff177024923ccd44ace92ad7e5525d3d0bcb18b5a8baded`),
**58,206,816 B**, SHA-256
`c7c55d8d6bb9e2c08588bace01aaf00504079c23a222ee5107e8af8a0d69bbcf`. Packaged
`lib/arm64-v8a/libpes17.so` is `cf336cf9...` (verified by unzipping the APK) and
`libc++_shared.so` is `cd617628...`, the same runtime the reference shipped.
JVM tests: 518, 0 failures. The version was bumped from 61 / `V0.2.4` for
exactly this reason: an apk carrying a different engine must not claim to be
the release whose engine it does not have, and Android needs the higher code to
install it as an update.

**The pin moved with it.** `tools/engine_pin.sh` names `V0.2.5-native` /
commit `9ba9876`, `ENGINE_APK_SHA256` = `337ca754...` (the 57,798,392 B
`app-debug.apk`) and `ENGINE_SO_SHA256` = `391a7aed...` (the 139,500,240 B
rebuilt library). The commit is the one whose sources produced that library --
the fractional-scale rebuild -- not `d7177f8`, where the earlier 2026-12-01
library was built from (`cf336cf9...`, packaged in the `c7c55d8d...` apk
described above); a rebuild started from `d7177f8` reproduces that older engine,
without the fractional-scale fixes. Both hashes were re-derived from the
artifacts, and `bash -c '. tools/engine_pin.sh'` prints values that match
`sha256sum` on the apk and on `engine/built/libpes17.so`. `V0.2.5-native` has
**no GitHub release asset yet** (the apk is committed under
`android/app/build/outputs/apk/debug/`, not attached to the tag), so
`tools/fetch_engine.sh` will 404 -- by design -- until that apk is uploaded as
the tag's `pes17native.apk`. CI builds that fetch the engine will therefore fail
loudly rather than package the old one; a local build uses `-PprebuiltNative`
and is unaffected.

**One trap worth remembering.** Rebuilding the APK in place left a 108 MB file:
~50 MB of zero padding sat before `assets/shader_cache.bin`, so `ls` and
`sha256sum` disagreed with the zip's own 58 MB inventory. Deleting
`app-debug.apk` and re-running `assembleDebug` produced the clean 58 MB file
above. Check the APK size against `unzip -v` totals before publishing.

**Still not verified: the engine has never run.** It links, its LOAD segments
are 16 KB-aligned, its imports resolve, and it is packaged -- but there is no
phone or emulator here, so nothing is known yet about whether it boots, renders
or plays. That is the first thing the next session with a device must do: install
this APK, watch `game.log`, and compare against the reference-engine APK if it
misbehaves (that engine is in the checkpoint archive under `engine/reference/`).

**Delivery for the native rebuild (supersedes the packaging build above).**
APK `pes17-V0.2.5-native-vc62-debug.apk`, 58,206,816 B, SHA-256 `c7c55d8d...`:
<https://gofile.io/d/r8E4WjoB>. Checkpoint
`pes17-tfix8-checkpoint-2026-12-01-native.tar.zst`, 236,033,665 B, SHA-256
`24228e7374264a873a2c695bc089bee99da199a29eccba2e5b746d2dcd65d9f9`
(ppc/, both engines, logs, hashes): <https://gofile.io/d/5sdwIQ8K>. The earlier
reference-engine APK (`afced934...`, <https://gofile.io/d/Oy8rtHgC>) and the
lighter checkpoint (`c61fe99e...`, <https://gofile.io/d/QYP9CgE5>) stay up only
as the fallback pair. Nothing is on GitHub except the commits.
## An unpublished pin is a normal state, not a 404 (same round)

The engine pin names `V0.2.5-native`, which has no GitHub release asset -- the
apk went out through GoFile. That used to make `tools/fetch_engine.sh` die on a
404 and both workflows go red. It is now handled where it belongs:

* **`tools/engine_pin.sh`** gained `ENGINE_SOURCE`, set to `tree` for this pin.
  It says the engine was built in this checkout, so the built library is an
  acceptable source while the release is unpublished. The release is still
  preferred whenever it exists: it is the published copy of exactly this engine.
* **`tools/fetch_engine.sh`** resolves the engine from three places, in order:
  `--from=PATH` (checked against `ENGINE_SO_SHA256`), the pinned release asset
  (both hashes checked), then -- only with `ENGINE_SOURCE=tree` --
  `build-android/libpes17.so`, stripped with the NDK's `llvm-strip` and checked
  against `ENGINE_SO_SHA256`. Stripping is reproducible: re-stripping the library
  built here yields `cf336cf9...` byte for byte, so the fallback cannot silently
  stage a different engine. It also stages the matching `libc++_shared.so` from
  the NDK sysroot, stripped, which is `cd617628...` -- the same runtime the apk
  carries.
* **`--check`** answers "would a build get the pinned engine?" and writes nothing:
  exit 0 (yes, with the source named), exit 1 (no, with the reason). A failed
  fetch exits 3 with three concrete ways to fix it.
* **Both workflows** gained an `engine` job that runs `--check`, and the build
  job now has `needs: engine` plus `if: needs.engine.outputs.available == 'true'`.
  On a fresh checkout with no published asset the run is green with a
  `::notice::` naming the tag, the commit and what to publish -- instead of a red
  job that says `curl: (22) 404`. Verified locally against a copy of the tree
  without `build-android/`: `--check` exits 1 with exactly that reason, so the
  gate takes the skip path.

**Both apk variants of this version:**

| | Debug | Release (unsigned) |
|---|---|---|
| File | `pes17-V0.2.5-native-vc62-debug.apk` | `pes17-V0.2.5-native-vc62-release-unsigned.apk` |
| Size | 58,206,816 B | 50,282,634 B |
| SHA-256 | `c7c55d8d6bb9e2c08588bace01aaf00504079c23a222ee5107e8af8a0d69bbcf` | `18596985e14fc45ef14a434725c15979a70e30e0441bd1a058945c5997566ea6` |
| Signature | debug key `820e606e...` | none: `apksigner` says `DOES NOT VERIFY -- Missing META-INF/MANIFEST.MF` |
| Link | <https://gofile.io/d/D5vP1OEO> | <https://gofile.io/d/oFE0kDe8> |

Both are versionCode 62 / `V0.2.5-native`, both carry `libpes17.so` `cf336cf9...`
(checked by unzipping them), and both pass `zipalign -c -P 16 4`. The release
build ran R8; it is unsigned on purpose because the production keystore is not
on this machine, exactly as the V0.2.4 release was.

**Delivery for versionCode 62 (`V0.2.5-native`).** Debug apk, 58,206,816 B,
SHA-256 `c7c55d8d...`: <https://gofile.io/d/D5vP1OEO>. Unsigned release apk,
50,282,634 B, SHA-256 `18596985...`: <https://gofile.io/d/oFE0kDe8>. Checkpoint
`pes17-tfix8-checkpoint-2026-12-01-vc62.tar.zst`, 236,018,361 B, SHA-256
`20bd280fee2367bbb19da31ea9f553f26365f82c184c5f52521cbd65baa7c85b`, cut from
`149f452` (bundle, tree, `ppc/`, both engines, logs, hashes for both apks):
<https://gofile.io/d/Pkr8NnPw>. The earlier debug apk pair stays up only as
history; the release apk is unsigned because the production keystore is not on
this machine. Nothing is on GitHub except the commits.

## tfix8 (2026-12-02): the fractional scales, per copy — resolve-copy sizes and write-backs at 0.5x-3x

### What was actually wrong

Two defects, both only visible at a fractional `PES17_SCALE` (0.75, 1.25, 1.5)
or with the scene scale below 1x. Whole numbers 2x and 3x were fine.

1. **The scaled push block had one copy factor for every slot, and the wrong
   one.** `renderer_draw.cpp` pushed `1/(State::scale * State::sceneScale)`, and
   the mask test was `State::scale > 1 || copy->scale != 1`. The scene scale only
   exists for full-frame surfaces at 1x and below (`SceneScaleFor`: width >= 1152
   and `g.scale <= 1`). So at `g.scale = 0.75` with a kit copy at scale 1:
   - the slot was **not marked at all** (`g.scale > 1` false, `copy->scale == 1`),
     so the shader took the bound image's size (192) for the title's 256-texel
     kit -- every texel coordinate and half-texel offset 25% off; and
   - had it been marked, the factor would have divided by `sceneScale` as well
     (1/(0.75*0.75) = 1.778), giving 341 texels for the same 256-texel kit.
   A kit's 256x256 composition sampled with coordinates meant for 341 or 192
   texels reads the wrong part of the image (and, clamped, the empty part), which
   is what "players entirely black" looked like at a fractional scale.

2. **A scaled copy was never written back to guest memory.** The write-back gate
   required `into.scale == 1.0f`, so at 0.75/1.25/1.5 the kits, the numbers/names
   and the crowd's 256x2048 colour atlas stayed on the GPU. That is the one path
   that does *not* depend on the shader's size arithmetic at all: the title's CPU
   reads those bytes (it converts a kit composition to its 5_6_5 texture, and
   packs the crowd swatches into the DXT1 atlas), so guest memory has to hold the
   title's pixels, at the title's pitch, whatever the render scale is.

### What changed

- `runtime/gpu/vulkan/bindings.h`: `kScaledPushBytes` 12 -> 20. The block is now
  two masks and three floats: `{ uint slots at the title's own scale, uint slots
  at the scene scale, float 1/(first group's copy scale), float 1/(second
  group's), float 1/(target's scale) }`. 32 + 20 = 52 bytes, inside Vulkan's
  guaranteed 128.
- `runtime/gpu/vulkan/shader_translator.cpp`: both push blocks declare the two
  masks and three floats; `GuestSize` selects the factor of the mask its slot is
  in (and 1.0 for neither). The alpha test's `fragCoord` factor moves from
  member +2 to +4.
- `runtime/gpu/vulkan/renderer_draw.cpp`: `TextureSetFor` reports both masks and
  the scene-scale group's own copy scale (`copy->scale`); a slot is in group A
  only when `g.scale != 1`, in group B whenever its copy's scale is not 1. The
  pushed factors are `1/(g.scale * copy->scale)` and `1/(g.scale *
  currentScale)`; the change test includes the second mask. At 1x both masks are
  clear and all three factors are 1, so the whole-number path is byte-identical
  to before.
- `runtime/gpu/vulkan/renderer_state.h`: `State::Bound` carries the second mask.
- `runtime/gpu/vulkan/renderer_resolve.cpp`: the write-back gate no longer
  requires `into.scale == 1`, so a scaled copy is downscaled by the scratch blit
  and copied out as the title's pixels. Also fixed the scratch's reuse barrier:
  it was always `UNDEFINED -> TRANSFER_DST` with the *shader* stages as the source
  stage, but after the first write-back the scratch is a `TRANSFER_SRC` that a
  `vkCmdCopyImageToBuffer` may still be reading, so the next blit into it now
  waits on `TRANSFER/TRANSFER_READ` (`WriteBackScratch::holds`).
- `docs/rendering.md`, `docs/shaders.md`: the push block and the per-copy factor.

### The write-back at 0.75, with numbers (copy scale 1, scene scale 1)

| step | value |
|---|---|
| kit resolve surface | 256x256 title pixels, `destInfo.Format() == 6` (8_8_8_8) |
| resolve image (`MakeResolveImage`) | `HostOf(256, 1)` = `lround(256*1*0.75)` = **192x192**, `Resolved::width` stays 256 |
| write-back gate | fmt 6, RGBA8 copy, sides <= 2048, area 65536 <= 1M: **yes** |
| staging buffer | `256*256*4` = 256 KiB (256x2048 crowd atlas: 2 MiB) |
| scratch blit | src `[0,192]x[0,192]` of the copy -> dst `[0,256]x[0,256]` of a 256x256 scratch, `VK_FILTER_LINEAR` |
| buffer copy | 256x256, tightly packed (`bufferRowLength` 0 => any pitch = 256 words) |
| `ApplyWriteBack` | R/B swap from `destInfo.Swap()`, 8-in-32 from `Endian()`, 4 bytes at `TiledOffset2D(x, y, align32(pitch), 2)`; reads `pixels[(y*256 + x)*4]`, so the rect offset `destX/destY` is in the same title-pixel space as the image |
| after it | the copy is `writtenBack`, so `TextureSetFor` reads that address from **guest memory** (`Upload(fetch)`), the whole-number path -- no shader size arithmetic involved |
| before it lands | the slot is in mask A with factor 1/0.75 = 1.3333, so `GuestSize` = 192 * 1.3333 = 256, the title's size |

Crowd: 256x2048, 524,288 <= 1,048,576 and both sides <= 2048, so it is written
back too; the title's CPU then packs the DXT1 atlas from the title's bytes.
Scene scale below 1 without a fractional global scale is the same path with
`copy->scale` = the scene scale (mask B), factor 1/`sceneScale`.

### What was verified here, and what was not

Verified:
- `g++ -std=c++20 -fsyntax-only` on `renderer_draw.cpp`, `renderer_resolve.cpp`
  (with the `ppc/` stub) and `shader_translator.cpp` -- all clean.
- An arithmetic harness of the write-back and the push block (throwaway, not in
  the tree): every reachable pair of `PES17_SCALE` 0.5..3 and copy scale
  {title's own, scene 0.5..1} over six surfaces (256x256 kit, 256x2048 crowd,
  1280x720 frame, 1024x1024 portrait, 960x540, 320x180): **15,239 checks, 0
  failed**. It checks that `GuestSize` is the title's size to within the
  extent's own half-pixel rounding, that the scratch blit happens exactly when
  the image is not the title's size, that the staging size is whole words and
  <= 4 MiB inside the gate, and that `ApplyWriteBack`'s pixel loop stays inside
  the image for every `destX`/width.
- `git diff` reviewed: nothing outside the five renderer files, the two docs and
  the already-present fractional-scale work.

**Not verified: none of this has been run.** No engine was built (this workspace
has no `ppc/`, no NDK, no cmake/ninja, and 2 vCPU / 4 GB / 8 GB), so the two-mask
push block has not been through a driver, and the 0.75 write-back -- blit,
buffer copy, tiling and the fetch that follows -- has not been observed on a GPU
or a phone. It is reasoned from the code and checked arithmetically, which is not
the same as a kit rendering correctly at 0.75.

### Production build recipe (on a machine that can do it)

Needs, from the repository's own build: **8+ cores (16 recommended), 32 GB RAM
(16 GB works), 80 GB free SSD**, Linux x86_64 or macOS. Peak observed elsewhere on
this repository: ~2.4 GB RSS per compile job, 1.5 GB at link, `ppc/` ~1.5 GB of
source and 1,400+ objects, `build-android/` tens of GB. Toolchain versions the
tree pins: cmake >= 3.20, ninja, python3, clang/clang++ (host, for XenonRecomp),
**JDK 17**, **Android SDK platform 35**, **build-tools 35.0.0**, **NDK
28.2.13676358** (`ndkVersion` in `android/app/build.gradle.kts`), optionally
ccache.

```bash
# 0. tools
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk
export ANDROID_HOME=$HOME/Android/Sdk
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/28.2.13676358
export PATH=$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH
sdkmanager --install "platforms;android-35" "build-tools;35.0.0" "ndk;28.2.13676358"
cmake --version   # >= 3.20
ninja --version
java -version     # 17

# 1. the title, and its hash (the installer and the app both check this one)
mkdir -p ~/GAME
curl -L -o ~/GAME/default.xex \
  'https://www.dropbox.com/scl/fi/d4sjutivmm3kd9tn7gsxz/default.xex?rlkey=9hehotbppv2anv5kswel9itj7&st=a7w66xy6&dl=1'
sha256sum ~/GAME/default.xex
# must be b914ec9a1abb3a9b42a64255b6aa8ff27312da126f7c18f8c880106b832779e6

# 2. ppc/ (regenerated from the XEX) and libpes17.so
cd pes2017-recomp
GAME=$HOME/GAME JOBS=$(nproc) ./build.sh
# step 8 ends with:  ninja -C build-android -j$JOBS pes17
#                    tools/verify_android_libs.sh build-android/libpes17.so
ls -l build-android/libpes17.so

# 3. stage the engine the way the apk packages it (arm64-v8a/ layout)
STAGE=$PWD/build-android/stage
rm -rf "$STAGE"; mkdir -p "$STAGE/arm64-v8a"
cp build-android/libpes17.so "$STAGE/arm64-v8a/"
HOST=$(uname -s | tr 'A-Z' 'a-z')-x86_64
"$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$HOST/bin/llvm-strip" --strip-debug \
  "$STAGE/arm64-v8a/libpes17.so"
cp "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$HOST/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" \
  "$STAGE/arm64-v8a/"
for hook in build-android/adrenotools/src/hook/lib*_hook.so \
            build-android/adrenotools/src/hook/libhook_impl.so; do
  [ -f "$hook" ] && cp "$hook" "$STAGE/arm64-v8a/"
done

# 4. the signed release apk. The key is yours; never put it in the tree or in a chat.
export PES17_KEYSTORE=/secure/path/to/release.jks
export PES17_KEYSTORE_PASSWORD='...'      # from your password manager
export PES17_KEY_ALIAS='...'
export PES17_KEY_PASSWORD='...'           # defaults to the store password
export PES17_VERSION_CODE=$((62 + 1))     # 62 is the current default; must be > the installed one
export PES17_VERSION_NAME=V0.2.6-native
cd android
./gradlew :app:assembleRelease -PprebuiltNative="$STAGE" --no-daemon
```

Artifacts, and what each one is:

| command | file | signature |
|---|---|---|
| `:app:assembleDebug` | `app-debug.apk` | debug key -- **not production** |
| `:app:assembleRelease` with no `PES17_KEYSTORE` | `app-release-unsigned.apk` | none at all (`apksigner`: `DOES NOT VERIFY`) |
| `:app:assembleRelease` with the four `PES17_*` variables | `app-release.apk` | **production-signed** |

```bash
# 5. verify the apk, the engine inside it, and the signature
BT=$ANDROID_HOME/build-tools/35.0.0
APK=app/build/outputs/apk/release/app-release.apk
$BT/apksigner verify --verbose --print-certs "$APK" | tee /tmp/certs.txt
grep 'certificate SHA-256 digest:' /tmp/certs.txt | head -1
# production cert the CI enforces (android.yml):
# be8743f2f3382f798e8a6be892e65890e1e81e2fc1f0756abebd3f7abdf4bdc8
$BT/zipalign -c -P 16 4 "$APK"
unzip -l "$APK" | grep -E 'lib/arm64-v8a/(libpes17|libc\+\+_shared)\.so'
unzip -p "$APK" lib/arm64-v8a/libpes17.so | sha256sum   # == sha256sum of $STAGE/.../libpes17.so
$BT/aapt2 dump badging "$APK" | head -3                  # versionCode 63, versionName V0.2.6-native
strings <(unzip -p "$APK" lib/arm64-v8a/libpes17.so) | grep -F 'resolve: wrote'
```

The last line confirms the engine carrying the write-back is the one packaged;
it does not, on its own, show the fractional path working. For that, run a match
at 0.75x (Settings -> Graphics -> internal resolution 75%) and read
`PES17_DUMP_DRAWS=1` output: `resolve: wrote 256x256 back to ...` lines for the
kit destinations, and `... resolve copy ... bound` for the copies that are not
written back yet.

### This pass

Source only: five renderer files and two docs. **No engine was built, no apk was
produced, signed or uploaded, and nothing was published as a GitHub release.**

### Review pass on the two-mask push block and the write-back scratch (2026-12-02)

Read back with fresh eyes, three defects were found in the block and one in the
write-back list, all fixed in place:

- **The fifth push word was never written.** `words[5] = { scaled, scaledScene }`
  was followed by a `memcpy` of `scaledFactors`, which held two floats: words 2
  and 3 were filled and word 4 stayed zero. That word is the reciprocal of the
  pass's scale, which the pixel shader multiplies `gl_FragCoord` by for param-gen
  programs (the pitch's shadow and lighting lookups): every one of them read
  texel (0,0), the same "dark and flat" symptom the original fix was for.
  `scaledFactors` is three floats now (`DrawOp` and `State::Bound`), and a
  `static_assert` on its size sits next to the one on the block's.
- **The title-scale group was sized with the other group's scale.** One
  `scaledCopyScale` served both masks, so at PES17_SCALE 0.75 with a scene scale
  of 0.5 a draw that sampled a 1x kit *and* a scene copy divided the kit's size
  by 0.375 instead of 0.75. Each group now carries its own factor:
  `1/PES17_SCALE` for copies resolved at the title's own scale, `1/(PES17_SCALE
  times the copy's scale)` for the others, `1/hostScale` for the pixel position.
  `kScaledPushBytes` is still 20 and the translated shader is unchanged -- it
  already selected member +2, +3 and +4 per mask, and those now mean exactly
  that.
- **The write-back held a pointer into a rehashing hash map.** `PendingWriteBack`
  carried `Resolved* copy` from `QueueWriteBack` until `ApplyWriteBack`, and
  `g.resolvedTo` is an `unordered_map` that any new destination can rehash in
  between. The entry is found by its destination (already stored) and checked
  against the image and frame it was queued for, which is the same test without
  the dangling pointer.
- **Barrier.** The scratch's two paths are right: a reused scratch is left in
  `TRANSFER_SRC_OPTIMAL` by the last blit with its copy possibly still in
  flight, so the next blit waits on `TRANSFER_READ` -> `TRANSFER_WRITE` between
  transfer stages; a recreated one is `UNDEFINED` and was named against the
  shader stages, which denies nothing but is not what it means -- it is
  `TOP_OF_PIPE` now. `holds` is cleared only when the image is recreated, which
  is the only way it can leave that layout.

And the guard asked for: **`NoteCopyScale`** (renderer_draw.cpp, at most eight
lines) says so when a slot's copy is resolved at neither 1x nor the scene's
scale -- the heat rule lowers `g.sceneScale` while targets keep the scale they
were made at, so a copy can outlive the value it was made for -- and when one
draw holds copies at two different non-1 scales, which one factor cannot size
both. The draw continues with the first such copy's factor rather than black
players or a silent wrong size.

Verified: `g++ -std=c++20 -fsyntax-only` clean on `renderer_draw.cpp`,
`renderer_resolve.cpp` and `shader_translator.cpp`; `-Wall -Wextra` shows no new
warning in either edited file; the arithmetic harness (`/tmp/writeback_math.cpp`,
untracked) still passes 15,239 checks with 0 failed, and its per-copy factor
`1/(PES17_SCALE * copy scale)` is now the factor the code actually pushes.
**Not verified:** no engine was built here, and none of this has run on a GPU or
a phone -- the push block's fifth word, the per-group factors at 0.5/0.75/1.25/
1.5, the scratch reuse barrier and the write-back re-lookup are source-level
only. Nothing was signed or uploaded.

## The engine, actually built (2026-12-02, this chat's 2 vCPU / 4 GB host)

The host was **not** replaced; the build was done inside the 2-vCPU, 4-GB workspace
by keeping every step inside memory and disk budgets:

- host tools, installed without root: `cmake` 4.5.1 + `ninja` from pip into `/tmp/tc`,
  `zig` 0.17.1 as the C/C++ compiler (`zig cc` / `zig c++`), Android NDK
  **28.2.13676358** (r28c) in `/tmp/ndk`, JDK **17.0.21.1** in `/tmp/jdk`,
  SDK platform **35** + build-tools **35.0.0** in `/tmp/sdk`, all unzipped there.
  Nothing was installed system-wide (sudo is blocked by `no_new_privs`).
- `default.xex`: SHA-256 `b914ec9a1abb3a9b42a64255b6aa8ff27312da126f7c18f8c880106b832779e6` -- matches the pin.
- XenonRecomp + XenonAnalyse built with cmake/ninja and zig (fmt needed
  `-include cstdlib` under a modern clang; no source change).
- `ppc/`: **generated for real**, 1,420 files / 478 MB, one convergence pass
  (0 jump-table errors, 0 undecodable except 44 known data-region words);
  `genshared.py`: 723,212 defined / 361,887 referenced / 0 undefined non-imports;
  kernel imports: 281 needed, 212 implemented, 69 stubbed.
- `libpes17.so`: **built for arm64-v8a**, 1,417 recompiled units compiled with
  0 errors on 2 cores (~1 h), linked to 462,799,480 B unstripped and
  139,500,240 B with `llvm-strip --strip-unneeded`
  (SHA-256 `391a7aede47211e91aa0dc387836278946db3286a919ef400239d43e92abd31c`),
  LOAD segments 16 KB aligned (`tools/verify_android_libs.sh` says ok).
  Its strings carry the new code: `two copy scales in one draw`,
  `a copy neither at 1x nor at the scene's scale`, and the write-back's
  `resolve: wrote %ux%u back to %08X..%08X`.
- apks, both carrying the engine above (the packaged hash is the stripped
  `391a7aed...`, the same in both):
  - debug: `app-debug.apk`, 57,798,392 B, SHA-256
    `337ca754089d69835e8d2ac02eba10146e15322f6d03a159f6419fcbfa5c083c`,
    signed with the **Android Debug** key (not production).
  - release: `app-release-unsigned.apk`, 49,790,334 B, SHA-256
    `e12d91bfa1f117ae59f8f1c08f32925b5e48b0f447898aac1eca9c082b5b67fb`,
    versionCode **63**, versionName **V0.2.6-native**, **unsigned**
    (`apksigner`: `DOES NOT VERIFY`, no keystore on this host).
- `tests/dynamic_scale_test.cpp`, built and run on the host: **50 checks, 0 failures**.
- Still device-only: an actual GPU run of the 0.75x write-back, the scratch-reuse
  barrier under the validation layers, and 0.5/0.75/1.25/1.5 rendering on a phone.
  QEMU has no Vulkan here, so none of those three was done.

## tfix11 (2026-12-04): the engine that is *not* built yet -- resume here

`tfix11` has three commits on top of `89aca0e`: `6d47986` carries the Android
side of the round (fake shot and RT hold, 1x/2x labels, the four developer rows
gone, the two-card installer, the extra overlay/install strings in all eight
locales, and the native sources for two changes that are **not in any binary**
yet), `aa68cb6` adds this section and `tools/find_lse_instructions.py`, and
`0adb9a2` brings two stale `DeviceProfileTest` expectations up to the stored
percentage. Read this section before you touch `runtime/`; everything else in it
is already in the debug APK.

### Where the engine stands

| Thing | State |
|---|---|
| Engine packaged in the app | `391a7aed…d43e92abd31c`, 139,500,240 B, built **before** this round |
| `libpes17_v8a.so` (ARMv8.0) | **does not exist** -- not in the tree, not in the APK |
| `SceneScaleFor` gate removal | source only (this commit), needs a compile |
| `ppc/` | absent; regenerable from `default.xex` `b914ec9a…832779e6` |
| `libc++_shared.so` | `cd617628…e6d9f0c`, 1,253,544 B |

The APK therefore behaves on a Mali phone exactly as before: `NativeBridge`
sees no `atomics` in `/proc/cpuinfo`, asks for `libpes17_v8a.so`, cannot load it,
and shows `cpu_legacy_engine_missing`. That is the honest state, not a fix.

### Why the rebuild is mandatory (measured, not assumed)

`tools/find_lse_instructions.py` (added in this commit) disassembles every
executable section:

```bash
python3 -m venv /tmp/cs && /tmp/cs/bin/pip install capstone pyelftools
/tmp/cs/bin/python tools/find_lse_instructions.py /tmp/prebuilt/arm64-v8a/libpes17.so
# 4,973 LSE instructions: casal 4375, ldaddal 496, ldadd 83, swpal 11,
# swp 4, cas 2, ldaddl 2  (18,638,156 instructions scanned)
```

There are no `__aarch64_cas*`/`__aarch64_ldadd*` outline-atomic symbols, so these
are inline instructions, not helper calls: on a pre-LSE core the first guest
`lwarx`/`stwcx.` raises SIGILL. Only `-march=armv8-a` (the `PES17_ARMV80` path in
`CMakeLists.txt`, `build.sh` step 9) removes them.

The second, independent reason is `runtime/gpu/vulkan/renderer_state.h`
`SceneScaleFor`: the packaged engine still has

```cpp
return (g.scale <= 1.0f && width >= 1152) ? g.sceneScale : 1.0f;
```

and `renderer.cpp::Initialise` reads `PES17_SCENE_SCALE` only inside
`if (g.scale <= 1.0f)`. So above 1x the binary ignores both the slider and
`PES17_HEAT_SCALE`, whatever the app sends (`GameActivity.kt:963-967`). This
commit removes that gate; it has to be compiled in to take effect.

### What the next session must do

1. **Environment.** This host had 4 cores / 8 GB (meets the floor) and 19 GB free,
   but no `cmake`, `ninja`, `clang`, `ccache` and no NDK. Install cmake+ninja
   (`pip install cmake ninja` works without root) and **NDK r28c**; export
   `ANDROID_NDK_ROOT`. Keep the JDK/SDK staging of the previous session
   (`JAVA_HOME=/tmp/tc/jdk`, `ANDROID_HOME=/tmp/tc/sdk`) or rebuild it.
2. **`ppc/`.** `GAME=/tmp` (holding `default.xex`, hash above) plus
   `PROFILE=balanced RECOMPILE_ONLY=1 ./build.sh` regenerates the 1,420 files
   (~478 MB). `tools/` and `third_party/XenonRecomp` are vendored; nothing else
   is needed. Expect a convergence pass with 0 jump-table errors.
3. **Build the ARMv8.0 library first** -- it is the whole Mali fix and needs no
   change to the optimized engine:
   ```bash
   JOBS=4 ./build.sh                    # step 8: optimized libpes17.so
   ```
   then, if you want to avoid a second full compile, the equivalent single
   variant by hand:
   ```bash
   cmake -S . -B build-android-v8a -G Ninja \
     -DCMAKE_TOOLCHAIN_FILE=$ANDROID_NDK_ROOT/build/cmake/android.toolchain.cmake \
     -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_shared \
     -DPES17_DIAGNOSTICS=OFF -DPES17_USE_SDL=OFF -DCMAKE_BUILD_TYPE=Release \
     -DPES17_ARMV80=ON -DPES17_LIB_NAME=pes17_v8a \
     -DCMAKE_CXX_FLAGS_RELEASE="-O2 -DNDEBUG"
   ninja -C build-android-v8a -j4 pes17      # target name stays `pes17`; OUTPUT_NAME is the variant
   ```
   One build was ~1 h on 2 cores per the tfix8 session, so budget ~50 min per
   variant on 4, and expect to resume `ninja` in slices (agent shells cap at
   5 minutes; ninja picks up where it stopped).
4. **Verify before packaging.**
   - `tools/find_lse_instructions.py --expect-none build-android-v8a/libpes17_v8a.so`
     must report **0** LSE instructions; run it on the optimized library too and
     confirm it still reports ~5k (the optimized build must **not** change).
   - `tools/verify_android_libs.sh build-android-v8a/libpes17_v8a.so` (16 KB LOAD
     alignment; a 4 KB-aligned library fails at install on Android 15).
   - `readelf -A` / `llvm-readelf -n` for the arch attributes; the build must not
     carry `Tag_CPU_arch` v8.2.
5. **The optimized engine also needs the scene-scale recompile** if you want the
   slider live above 1x on Snapdragons. Rebuilding it changes `391a7aed…`; the
   old binary is the performance baseline and the fallback, so keep a copy and
   compare. If you only ship the v8a build, Snapdragon phones keep the old gate.
6. **Package.** `-PprebuiltNative` wants a directory with
   `arm64-v8a/{libpes17.so,libc++_shared.so,libpes17_v8a.so}`; Gradle copies the
   whole `arm64-v8a` directory, so dropping the third file in is enough. Then
   `:app:testDebugUnitTest :app:assembleDebug`, and confirm the library is inside
   the built APK (`unzip -l … | grep pes17_v8a`) and that its hash is the one you
   just built.
7. **Loading paths.** `NativeBridge` picks `pes17_v8a` when `/proc/cpuinfo` lacks
   `atomics`, `asimddp` or `fphp` (the optimized library is `+fp16+dotprod`),
   otherwise `pes17`. Both branches need a real device: a Helio/Mali phone for
   the first, any 845+ phone for the second. `adb shell` can fake the decision by
   running the app under a CPU-feature mask only if the ROM allows it; do not
   report the fallback as verified from a Snapdragon.

### What was never established

- The supplied APK `https://gofile.io/d/5lfHxMKu` could **not** be downloaded on
  2026-12-04: GoFile's API answers `error-notPremium` for a freshly created guest
  token and `error-token` without one; `api.gofile.io/getContent` is gone
  (`error-notFound`); `store*.gofile.io/contents/<id>` answers `404`; the `/d/`
  page is a JS shell with no metadata. So **no hash from that APK exists here**,
  and nothing in this tree was compared against it. It was *not* replaced by the
  pinned engine under a pretence of equality -- the pinned engine is simply the
  one already in the app.
- No performance numbers. No phone, no Vulkan-capable emulator. The claim that the
  default path is unchanged rests on code: `sceneScale` defaults to 1.0 above 1x
  and `GameActivity` sends `100` until `Prefs.sceneScaleExplicit`, and the v8a
  library is only ever loaded on a CPU that cannot run the optimized one. Measure
  FPS, frame times, 1% lows, memory and heat on hardware before claiming parity.
- The unit suite is green: `:app:testDebugUnitTest` is **619 tests, 0 failures**
  on `0adb9a2`. The two failures that shipped with `6d47986`
  (`lowestKeepsASceneBigEnoughToStayReadable`,
  `lowestWithNoStoredChoiceLeavesNothingToRestore`) were stale expectations from
  the old 1x/percent representation of `Preset.renderScale`/`scaleShift`, fixed
  in the tests only -- `DeviceProfile.kt` was not touched, so Low and Lowest
  write the same values they did, and the other Lowest checks (which already
  expected 100) still pass. That is arithmetic and a table, not a run of the
  game.

## The reference apk, checked (2026-12-04, this chat): it is the engine already pinned

The round's brief named this apk as "the latest successfully built engine" and
asked for it to be extracted and hashed. Downloaded, it is byte-identical to the
engine `tools/engine_pin.sh` already names, so there is **no newer build** to
borrow fixes from:

| Thing | Value |
|---|---|
| URL | `raw.githubusercontent.com/.../freebuff/38989c48.../android/app/build/outputs/apk/debug/app-debug.apk` |
| apk | 57,798,392 B, SHA-256 `337ca754089d69835e8d2ac02eba10146e15322f6d03a159f6419fcbfa5c083c` = `ENGINE_APK_SHA256` |
| `lib/arm64-v8a/libpes17.so` | 139,500,240 B, SHA-256 `391a7aede47211e91aa0dc387836278946db3286a919ef400239d43e92abd31c` = `ENGINE_SO_SHA256` |
| build | `9ba9876`'s sources; `.note.android.ident` says NDK r28c (13676358), build-id `bf8e935f99dafde18a178454f3f9a857035eda88` |
| ELF | AArch64 `DYN`; NEEDED `libaaudio libandroid liblog libdl libm libc++_shared libc`; SONAME `libpes17.so` |

What the binary says about the source that is not in it:

- **No `nativeScaleReport`.** The dynamic symbol table has
  `Java_com_pes2017_recomp_NativeBridge_nativeEngineReport` and 40-odd other
  entry points, and zero hits for `nativeScaleReport`, so the JNI answer
  `760ee11` added does not exist on a phone until an engine is rebuilt. The app
  survives it (`NativeBridge.scaleReport()` catches, and now remembers the
  "no"), but every screen that asks gets `null` and shows the requested scale.
- **The old warning text.** `renderer: PES17_SCALE=%g is more than the device's
  %u-pixel images hold` is still in `.rodata`; `760ee11` replaced it with the
  requested/applied wording. So the engine predates that commit, as expected.
- **LSE, re-measured on these exact bytes:** 18,638,156 instructions scanned,
  4,973 LSE (`casal` 4375, `ldaddal` 496, `ldadd` 83, `swpal` 11, `swp` 4,
  `cas` 2, `ldaddl` 2). That reproduces the count above from the shipped
  artefact rather than from memory: the ARMv8.0 build has to reach 0
  (`--expect-none`) before a pre-LSE core can run it.

`engine_pin.sh` said the commits after `9ba9876` "change no native code". That
was wrong -- `6d47986` is later and edits `renderer.cpp` (the scene-scale gate),
and `760ee11` edits `jni.cpp` -- which is exactly why the packaged engine keeps
the scene at 100% above 1x and answers no scale report. The pin's comment now
says so; the engine is unchanged.

Also in this round, and independent of the engine: the translation tables were
behind the resources they generate. Regenerating them (as `build_strings.py`
instructs) dropped 354 real Arabic/Spanish/French/Portuguese/Russian strings and
17 Hindi ones; the tables have been brought up to the resources (checked key by
key, text unchanged) and Indonesian is completed at 1011/1011. Host suite
re-run on this state: **27/27 ctest, `scale-selection` 40,652 checks / 0
failures**.

Still blocked, unchanged: this host is 2 vCPU / 4096 MB / 7.8 GB free with no
JDK, NDK or SDK and no `ppc/`, so nothing was compiled and no apk was packaged.
The rebuild steps above still need the floor they name.

## The third scale state, and the ARMv8.0 build's gate (2026-12-04, this chat)

Started from `9254232`, clean tree, `tfix11`. Source and host work only: this
host is still 2 vCPU / 4096 MB / 7.8 GB free with no JDK, NDK, SDK, cmake or
ninja preinstalled and no `ppc/`, so no engine, no JNI and no apk were produced
here -- the build floor in the section above is unchanged and still not met.

- **A request is no longer shown as the applied scale.** `NativeBridge` had
  `appliedRenderScale()`, which answered `0` for three different things: no
  engine running, the engine drawing another request, and an engine without
  `nativeScaleReport`. All three read as "draws what you asked", so on the
  shipped engine (which has no such symbol) Settings and the match menu printed
  `1.75x` as though it were confirmed. It is replaced by
  `scaleReading(percent)`, which answers one of four things and each screen
  prints its own sentence: `Confirmed` -> "1.75x — Applied", `SteppedDown` ->
  "1.75x (this run draws 1.5x)" / "1.75x → 1.5x", `Unsupported` ->
  "1.75x requested — Applied scale unavailable", and `Unreported` (nothing
  running yet, or another request) -> the plain setting. Four new strings
  (`render_scale_confirmed`, `render_scale_unavailable`,
  `qg_scale_value_confirmed`, `qg_scale_value_unavailable`) are in the tables
  and all seven generated `values-*` files, with the same single `%1$s` as the
  English.
- **The ARMv8.0 build now refuses to be one that is not.** `PES17_ARMV80` adds
  `-mno-outline-atomics` beside `-march=armv8-a`: the second alone still lets
  clang replace each atomic with a call to the NDK's `__aarch64_*` helpers,
  whose LSE-bodied variants are LSE inside the library. `build.sh` then runs
  `tools/find_lse_instructions.py --expect-none` on the built
  `libpes17_v8a.so` and stops the build on a single hit, instead of packaging
  it behind a `|| true` as before. The same `|| true` also hid the 16 KB
  alignment check for the v8a library; both now run only when the file exists.
  The 4,973 LSE come from the optimized Snapdragon path, which is now built
  differently: the shipped engine uses `-march=armv8-a -moutline-atomics`, and
  its LSE instructions sit inside outlined-atomic helpers behind a dispatch
  byte set at load time -- so an ARMv8.0 core never executes one. The start
  log states `abi=armv8-a lse=dispatch`.
- **An apk that lacks the compatibility engine now says so.** The
  `-PprebuiltNative` path required only `libpes17.so`, so a packaged build could
  silently carry one engine and stop on a pre-ARMv8.2 phone at
  `cpu_legacy_engine_missing`. It warns at build time when
  `libpes17_v8a.so` is not beside it.
- **Two host checks for the thermal rules.** `dynamic_scale_test` gains
  `EveryInternalScale` (the closed loop the renderer closes: pass time follows
  the pixels, the internal scale times the sixteenths, at all eight
  `INTERNAL_SCALE` values and the four `SCENE_PERCENT` ceilings -- it must lower
  an over-budget scene, never go below the floor, and then stand still) and
  `HeatAboveOne` (ceiling 16 / floor 8, which is what the renderer is given
  above 1x, steps down on SEVERE and CRITICAL and comes back when the phone
  cools -- the case the removed `if (g.scale <= 1.0f)` gate took away). The
  policy itself is unchanged; it never read the internal scale, so what the
  tests pin is the behaviour the call site must keep.
- **The scale table, from `vk::scale::Select` itself** (`scale_selection.h`,
  compiled on this host): 1.75x needs `maxImageDimension2D` 7168 and 2x needs
  8192, as claimed -- 5760 gives 1.25x, 7168 gives 1.75x, 8192 gives 2x. Every
  device that reaches 2x therefore reaches 1.75x, and 1.25x is the last step
  that fits 4096.

Host suite on this state: **27/27 ctest**, `scale-selection` 40,652 checks / 0
failures, `dynamic-scale` 202 checks / 0 failures. Translation tables still
regenerate the resources with no diff on a second run; Indonesian 1015/1015,
the other five 868/1015, Hindi 948/1015 (`build_strings.py` exits 1 while any
locale has a gap, as before).

Not done here, and not claimed: the engine rebuild, the ARMv8.0 library and its
scan, the Kotlin/JNI compile, the apk and its hashes, any device run, the
black-texture captures, and any frame-pacing measurement.

## Temperature Limit (2026-12-09): design, performance audit, handover — planning only

State of the tree when this was written: branch `tfix21`, HEAD `1d96a25`,
working tree clean except `android/app/build.gradle.kts` (versionCode 63 -> 64,
from the previous request). **No source, UI, engine, APK or commit was changed
by this round.** Everything below is a proposal to be evaluated before coding.
Nothing here is a measurement; where a number would be needed it says so.

The file the request calls `PROJECT_HANDOVER.md` is this one; the repository's
handover has always been `PROJECT_HANDOFF.md`, so the section was appended here
and a one-line pointer file carries the other name.

### 1. What exists now, from the source

Verified by reading the files named. Lines are the current HEAD.

| Piece | Where | What it really does |
|---|---|---|
| `PES17_HEAT_SCALE` | `renderer.cpp:297`, `renderer_frame.cpp:402` | Turns the heat rule on. It makes the scene-scale controller active, and reads `g.thermalStatus` once per frame that drew the world, then calls `Controller::Frame()`. |
| `PES17_LOAD_SCALE` | `renderer.cpp:298`, `renderer_frame.cpp` (via `CollectPassTimings`) | The GPU-pass-time rule. Needs timestamps; if the device cannot timestamp, it turns itself off (`renderer.cpp:395-402`) and leaves the heat rule alone. |
| `PES17_COOLER_BIAS` | `renderer.cpp:307`, `dynamic_scale.h:77-88` | `SetCooler(bool)`. It adds 1 to the thermal status before the table lookup, so every status acts one step early. It is **not** a temperature and cannot express a target. Inert when the heat rule is off. |
| Thermal ceiling | `dynamic_scale.h:63-75` | `kQuarters[7] = {0,0,1,2,4,4,4}`. Ceiling = chosen scene scale, less that share of the way to the floor (8/16). Status NONE/LIGHT: no cut; MODERATE: 1/4; SEVERE: 1/2; CRITICAL and above: 4/4, i.e. the floor. |
| Android thermal status | `GameActivity.kt:2422-2444`, `jni.cpp:600-604` | `PowerManager.addThermalStatusListener`, API 29+, on the main thread; each change calls `nativeSetThermalStatus`, which stores an `std::atomic<int>` (`renderer_state.h`) and also feeds `kernel::SetYieldHeat`. One call per status change, not per frame. |
| `DynamicScaleController` | `runtime/gpu/vulkan/dynamic_scale.h` | Pure arithmetic, no Vulkan, no clock. 90-frame windows, 2-window cooldown after a move, 3 calm windows before a step up; a fast rule (8-frame average over 1.5x budget) for cutscenes; floor 8, ceiling = player's scene scale. Host-tested in `tests/dynamic_scale_test.cpp` (202 checks). |
| `ApplySceneScale()` | `renderer_targets.cpp:535-560` | Called once per world frame. Reads `Current()`, returns at once if unchanged. On a change it calls `RetireBeforeDestroy()` (submit, drain the recorder, **`vkDeviceWaitIdle`**), destroys the targets of width >= 1152 whose `scale` differs, and sets `g.sceneScale`. The next draw makes each surface at the new size. |
| Scene-scale range | `renderer.cpp:283-295` | `PES17_SCENE_SCALE` is clamped to 0.5-1.0 and rounded to a sixteenth. Floor 8/16 = 0.5 is therefore already the smallest scene the switch allows: there is no room below the floor without changing this clamp. |
| Internal scale `PES17_SCALE` | `renderer.cpp:236-268`, `scale_selection.h` | The player's resolution multiplier, chosen once at start-up, 0.5-3.0. The dynamic controller never touches `g.scale`. The app is told `requested` vs `applied` (`GetScaleInfo`). |
| Crowd | `renderer_draw.cpp:46-89, 783-785` | `PES17_CROWD_LEVEL` 0/1/2, read once. Level 0 drops every crowd draw; level 1 drops every second one, counted per frame so it is stable. The test is one `if` before the draw is recorded. Verified cost: dropped draws cost neither the recorder nor the GPU anything; the title still animates the crowd. Applies live only at the next start. |
| "Shadows" | `Prefs.kt` (`shadows`), `GameActivity.kt` (`PES17_NO_SHADOW`) | **Not the sun shadow map.** It is the 512 MB guest-memory *vertex shadow buffer*; off means every draw copies its vertex data into the arena. `ImageOptions.shadowsOff` also forces it off under low-memory mode. There is no shadow-map-resolution control (it is a "lead not tried yet" in `docs/performance.md`). |
| Frame rate | `PES17_FPS_LIMIT`, `frame_rate.h` | Read once when the runtime starts; the budget the load rule uses is `1000/limit * 0.78`. It cannot be changed while a match runs without new plumbing. |

**Assumptions, marked as such.** (a) The competitor's behaviour recorded in the earlier
investigation (battery `ACTION_BATTERY_CHANGED` -> `nativeSetBatteryTemperature`
-> `getenv("PES_TEMP_LIMIT")` -> 3-step render scale, 1.5 C hysteresis) is
decompiled evidence for the *competitor*, not for this port. (b) Its battery
sensor is a poor proxy for skin or SoC temperature; the three competitor limits
are not evidence that 38/40/42 C are good thresholds for this port. (c) No
thermal-zone type list from any specific phone was read here.

### 2. Proposed design

**One persistent setting, four values:** None (default), 42, 40, 38.

- **None** sends nothing at all. Every code path below is then absent, not
  idle: no sampler thread, no new JNI, no new branch in the frame path. This is
  the guarantee that the feature costs nothing when it is off.
- **42 / 40 / 38** set one integer target in whole degrees Celsius.

**It never changes the internal resolution.** `PES17_SCALE` is untouched; the
app keeps showing the scale the player chose. The lever is the *scene* scale,
the one `ApplySceneScale()` already moves, and its ceiling stays the player's
`PES17_SCENE_SCALE` value.

**How it composes with what exists.** Three rules, one controller, one ladder:

    cap = min(player's scene scale, ThermalCeiling(), TempCeiling(), LoadCeiling())

- `ThermalCeiling()` is unchanged, `PES17_COOLER_BIAS` included. A phone the
  system already calls SEVERE is at half the room whatever the sensor says.
- `TempCeiling()` is the new one: the same quarter table, driven by the measured
  temperature instead of the status.
- The load rule (`Note`) keeps its own arithmetic and is only additionally
  capped by `TempCeiling()`. Today `Note()` uses
  `cap = min(ceiling_, ThermalCeiling())`; the change is one more `min`.
- The controller is *active* whenever a limit is set, even if the player had
  the heat rule off: a temperature target that did nothing while the heat switch
  was off would be a lie. The heat rule's table still reads 0 (no cut) if the
  heat switch is off, so the two choices do not become one.
- **Not** used: crowd, the vertex shadow buffer, MSAA, anisotropy, frame-rate
  limit. Reasons in section 4.

**Steps per limit.** The same four quarters as the status table, so the two
cannot disagree about how far down the picture may go:

| Sustained temperature | Scene scale |
|---|---|
| <= limit | player's ceiling (full recovery, one step at a time) |
| limit + 0 to 1 C above | 1/4 of the room given up |
| 1 to 2 C above | 1/2 |
| 2 to 3 C above | 3/4 |
| >= 3 C above | floor (8/16) |

With 42 chosen this is 42/43/44/45 C; with 38 it is 38/39/40/41 C. The values
are a starting proposal for a device test, not a result.

**Recovery and hysteresis.**

- Hysteresis: 2.0 C below the threshold before any step back up (the competitor
  used 1.5 C; 2 C is one sample of quantisation on a 0.5 C-ish sensor).
- Dwell: a temperature must hold for 2 consecutive samples (>= 4 s at a 2 s
  period) before it moves the ceiling.
- Recovery is one step at a time, on the controller's existing 3-calm-window
  rule (~4.5 s at 60), and it stops at the player's ceiling.
- Every move goes through `Move()`, so the existing 2-window cooldown still
  applies: the controller cannot oscillate faster than one move per ~3 s, and a
  render-target rebuild cannot happen more often than that.

### 3. Android to native data flow, and the threads

**Where the reading comes from, in order:**

1. `/sys/class/thermal/thermal_zoneN/temp` of a zone whose `type` names the
   SoC: `cpu`, `soc`, `ap`, `gpu`, `tsens`, `mtktscpu`, `bigcore`. Scan the zones
   **once**, remember the chosen path, then read only that file. Accept 20-110 C.
   This is a real temperature in degrees, which is what the three options need.
2. `PowerManager.getThermalHeadroom(0)` (API 30+), **only as a trip signal**: it
   is a dimensionless prediction of throttling, not a temperature. Use it to
   move the policy one quarter early when it reads >= 0.9, and to know that the
   phone is heating when no zone is readable.
3. `ACTION_BATTERY_CHANGED` `EXTRA_TEMPERATURE` as the **last** resort, flagged
   as an approximation. It tracks the pack, not the die or the skin; it lags and
   it flattens. Never present it as an SoC temperature.
4. Nothing readable: the feature reports "no sensor" and stays On but inert,
   except that the thermal status ceiling still applies (it always did).

`PowerManager.THERMAL_STATUS_*` stays as it is: the ceiling, never the target.

**Threads:**

| Thread | Work | Frequency |
|---|---|---|
| A new single `HandlerThread` ("pes17-temp") | one `readText()` of one sysfs file (or one headroom call) | every 2000 ms, game in foreground, a match running; stopped on pause and destroy |
| JNI call `nativeSetDeviceTemperature(int tenthsC, int source)` | from that thread | only when the value changes by >= 0.25 C, or the source/validity changes: a few calls a minute, not a few a second |
| Native | `g.deviceTempTenths.store(v, relaxed)` | one store |
| Render thread | one relaxed load of that atomic, inside the existing `FinishFrame` block that already loads `thermalStatus` | once per world frame |
| `Controller` | `Move()` at most once per cooldown window | ~once per 3 s at worst |
| `ApplySceneScale()` | unchanged, only when `Current()` moved | <= once per cooldown |

No lock, no allocation and no file access on the render thread. The new native
state is two ints in `g` (`std::atomic<int>`), read with `memory_order_relaxed`
like the thermal status. The limit itself needs **no** new JNI: the app sends
`PES17_TEMP_LIMIT` through the existing `nativeSetOption`, and `renderer.cpp`
reads it with `env::Number` beside `PES17_COOLER_BIAS`, once.

### 4. Independent audit of this plan

Written as a review that tries to break the design. Each row is a real risk, not
a formality.

| # | Operation during gameplay | Thread / frequency | Cost | Risk | Verdict and mitigation |
|---|---|---|---|---|---|
| 1 | sysfs temperature read | sampler thread, 0.5 Hz | one file open+read; tens of microseconds | a hung or slow `/sys` read blocks nothing but its own thread; scanning 20 zones repeatedly would be wasteful | read one remembered path; skip a sample if the previous one has not returned (no thread pile-up) |
| 2 | JNI call + `setenv`-free store | sampler thread, on change only | one JNI transition, ~1 us | none on the game threads | store to an atomic; never call `setenv` per sample |
| 3 | relaxed atomic load | render thread, 1/frame | one load, already in cache | none | keep it inside the existing `if (g.heatScale)` block, widened to "thermal rule active" |
| 4 | `TempCeiling()` | render thread, 1/frame, and per `Note()` | ~10 integer ops, no branch mispredict in practice | could be mistaken for the old `ThermalCeiling()` call sites and left out of `Note()`'s cap, making the load rule fight the temperature | one function `Cap()` used by `Frame()`, `Note()` and `ThermalCeiling()` call sites; host test pins that the load rule cannot raise above it |
| 5 | Render-target recreation | on a move, at most once per 2-window cooldown | `vkDeviceWaitIdle` + destroy + rebuild of every surface >= 1152 wide; first frame after clears them | this is the one genuinely expensive operation in the design (a GPU idle of a few ms plus allocations), and a poorly chosen threshold could make it happen often | reuse `Move()`'s cooldown unchanged; 2 C hysteresis + 2-sample dwell; measure the count of `renderer: the scene scale is now` lines per match before believing any stability claim. **Corrected by part 2 (below): one move costs more than one idle -- one per rebuilt target, one per replaced resolve image, and one blocking clear per new target.** |
| 6 | Conflict with the load rule | both write `current_` | none by itself | the load rule sees a smaller surface, calls it room, and climbs back up into the heat; today it is already capped by `ThermalCeiling()` | extend that cap to `Cap()`; the fast rule and `urgent_` recovery go through it too |
| 7 | Conflict with the thermal status | both cap | none | a phone at SEVERE is cut to half the room by the status even at 36 C; the player may read "Temperature Limit 42" as the reason | document it; the log line must print both the temperature and the status |
| 8 | Wrong reading: battery instead of SoC | sampler thread | same as #1 | a pack at 41 C while the SoC is at 60 C, or the reverse; the limit engages late or early | source order in section 3; the app's row shows which source is in use, and the log prints it |
| 9 | Stale reading | sampler thread | none | a dead sysfs value would hold a stale temperature for ever, or a missing file read as 0 C would look cool | timestamp each sample; > 15 s old is treated as invalid, and invalid means "no temperature rule", not "0 C" |
| 10 | Multiple zones disagreeing | sampler thread | none | picking the coldest zone defeats the feature; the hottest throttles the phone on a menu | pick once by type, then keep it for the run; log the zone and its value |
| 11 | Snapdragon / Mali compatibility | none | none | the policy is host-side integer arithmetic; nothing vendor-specific is added. Snapdragon's `PES_ARMV82` path and the BC workaround are untouched, and the ARMv8.0 build gets the same code | keep the new code free of intrinsics; it must also compile for the v8a build (no LSE) |
| 12 | Malformed temperature (0, negative, 1000x) | sampler and native | none | `0` from an absent file would read as very cool, or a millidegree value as 60000 C | validate in the app (20-110 C) and again in native (tenths in 200-1100, else invalid) |
| 13 | Feature costs FPS when the phone is cool | all | one atomic load per frame, one sampler thread asleep | a new `HandlerThread` that never stops would keep a core awake; a scene-scale ceiling that engages at 38 C on a cool phone would lower the picture for nothing | thread started with the match and stopped on pause; `None` by default and **zero** new code on the path; the scene only moves when the target is exceeded by 0 C for 2 samples; no change to crowd, MSAA, anisotropy or the frame limit |
| 14 | Menus, cutscenes, loading screens | render thread | none | the temperature policy acting on a cutscene, which is not what the player is judging | gate on the existing `worldDrawn` path, as the heat rule already is, and require >= 5 s of play |
| 15 | Two writers of the log | render thread | a line per move | log noise | reuse the existing `ApplySceneScale` line; add the temperature and source to it |

**Why the other controls are not used.**

- **Crowd and the vertex shadow buffer are start-up switches** (`CrowdLevel()`
  is a function-local `static`; `PES17_NO_SHADOW` is read once). Changing them at
  runtime means restarting the run or rebuilding render state — far more
  expensive and more visible than a scene-scale step, and the crowd has no
  intermediate value below "half".
- **MSAA** is a pipeline-creation input and a render-pass format: changing it
  rebuilds every pipeline. Not acceptable mid-match.
- **Frame-rate limit** would change presentation pacing and the budget the load
  rule uses; it is the fallback only if a device test shows the scene scale
  alone cannot hold the target, and it needs new plumbing to change at runtime.
- **Internal resolution** is explicitly out: it is the player's setting and the
  requirement forbids it.

**Overhead, existing against proposed (arithmetic, not benchmarks).** The
existing heat path costs, per world frame: one atomic load, `ThermalCeiling()`
(7-element table lookup and a few integer ops) and a compare. The proposed path
adds: one more atomic load, `TempCeiling()` (one compare, at most two integer
ops and the same table), and one extra `min` in `Note()`. That is order tens of
nanoseconds per frame on a thread that spends milliseconds on Vulkan calls. The
sampler thread costs one thread that sleeps 2 s at a time and wakes for one file
read. No claim is made that this is measurable; the point is that it is smaller
than the existing per-frame policy work, which itself has never been measured as
a cost.

**What this design cannot do.** It cannot promise a skin temperature, because no
Android public API reports one. The three limits are SoC-zone targets, and on a
phone where only the battery can be read they are approximate. It cannot keep
the picture high and the phone cool at the same time: some pixels must go.

### 5. Test plan and acceptance criteria

**A. Automated (host, no phone) — `tests/dynamic_scale_test.cpp`, in the existing
style.** All of these must pass before any device run:

1. `None`: with no limit set, every call sequence gives the same current scale,
   the same change count and the same move times as today's controller. This is
   the regression proof that the feature is absent when off.
2. `AboveLimitSteps`: 44 C at 42 steps down by quarter, in at most 3 moves, and
   never below 8.
3. `Hysteresis`: 41 C (limit - 1) does not recover a step that 44 C gave up;
   `limit - 2` for the dwell time recovers one step only.
4. `Dwell`: a single 2 s sample above the limit does not move anything.
5. `NoFasterOscillation`: alternating samples 5 C above and 5 C below produce at
   most one move per cooldown window and never a move back within it.
6. `CeilingIsPlayersScale`: the temperature rule never returns above the
   configured ceiling, and the load rule's `cap` never exceeds `Cap()`.
7. `InvalidTemperature`: -1, 0, 5, 2000 tenths (i.e. 200 C) leave the scale
   untouched; the rule reports invalid.
8. `WorldFramesOnly`: no move when the controller is not fed world frames.
9. Every existing check (202 of them) still passes unchanged.

**B. Profiling on a phone, cool, unplugged, `play` macro, three interleaved runs
per cell** (`tools/ab_window.sh`, as `docs/performance.md` describes):

| Between | Evidence required |
|---|---|
| None vs None, new build vs current build | `fstats:` fps/p50/p99/1% low identical within the run-to-run noise already recorded (+/-7 fps median on the S20 FE), and `perf: cpu ... ms a frame` unchanged. If either moves beyond noise, the "zero cost when off" claim fails and the design is rejected. |
| None vs 42 (cool phone) | the scene scale must **not** move (`renderer: the scene scale is now` count = 0); fps and pass time must not fall |
| 42 on a hot phone | the scale moves down as the zone crosses 42 C, `gpu:` pass time falls, and fps p99 and 1% low are not worse than None at the same moment |
| 38 vs 42 | 38 must move earlier and end lower; neither may sit at the floor for a whole match by default |
| Rebuild frequency | count of `applySceneScale` moves per match: <= 1 per 3 s, and in practice a handful; no `vkDeviceWaitIdle` burst visible as frame gaps in `fstats` spikes |
| Recovery | after the phone cools, the scale returns to the player's ceiling, in steps, and does not oscillate |
| Sensors absent | with the chosen zone hidden (or a phone with no SoC zone), the app says "no sensor", the scale does not move, and fps is unchanged |
| Internal resolution | `PES17_SCALE` in the log and the app's own scale display are identical in every run, with a limit set and with None |
| Snapdragon and Mali | one Qualcomm (S20 FE class, Adreno 650) and one Mali (Helio G85 class) or Exynos run each; thermal zones differ by vendor, so the *source chosen* and its value are recorded per device |

**C. What is needed before saying "performance is unaffected":** the None-vs-None
pair, three runs, with the `fstats` p99 and 1% low inside the recorded noise band,
`perf: cpu` flat, and no new `STUTTER` lines. Until then the correct statement is
"the added work is a few tens of nanoseconds a frame and one slept thread; it has
not been measured".

### 6. Known limits and open questions

1. **No public skin temperature on Android.** `dumpsys thermalservice` shows SKIN
   and AP, but an app cannot read those fields; only sysfs zones and the battery
   broadcast are available, and zone names differ per vendor.
2. **38 C may be below idle SoC temperature** on some parts. In that case the
   option would hold a cool phone at the floor permanently. A device run must
   decide whether 38 is offered, clamped, or replaced by a description that says
   what it does.
3. **Android 10 and below** (minSdk is 26) has no thermal status. There the
   feature would rest on sysfs alone; if that is unavailable too, it is inert and
   says so.
4. **The 2 C hysteresis and 2-sample dwell are proposals**, not tuned values.
5. **`getThermalHeadroom` as a trip signal** is plausible but unmeasured; it may
   be better to leave it out of the first implementation.
6. **Should 42/40/38 disable `PES17_COOLER_BIAS`?** Recommendation: no. The bias
   is a separate, coarser early check; the two compose through `min` and the log
   says which one acted.

### 7. Exact next steps, in order (nothing started)

1. Add `TempCeiling()` and `Cap()` to `dynamic_scale.h`; add
   `SetTemperatureLimitC(int)` and `SetDeviceTemperature(int tenths, int source)`;
   route `Frame()` and `Note()` through `Cap()`.
2. Add the nine host tests in section 5A to `tests/dynamic_scale_test.cpp`; run
   the existing suite; it must be green before any phone is touched.
3. Read `PES17_TEMP_LIMIT` in `renderer.cpp` beside `PES17_COOLER_BIAS`, log the
   limit, and make the controller active when a limit is set; log the active
   source and its value.
4. Add `nativeSetDeviceTemperature(jint tenthsC, jint source)` to `jni.cpp` and
   `NativeBridge.kt`; store it in a new `std::atomic<int>` in `renderer_state.h`.
5. Add the Android sampler (zone scan once, 2 s period, validity and staleness),
   started with the match and stopped on pause, and the log line naming the zone.
6. Add `Prefs.temperatureLimit` (default 0) and the row on the Image page
   (`activity_image_settings.xml`, `ImageSettingsActivity.kt`, `ImageOptions.kt`,
   and the strings in all eight locales through `tools/i18n`), with the source
   reported and the "no sensor" state visible.
7. Build the engine and the APK only after 1-6 are reviewed; then run section 5B.
8. Only after 5B passes: update this handover with measured numbers, and decide
   whether 38 stays.

## Temperature Limit, part 2 (2026-12-09): the device-wait risk — investigation and revised design (planning only)

Trigger: part 1 above proposed to move the scene scale from a temperature, and
`ApplySceneScale()` retires render targets with `RetireBeforeDestroy()`, which
ends in `vkDeviceWaitIdle`. This part investigates that path and the resource
lifetimes around it. **No source, UI, engine, APK or commit was changed.** The
rest of part 1 stands; one estimate in it was too low and is corrected in A.2.

### A. What the code actually does

**A.1 `RetireBeforeDestroy()`** — `renderer_frame.cpp:30-44`. Three waits, not
one:

1. `Submit(true)` if a frame is open: ends the command buffer, queues it, and
   calls `WaitForSlot` — a `vkWaitForFences` on that slot.
2. `vk::record::Drain()` — waits for the **recorder thread** to have made every
   Vulkan call queued so far. This is not a GPU wait, but it is a wait: the
   consumer thread blocks until the recorder has caught up.
3. `vkDeviceWaitIdle` — every queue idle, every submission finished.

It then clears `slot.inFlight` on all three slots (so the renderer stops
believing anything is in flight) and begins a fresh frame if one was open.

**A.2 The cost of one scale move is not one idle.** `ApplySceneScale()`
(`renderer_targets.cpp:535-560`) calls `RetireBeforeDestroy()` once, then erases
the full-frame targets. That is the idle the plan already knew about. But the
**resolve copies** are not erased there: `g.resolvedTo` holds, per destination
address, a ring of `kFrameSlots` images made at the scale of the surface they
copied (`renderer_resolve.cpp:63-100`). When the scene scale changes, the next
resolve into each ring finds `into.scale != scale`, so `fits` is false, and the
replacement path runs `if (into.image) RetireBeforeDestroy();` — **one full
device idle per resolve image, in the first frame after the move**, on the frame
thread, mid-frame. `renderer_draw.cpp:302-307` already documents that such a
copy can outlive the scale it was made for, which is the same fact seen from the
other side. Part 1 said "a GPU idle of a few ms"; the truth is one idle plus N,
with N the number of resolve destinations that frame.

**A.3 Every new target also blocks.** `ClearNewTarget()`
(`renderer_targets.cpp:927-980`) records a clear into the **setup** command
buffer, submits it on the same queue, and `vkWaitForFences`(setupFence, 2 s).
Because the queue runs in order, that wait also waits for the frames already
queued ahead of it — the same submission the frame thread just queued. So each
recreated surface costs a queue round trip and a fence wait, before the first
draw into it. The clear is needed because every pass is `LOAD_OP_LOAD`.

**A.4 The building blocks that already exist.**

| Thing | Where | What it gives |
|---|---|---|
| Three frame slots, each with its own fence | `renderer_state.h` `State::Slot`, `kFrameSlots = 3` | `WaitForSlot` blocks on one; `vkGetFenceStatus` asks without blocking |
| Submission serial and recorder position | `slot.serial`, `slot.queuedAt`, `g.submissionSerial` (`renderer_frame.cpp`, `Submit`) | which submission holds a slot, and where in the recorder ring its commands are |
| `Finished(query)` | `renderer_frame.cpp`, the occlusion-query path | the existing non-blocking test for "this submission is done and its commands have been made": serial moved on, `vk::record::Done(queuedAt)` and the fence signalled |
| `vk::record::Done / Position / WaitFor / Drain` | `recorder.h` | "has the recorder made these calls yet" without touching the GPU |
| Deferred destroy, by frame age | `texture_cache.cpp` `doomed` (line 437, `DestroyDoomed` 1598) and `retiredSets` / `RetireSets` / `SweepSets` (1543-1567) | precedent in this codebase: images and descriptor sets are already destroyed later, in bounded batches, because commands not yet run may still name them |
| `Target*` | `std::map<TargetKey, Target> g.targets`; `FindTarget` returns a pointer | a pointer is valid until that entry is erased; the map's other entries do not move. Held only inside one draw, and inside the capture routine's local `shots` vector, which is submitted and read before it returns |
| `InvalidateFramebuffers()` | `renderer_targets.cpp:695` | the legacy (Vulkan 1.1) path caches framebuffers keyed by **view handles**; one destroy clears the whole cache |
| Timeline semaphores | none in `runtime/gpu` | `code_search` finds no `VkSemaphoreType`/timeline usage; `pipeline.cpp:614-627` picks instance version 1.0/1.1/1.3 but no timeline feature is requested. The only semaphores are the presenter's binary acquire/render pair |

### B. The seven questions, answered from the code

1. **Can the scale change be done without `vkDeviceWaitIdle`?** Yes. At the
   point `ApplySceneScale` runs, the frame has already been submitted and
   `g.recording` is false, so there is no open command buffer to finish. What
   remains is (a) the recorder must have made the calls that name the images,
   which `vk::record::Done(queuedAt)` answers, and (b) the submissions that name
   them must be finished, which the slot fences answer. Neither needs a device
   idle.
2. **Can old targets be retired by fences?** Yes, with the three existing slot
   fences. Timeline semaphores would work too but are not enabled, are not
   required for this, and would add a device-capability branch for Vulkan 1.0/1.1
   phones. Per-slot binary fences already mean "submission done".
3. **Can recreation wait for a safe frame boundary without blocking?** Yes: the
   new target can be created first (nothing uses it yet), and the old handles
   can go into a retirement list that is flushed at the start of a later frame,
   after `WaitForSlot` — a wait the frame already does.
4. **Can scale changes be coalesced?** Yes, and they partly are: `Move()`
   already enforces a cooldown, and `Current()` is a whole number of sixteenths.
   What is missing is a *pending* value: today the change is applied in the same
   call that decides it. A pending value applied at the next frame boundary,
   with "newest wins", gives exact coalescing at no cost.
5. **Can an unchanged or insignificant request be ignored?** Already true by
   construction: `wanted = Current()/16.0f` and `g.sceneScale` are both rounded
   to a sixteenth (`renderer.cpp:291`, `ApplySceneScale`'s `!=`), so an unchanged
   request returns at the first line. Two different sixteenths can only round to
   the same host size below 16 pixels, which no scene surface is. The one thing
   to add is that a pending value equal to the applied value must cancel.
6. **What if the phone heats again while a transition is pending?** The pending
   value is replaced by the newer one; only the last is built. If the newer one
   equals what is already applied, the transition is cancelled and any
   already-created-but-unused target is retired instead of used (this case must
   be written, or a spare surface leaks).
7. **Best balance?** Allocate first, clear inside the frame, retire by slot
   (approach C below). It removes the GPU idle and the queue round trip, keeps
   every resource alive past its last use, and adds no device feature.

### C. Approaches compared

| | A. Today: `RetireBeforeDestroy` | B. Deferred by slot fences (recommended) | C. Timeline semaphore | D. Never resize: allocate at the ceiling |
|---|---|---|---|---|
| What happens on a move | finish frame, drain recorder, `vkDeviceWaitIdle`, destroy, next draw makes new images; `ClearNewTarget` submits and waits per image; every replaced resolve image idles again | new images created, map entry swapped, old handles queued with slot/serial/position; freed when that submission is known finished; clear recorded into the frame itself | as B, but "finished" is a timeline counter waited on (or polled) instead of three fences | targets always the size of the player's ceiling; the scene renders into a smaller viewport and the present reads that rectangle |
| Files | `renderer_frame.cpp`, `renderer_targets.cpp`, `renderer_resolve.cpp` | same, plus a retire list in `renderer_state.h` | plus device feature selection in `pipeline.cpp` and fallbacks | `renderer_targets.cpp`, `renderer_resolve.cpp`, `renderer.cpp` (present path), `presenter.cpp` |
| Synchronisation needed | a device idle | per-slot fence plus recorder position — both already tracked | timeline counter plus a fallback for devices without the feature | none new, but every rect, viewport and resolve offset must move |
| GPU use-after-free vectors | none (everything is idle) | recorder not yet past the commands; a fence read from the wrong slot; a texture descriptor set still binding a view; a legacy framebuffer still keyed on the view; the setup buffer still naming it | same as B | wrong extent in a barrier, copy or present rectangle |
| Memory growth | none | up to one retired generation alive (bounded, see D) | same as B | a permanently larger allocation; the whole point of the scene scale is lost on weak phones |
| Corruption risk | none | first frame of a new target must be cleared and barriered before the first `LOAD_OP_LOAD` pass | same as B | high: resolve rectangles, copy extents and pitch are worked out from target sizes throughout `renderer_resolve.cpp` |
| Overhead | one idle, N resolve idles, per-target queue submit + fence wait — the frame thread stops for the sum of them | a few `vkCreateImage`/`vkAllocateMemory` calls and bookkeeping; no GPU idle, no queue submit, no fence wait added | as B, plus a feature branch | no allocation ever, but permanently more pixels shaded — the opposite of the goal |
| Verdict | works, but stalls; not acceptable for a temperature-triggered move | **recommended** | unnecessary; more risk than B for no gain here | reject: it does not save any heat |

### D. The recommended design, precisely

**D.1 Retirement list.** In `renderer_state.h`:

    struct RetiredTarget { VkImage image, singleImage; VkDeviceMemory memory, singleMemory;
                           VkImageView view, singleView; uint32_t bytes; uint64_t slot, serial, queuedAt; };
    std::vector<RetiredTarget> retiring;

`ApplySceneScale` copies the handles out of a `Target`, erases the map entry
(so no later draw can find it), and appends the record. It does **not** destroy
anything and does **not** wait.

**D.2 Flush.** At the top of `BeginFrame`, after the existing `WaitForSlot`, walk
`retiring` and free every record whose submission is finished — the same test
`Finished()` already makes for occlusion queries: the slot's serial has moved on,
`vk::record::Done(queuedAt)`, or `vkGetFenceStatus == VK_SUCCESS`. Free at most
a time slice (the 500 µs cap `DestroyDoomed` already uses), so a large batch is
spread over frames instead of stalling one.

**D.3 No recorder race.** `BeginFrame` runs on the consumer thread, which is the
only producer into the recorder ring; `Done(queuedAt)` is the guarantee that the
recorder has made the calls that named the images. `Free` also calls
`InvalidateFramebuffers()` and, for resolve images, `vk::textures::ForgetSets()`
before destroying views — both already exist for this reason.

**D.4 Clear inside the frame.** Give `Target` a `needsClear` flag. The first pass
that uses it records the existing barrier + `vkCmdClear*Image` + barrier into the
frame's command buffer, in order, before the pass — instead of `ClearNewTarget`'s
setup-buffer submit and fence wait. `ClearNewTarget` stays for targets made
outside a frame (start-up, dumps).

**D.5 Coalescing.** `Controller` gains a `Pending()` value; `ApplySceneScale`
applies `Pending()` only at a frame boundary, and a newer pending value replaces
an older one before it is applied. A pending value equal to `sceneScale`
cancels. A pending value that arrives while a retirement batch is still
outstanding is still applied (it is cheap); the batch simply grows by one
generation.

**D.6 Bounds.** `retiring` is capped by both entry count (32) and bytes (64 MB).
Past either cap, the oldest record is retired with one `RetireBeforeDestroy()`
and the event is logged, so the fallback is the old path, used rarely, instead
of unbounded memory. This is the guard against a hung or lost device pinning
retired images for ever.

### E. Risks of the recommended design, and how each is closed

| Risk | Where it would come from | Closure |
|---|---|---|
| GPU use-after-free: recorder has not made the calls | destroying before `Done(queuedAt)` | the flush runs only inside the `Finished` condition; `Drain` is never needed because the flush never waits, it defers |
| GPU use-after-free: wrong slot | reading the fence of the slot that now holds a later submission | the record keeps its own slot, serial and `queuedAt`; `serial` is compared, exactly as `Finished` does |
| Descriptor set still binds a resolve view | the texture cache's set cache is keyed on an id whose view changed | `vk::textures::ForgetSets()` before destroying a retired resolve image (already used by `MakeResolveImage`); targets are attachments, not sampled, so no set names them |
| Legacy framebuffer still keyed on the view | Vulkan 1.1 path | `DestroyTarget` already calls `InvalidateFramebuffers()`; the deferred path must too |
| Setup buffer names the image | it did, in `ClearNewTarget` | `ClearNewTarget` keeps its own fence wait and is never deferred; a target cleared that way is never retired in the same frame |
| First frame into a new target shows garbage | `LOAD_OP_LOAD` with no clear | `needsClear` clear + barrier recorded before the pass; verified by the existing cooldown, which ignores the first frames after a move |
| Memory growth | a batch never flushed, or a device lost | entry and byte caps with a blocking fallback and a log line |
| Capture path holds a `Target*` | `renderer_diagnostics.cpp` `shots` | the vector is filled, submitted, read and closed inside one function; the retirement point is a frame boundary, so no capture holds a pointer into `g.targets` across it. The capture routine must not call `ApplySceneScale` |
| Corruption from a stale resolve copy | copy sized for the old scale, sampled by a draw | already handled: `MakeResolveImage` makes a differently-scaled copy a new image; the retirement that follows it is what becomes deferred |
| More than one move per cooldown | temperature flapping | `Move()`'s cooldown, the 2 C hysteresis and the 2-sample dwell from part 1 are unchanged |

### F. Is the three-second cooldown sufficient?

No — it limits **how often** a stall happens, not **how large** it is. At 60 FPS
a 2-window cooldown is about 3 s of world frames, so a phone that flaps across
the threshold stalls once every 3 s, which is worse for the player than one
long stall. The cooldown must stay, but the stall itself is what this part
removes:

- after D, a move costs allocations and bookkeeping on the frame thread, no
  device idle, no queue submit, no fence wait;
- the resolve copies no longer idle at all, because their replacement is retired
  the same way;
- `ClearNewTarget`'s queue round trip goes away for scene targets.

What remains is `vkCreateImage`/`vkAllocateMemory` for each recreated surface.
That cost is real and driver-dependent. It cannot be called "stutter-free"
until a phone shows it: the acceptance test in G exists for exactly that.

### G. Revised acceptance criteria (added to part 1's section 5)

1. **Host tests** (pure arithmetic, `dynamic_scale_test.cpp`): a pending value
   replaces an earlier pending value; a pending value equal to the applied value
   cancels; no second move within the cooldown; the applied value is always
   one of the sixteenths.
2. **No device idle during play.** A temporary counter or log line per
   `RetireBeforeDestroy` call, once the implementation exists: during a match
   with a limit set, the count must be 0 (or only the capped-fallback cases,
   which the log names). Until the code exists this is a design requirement, not
   a result.
3. **Frame-time evidence around a move.** With `PES17_STUTTERS=1`, no world
   frame over 25 ms within 10 frames after a move, three runs, same scene — or
   the size of the gap recorded and compared with today's behaviour.
4. **Memory.** The high-water mark of allocated device memory across a 5-minute
   match with a limit set must not grow without bound; the retirement list's
   depth and bytes are logged.
5. **Picture.** A CAPTURE screenshot immediately after a move must not show an
   uncleared surface; the existing "not black" clear colour makes this visible.
6. Everything else in part 1's section 5 (None-vs-None overhead, sensors absent,
   internal resolution unchanged, Snapdragon and Mali) stays as written.

### H. Unresolved questions

1. How many resolve destinations exist per world frame? It sets N in A.2 and
   therefore how much this part saves. It is countable from an existing run
   (`g.resolveImagesMade`, `renderer: ... resolve destination` lines) and should
   be counted before coding.
2. Whether `vkCreateImage` + `vkAllocateMemory` for the scene's surfaces is small
   enough on a Mali driver to be invisible. Unknown without a phone.
3. Whether the driver is faster when freed and allocated sizes are equal (many
   are); if so, a move back to a previously used size may be cheaper.
4. Should the first frame after a move be *shown* at the old size instead, so the
   clear is never on screen? Costs one more present image; not needed until a
   capture shows a problem.

### I. Next steps, replacing part 1's step 1

1. Count resolve destinations per frame from an existing run; write the number
   in this file.
2. Implement A's replacement: `RetiredTarget`, `retiring`, the flush in
   `BeginFrame`, `needsClear`, pending-scale coalescing; no source change to the
   controller's policy from part 1.
3. Add the three host tests in G.1 and run the existing suite.
4. Only then the temperature sampler and policy from part 1, steps 3-7, with the
   device tests in G.2-G.5 added to part 1's section 5B.

## Part 3 (2026-12-09): competitor reference, resolution/FPS, black textures, shadows, drivers, dashboard — consolidated plan (planning only)

Investigation and documentation only: no source, UI, engine, APK or commit was
changed. Branch `tfix21`, HEAD `1d96a25`, working tree as found (only
`android/app/build.gradle.kts` modified, from an earlier request).

This section **adds to** parts 1 and 2; nothing above is replaced. It is also
exported as `docs/TEMPERATURE_AND_GRAPHICS_PLAN_2026-12-09.md`, uploaded, and
its SHA-256 recorded at the end.

### 1. The competitor APK: identity, retrieval, inspection results

| | |
|---|---|
| Link used | the Dropbox link in the request, fetched with `dl=1` |
| Filename as delivered | `PES-2018-PORT-ANDROID-VM-GAMEDROID-1.0-06.12.1803.apk` (saved as `/tmp/comp2/competitor.apk`) |
| Size | **134,399,798 bytes** |
| SHA-256 | **`2825a342abc49ec3cdc280269c559b5ba9f0a38a44894175d441f8716556a088`** |
| Package / version | `com.pes2018.port`, versionCode 489243 |
| Native libraries | `libmain100.so` (118,544,552 B), `libmain105.so` (120,577,816 B), `libarchive-jni.so`, `libhook_impl.so`, `libmain_hook.so`, `libfile_redirect_hook.so`, `libgsl_alloc_hook.so`, all `arm64-v8a` |
| Assets | `spirv/nr_spirv_seed.bin` (41.7 MB), `spirv/nr_pipeline_recipes.bin` (15.6 MB), `spirv/nr_pipeline_recipes_sem_bindless.bin` (11.6 MB) |

The hash is **identical** to the APK examined for parts 1 and 2, so the earlier
decompiled sources (`/tmp/compsrc`) and disassembly are of this exact file. It
was retrieved again for this part, not substituted.

It is a PES 2018 application with its own engine (`nr::Renderer`, Portuguese log
lines, its own Vulkan layer, its own shader translation and pipeline seed). It
is a **feature and implementation reference only**. Our engine is not replaced
by it, and nothing here proposes to.

**Retrieved interface, from `LauncherActivity` (verified):**

| Setting | Stored key | Values sent to the engine | Default |
|---|---|---|---|
| Internal resolution | `render_scale` | `PES_RENDER_SCALE` = 0.5, 0.75, 1, 1.5, `native` | by device tier, `p()` |
| "Native" resolution | — | `clamp(min(screenW, screenH) / 720, 0.25, 3.0)`, `%.4f` | — |
| Frame limit | `fps_limit` | `PES_FPS_LIMIT` = 30, 60, 120 | by tier |
| Shadows | `nr_shadows` | `PES_SHADOWS` = 1 / 0 | on unless tier is `baixa` |
| Crowd | `nr_crowd` | `PES_CROWD` = `completa` / `reduzida` / `sem` | `reduzida` on `baixa` |
| Dynamic resolution | `nr_dynamic_res` | `PES_DYNAMIC_RES` = 1 / 0, plus `PES_DYNAMIC_MIN=0.375` on the `baixa` tier | on unless tier `alta` |
| Temperature limit | `temp_limit` | `PES_TEMP_LIMIT` = 0, 42, 40, 38 | **40** |
| Anti-aliasing | `nr_aa` | `PES_AA` = `fxaa` / `off` | tier |
| Sharpening | `nr_sharpness` | `PES_SHARPNESS` = 0, 0.35, 0.6, 0.85 | 0.6 when AA on |
| FSR | `nr_fsr` | `PES_FSR` = 1 / 0 | tier |
| Profile | — | `P` = {(1, 60), (0.75, 30), (0.5, 30)} — sets scale **and** limit together | — |
| Driver | `gpu_driver` | `PES_GPU_DRIVER` = absolute path to `.../<dir>/<lib>` | none |
| Dashboard sections | — | `Q` = `PES 2018`, `Imagem`, `Desempenho`, `Controles`, `Sistema`, `Apoiar` | — |

All of this is written into `config.txt` in `getExternalFilesDir(null)` and read
by the engine at start (`LauncherActivity.U()`, line 1890 onward).

**What the engine actually reads** (from the `PES_*` strings in `libmain100.so`):
the switches above plus about 150 diagnostic ones. Relevant to this plan:
`PES_RENDER_SCALE`, `PES_RENDER_SCALE_MIN_PITCH`, `PES_REPLAY_SCALE`,
`PES_SCALE_FILTER`, `PES_NO_SCALED_TEXTURES`, `PES_RESOLVE_ALWAYS_TEXELS`,
`PES_RESOLVE_NO_TEXELS`, `PES_RESOLVE_NO_WRITEBACK`, `PES_RESOLVE_VERIFY`,
`PES_DYNAMIC_RES`, `PES_DYNAMIC_MIN`, `PES_TEMP_LIMIT`, `PES_SHADOWS`,
`PES_CROWD`, `PES_GPU_DRIVER`, `PES_VULKAN_COMPAT`, `PES_LIMITER_NATIVE`,
`PES_VSYNC`, `PES_VBLANK_HZ`, `PES_PRESENT_TIMING`.

Their own log lines, which say how the resolution is implemented:

    Renderizador: resolucao interna {}x (render targets com pitch >= {} amostras)
    NativeRender: resolucao dinamica x{:.3f} -> x{:.3f} (GPU {:.1f} ms/quadro, ...)
    NativeRender: pico de GPU ({:.1f} ms/quadro ...): resolucao x{:.3f} -> x{:.3f}, minimo {} s
    NativeRender: limite de temperatura ({:.0f} C): bateria em {:.1f} C, degrau {} -> {}
    NativeRender: sombras {}, torcida {}, previa do menu a cada {} quadros

**Proposed reading of these facts (inference, not disassembly):** their internal
resolution appears to keep render targets at a **minimum pitch in the title's
texels** and change the drawn size on top of that, with a scale filter for the
copy (`PES_SCALE_FILTER`), rather than resizing every guest-visible surface by
the scale as ours does. They have a switch to turn "scaled textures" off
(`PES_NO_SCALED_TEXTURES`) and one to force resolve copies through texels
(`PES_RESOLVE_ALWAYS_TEXELS`), which is the same class of hazard our
`NoteCopyScale` warning describes. This difference is the strongest lead for
the black-texture section and it is a **hypothesis**, not a proven root cause.

### 2. Resolution and FPS: competitor against ours

| | Competitor (verified from its launcher and engine strings) | Ours (verified from source) |
|---|---|---|
| Internal scales offered | 0.5, 0.75, 1, 1.5, "native" (screen shorter side / 720) | 50, 75, 100, 125, 150, 175, 200, 300 % (`GraphicsOptions.INTERNAL_SCALE`) |
| Scale actually drawn | the stored float, or `0.375`-1.0 during dynamic resolution | rounded to a quarter (`scale_selection.h`), and **0.5 / 1.5 are stepped to 0.75 / 1.25** (`halfStep`) |
| Render-target size | target pitch held at a minimum in title texels; drawn size scales | every EDRAM surface and resolve copy scaled by `State::scale` (`HostOf`/`HostCoord`, `scale_math.h`) |
| Rounding | not inspected at instruction level | `lround(guest * surfaceScale * scale)` per corner, clamped inside the image |
| Frame limits | 30, 60, 120, plus a native limiter switch (`PES_LIMITER_NATIVE`) | 30-60 in steps of 5 (`GraphicsOptions.FPS_LIMIT`), 120 refused because the guest draws 60 (`ImageOptions.TITLE_RATE`) |
| Pacing | `PES_VSYNC`, `PES_VBLANK_HZ`, `PES_PRESENT_TIMING` | `PES17_FPS_LIMIT` + `PES17_PACING` (auto/smooth/compatibility), FIFO, `VK_KHR_present_wait` |
| Limit and dynamic resolution | profiles set both together; dynamic floor 0.375 on the weakest tier; GPU-time trigger with a "pico" (spike) rule and a minimum duration | heat rule (thermal status table) and load rule (GPU pass time), floor 8/16, 2-window cooldown |
| FPS limit and thermal | the temperature rule steps the render scale, not the limit | same class of design; the limit is read once at start and never changed |

**Improvements this comparison supports for us** (each is a proposal):

1. **Never silently draw a different scale.** Today a 50 % or 150 % choice is
drawn at 75 % or 125 % with only a log line. That is the honest thing to show in
the menu, but the setting must be either fixed or removed, not quietly
substituted (section 4).
2. **A "native" option**, computed as shorter screen side / 720, clamped to our
   0.5-3.0 range, is cheap to add and is what their strongest entry does.
3. **Profiles that set scale and limit together** already exist in our presets;
   what is missing is that a preset cannot set the temperature limit or the
   scene size, which their `P` table does not either. No change needed.
4. **Their 120 FPS is not evidence for us.** Our guest draws 60; a 120 limit
   would only add a pacing mode with nothing to pace. Keep it refused, and keep
   saying why in the menu text.
5. **Spike rule.** Their dynamic resolution reacts to a GPU spike with a minimum
   duration. Our load rule already has the fast rule and `kFastHold`; no change
   proposed without a measurement.

### 3. Black players and black textures: what is known, and the ranked causes

**Verified in our source.**

- `scale_selection.h:61-80`: at 0.5x and 1.5x "the pitch and every player are
  black while the interface draws normally", with no failed image and every
  write-back reported as landing. The two scales are therefore **not drawn at
  all**: they are replaced by 0.75x and 1.25x and flagged `halfStep`. The app
  shows the drawn value (`render_scale_confirmed` / `render_scale_unavailable`).
- Therefore any build carrying this workaround cannot show a black pitch at a
  *drawn* 0.5x/1.5x; a report of black at those labels is either from an older
  build or is 0.75/1.25 being labelled by the player. **This must be confirmed
  on the device before any root-cause work starts.**
- `renderer_draw.cpp:396-441`: a resolve copy is bound with its **own** scale in
  the key; a copy at 1x while `g.scale != 1` marks the slot "scaled", and a copy
  at neither 1x nor the scene scale logs `NoteCopyScale`. So the engine already
  knows that a copy's scale can disagree with the draw's scale.
- `renderer_resolve.cpp:63-100`: a resolve image is remade whenever its size,
  format, depth flag or **scale** changes, and that path calls
  `RetireBeforeDestroy()`. At a non-1 scale a copy that must change scale is
  therefore rebuilt mid-frame.
- `renderer_targets.cpp:479-490`: `EnsureTarget` clamps a target to 2048 wide and
  4096 tall **in title pixels**, then `MakeImage` multiplies by the scale. At
  1.5x a 3328-row surface would ask for 4992 rows, above many devices'
  `maxImageDimension2D` (4096), and the allocation would fail — a plausible
  black surface, and one that exists at 1.5 but not at 0.75 or 1.25.
- `renderer.cpp:236-268`: a scale above 1 lowers the request until
  `4096 * scale <= maxImageDimension2D`. That limits the *frame*, and does not
  consider the per-surface 4096-row clamp above.
- `docs/performance.md` and `scale_math.h`: the arithmetic is host-tested at all
  eight scales, so a pure rounding bug would have to be in a place the tests do
  not drive (image extent vs rectangle, or a size limit).

**Ranked hypotheses. Each is a hypothesis, and each names the test that would
confirm or kill it.**

| # | Hypothesis | Why it fits "0.5 and 1.5 only" | Test |
|---|---|---|---|
| H1 | A surface's scaled extent passes `maxImageDimension2D` at 1.5x (the 3328-row crowd atlas, 4992 rows), and the failed allocation is skipped silently | only at scales where 3328*s > 4096, i.e. s > 1.23 | log every `MakeImage` failure with the size; `PES17_DUMP_TARGETS` at 1.5x |
| H2 | At 0.5x, a small surface rounds below the size the title samples, so a fetch reads a texel the resolve never wrote (the `exact` corner copy path) | 0.5 halves every small size; 0.75 keeps more | `PES17_TRACE_DRAWS` on the first frame that bounces; compare the resolve copy sizes |
| H3 | A resolve copy's scale disagrees with the draw's scale for one pass, and the shader's inverse-scale factor makes the sample land outside the image | scale is uniform, but 0.5 and 1.5 are the two where the *inverse* factor is exactly 2 or 2/3 | `NoteCopyScale` already logs it: run at 0.5/1.5 with logging on |
| H4 | Half steps hit a depth/stencil resolve path (multisampled scene at 2x/4x) whose rectangle rounding leaves the scene's resolve empty | the world pass is the multisampled one, and it is what goes black | `PES17_DUMP_TARGETS`, then read the depth and colour twins |
| H5 | Something in the app sends a value the engine rounds unexpectedly (e.g. a preset writing 0.5 while `sceneScaleExplicit` is false) | the failure is reported per label, not per scale | read `renderer: PES17_SCALE=` and `PES17_SCENE_SCALE=` in the log |

**Why the competitor's clean 1.5x does not settle it.** They draw 1.5 with a
different strategy (minimum pitch, scaled copies with a filter, switchable).
That proves a Vulkan port of this title *can* draw at 1.5x; it does not prove
which of H1-H5 is ours. Treating it as proof is exactly what the request warns
against.

**Recommended correction, in order:**

1. Reproduce on a device with the current build at 50 %, 150 %, 75 %, 125 %,
   and record which of the four is black. This decides whether the workaround is
   still needed at all.
2. If H1 is confirmed, fix the clamp: cap the **host** extent at
   `maxImageDimension2D` and report the surface, instead of silently skipping.
   The scene scale must then respect the same limit (as `renderer.cpp` already
   does for the frame).
3. Only then remove the `halfStep` substitution, one scale at a time, with the
   acceptance test in section 10.
4. Never hide a defect by drawing another scale again. A scale that cannot be
   drawn is offered as unavailable and says so; it is not silently replaced.

### 4. Shadows: ours against theirs

**Verified in our source.**

- The app's "Shadows" switch writes `PES17_NO_SHADOW`, which is the **512 MB
  guest-memory vertex shadow buffer**, not a shadow-map toggle
  (`docs/switches.md`, `ImageOptions.shadowsOff`, `Prefs.shadows`). The page's
  hint text does say so, but the short label says "Shadows".
- The renderer does have a real sun shadow map: one `1024x2048` depth surface
  holding two cascades, filled by two resolves a frame, as recorded in
  `docs/performance.md` ("Sun shadow map at a lower resolution", a lead not
  tried). There is no switch for it.
- Changing `PES17_NO_SHADOW` at runtime is not supported: it is read once at
  start and it changes whether vertex data is copied through the arena.

**Verified in the competitor.** `PES_SHADOWS=1/0` is read by its engine, and its
UI text is "Sombras dos jogadores e do estádio" / "player and stadium shadows".
So theirs is the real thing.

**Proposal.**

1. Rename the existing row to **"Vertex shadow buffer"** in all eight locales.
   It is a memory and fault control; it never claimed to be visual.
2. Add a real **Shadows** row: On draws the shadow map as today, Off skips the
   passes that fill it. Start-up only, like the other pipeline-level switches.
3. Off costs no pipeline rebuild **only if** the shadow-sampling path can be
   left as is. Two candidates, in order of safety:
   - **A. Skip the caster passes, keep the map contents.** The map keeps the
     last frame it had (or the cleared depth), so the scene is lit the same way
     and only the moving shadows freeze or disappear. Cheap, no shader change,
     visually "no player shadows" only if the map is cleared to far depth.
   - **B. Skip the passes and substitute a constant.** Needs a shader variant or
     a pushed constant, so pipeline creation changes at start-up and the cache
     grows. Higher risk, better result.
4. Do not implement either until a device capture shows which draws fill the
   map and what samples it. `PES17_GPU_TIMING` already prints per-size pass
   times, which is what the cost claim needs.

**Cost and risk.** Unknown GPU cost until timed; the map is small (1024x2048
D32S8, 8 MB) and two resolves a frame, so the saving is the caster draws, not
the memory. Changing it mid-match would recreate pipelines — refuse that.

### 5. Graphics drivers: theirs against ours

| | Competitor | Ours |
|---|---|---|
| Mechanism | `libadrenotools` (stated in its credits), driver package = zip with `meta.json`, selected per run | `DriverPackage`/`DriverStore` with `meta.json`, `nativeSelectDriver`, `libadrenotools` path, plus a bundled Mali driver |
| Validation | rejects a Linux build ("Turnip do Winlator/Mobox") with an explicit translated message, and asks for the AdrenoTools zip | accepts zips, folders and a bare `.so` (`DriverPackage.bareMeta`), and records `driver_status.txt` |
| Selection | stored `gpu_driver`, written to `PES_GPU_DRIVER` | stored choice, `nativeSelectDriver(..., ...)`, plus `PES17_DRIVER_EXPECT_VENDOR/DEVICE` and automatic fallback |
| Failure handling | message when the library does not load | `DriverActivity` reads `driver_status.txt`; `CustomDriverFailed()` is shown in the description |
| GPU identity | `b3` class: vendor and model from system properties, pattern `adreno[^0-9]*([0-9]{3})` | `nativeProbeGpu` (real Vulkan vendor), `GpuProfiles` JSON, `MaliCompat` status |

**Concrete improvements for us (proposals):**

1. **Refuse a non-Android driver with a clear reason**, as they do. Ours accepts
   a bare `.so`; a Linux-built Turnip loads as a file but never initialises.
   Reading the ELF and rejecting a Linux ABI at import time is cheaper than a
   failed launch.
2. **Show what actually loaded**, not only what was chosen: vendor, device and
   driver version read back from the created Vulkan instance, beside the stored
   choice. We already have `nativeDriverDescription`; surface it on the row.
3. **Keep a known-good fallback**: if the imported driver fails, relaunch on the
   system driver and mark the package, rather than asking the player to guess
   (we have the fallback; the marking is the improvement).
4. **Key GPU profiles on (driver, GPU)**, not GPU alone, so a profile proved on
   the system driver is not applied to an imported one.
5. **Do not recommend a driver because it is newer.** Nothing in the plan
   changes a default driver; the option stays opt-in.

### 6. Landscape dashboard

The competitor's own tab list is `PES 2018`, `Imagem`, `Desempenho`, `Controles`,
`Sistema`, `Apoiar` — the same six sections the request names. Our app's settings
are spread over `SettingsActivity`, `ImageSettingsActivity`, `GpuSettingsActivity`,
`DriverActivity` and the in-match `QuickGraphics`. The proposal is one
landscape dashboard with six pages and no duplicated control:

| Section | Contents (existing features only) |
|---|---|
| Game | match options, audio, language, commentary, save data, installation |
| Image | internal scale (+ Native), scene size, FSR and sharpness, MSAA, anisotropy, shadows (new), vertex shadow buffer (renamed), crowd, temperature limit |
| Performance | heat rule, load rule, cooler bias, FPS limit, pacing, frame generation, CPU pinning, presets |
| Controls | the touch layout editor, swipes, macros, stance, preview |
| System | driver, Mali compatibility, texture budget, arena, experiments, logs/report |
| Support | TYPHON, the repository link, credits, restore defaults |

Layout: landscape only for the dashboard and its settings; two panes on wide
screens (navigation left, page right), one pane on a narrow phone; minimum
height in `dp`, not in pixels, so a tablet and a 16:9 phone both fit. The match's
orientation and touch controls are untouched: this is a different activity.

**Pictures and backgrounds.** Decode at the screen's size, hold one image, and
free it when the page changes. AI artwork ships as a few small optionals, not as
a bundle. An animated background is **not** proposed initially: it needs a live
render surface under the UI, which costs GPU time and battery in a menu that is
often left open. Measure first, then decide.

**Colours.** A theme is a small set of named colours (background, panel, button,
highlight, accent, text). Predefined themes plus a custom picker, stored in
`SharedPreferences`, applied to every dashboard page from one place. Contrast is
checked against the text colour so a custom theme cannot make a label unreadable.

**Contributor.** One row that shows **TYPHON** and opens
`https://github.com/typhon-op/pes2017-recomp`.

**Costs.** All of this is Android UI: no engine work, no effect on a match. The
only costs are image decode (one image, screen-sized), and animation if it is
added later.

### 7. Temperature Limit, consolidated

Parts 1 and 2 stand as written. What changes here is only how the temperature
rules compose with the other controls:

| Control | Interaction |
|---|---|
| Internal resolution `PES17_SCALE` | never touched. Acceptance test: identical in every run, with a limit set and with None. |
| Scene scale `PES17_SCENE_SCALE` | the ceiling; the temperature rule only lowers within it, floor 8/16 |
| `PES17_HEAT_SCALE` | its thermal-status table stays; the temperature ceiling is an additional cap, not a replacement |
| `PES17_COOLER_BIAS` | unchanged, composes through `min`; the log says which acted |
| FPS limit | unchanged; it sets the budget the load rule uses and cannot change at runtime |
| Crowd | not used by the temperature rule: it is a start-up switch with no middle value |
| Shadows | not used by the temperature rule: a pipeline-level change cannot happen mid-match |
| Deferred retirement (part 2) | what makes a thermal scene-scale move cheap enough to be worth doing at all |

No sensor capability is invented: sysfs SoC zone first, system thermal status
as a cap, headroom as a trip signal only, battery as a flagged last resort, and
"no sensor" as a visible state. No exact skin temperature is promised.

### 7.10 Round 5 — implementation evidence (2026-12-11)

Everything in this section is from this workspace. No phone or emulator exists here;
hardware items stay **Pending user testing**.

| Task | State | Evidence |
|---|---|---|
| T-ST1 | implemented, committed `870a310` | `Startup.kt`, `InstallSource.kt`, source persistence/URIs, Exit + Back, `Try again`, permissions text; 850 unit tests green |
| T-L1, T-L2 | implemented, committed `72c19c6` | `AttentionLabelTest` |
| T-G1, T-F1, T-D1, T-G3 log | implemented, committed `096f0ee` | `bc_policy_test`, `target_limits_test`, `descriptor_limits_test` pass under g++ here; device log needed for the answers |
| T-W1, T-W2 | implemented, committed `1a91adf` | `SetPieceWheelTest`, 856 unit tests green |

Notes that a later reader needs:

* The JDK 17 and Android SDK 35 used for the unit tests were installed in this workspace
  and are not part of the repository.
* `third_party/libadrenotools` is fetched at build time. The pinned revision in
  `android/fetch_deps.sh` no longer exists upstream (`upload-pack: not our ref`); this
  build uses its current `HEAD` (`8fae8ce`). Nothing else builds differently.
* The engine was relinked in this workspace from the recovered checkpoint's build tree:
  1,406 reused object files and `libppc_recomp.a`, with only the runtime units this round
  changed recompiled. The exact hashes are recorded in `IMPLEMENTATION_PROGRESS.md`.
* Real-device acceptance for T-ST1 (nine scenarios), the BC route on Snapdragon, the
  framebuffer refusal at 1.5x and 3x, the highest texture slot, and the ten set-piece
  commands is **not verified here**.

## 8. The 32-entry / 64 MB retirement limit, resolved

Part 2 proposed a cap. This is what the cap does, and why it does not need a
blocking fallback.

- **What can be in flight.** Three frame slots, so at most three submissions the
  GPU may still be running. A retired generation is therefore `Finished`
  within at most three world frames of its retirement (its slot is re-waited by
  `BeginFrame`).
- **At the limit.** Free the oldest record whose test passes. If no record
  passes, **do not wait**: postpone the pending scale change by one frame and
  log it. This is backpressure, and it is bounded by the same three frames.
- **When a wait is unavoidable.** Only if the device is lost or hung. In that
  case a `vkDeviceWaitIdle` would hang too, and `vk::pipeline::OnDeviceLost`
  already ends the run. So the blocking fallback can be **removed entirely**
  rather than kept as a valve; `Shutdown` keeps its idle, as it should.
- **Why 32 entries.** A generation at 1.5x is about 12 full-frame surfaces in
  the worst case; eight generations is well past anything a 3 s cooldown can
  produce. The entry cap alone would be enough; the byte cap protects against
  one huge surface at 3x.
- **Allocation spikes.** `vkCreateImage` + `vkAllocateMemory` per recreated
  surface is the remaining unknown. Mitigation: keep **one spare generation
  keyed by scale** and reuse it when the scale returns (which the hysteresis
  makes likely), create lazily as today, and measure. If a spike appears, the
  remedy is to pre-create the two neighbouring quarter steps at start-up, not to
  avoid the change.
- **References that must be dropped at destroy, not at retire:** the legacy
  framebuffer cache (keyed on views), the texture-cache descriptor sets that
  bind a resolve copy (`ForgetSets`), and the capture path's `Target*` list. All
  three are already handled in the existing destroy functions; the deferred path
  must call the same ones.

**Verdict.** Deferred destruction by slot fences is safe and preferable to the
device idle, provided the three invalidation calls above are made at destroy
time and the flush never blocks. It is **not** proven stutter-free: the
allocation cost is what a device run must settle.

### 9. Independent audit of this consolidated plan

| Risk | Mitigation | Test |
|---|---|---|
| Removing the half-step workaround exposes a real black scene | fix H1 first; ship the scale only when all eight render | screenshots at all eight scales, in match and replay |
| Temperature move still spikes from allocation | spare generation, lazy creation, measurement | `PES17_STUTTERS` and a pass-time log around a forced move |
| Retirement flush never runs (batch grows) | flush at the top of `BeginFrame` unconditionally; caps with backpressure | forced 20 moves in a minute in a test build |
| Temperature sensor is wrong or absent | zone whitelist, validity, staleness, "no sensor" state | run with the zone hidden; compare to `dumpsys thermalservice` |
| Sensor reads on the render thread | one sampler thread, one atomic | trace: no file opens on the render thread |
| Thermal rule fights the load rule | single `Cap()` used by both | host test: load rule cannot raise above the temperature cap |
| Shadow toggle changes pipelines mid-match | start-up only | relaunch test, pipeline count unchanged in a match |
| Driver import of a bad library | ELF/ABI check, fallback, status row | import a Linux `.so`, confirm refusal and fallback |
| Dashboard background costs memory | one screen-sized decode, freed on page change | heap watermark while switching pages |
| Theme makes text unreadable | contrast check against text colour | automated contrast test over the preset themes |
| Snapdragon/Mali regression from any of the above | nothing vendor-specific is added; ARMv8.0 build must still compile | run the v8a build check and one device of each vendor |
| Any FPS claim | none is made; every number must be measured | `fstats` before/after, three pairs |

**Facts, proposals, hypotheses, unknowns — kept apart.**

- *Verified from our source:* everything cited by file and line in parts 1-3;
  the `halfStep` workaround; that `PES17_NO_SHADOW` is not a shadow toggle; that
  no timeline semaphore exists; that the limit and most switches are read once.
- *Verified from the exact competitor APK:* its size, hash, package, libraries,
  settings, the values it writes to `config.txt`, the `PES_*` strings its engine
  reads, its dashboard tab names, and its own log strings quoted above.
- *Proposed:* deferred retirement, the temperature policy, Native resolution
  entry, real shadow toggle, driver validation, the dashboard, themed colours.
- *Unverified hypotheses:* H1-H5 for the black scene; that the competitor keeps
  a minimum target pitch; that a shadow-caster skip looks acceptable; that
  allocations are not a spike.
- *Needs a device:* every performance number, every visual claim, the real
  thermal zone names, and whether 38 C is usable on a given phone.

### 10. Test plan and acceptance criteria

**Host tests (no device):** `scale_selection_test` (all eight scales, the Native
value, the half steps), `scale_math_test` (already covers eight), new
`dynamic_scale_test` cases from parts 1-3, a retirement-list test (pure
bookkeeping: caps, ordering, backpressure), an `ImageOptions` test for the new
shadows row and the Native entry, and a dashboard/theme contrast test.

**Android compile and unit tests:** `./gradlew testDebugUnitTest assembleDebug`
only when coding starts; the existing suite must stay green.

**Native build:** one engine build, then the host ctest suite, then the APK.

**Device acceptance, per feature:**

| Feature | Evidence required |
|---|---|
| Every internal scale | a CAPTURE screenshot at 50, 75, 100, 125, 150, 175, 200, 300 % showing players, pitch, crowd and textures; no black surface; `PES17_DUMP_TARGETS` for any doubt |
| Black-texture fix | the above, plus the run's log with no `MakeImage` failure and no `NoteCopyScale` line |
| FPS limits | `fstats` p50/p99/1% low at each offered limit, three runs |
| Shadows On/Off | screenshots with shadows visible and gone; `gpu:` pass time for both; pipeline count unchanged |
| Temperature limit | zone crossing the threshold moves the scene scale; log shows the step; `PES17_SCALE` unchanged; recovery when cool |
| Retirement | zero `RetireBeforeDestroy` calls during a match; no frame over 25 ms near a move; memory high-water flat |
| Driver | system driver, one imported driver that works, one that fails; the failure is reported and the fallback runs |
| Dashboard | 16:9 phone, 20:9 phone, tablet, folded/unfolded; text readable; theme persists across restart |
| Existing install and touch | the app installs over the current build, settings survive, touch layout unchanged |
| Snapdragon and Mali | one device each, the same build, the list above at 100 % and at one reduced scale |

### 11. Remaining unknowns and exact next steps

Unknowns: which hypothesis causes the black scene; whether the workaround is
still needed in the current build; the true cost of one allocation set; whether
the shadow map can be skipped without a shader variant; how many resolve
destinations a frame has (it sets the value of part 2's fix).

Next steps, in order, all still unimplemented:

1. Device check of the current build at 50 / 75 / 125 / 150 % and capture the
   log. This decides the black-texture work before any code is written.
2. Add the `MakeImage` failure log with the requested size and the device limit.
3. Fix H1 if it appears; then remove the `halfStep` substitution one scale at a
   time against the eight-scale screenshot test.
4. Implement part 2's deferred retirement and its three invalidation calls.
5. Implement the temperature policy from part 1 on top of it.
6. Rename the vertex-shadow row, then investigate the real shadow toggle with a
   capture of the shadow passes.
7. Driver validation and the status row.
8. The landscape dashboard, themes and background, last: it is the only part
   that touches no engine code and can ship on its own.

Nothing in this section is a measurement, and no performance claim is made.

### 12. The exported plan, and what was verified about the upload

Part 3 was exported with parts 1 and 2 as one Markdown document:

| | |
|---|---|
| File in the repository | `docs/TEMPERATURE_AND_GRAPHICS_PLAN_2026-12-09.md` (71,014 bytes) |
| SHA-256 | `dff83a712ea808cd364ea9ab40bcf0bbe10cde61805deb34fe6a5e9dca96b06b` |
| GoFile page | https://gofile.io/d/HVoUzHTp |
| GoFile file code | `q3VPAN7C` |
| Upload response | `status: ok`, `name: TEMPERATURE_AND_GRAPHICS_PLAN_2026-12-09.md`, `size: 71014`, `md5: 7c308684e171ad83b025ed0bdbd4d21e` |

**What was checked.** The upload was accepted by GoFile with the same size and
MD5 as the local file (`7c308684e171ad83b025ed0bdbd4d21e`, confirmed with
`md5sum`), and the download page returns HTTP 200. **What could not be checked:**
a byte-for-byte re-download. GoFile's API now answers `error-token` /
`error-notPremium` to the guest token for a contents listing, and the direct
storage URL redirects to the HTML page. So the file's presence, name, size and
MD5 are confirmed; the raw bytes were not fetched back.

Investigation state for part 3: branch `tfix21`, HEAD `1d96a25`.

## Part 4 (2026-12-09, round 2): scale path verified, H1 weakened, retirement limits corrected

Planning only again: no renderer, UI, engine or APK change. The plan document
`docs/TEMPERATURE_AND_GRAPHICS_PLAN_2026-12-09.md` was revised **in place** —
new subsection 2.1 (the scale path), 3.1 (required behaviour and the evidence
plan), a resolution matrix in the test-plan section, and a revised retirement
byte cap. Its earlier sections stand.

### Verified: what the eight menu values really draw

The chain, read end to end this round: `GraphicsOptions.INTERNAL_SCALE` ->
`Prefs.renderScale` -> `PES17_SCALE` (`"%.2f"` of percent/100, `GameActivity`
`applyOptions`) -> `env::Real` -> `vk::scale::Requested` (quarter rounding) ->
`Select` (half-step and image-limit substitutions) -> `g.scale` -> `HostOf`,
which multiplies **every** image extent and rectangle.

- The substitution exists because of a device report recorded in commit
  `b11aaab`: black pitch and players, normal interface, every resolve and
  write-back clean. That commit **is** the source state behind the reports; the
  current build never draws 0.5 or 1.5, so the defect cannot be reproduced on it
  without a diagnostic switch.
- The app does disclose the drawn scale (`ScaleInfo` ->
  `nativeScaleReport` -> "N (this run draws M)"), but `ScaleInfo` has no field
  for *why*, so a half-step substitution and an image-limit step-down look the
  same, and the menu option still reads 50 % or 150 %.
- Presets never send a half step (`DeviceProfile`: only `LOWEST` pins the
  internal scale, to 100 %); a saved value is always one of the eight; and an
  in-match change is impossible because the switch is read once at start. So the
  substitution affects exactly one path: the player choosing 50 % or 150 %.
- The matrix (frame 1280x720, scene 1280x2048, crowd atlas 3328 rows) is in the
  plan's test-plan section. Two rows need a device: 300 % asks for 9984 atlas
  rows and 200 % for 6656, so "2x and 3x work" is a statement about specific
  devices, not about the engine.

### Corrected: H1 is not the likely cause of the black scene

The arithmetic 3328 x 1.5 = 4992 is right, but it needs
`maxImageDimension2D < 4992`; common parts expose 8192 or 16384, and it cannot
explain 0.5x at all (1664 rows). H1 is therefore downgraded in the plan, and the
cause is recorded as **unresolved**, with five pieces of evidence listed (device
limit, skip counters, a `PES17_SCALE_NO_HALFSTEP=1` reproduction build, target
dumps, one frame's pass/draw trace).

### Corrected: 32 entries was enough, 64 MB was not

At 3x a full-frame scene surface is 3840x6144 RGBA8 = 94 MB, and the depth
target is the same again, so one retired generation can exceed 64 MB several
times. The revised rule: entry cap stays 32; byte cap becomes
`max(64 MB, 1.5 x live target bytes)` with a hard 512 MB ceiling, and a single
record larger than that is retired alone rather than blocking. Nine proof
obligations (P1-P9) are written into the plan: single-writer, recorder made the
calls, GPU finished the submission, framebuffer and descriptor invalidation,
presenter separation, capture waits, no `Target*` escape, non-blocking flush,
and no destruction on device loss.

## Part 5 (2026-12-09, round 3): the first-launch installation screen must be landscape and futuristic

New requirement from the project owner, **not implemented**: the screen for
choosing PES 2017 game files must be redesigned, in landscape, with the visual
language the app already has. Planning only; no layout, manifest, string or
install code was touched. The plan's part 4 holds the detail.

### What the screen is

`InstallActivity` with `EXTRA_REQUIRED`, opened from `HomeActivity` when no game
is installed; layout `res/layout/activity_install.xml`; today
`screenOrientation="fullUser"`. Its controls are `language_row` /
`language_value`, `pick`, `pick_folder`, `choose`, `all_files`, `source`,
`begin`, `progress`, `progress_text`, `cancel` and `back_button`, and each one is
bound to a function that must survive unchanged (ten of them: language and its
persistence, ISO through the system picker, storage browsing, extracted-folder
selection, permission behaviour, validation, copying, progress, error handling,
completion).

### Decided in the plan

- `InstallActivity` and `FileBrowserActivity` become `sensorLandscape` (not
  `landscape`, so either way round works); every other screen keeps `fullUser`.
  `configChanges` stays, so a density or locale change does not tear down an
  install. `onDestroy` already cancels a running install, so no new recreation
  path may be added.
- **The material is the one the screenshot shows (round 4 supersedes the crystal
  idea).** Flat white page, pale grey cards with a 1 dp rim, vivid blue buttons
  (`#1B6FE8` light, `#2F86FF` dark) with a 1.5 dp near-black outline and a 6 dp
  offset pale-blue shadow, 2 dp radius, condensed bold italic caps labels, and a
  flat grey disabled INSTALL. Crystal (`bg_install_card`) stays for the
  completion card and the driver page only.
- **The layout follows the screenshot's stack**, in its order: title, hint,
  LANGUAGE row with the value in blue italic at the right, CHOOSE HOW TO
  INSTALL, ISO card with **two stacked full-width buttons** (Files, then Browse),
  folder card with one button, status strip (`no_source`), INSTALL. In landscape
  that stack is the left column, capped at 640 dp; the surplus becomes a new
  informational rail (wordmark, three steps, free space) that holds no control.
- States are idle, source chosen, copying a document, installing, permission,
  error and complete; each has its own described appearance, and selection and
  focus rims are mandatory because this is the first screen a controller user
  meets.
- The design must work at 320 dp height in split screen, at 2.2:1, at font
  scale 2.0, in RTL and in all eight languages.
- Eighteen acceptance criteria (A1-A18) and the device test matrix are in the
  plan. The screenshot's two defects are now criteria: text clipped at the right
  edge (A13) and content under the status bar (A14). The existing layout tests
  should inflate the landscape variant at three heights and assert that `begin`
  and `cancel` are inside the window and that no child is wider than its parent.

### Open items

B1 is resolved: **the screenshot arrived in round 4** and the plan now cites it
wherever it drives a decision, tagged [S], [D] or [O]. What remains: no device
run, so every appearance claim is a prediction; the exact accent hex is read
from a compressed capture (U1); button italic and the rail itself are choices
the owner may veto (U2, U3); Dark Mode has no reference capture (U4); the icon
shapes need a check against the capture (U5); and the contrast figures are
estimates until A5 measures them (U6).

### Reordered implementation

Installation screen first (it is the first page a new player sees and needs no
engine work), then evidence (device run + instrumentation + reproduction), then
the named fix, then
deferred retirement, then the temperature policy (it depends on retirement),
then the shadow rename and capture, then the dashboard (independent of all of
the above). Blockers: no device run exists, the reproduction build is needed for
the cause, the crowd-atlas width and the real device limit are unknown, and the
allocation cost is unmeasured.

## Part 6 (2026-12-09, round 5): the six design items decided, and the twelve-phase roadmap

Planning only. The plan document
`docs/TEMPERATURE_AND_GRAPHICS_PLAN_2026-12-09.md` gained **part 5**: the six
open installer items (U1-U6) each get a recommendation, and the whole project —
not only the installer — is divided into phases with dependencies and evidence
gates. Parts 1-4 stand unchanged; part 5 adds and, where it must, overrides.

**State of the tree, verified this round (not assumed):** branch `tfix21`, HEAD
`276dc73652f23c1ebd9757c4a9f8fc2315664da6`, `git status` empty, and
`git ls-remote origin tfix21` returns the same hash. The uncommitted
`android/app/build.gradle.kts` change that earlier rounds inherited is **no
longer in the working tree** — the last commit touching that file is `f7add06`
and it still defaults `versionCode` to 63. Nothing was reset, cleaned, stashed or
discarded. The version bump is now a task in the delivery phase (P11), not a
modification to protect.

### Decisions made in part 5

| Item | Decision |
|---|---|
| U1 accent blue | `#1B6FE8` becomes `pes_install_accent`, `#1359C4` the pressed face; `#1B6FE8` stays the **button face in both themes**, and `#2F86FF` is used only for accent text and glyphs on the dark page |
| U2 italic | keep italic on primary button labels, INSTALL and the language value; keep titles, hints and status upright |
| U3 rail | keep it, with four conditions: no control, hidden below `sw600dp`, no permission, no animation |
| U4 Dark Mode | **defer** — the app has no Dark Mode at all today (no `values-night`, no `MODE_NIGHT` call anywhere); the installer must not be the only dark screen, so A5's dark half waits for P7 |
| U5 icons | keep `ic_install_iso` and `ic_install_folder`, add `ic_install_radio`; one 24 dp box, 2 dp stroke, one selection grammar |
| U6 contrast | thresholds fixed at 4.5:1 / 3:1; the computed table shows white on `#1B6FE8` at 4.68:1 and white on `#2F86FF` at 3.51:1 — which is why U1 splits face from text |

The contrast numbers are arithmetic from the WCAG formula on the part 4 tokens:
no pair was measured on a device.

### The roadmap

Twelve phases, ordered by technical dependency, each with objective, tasks,
dependencies, files, acceptance gate, tests, deliverables and risks. Order:
P0 baseline, P1 rendering and resolution evidence, P2 black-texture fix, P3
deferred resource retirement, P4 architecture and GPU compatibility, P5
temperature and thermal adaptation, P6 installation screen, P7 dashboard and
themes, P8 real shadows, P9 touch and localisation, P10 integrated regression,
P11 native rebuild and APK delivery.

- **Critical path:** `P0 -> P1 -> P2 -> P3 -> P4 -> P5 -> P10 -> P11`. P6, P7,
  P8 and P9 need no engine work and fill the device waits.
- **P4 before P5** on purpose: thermal numbers taken on an unknown driver or ABI
  would be thrown away.
- **Gates are evidence, not code state.** "The setting appears" and "the class
  exists" are named as unacceptable in every gate.
- **Coverage:** every requirement of the round, including ARMv8/Mali, driver
  selection, BC fallback, touch layouts, Indonesian and Arabic RTL, install
  compatibility and APK delivery, is mapped to one phase in part 5 section 5.

### Awaiting the owner

U1 hex, U2 italic, U3 rail, U4 Dark Mode scope, U5 the new glyph — and one device
run of the current build, which turns the plan from prediction into measurement.
Nothing in P0-P11 has started.


---

# Part 7 (2026-12-09, round 6, branch `tfix22`) — execution of the roadmap

This section records what was **done and verified** in the round that started the
roadmap on `tfix22`, not what is planned. It is appended, never rewritten.

## 7.0 Branch and inputs

- `tfix22` was created from `tfix21` at `2c75ab3` and pushed to
  `origin/tfix22` before any work started.
- **`default.xex`** (Dropbox link): 32,493,568 bytes, SHA-256
  `b914ec9a1abb3a9b42a64255b6aa8ff27312da126f7c18f8c880106b832779e6` — **matches
  the recorded hash**. It is the guest executable used for the recompilation.
- **Competitor PES 2018 APK**: 134,399,798 bytes, SHA-256
  `2825a342abc49ec3cdc280269c559b5ba9f0a38a44894175d441f8716556a088` — matches
  the plan. Only `lib/arm64-v8a/libmain100.so` (118,544,552 B) and
  `libmain105.so` (120,577,816 B) are present; no ABI other than arm64-v8a.
  It was inspected, not copied.
- **GoFile APK (`M9T6txq5`, `app-debug.apk`, 59.1 MB) and checkpoint
  (`TOIzptyM`)**: not retrieved. `api.gofile.io/contents/*` answered
  `error-rateLimit` (HTTP 429) for anonymous calls and `error-notPremium` for a
  fresh guest account, and the store download bounced back to the share page.
  Nothing was fabricated: the build below does **not** use either artifact. The
  engine was produced from the verified XEX instead, which is the stronger
  source and the same one the checkpoint came from.

## 7.1 P0 — baseline (host half only)

- Toolchain in this environment: 2 vCPU, 4 GB RAM, 8 GB workspace; JDK 17,
  Android SDK platform 35, build-tools 35.0.0, NDK r28 (28.0.13004108), CMake,
  Ninja, zig 0.13 as the host clang. CPU was not increased; none was claimed.
- Host suite: **27 of 27 tests pass** (`ctest -E '^bc$'`). `bc-test` is excluded
  because it needs Vulkan headers, as the project already documents.
- Device half of G0: **not possible** — no phone in this environment.

## 7.2 Engine rebuild inputs (P11 prerequisite)

- `XenonRecomp` and `XenonAnalyse` built from the vendored tree with zig's clang
  (`-DXXH_VECTOR=0 -march=x86_64_v2`; the default native target made xxHash emit
  AVX-512 intrinsics without `evex512`, which fails to compile).
- Guest recompilation from the verified `default.xex`: **`ppc/` has 1,420
  files**, `PROFILE=balanced`, 1,329 switch tables, 281 kernel imports (212
  implemented, 69 stubbed). That is the same generated-source count the tfix21
  checkpoint recorded.
- The NDK build of `libpes17.so` from those sources was started in the same
  round; its result is recorded in the closing note of this section, not assumed.

## 7.3 P5 — temperature limit (implemented)

| Piece | File | What it does |
|---|---|---|
| Policy | `runtime/gpu/vulkan/dynamic_scale.h` | `SetTemperatureLimitC`, `SetDeviceTemperature`, `TemperatureCeiling`, `Cap`; `Frame()` and `Note()` now cap on `Cap()`, so the load rule cannot climb into the temperature ceiling |
| State | `runtime/gpu/vulkan/renderer_state.h` | `tempLimitC`, `deviceTempTenths`, `deviceTempSource` — relaxed atomics |
| Env | `runtime/gpu/vulkan/renderer.cpp` / `renderer.h` | reads `PES17_TEMP_LIMIT`; `SetDeviceTemperature`; a limit makes the controller active on its own |
| Frame | `runtime/gpu/vulkan/renderer_frame.cpp` | one relaxed load per world frame, fed to the controller |
| JNI | `runtime/android/jni.cpp` | `nativeSetDeviceTemperature(int tenthsC, int source)` |
| App | `TempSampler.kt` (new), `NativeBridge.kt`, `GameActivity.kt`, `Prefs.kt` | one zone scan, one remembered path, 2 s period, 20-110 C validity, 15 s staleness, battery as a flagged last resort, started with the match and stopped on pause/destroy |
| UI | `ImageSettingsActivity.kt`, `activity_image_settings.xml`, strings | Off / 42 / 40 / 38 C row; 10 locales |
| Tests | `tests/dynamic_scale_test.cpp` | new `Temperature()`: off is inert, dwell, hysteresis, invalid readings, load-rule cap, status+temperature composition |

**Verified:** `dynamic-scale-test` prints **247 checks, 0 failures** (was 202).
The whole host suite still passes. **Not verified:** any device behaviour — no
phone, so G5's fps, p99, recovery and sensor-hidden runs are open.

## 7.4 P4 — BC fallback: audited, not duplicated

The user asked that the BC `Auto/Off/On` choice go through the router that
already exists, with no second detector. That is what the tree already does:

- `GpuRouter` + `GpuProfiles` produce the values a run starts with; the BC mode
  is not among them, it is `Prefs.maliCompat` → `PES17_MALI_COMPAT` in
  `GameActivity.applyOptions()`, normalised by `MaliCompat.normalize` (anything
  unexpected is `auto`; `off` never; `on` where technically possible).
- The decision is made in `runtime/gpu/vulkan/mali_compat.h` from the device's
  own answers: `vkGetPhysicalDeviceFormatProperties` for ASTC 4x4 sRGB/UNORM
  (`pipeline.cpp:323`) and for each BC1-BC5 format (`pipeline.cpp:342`), with the
  vendor id `0x13B5` for ARM.
- A GPU without BC sampling takes the software path
  (`texture_cache.cpp`, `DecodeInSoftware`); the ASTC transcode replaces RGBA8
  only where the driver samples ASTC 4x4.
- The outcome is written to `mali_compat_status.txt` and read back by the
  Graphics page, so a mode that did not apply reads as inert.
- Host checks: `mali-compat`, `texture-store`, `astc-layout` all pass.

No duplicate detector was added, and no router code was replaced.

## 7.5 State at this commit

- P0 host baseline: done. P0 device baseline: blocked (no device).
- P1-P3, P6-P9: **not started** in this round.
- P11: guest sources regenerated from the verified XEX; native compile started.

Every claim above is a command result from this environment. Device gates,
GoFile retrieval and the P1/P2 black-scene evidence remain open and are listed
as blockers rather than assumed.

## 7.6 Closing note: the native engine and the APK (same round)

- `libpes17.so` was built from the regenerated `ppc/` sources with NDK r28
  (`28.0.13004108`), `-march=armv8-a -moutline-atomics`, `-O2 -DNDEBUG`,
  `-j4` on 4 vCPU / 8 GB. Size unstripped: 459,642,856 B.
- The first link **failed the MTE gate**: one `stg` inside the NDK's prebuilt
  `libunwind` with no capability check, exactly as `docs/` predicted.
  `tools/build_libunwind.sh` rebuilt it with the `HWCAP2_MTE` guard and the
  engine was relinked. Both gates now pass on the shipped file:
  - `find_mte_instructions.py --expect-none`: 1 instruction, behind
    `getauxval(AT_HWCAP2)` and the `HWCAP2_MTE` bit.
  - `find_lse_instructions.py --require-dispatch`: every LSE instruction is
    inside an outlined-atomic helper behind the dispatched byte.
- Stripped engine: **139,504,560 B**, SHA-256
  `c9e9f427f01adc705de7e77cd0e9bbb5997f9bfdfedeaf58515b0ff4cd86c53f`.
- APK built with `-PprebuiltNative` from that library, versionCode **64**,
  versionName **V0.2.6-native**:

| | |
|---|---|
| File | `app-debug.apk` |
| Size | 58,994,653 B |
| SHA-256 | `7cc76a5996d2da31ccc0f69d5cc385cb454ed8867881d9be18a8cb852db0fc98` |
| MD5 | `2068e5a12e4a982246ccb30f437b0dcd` |
| Packaged `lib/arm64-v8a/libpes17.so` | 139,504,560 B, SHA-256 `c9e9f427…` — **identical to the build output** |
| Other packaged libraries | `libc++_shared.so` 1,253,544 B, `libarchive-jni.so` 2,031,592 B |
| Download | <https://gofile.io/d/KA0wn2n9> |

- The upload's service-reported MD5 equals the local MD5, and the share page
  lists `app-debug.apk` at 59.0 MB. A byte read-back was not possible: the
  store URL answers 302 and the page, and `contents/*` is rate-limited for this
  address. Integrity rests on the matching MD5 and the page listing.
- Android unit tests: **750 of 752 pass**. The two failures are
  `TranslationsTest.everyLanguageHasEveryString` and
  `everyShippedLanguageHasAResourceFolderWithEveryString`, and neither lists
  any key added by this round (the missing keys are the older `background_*`,
  `gpu_*`, `home_*` and `hud_*` sets in `values-es`, `values-ar`, `values-hi`,
  `values-ru` and others). They are P9's work and are not hidden.
- Not done, and not claimed: any device run, the P1/P2 black-scene evidence,
  P3's deferred retirement, P6-P9, and P10's integrated device regression.

### How to resume from here

```bash
# the generated guest sources and the engine build are in the workspace
ls ppc | wc -l                    # 1,420
ninja -C build-android -j4 pes17  # incremental; only changed units rebuild
# package it
cp build-android/libpes17.so /tmp/prebuilt/arm64-v8a/
$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip \
    --strip-unneeded /tmp/prebuilt/arm64-v8a/libpes17.so
cd android && ./gradlew :app:assembleDebug -PprebuiltNative=/tmp/prebuilt
```

## 7.7 The engine pin names this APK's engine (2026-12-10)

`tools/engine_pin.sh` still named the previous round's engine (`763087fb…`,
container `cf89a9f`). The commit that shipped the APK in §7.6 packaged a
different library, so the pin was stale: a build from the pin would package an
engine older than the sources beside it.

| Pin | Value |
|---|---|
| `ENGINE_TAG` | `V0.2.6-native` (no GitHub release asset; the container is GoFile-only) |
| `ENGINE_COMMIT` | `6a334a9` — the last commit that changed native sources (the temperature limit) |
| `ENGINE_REPO_COMMIT` | `c3bbbba` — the commit that carries the APK |
| `ENGINE_APK_SHA256` | `7cc76a5996d2da31ccc0f69d5cc385cb454ed8867881d9be18a8cb852db0fc98` (58,994,653 B, versionCode 64) |
| `ENGINE_SO_SHA256` | `c9e9f427f01adc705de7e77cd0e9bbb5997f9bfdfedeaf58515b0ff4cd86c53f` (139,504,560 B) |

- `tools/fetch_engine.sh /tmp/pincheck --audit` exits 0. The release asset is
  missing, so the script takes the committed container from `c3bbbba`; both
  hashes match, and the staged `libpes17.so` hashes to `c9e9f427…`.
- The symbol audit on the staged engine reports 47 entry points wanted, 52
  exported, and every one the app calls is present.
- The APK on GoFile (`KA0wn2n9`) is byte-identical to the committed
  `app-debug.apk`; both hash to `7cc76a59…`.
- Still open: the tag has no release asset. Publishing `pes17native.apk` under
  `V0.2.6-native` is the step that lets a fresh CI build skip the tree fallback.
- The plan for the open phases is `docs/REMAINING_PLAN_2026-12-10.md`: work in
  this workspace (W1-W8), device runs (D1-D12), and the owner decisions it needs
  (U1-U5, S1-S2).
- No device run was made for any of this. Nothing above changes what §7.6 lists
  as unverified.

## 7.8 Texture descriptor capacity follows the device limits (2026-12-11)

The texture set declared 32 combined image samplers and nothing compared that
with the device's limits. Vulkan guarantees only 16 per-stage samplers, so a
driver that reports 16 could reject the set layout and leave no renderer.
Source-verified gap; no device failure has been observed.

### What changed

- `runtime/gpu/vulkan/descriptor_limits.h` (new): pure rules. The count is the
  smallest of `maxPerStageDescriptorSamplers`,
  `maxPerStageDescriptorSampledImages`, `maxDescriptorSetSamplers`,
  `maxDescriptorSetSampledImages`, and `maxPerStageResources` minus the six
  descriptors the constant and arena sets already use. Capped at the 32 the
  translator can name. A device that cannot carry one slot selects 0.
- `pipeline.cpp`: fills those five limits from `VkPhysicalDeviceLimits`,
  logs the choice (`vulkan: texture slots N of 32 (...; limited by ...)`), and
  builds set 1 with that count. 32 is kept on every driver that reports 32 or
  more, so Adreno and current Mali are unchanged. A 0 answer fails start-up
  with the limit and its value named.
- `texture_cache.cpp`: descriptor pool size and descriptor writes use the same
  count. Bindings above it are never written.
- `renderer_pipelines.cpp`: a translation that samples a slot past the count is
  refused before `vkCreateGraphicsPipelines`, with the slot and the count in
  the log (first eight times). The draw is skipped; no driver error.
- Shaders are unchanged: each still declares only the slots it samples, at
  binding = slot. A layout with fewer bindings is compatible with every shader
  whose highest slot fits. That is why the clamp is safe without touching the
  translator.
- Pipeline cache keys do not change. The set layout is per-device state, and
  the persistent blob is already keyed by vendor, device, driver and cache
  UUID.

### What this does not do

It does not remap texture slots. A translation that samples slot 16 or higher
cannot run on a 16-slot driver; the draw is refused with a clear message. Full
16-slot operation for such shaders needs a joint vertex/pixel slot compaction
across the translator, the draw's texture-set builder, its cache key and the
set layout. That is a separate change with real shader risk, and is not done
here.

### Evidence

- Native tests: 34/34 pass (`ctest --test-dir build-tests`), including the new
  `descriptor-limits` test: 32 kept; 16 from each of the five limits;
  `maxPerStageResources - 6`; 0 on exhaustion; mask fit/fail.
- Native compile: the four changed units and the missing generated stub were
  rebuilt with the build's own commands, then `libppc_recomp.a` and
  `libpes17.so` were re-archived and re-linked. The link succeeded; the
  unstripped engine is 464,701,352 B (`549a9eec…`), the stripped one packaged
  in the APK is 139,541,264 B (`b9b8c1c0…`).
- APK: `app-debug.apk`, SHA-256
  `25e3d805e50c956960f35dad2abe5c828fe347c51438dff140958ad18a014fdf`,
  59,091,499 B. Packaged `libpes17.so` matches the stripped engine and
  packaged `gpu_profiles.json` matches the source; `tools/verify_apk.sh`
  passes. GoFile: <https://gofile.io/d/VNGTNPBD>.
- Device runs: none. No Vulkan validation-layer run. That the clamp fixes a
  real phone is unverified; the source gap it closes is verified.

## 7.9 Baseline recovery, checkpoint reuse and the remaining work (2026-12-11)

Planning round. No source file, build, APK, commit or push was made. The full plan is
[docs/PLAN_2026-12-11_BASELINE_GRAPHICS_WHEELS.md](docs/PLAN_2026-12-11_BASELINE_GRAPHICS_WHEELS.md);
this section is the record.

### Starting state

| Field | Value |
|---|---|
| Remote | `origin` = https://github.com/typhon-op/pes2017-recomp.git |
| Branch | `freebuff/0e3c93fbbaf0ca9189a1bcf9`; the work branch `tfix22` was fetched, not checked out |
| HEAD | `78dd925dc0d39e7ead570ec686fc6f2d770005bd` ("Texture descriptors follow the device's limits") |
| Remote head of `tfix22` | the same commit |
| Working tree | clean; no uncommitted work existed or was created |
| Behind the APK? | **No.** The source tree inside the checkpoint is byte-identical to this HEAD, and the checkpoint records this commit. Nothing to reconcile, nothing preserved by force. |

### The approved APK

| Field | Value |
|---|---|
| Links | `https://storage.to/y91CsrvjU` used. `https://gofile.io/d/VNGTNPBD` could not be used: the GoFile content API answers `error-notPremium` from this machine. |
| Name at the host | `app-debug-25e3d805.zip` (the bytes are the APK) |
| Bytes / SHA-256 | 59,091,499 / `25e3d805e50c956960f35dad2abe5c828fe347c51438dff140958ad18a014fdf` |
| Version | versionName `V0.3.0-drivers`; versionCode 68 from the Gradle default, not read from the binary manifest |
| ABI | `arm64-v8a` only; 7 native libraries, all `ELF64`/`DYN`/`AArch64` |
| Engine inside | `lib/arm64-v8a/libpes17.so`, 139,541,264 B, `b9b8c1c0ce2a0c5aa4442d963d57dd4949b794e815b31d0b1c7b5f007c7bb018` |
| From `tfix22`? | Yes: the engine equals the checkpoint engine, and the checkpoint names `78dd925`. |
| Signature | **not checked** (`apksigner` is absent here) |

The other six libraries and their hashes are in §1.1 of the plan.

### The engine checkpoint

| Field | Value |
|---|---|
| Link | `https://storage.to/lOqczFxS6` (`https://gofile.io/d/i6lX1EG3` blocked as above) |
| File / bytes / SHA-256 | `pes17-tfix22-checkpoint-2026-12-11-vc68.tar.zst` / 910,975,399 / `6a4a3d12bfc382380a50633362e7e8a4e027a46f3bdbfaca8996da88980ef7c9` |
| Format | zstd tar; extracts clean; 3.8 GB |
| Extracted to | `/tmp/ckpt` (a separate recovery directory; the archive in `downloads/` is untouched and git-ignored) |
| Guest sources | `ppc/`, 1,420 files, `PROFILE` = `balanced` |
| Build tree | `build-android/`, 2.0 GB, 1,673 objects, `libppc_recomp.a` 705,882,678 B `5897de52…`, linked `libpes17.so` 464,701,352 B `549a9eec…` |
| Engine | `engine/libpes17.so` 139,541,264 B `b9b8c1c0…` — the same bytes as the APK's |
| Tests | `build-tests/`, 34 binaries, matching the 34 `add_test` lines |
| Furthest stage | final link and strip; nothing earlier is missing |
| Built at | `/workspace/chats/605ccb25728da10a1a903b47` (not this chat) |

**Reused:** yes. The guest archive, `ppc/` and the finished engine are valid for this
source. `-PprebuiltNative` with `engine/libpes17.so` reproduces the APK payload. Any
engine relink reuses `libppc_recomp.a` and compiles only the runtime units that change.
Ninja in the restored tree would consider all 1,681 edges stale because its database
names another absolute path; that is the one trap, and it is why the resume path is
"compile the changed units, then link", not "run ninja".

### Descriptor-limit audit

All of §7.8 was checked against the source and holds: the five limits are read
(`pipeline.cpp:1058`), the count is one for layout, pool and writes
(`pipeline.cpp:733`, `texture_cache.cpp:1122,2171`), a shader beyond it is refused
(`renderer_pipelines.cpp:422`, `renderer_libraries.cpp:330`), no remap exists, and 0
slots fails start-up with the limit named. The descriptor test was compiled and run on
this host: all checks pass. The full 34-test run and the link were **not** re-run here
(no `cmake`/`ctest` on this machine); 34/34 is the previous round's record.

Remaining limitation, unchanged: slots 16–31 cannot be served on a 16-slot driver, and
there is **no evidence yet** that a title shader needs them. That needs one device log
line.

### Remaining work, one line each

| ID | Task | State |
|---|---|---|
| T-G1 | Native BC first (Adreno included), CPU decode as the fallback — the reference's policy | planned |
| T-G2 | Optional 16-bit BC1 decode (the reference's `NR_BC1_16` idea) | optional, later |
| T-G3 | ETC2: no decoder, no upload path, no query. Fallback does **not** exist | investigated |
| T-D1 | Measure whether shaders need slots 16–31 | needs a phone |
| T-D2 | Joint slot compaction | blocked on T-D1 |
| T-F1 | Framebuffer/image-dimension validation (targets are unchecked today) | planned |
| T-S1 | Set-piece signal: none exists (`runtime/game_phase.h:20`) | blocked on owner |
| T-W1 | Free Kick Wheel | blocked on T-S1 and the fifth-direction answer |
| T-W2 | Corner Wheel | same |
| T-L1 | `mentality_atk` sub `ATTACKING` → `ATTACK` | planned |
| T-L2 | The "CROSS" name in Edit Controls | decided: pass button, PS glyphs |
| T-ST1 | Fresh-install startup and white-screen recovery | planned; first app task |

### Fresh-install startup (T-ST1), and the causes found in the source

Requirement added in round 3: a genuinely fresh installation must open the installation
screen, with no blank or white screen, no second launch, no existing preference and no
game data. Planning only; nothing was changed.

The redirect already exists (`MainActivity.kt:104-115`: cold start, `!seenWelcome`,
`gameDirectory` empty → `InstallActivity` with `EXTRA_REQUIRED`, before the launcher is
inflated and before the engine load). What does not hold yet:

1. **The engine is initialised on the main thread in the launcher path**
   (`MainActivity.kt:301` → `NativeBridge.ensureInitialized`, a 139 MB library plus the
   runtime). Nothing draws until it returns. A fresh install skips this, but a second
   launch and every existing user still pay it.
2. **`seenWelcome` is written by the launcher before the setup screen draws**
   (`MainActivity.kt:107`, `Prefs.kt:1066`). One crash there and setup is skipped for
   ever.
3. **The setup screen is gated on the engine.** `refresh()` returns at `!nativeReady`
   before the automatic `InstallActivity` start, so a phone whose engine will not load
   never reaches the installation menu.
4. **The launcher finishes immediately after `startActivity`**, leaving the transition
   with no content.
5. **Blocking scans run in `onResume`** (`GameSources.find`, `GameFolder.autoDetect`,
   folder size sums) and delay the first frame.
6. **A permission denial is silent:** no permission is requested at start-up, and
   `resumePendingFolder` returns without a message.

**Decisions taken in round 4 (owner, 2026-12-11):**

1. **Back and Exit.** Android Back may leave the installation screen. The screen gets a
   clearly visible Exit button: same action as Back, in the header band beside the Back
   arrow (`view_back_bar.xml` gains one `exit` view, `visibility="gone"`, shown only by the
   installation screen), header style, label from the existing translated `@string/quit`,
   48 dp target, TalkBack name, focus after Back. A confirmation guards an install in
   progress, a copy, or a chosen source not yet installed; `Stay` is the default and
   `Exit` really closes the app. The chosen source is written to a new `installSource`
   preference and cleared only by a successful install, so an Exit, a language change or
   a process kill loses nothing.
2. **Permission.** The existing `all_files` button (`activity_install.xml:254-261`,
   `@string/allow_all_files`) is reused with no change to its label, place, style or
   behaviour. The audit found no defect in it: `requestAllFiles` (`InstallActivity.kt:286`)
   already opens the all-files settings screen, and `onResume` → `updateAllFiles`
   (`:308`) already refreshes it. First launch opens no permission prompt. The additions
   are one explanation line after a denial, the button left for a retry, and the chosen
   source kept. No second permission button is added.
3. **Engine failure.** The installation screen shows `Try again` (one guarded restart of
   `prepareRuntime`) and `View log` (the existing `LogUi`). Only Install is disabled;
   language, both pickers, the permission button and Exit all work, and the launcher's
   automatic setup start no longer depends on the engine.
4. **Routing.** The destination rule becomes `installed ? LAUNCHER : SETUP_REQUIRED`.
   `seenWelcome` no longer routes anything, so exiting before a valid game always returns
   to the installation menu.

The task's approach, tests, the nine acceptance criteria, the Exit-button criteria and the
evidence list are in docs/PLAN_2026-12-11_BASELINE_GRAPHICS_WHEELS.md, section T-ST1. It
adds a pure `Startup.kt` destination rule with JVM tests, moves the engine load and the
folder scans off the main thread, gives every outcome a visible state, and keeps the
existing-user path unchanged. It needs no engine and no checkpoint change, and must land
before the first APK is packaged.

No automated test can prove the first-launch navigation: this project has no
`androidTest` set, and no device or emulator exists here. Criteria 1-9 of T-ST1 are
**Pending user testing — not verified on real hardware**.

### Exact places

- Attacking label: `ControlLayout.kt:1507-1508`, `BuiltinLayout.kt:88`; drawn from
  `element.sub` in `TouchOverlayView.drawMentality` (`:3300-3306`).
- "CROSS": `ControlLayout.labelFor` returns it for id `a` under PlayStation glyphs
  (`:1687`); id `b` carries it as its caption (`:1343`, `strings.xml:994`).
- Skill Wheel sectors: `TrickWheel.SECTORS = 4` (`PadGestures.kt:510`).
- Macro reuse: `SkillMacro.kt`, `MacroSequencer.kt`, `SwipeSequence.steps`
  (`PadGestures.kt:189`).

### Owner decisions (2026-12-11, round 2)

1. A fifth sector (5 × 72°) in the two new wheels only; the Skill Wheel keeps four.
2. The set-piece wheels are shown by a manual in-match toggle; no engine signal is
   invented for a free kick or a corner.
3. The "CROSS" name is the pass button (id `a`) in Edit Controls under PlayStation
   glyphs; it becomes "X". The B button's caption is not changed.
4. The attacking caption becomes "ATTACK", so the pad reads "↑ ATTACK".
5. BC handling follows the PES 2018 reference. Its inspection is below.
6. The engine rebuild is the final phase; app-only work ships first on the checkpoint
   engine.

### The competitor APK, inspected as a texture reference

`PES-2018-PORT-ANDROID-VM-GAMEDROID-1.0-06.12.1803.apk`, 134,399,798 B, SHA-256
`2825a342abc49ec3cdc280269c559b5ba9f0a38a44894175d441f8716556a088`. Read only; nothing
from it enters this project.

| Evidence | Reading |
|---|---|
| `runtime/thirdparty/SDL/src/gpu/vulkan/SDL_gpu_vulkan.c` in its strings | Its renderer is SDL3 GPU, not a hand-written Vulkan renderer like ours. Its code cannot be ported; only its policy can be followed. |
| `… BC na CPU %d, controles inteiros %d …` | It has a CPU BC decode, and reports whether the run took it. |
| `PES_NO_BC`, `NR_NO_BC`, `NR_LOG_BC` | BC can be disabled, and its use logged. |
| `BC %d ASTC %d (HDR %d) ETC2 %d` | It queries the three feature bits. |
| `astc` occurs 8 times in the 120 MB library: a feature line, an extension name and log text; no encoder, no transcode tables, no ASTC format use | **It does not convert BC to ASTC.** |
| `NR_BC1_16`, `NR_NO_565`, `NR_565_HIGH_X` | 16-bit texture options exist; BC1 may decode to 16 bits when memory matters. |

Static inspection cannot show which branch its Adreno run took; Adreno reports BC, so
native sampling is the likely default, and the owner's Snapdragon test decides it. Our
plan therefore keeps ASTC Mali-only and makes native BC the Adreno default, with
`PES17_ADRENO_BC=all` restoring today's software decode.

### Not claimed

No device or emulator exists here. Nothing in this round says that any phone runs,
renders, holds a frame rate, loads a driver, or accepts a touch. Every hardware
dependent acceptance criterion stays **Pending user testing — not verified on real
hardware**.

## Real-device testing — user verification required

To run once the first APK of this round exists. Use the APK named in the final report
with its SHA-256.

1. **Record the device:** model, SoC, GPU, Vulkan driver version, Android version, RAM.
2. **Install:** uninstall any older build if the signature differs; the APK is debug
   signed. Copy `default.xex` and the game data the same way as before.
2a. **First launch, T-ST1:** after a clean install with no permissions and no game
   files, tap the icon once. The installation screen must appear, with no Android
   permission prompt on entry, no white or blank frame, and a visible Exit button.
   Tap the existing `Allow access to all files` button and confirm it opens Android's
   all-files screen for the app. Deny it: an explanation must appear and the button must
   stay. Allow it: the button must go, and the chosen folder must become the source with
   no relaunch. Then tap Exit with a source chosen: `Stay` must be the default and `Exit`
   must close the app. Reopen: the installation menu must come back with the source still
   chosen. Keep `boot-trail-launcher.txt`, `last-crash-launcher.txt` and `logcat`.
2b. **Engine failure, T-ST1:** with the installation screen up, confirm that `Try again`
   starts the engine once and `View log` opens the log, and that language, pickers, the
   permission button and Exit still work while only Install is disabled.
3. **Graphics:** start a match at 1.0x, then 0.5x, 1.5x and 3.0x. Look for a black
   pitch, missing textures, pink or black crowd. Save `game.log` (it has the
   `vulkan:` line, the `texture slots` line and the report block).
4. **BC route:** on a Mali phone, and on a Snapdragon phone, check that the `vulkan: mali compatibility …` line and `mali_compat_status.txt` agree with the Graphics page.
5. **Descriptor slots:** if `game.log` shows `shader needs N texture slots …`, send the
   line and the `texture slots` line. This decides T-D1 and T-D2.
6. **Labels:** open the pad, check the attacking button reads "ATTACK" and that an
   existing saved layout still loads with the same assignments.
7. **Set pieces:** when T-W1/T-W2 exist, take a free kick and a corner, use all five
   directions, and check that no button stays down after the overlay is dismissed.
8. **Report:** log, screenshots of the pad before and after the label change, and the
   direction that did or did not work.

## Vendor driver backends: Mali, PowerVR and Xclipse (2026-12-11) — investigation and plan

Planning only. No driver-loading code was added, no native source changed, no engine
rebuilt, no driver binary packaged, nothing committed. The v70 Adreno/Turnip stack is
untouched. The full report and the task list are in
`docs/PLAN_2026-12-11_BASELINE_GRAPHICS_WHEELS.md` §8 and §9.

### What was inspected

* `runtime/android/driver.cpp` — the one place a backend is chosen: adrenotools, then a
  plain ICD `dlopen`, then the system loader, with `FallBackToSystem` after any failure.
  Turnip arrives as an `.adpkg.zip` (`meta.json` + library) and is loaded by
  `adrenotools_open_libvulkan` with the custom-driver and file-redirect flags.
* `DriverVendor.kt` — four families are recognized (`0x5143`, `0x13B5`, `0x1010`, and
  `0x1002` only with an "Xclipse" name). The Drivers page has Adreno and Mali sections.
* `DriverPackage.kt`, `DriverInspection.kt`, `DriverVerdict.kt` — vendor-neutral checks:
  ARM64 shared object, not glibc, `DT_NEEDED` against a platform list, 16 KB `p_align`,
  one Vulkan entry point, declared GPU ids/families/Vulkan level/extensions.
* `BundledDriver.kt` — optional `assets/drivers/mali/*.zip`, seeded but never selected.
* The v70 APK: seven `lib/arm64-v8a` libraries (engine, C++ runtime, archive JNI, and the
  four hook libraries) and **no** `assets/drivers/` entry.

### Findings, in one line each

| Family | Finding |
|---|---|
| Adreno | Works as designed. Keep it; it is the regression baseline for any refactor. |
| Mali | Real packages exist (PanVK built on `mali_kbase`: `zenithblue-oss/panvk-kbase-android` v26.3.1, `JimVulkan/mali-panvk` r10; plus `malisx2`). They load through **the same** adrenotools mechanism, so a Mali backend is policy and preflight, not a new loader. Only Mali-G610 is Khronos-conformant. Vendor `libGLES_mali.so` blobs cannot be side-loaded without root. |
| PowerVR | No public, portable alternative package. Mesa `pvr` needs `drm/imagination`; Android phones use `pvrsrvkm`. The only non-root route found is a libhybris chroot driving the stock HAL — not an app-side driver. No backend can be built from verified parts. |
| Xclipse | RADV ports exist (`JimVulkan/radv-xclipse` v1.9.0 for 920/940/950, Android 14+). Samsung ships a proprietary `vulkan.samsung.so` HAL (Vulkan 1.3.279; ids `0x73A0`, `0x02600200`, `0x03600200`) and does not support third-party ICDs. The failure mode of a bad RADV load can be a phone reboot. |

### The design that follows

One `Graphics Drivers` page and one selection format, with a backend per family:
`AdrenoBackend` (today's code, unchanged), `MaliBackend` (same loader + GPU-id allowlist,
Vulkan-level floor, `libui`/gralloc dependency check, `…vulkan….so` name rule, Midgard and
`/dev/mali0` handling), `XclipseBackend` (RADV package, id allowlist, warning, reset), and
no PowerVR backend — recognition plus a named refusal. Generic `dlopen` stays the third
fallback for a self-contained ICD and is never presented as vendor support.

Task list: T-DRV0 (interface), T-M1/T-M2 (Mali), T-PV1 (PowerVR non-support), T-X1
(Xclipse), T-DRV3 (safety rails), T-DRV4 (packaging), T-DRV5 (device matrix). The engine
rebuild stays the final phase.

### Not verified

No package was downloaded or inspected. No device or emulator exists here: whether any
Mali or Xclipse package loads, enumerates or presents on a real phone is **Pending user
testing — not verified on real hardware**.

## The competitor's driver stack, inspected (2026-12-11) — read-only

Owner's link, downloaded and hashed:
`PES-2018-PORT-ANDROID-VM-GAMEDROID-1.0-06.12.1803.apk`, 134,399,798 B,
SHA-256 `2825a342abc49ec3cdc280269c559b5ba9f0a38a44894175d441f8716556a088` — the same
file as `downloads/competitor.apk` from the earlier texture study. No code or binary from
it is used. Full text: plan §10.

### What it does

* **Seven libraries**, no `libadrenotools.so`: `libmain100.so` (118,544,552 B),
  `libmain105.so` (120,577,816 B), `libhook_impl.so` (277,648 B, statically linked
  adrenotools with `linkernsbypass_*`), `libmain_hook.so`, `libfile_redirect_hook.so`,
  `libgsl_alloc_hook.so`, `libarchive-jni.so`. No driver package in `assets/`.
* **GPU family from `GL_RENDERER`** via `EGL14`, cached in prefs; families `adreno`,
  `mali`/`immortalis`, `xclipse`, `powervr`, else `outra`. No Vulkan ids anywhere.
* **Import** a zip or `.so` into `files/gpu_drivers/<name>/`; `meta.json` gives
  `libraryName`; validation is ELF64/AArch64/`ET_DYN`, not glibc, has `libc.so`, has one
  Vulkan entry point, ≤512 MB. **No `DT_NEEDED`, 16 KB, `minApi` or GPU-id check.**
* **Activation** writes `PES_GPU_DRIVER=<folder>/<libraryName>` into `config.txt`; the
  engine reads it and calls `adrenotools_open_libvulkan` with the app native library dir
  as hooks. After `vkCreateInstance` it checks the GPU; on failure it logs
  "Driver customizado falhou … usando o driver do sistema" and opens the system loader.
* **Recovery:** `gpu_driver_testing` written before launch, `gpu_driver_failed` written by
  native, both cleared next start, then a dialog offers "Back to system driver".
* **Curated sources:** `K11MCH1/AdrenoToolsDrivers` (Adreno),
  `faux123/panvk-faux123-driver-rg556` + `JimVulkan/mali-panvk` (Mali),
  `JimVulkan/radv-xclipse` (Xclipse), `JimVulkan/img-pvr` (PowerVR), plus a free-text
  GitHub repo. Releases are filtered to `.zip`, without `glibc`/`armv7`/`armeabi`.

### What this changes for us

* Their loader is our loader. There is **no separate Mali, PowerVR or Xclipse code
  path** — only different default repositories and a family label. Recognition plus a
  repository is not vendor support.
* Our validation is stricter (vendor/device ids, `DT_NEEDED`, 16 KB alignment, `minApi`,
  declared families and extensions). Keep it.
* **Adopt** the post-crash revert prompt and a displayed (not installed) source list.
* **PowerVR correction:** `JimVulkan/img-pvr` v1.0.0 does publish an arm64/armv7 zip with
  `libvulkan_powervr.so` on DDK 1.11, tested on a GE8320 only. Our earlier statement that
  no public package exists is wrong; the plan is corrected in §8.3 and §10.4. It stays
  recognition-only until a device test passes.

### Not established

No device result exists in the APK for any family. Whether its Mali or Xclipse paths
render, and whether its PowerVR path loads at all, is unknown; no test evidence was
supplied.

## v73 — Kick Off diagnostics and the 2026-12-12 UI request (2026-12-12)

Source is v71 (`61467f3e`) plus the changes below. The native tree did not change, so the
v71 engine (`df1797e2…`) is packaged unchanged from the v71 APK's own libraries.

**Diagnostics (the deliverable for the Adreno 830 failure).** `Diagnostics.kt` records, per
process, a sequence-numbered line with the elapsed time: activity create/start/resume/
pause/stop/destroy, the KICK OFF press, `nativeInit`/`nativeStart` and their answers,
surface created/changed/destroyed, game phase, match state, runtime status lines and
failures. Events go through a bounded queue to one background writer, 1 MiB per session,
six sessions kept. `EXPORT DIAGNOSTICS` (main menu) writes one text report to
`Android/data/com.pes2017.recomp/files/diagnostics/` and a cache copy for the share sheet.
The report holds the build, the device, the display modes, Vulkan level, the probed GPU, the
selected driver, the renderer line, the SHA-256 of the installed `libpes17.so`, every recent
session, the tail of `game.log` and `launcher.log`, the crash trail and the app's own
logcat. It is the native log that carries the Vulkan/fence/render-target detail; the app
adds the Kick Off transition around it. No new rendering code and no new native hook was
added, because the request forbids speculative rendering changes and the engine must stay
V71.

**UI changes.** Portrait main menu; HUD/IMAGE/CONTROLS/GPU rows gone; GPU profiles no
longer route a run; driver page buttons share one colour with the catalogue below; sprint
glow list on the left stick page; crowd and temperature as radio groups; JCK removed and
SET PIECE resized/placed beside START; 120 FPS only on a 120 Hz panel, reported as frame
generation; marquee corrected to TYPHON LHOUCINE.

**Checks.** `:app:testDebugUnitTest` passes (874 tests). Native host binaries: 33 of 34 run
and pass; `skill-mirror-test` cannot run here (its binary embeds another workspace's path).
APK `release/pes17-tfix22-v73-diag.apk`, 59,161,607 B, SHA-256 `7718d71f…`, versionCode 73,
`V0.3.2-diag`, GoFile https://gofile.io/d/DylaZFIA.

**Device verification still required.** Install v73, press KICK OFF once, wait for the
return to the menu, press EXPORT DIAGNOSTICS and send the file. The cause of the Adreno 830
failure is not known yet; the report is what will show it.

## v74-diag2 (evidence only)

The first report (v73) shows four runs that each started the engine and were paused 1.2–2.3 s
later with no frame presented, no Vulkan error and no crash; the engine's `android: paused`
line comes only from the activity's own `onPause`. The report could not say who took the
window, because logcat was filtered to the exporting process and the pause line had no
`isFinishing`/`onUserLeaveHint` detail. v74 changes nothing about rendering: it adds a logcat
snapshot of the `:game` process (main, crash and events buffers), lifecycle detail, a
one-second `alive` heartbeat, and a launcher line that says whether the run's process is still
alive after the return. APK `release/pes17-tfix22-v74-diag2.apk`, SHA-256 `ec5c70c1…`,
versionCode 74, `V0.3.2-diag2`, GoFile https://gofile.io/d/nM8oNpNL. 874 unit tests pass.

**Device step:** install v74, press KICK OFF once, wait for the return to the menu, press
EXPORT DIAGNOSTICS, send the file.
