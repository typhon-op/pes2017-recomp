# Skill macros: the two buttons, the catalogue and the playback

This is the app-side skill system added in 0.3.6. It replaces the one-tap
`nativeSkillPlay` path with timed macros assembled in Kotlin, because the
packaged engine has no entry point that can play a left-stick exit, a button
sequence or a second stick direction: its `runtime/skill_moves.h` table plays a
right-stick half and stops. Nothing in `libpes17.so` changed: the engine inside
this APK is still `0f23d706…`, the 0.3.4/0.3.0 binary.

## What is where

| What | Where |
|---|---|
| The catalogue (50 skills, timings, abilities) | `android/.../SkillCatalog.kt` |
| Milliseconds → guest frames, the lock, playback | `android/.../SkillMacro.kt` (`SkillMacro`, `SkillPlayback`) |
| The two buttons, the macro ticker, the input lock | `android/.../TouchOverlayView.kt` (`playSkill`, `skillTick`, `pushState`, `finishSkill`) |
| Four-sector ring, per-button gesture | `android/.../PadGestures.kt` (`TrickWheel`, `WheelGesture`) |
| Layout, migration | `android/.../ControlLayout.kt` (format version 10) |
| Physical-pad mute | `android/.../GamepadInput.kt` (`push`) |
| Editor bindings | `android/.../ControlEditPanel.kt` (`showSkillWheel`, `pickSkillMove`) |

## Timings and the frame rate

Every step is a held pad state in milliseconds plus the neutral gap after it
(`SkillCatalog.Step`), from the tuning ranges in the request:

| Kind | ms |
|---|---|
| Button tap | 65 |
| RS flick | 80 |
| One leg of an RS combo | 75 |
| RS hold / RS + LS hold | 160 |
| LS exit | 140 |
| Neutral gap | 45 |
| Double-tap / double-click gap | 70 |

`SkillMacro.compile(skill, fps)` turns a step into whole guest frames at the
run's own rate — 30, 35, 40, 45, 50, 55 or 60 from `Prefs.fpsLimit`
(`PES17_FPS_LIMIT`). Frames are counted against the time the macro should have
spent so far, not one step at a time, so a 530 ms combo is 16 frames at 30 fps
(533 ms) and 32 at 60 (533 ms): the same wall-clock length, never a faster move
on a faster run. A step with any milliseconds at all is at least one frame, so a
direction cannot fall between two polls. The macro ends with a neutral tail for
a clean release edge.

## The lock

`SkillPlayback` holds exactly one macro. While it is active:

* `TouchOverlayView.pushState()` returns early, so no thumb sample, pulse or
  trigger grace can join the macro's frame; the ticker is the only writer to
  `nativeTouchState`.
* `GamepadInput.push()` sends its slot a neutral state instead of the pad's, so
  a physical stick or button cannot land inside the RS/LS sequence.
* `SkillPlayback.start` refuses while one is playing: a second skill is dropped,
  never queued or interleaved.

Both skill buttons (`trick`, `trick2`) and the hidden one-tap palette go through
the same player.

On finish, pause, `ACTION_CANCEL`, focus loss, detach, phase change or
`releaseEverything`, the macro stops, every frame it held is let go, and stale
classifiers are reset: the wheel(s), the flick pointer, the left-stick smoothing,
the sprint latch, tap cadence and pass double-tap, pending swipes and pulses.

## The two buttons

* Four sectors each: 0 right, 1 up, 2 left, 3 down (90° wedges).
* Every sector stores an index into `SkillCatalog`, so the complete catalogue —
  every skill and every combo — is available on both buttons, and the same macro
  may sit on any sector of either.
* Each button has its own gesture (`WheelGesture`), its own position, size,
  opacity and visibility (`ControlElement`), and the editor's wheel page edits
  whichever button is selected.

`controls.json` is version 10. A version-9 file had one eight-sector wheel
storing indices into the runtime's table; the migration gives each new cardinal
the old sector on its axis (0, 2, 4, 6), lends an empty cardinal the nearest
unused diagonal, and maps each old move onto its catalogue entry. A stored
binding is never duplicated onto two sectors.

## Visibility

The Skill button disappeared because `ControlElement.shownIn` consulted the
engine's phase and match state, and the element shipped `shownWhen = MATCH`; any
in-match menu the engine named (`MatchState.MENUS`: pause sheet, substitutions,
walk-out) hid it. `shownIn` ignores the phase and match state for
`ControlKind.TRICK` only, and both skill buttons ship `ALWAYS`. The player's own
visibility switch still applies. `ControlLayoutPhaseTest` pins the rule.

## Abilities and state

Each catalogue entry carries the ability the sheet names (`Flip Flap`, `Sombrero`,
`Marseille Turn`, `Scotch Move`) and the editor shows it. The app cannot read the
squad's abilities from the title, so no macro is gated on them: the title plays
the animation only if that player has the ability, and a macro on a player
without it does nothing. Macros only start when the engine reports
`GamePhase.MATCH` and the app is not paused.

## What was and was not verified

Verified here:

* 440 JVM unit tests, 0 failures, including the new `SkillMacroTest` and a
  rewritten `SkillWheelTest`: every skill compiles at 30/35/40/45/50/55/60 fps,
  the sequences and their order, the timing conversion, the two buttons, the
  migration, the lock and the release.
* The build, and the APK's packaged engine (`0f23d706…`).
* The sources of the touch/gamepad lock paths.

Not verified: no Android device or emulator is available here, so no macro has
been played inside PES 2017, no sequence has been tuned against the real title,
and the two buttons have not been seen on a phone. The mappings come from the
supplied sheet; the timings are the requested initial ranges, not Konami's.
