# Game-state signals, native to Android

What the engine can tell the app about the game's state, what it deliberately
does not, and why.

## The source: the title's own flow names

The title enters its screens by procedure, and its own switch (`sub_82F00CE8`,
`runtime/pes_hooks.cpp`) is handed the name of each flow as it runs:

| Name | What it is |
|---|---|
| `Match/MatchSetup` | The match flow before the ball is in play: teams out, match loading. |
| `Match/MatchIdle` | The match, in play. |
| `Match/MatchPostPause` | The match after the kick-off pause: still in play. |
| `TopMenu/TopMenu`, `Intro/ProcInstall`, … | Menus, and the flows around them. |

`runtime/match_state.h` turns those names into a small state machine:

| State | Meaning |
|---|---|
| `Unknown` | The switch has not named a flow yet (a fresh run). |
| `Menus` | A menu is up, including the walk back from a match. |
| `Loading` | `Match/MatchSetup`. |
| `InPlay` | Any other `Match/…` flow. |

Every change raises one event: `EnteredMenus`, `LeftMatch` (a menu reached from
`Loading` or `InPlay`), `EnteredLoading`, `EnteredInPlay`, `Paused`, `Resumed`.
State, the state before it, and the pause flag live in one atomic word, because
the flow arrives on the guest thread and the pause comes from the app's.

Between matches the machine needs no reset -- a new match names `MatchSetup`
again, and the flow never repeats without a change. A new *run* resets it
(`nativeStart`), so nothing stale survives a restart.

## What the app gets

* `NativeListener.onMatchState(state, event)` -- pushed once per change.
* `NativeBridge.nativeMatchState()` and `nativeMatchPaused()` -- the state
  itself, for a listener that missed a push or an activity rebuilt under a
  running game. Both are polled beside the phase in `GameActivity.phasePoll`.
* Kotlin mirrors: `MatchState`, `MatchEvent` (`ControlLayout.kt`).

The older, coarser signal is unchanged: `onGamePhase` / `nativeGamePhase` still
answer menus or a match, and the pad's visibility still follows it. Nothing on
the pad reads `MatchState` yet; it is a signal, not a layout rule.

## Lifecycle

A pause is an event, not a state: `Paused` and `Resumed` leave the match state
where it was, so an interruption does not read as leaving the match and a
resume puts the app back into the match it paused. The app's own pause
(`nativeSetPaused`) is the one source, so the signal cannot disagree with the
engine being stopped.

## What is not signalled, and why

The flow name does not carry these, and the build has no other source for them:

* **Possession** -- the player's, the opponent's, a change of it, or a loose
  ball. That is match state inside the title, not the flow it is running.
* **Half-time, the final whistle, the post-match screens, the next match's
  load.** All of them stay inside the `Match/…` flow.

`runtime/title.h` still holds placeholders for the title's client-state chain
(`T_DATA_ClientStates = 0`), which is where those live. Until that address is
derived from the title itself, guessing them -- from the flow name, from the
clock, or from what the player touched -- would put a wrong answer where the
app currently gets a correct silence. The enumeration has room to grow: adding
a state and an event is a change to one header and one enum on each side.

## The player's position and facing: not signalled, and why

The runtime already knows the *shape* of this answer, because the title's own
`viewpos` command walks the chain to it. What it does not have is the chain.

### The structures and functions that hold it

| What | Where | Notes |
|---|---|---|
| The pose | `player::Where` (`runtime/player.h`) | `float x, y, z, yaw, pitch` |
| The read | `player::Locate(Where&)` (`runtime/player.cpp`) | Three guest floats at the origin, two at the angles, behind a validity word |
| The chain | `runtime/title.h`: `T_DATA_ClientStates`, `T_CLIENT_VALID`, `T_CLIENT_ORIGIN`, `T_CLIENT_ANGLES` | Exactly the arithmetic `sub_821237C0` (the multiplayer's `viewpos`) does |
| The only other user | `player::NowRunning()` | The same validity word, as the phase fallback |

`Locate` reads, in order: the client-state pointer, the validity word at
`+T_CLIENT_VALID` (the field `viewpos` checks before printing), the origin as
three `float`s at `+T_CLIENT_ORIGIN`, and the angle block as `pitch` at
`+T_CLIENT_ANGLES` and `yaw` at `+T_CLIENT_ANGLES + 4`.

### Why nothing is emitted today

All five constants in `runtime/title.h` are **0**: "not derived for this title".
`Locate` therefore returns `false` on its first line, and every diagnostic built
on it (`PES17_WALK_TO`, `PES17_RECORD_PATH`, `PES17_RECORD_FLIGHT`,
`PES17_FLY_PATH`, the `left`/`fire` replay) is inert in this build rather than
walking a player. The shipped engine is a release build
(`PES17_DIAGNOSTICS=0`), so even the reader is compiled out of `libpes17.so`:
neither `player: at %.1f` nor `PES17_WALK_TO` is among its strings.

That is also why the app has no pose call beside `nativeGamePhase` /
`nativeMatchState`: there is no native symbol to call, and adding one means
relinking the engine from the generated guest tree — not possible in a worktree
with no `pes/default.xex` (`CMakeLists.txt` stops with `pes/default.xex is
missing -- build.sh extracts it from the ISO`) and no `ppc/` output.

### The conventions, for whoever derives the chain

These are the ones the existing arithmetic assumes; they are not guessed from
the renderer.

* **Units**: the title's own world units, the same ones `setviewpos` and the
  route files use. No conversion to metres is established (the walk treats 96
  units as "close" and 110 as a route point's spacing).
* **Axes**: X and Y are the ground plane -- the walk compares `dx, dy` only and
  treats 1500 units in either as a spawn -- and Z is height: `setviewpos`'s
  third value is where it lifts to, and the replay subtracts one unit because
  the title's teleport adds one.
* **Yaw**: degrees, counter-clockwise from +X, i.e. what `atan2` answers in
  (`player.cpp`, the turn helper). The right stick pushed positive looks right,
  which counts yaw *down*, so the walk's stick takes the opposite sign.
* **Pitch**: degrees, positive is looking **down**; stick up looks up, so it
  takes the opposite sign too.
* **Facing is not the camera.** The angle block belongs to the local client
  (the player's own body/aim heading, the one `viewpos` prints and `setviewpos`
  sets). The match camera is a separate object the right stick moves, and the
  runtime writes only that intent (`look_scale.h`, the look region); nothing
  reads a camera back. So a pose signal must never be filled from camera data,
  and while the player strafes the heading is not the direction of travel
  either — it is where the body points.

### What a signal would look like

`NativeListener.onPlayerPose(x, y, z, heading, pitch)` pushed on change, plus
`NativeBridge.nativePlayerPose()` for a listener that missed one or an activity
rebuilt mid-match — the same pairing as `onMatchState` / `nativeMatchState`, and
the same Kotlin mirrors. Cheap enough for the input poll
(`android::input::Poll`, every guest frame): the read is one pointer load, one
validity word and five floats out of guest memory, and the push is two stores
and an atomic. A 10-20 Hz sample with a small change epsilon (the values are
`float`s moving hundreds of units a second) would cost less than the phase
sampler already does at 2 Hz, and would not touch the pad, the sticks or any
existing signal.

### The closest live data this build does have

* `phase` / `match_state` (`runtime/game_phase.h`, `runtime/match_state.h`):
  menus or a match, loading or in play, and the events between them. No places.
* The input poll's own axes: what the player is being *told* to do, not where
  they are.
* The GPU's per-draw vertex float constants (`runtime/gpu/registers.h`,
  `kConstantBaseAlu`): the world and view-projection matrices the title uploads
  for each draw. The camera's pose could be read out of them, and a character's
  world translation too, but a draw is not "the controlled player" (22 of them
  share a mesh) and this is scene space, not the title's player heading. It was
  deliberately not used.

## The ball carrier: the classification exists, the source does not

The app now has a complete, tested classification layer for the ball carrier
(`PlayerPitchSignals.kt`), but **the packaged v0.2.4 engine cannot feed it**.
The layer takes a `Snapshot` with the player id, team, possession, position,
yaw, movement/velocity, ball position, attacking direction and nearest
opponent, and answers every signal the request names: the eight pitch
directions, facing vs movement, toward/away from the goal and the nearest
opponent, moving toward the goal while facing it or elsewhere, ball distance,
speed, and possession changes (`Tracker`). When a source exists, no caller
changes; when it does not, the source is `Unavailable`, which answers null and
says why. Nothing reads the joystick, an animation name or a camera matrix and
calls it possession.

What a source would have to add, in the engine:

1. Derive the title's client-state chain (`runtime/title.h`'s five addresses,
   all 0), or an equivalent holder for the local player.
2. Derive the match's ball carrier and team side. Possession is not in the
   flow name (`runtime/match_state.h` says so) and no other reader exists.
3. Add a JNI reader beside `nativeMatchState` that fills the same fields for
   the carrier and the ball, then link it into `libpes17.so`.

That is an engine rebuild. The released v0.2.4 `libpes17.so` has no such
symbol (its JNI exports are listed by `strings`), and this worktree has no
`ppc/` generated guest tree and no `pes/default.xex`, so the runtime cannot be
relinked here. The Kotlin side is ready; the native reader is the missing half.

## The facing the skill wheel plays against

The skill macros are written in the sheet's "facing right" column, so the wheel
has to know which way the controlled player is facing before it compiles one
(`PlayerOrientation.kt`). That heading is the same client-state angle block
`player::Locate` reads, and the JNI surface already carries it:
`nativePitchSignals()[7]` is the body yaw in degrees counter-clockwise from +x,
marked in the field bits as `ball::Field::PlayerFacing`
(`runtime/android/jni.cpp`, `runtime/ball_state.h`).

What the app can and cannot do with it today:

* `ball::Read` fills `PlayerFacing` only inside
  `#if T_DATA_ClientStates != 0 && T_CLIENT_VALID != 0 && …`
  (`runtime/player.cpp`), and all five constants in `runtime/title.h` are still
  0, so `available` is 0 and there is no facing in the answer -- whatever the
  container's tag, and the packaged engine answers this way today.
* So the app compiles against `PlayerOrientation.assumed(side)`: the canonical
  column with the team side the player picked in the pause menu, and one log
  line per run saying the heading was missing. A fallback for an absent signal,
  not a substitute for one.
* The decision is one pure function, `PlayerPitchSignals.orientation(reading,
  attackingLeft)`: it reads `[7]` only when `Reading.hasFacing` is set -- a live
  sample, the `PlayerFacing` bit, and a value behind it -- and the assumed
  column otherwise. `TouchOverlayView.currentOrientation()` calls it once per
  press and hands the answer to `SkillPlayback.start`, which latches it.
* When the five addresses exist and the engine is relinked, the same press reads
  `[7]`, quantises it to 45 degrees and transforms both sticks before a single
  frame is sent; the heading is latched for the whole macro. No app change and
  no new interface are needed. `SkillOrientationTest` pins the quantisation,
  the transform, the exception rows and the latch on the host, and now also the
  live path: the engine's twelve floats for all eight facings (and all eight
  directions each), every catalogue skill compiled from a live heading against
  its sheet column, and the fallback for a missing, stale or bit-less sample.

Deriving the chain is the blocked half: it is a reverse-engineering pass over
`pes/default.xex` (the title's own `viewpos`, `sub_821237C0`, walks exactly this
chain), and the runtime then has to be rebuilt -- the released library has no
such reader, and this worktree has neither the image nor the `ppc/` tree.

### Capturing it instead: PES17_DUMP_GUEST

Since the campaign image compiles its console and debug strings out, the chain
can be found by subtraction instead of by symbol. `runtime/guest_dump.cpp`
writes guest memory to disk on a timer, behind `PES17_DUMP_GUEST=<path>`
(diagnostic builds only; the switches are in `switches.md`).

A snapshot is the image (`0x82000000` to `0x84100000`) followed by the memory its
aligned words point into, `PES17_DUMP_GUEST_CHASE` bytes per pointer, zeroed
chunks dropped: `<path>.NN` is the image, `<path>.NN.chase` the chunks,
`<path>.NN.ptrs` one `<guest address> <n>` line per chunk (chunk n at `n*CHASE`),
and `<path>.index` the timestamp and sizes of each snapshot.

What to do with them:

1. Start a match, stand the carrier still facing one way, take a snapshot; turn
   the body 90 and 180 degrees without moving, take two more.
2. In the image or in a chased chunk, a float whose value steps by ~180 (or ~90)
   between snapshots while the words around it hold still is the heading; the
   three floats before it at a fixed distance are the origin. A `ptrs` line whose
   chunk contains them is the pointer the title uses, and the image word that
   held it is the global. `tools/guest_dump_scan.py dump.00 dump.01 dump.02` does
   this comparison and prints each candidate with the pointer that leads to it.
3. That gives `T_DATA_ClientStates` (the global), `T_CLIENT_ORIGIN` and
   `T_CLIENT_ANGLES`; the word `viewpos` checks -- nonzero once a player exists,
   zero in the menus -- is `T_CLIENT_VALID`, and it sits just before the fields
   the same chunk shows.
4. Confirm on a fourth snapshot taken mid-turn, and by `player::Locate` logging
   the same numbers as the dump.

### Read-only, and the one unverified mapping

Nothing in the runtime writes this chain: `player::Locate` and `ball::Read`
(`runtime/player.cpp`) only load the pointer and the fields beside it, and
`nativePitchSignals` only copies what it read into a new array. The reader also
rejects a client word that is zero, an angle that is not finite, or a position
that is implausible, so a derived chain can only ever report what is there.

One step is an assumption rather than a measurement: `PlayerOrientation.fromYaw`
(`android/app/src/main/java/com/pes2017/recomp/PlayerOrientation.kt`) reads the
title's `+x` as screen right and `+y` as screen up. A camera on the other
touchline would mirror the vertical, and that one line is where it would be
corrected -- the eight sectors themselves are unaffected.

## Checks

`tests/match_state_test.cpp` (ctest `match-state`) pins the classification, the
event for each transition, that a repeated flow name is not a change, that an
empty name leaves the state alone, that a pause keeps the match it paused, and
that a reset leaves nothing behind. The JVM suite covers the app side's
compilation only; the push itself needs a phone.
