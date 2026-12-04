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

That writer is what a diagnostics build adds; the engine the debug apk ships
is a release one, and the timer is compiled out of it (`PES17_DIAGNOSTICS=0`,
`runtime/guest_dump.cpp`), so the switch cannot start it there. The pause
menu's **Dump guest memory** row, directly under Edit controls, asks for the
runtime's other dump instead -- the one `runtime/gpu/debug_watch.cpp` has in
every engine. It writes `<external>/dump_guest` as `82000000 1E000000`, and the
watcher writes the whole bank, the image and the heap, to
`<external>/guest_dump.bin` -- about 480 MB, at
`/storage/emulated/0/Android/data/com.pes2017.recomp/files/guest_dump.bin` on
the phone. `tools/guest_dump_scan.py --raw first.bin second.bin` then sweeps
two of those the same way, reading the pointer that leads to a candidate back
out of the image's own words, since a whole-bank dump has no `.ptrs` list.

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

## The static pass over the joint-blend cluster

A read-only disassembly pass over `pes/default.pe`'s `.text` (capstone, the
section table in `tools/title.py`) narrowed the chain behind the per-joint
records without touching `runtime/title.h` or `runtime/player.cpp`. Every
address is an offset into the title image and every call is a direct `bl`
unless it says "indirect". Nothing in the runtime writes any of it.

### The per-part attachment offset: `0x828E4650`

`vec3 f(host, vec3 *out, u8 part)`: "where is part N on this body", in the
plane.

| Part | Answer | Evidence |
|---|---|---|
| `<= 0x1B` | `obj = *(host+4)`, then `obj->vtable[0x1C](obj, out, part)` | one indirect call, `0x828E4680` |
| `0x1C` | `(obj+0x60, obj+0x64, obj+0x68)` | `0x828E4690` |
| `0x1D` | `(-(obj+0x1C), (obj+0x28) * 0.5, 0)` | `0x828E46B0` |
| `0x1E` | `( (obj+0x1C), (obj+0x28) * 0.5, 0)` | `0x828E46F0` |
| `> 0x1E` | nothing written; the caller's zeroed buffer stands | `0x828E4718` |

`0x1D`/`0x1E` are a mirrored left/right pair (`0.5` is the float at
`0x82009EB0`), so the default part id `0x1F` means "no attachment". Its 36
callers all call it directly and no `.data`/`.rdata` vtable slot points at it,
so it is a plain helper, not a virtual. The one unresolved point is the target
of `vtable+0x1C`.

### The state dispatch inside the 55-slot updater: `0x828F9F38`

3148 bytes, the largest function in the cluster and not an entity-owned value:
a 55-entry (`0x37`) loop of 8-byte slots whose base is `*(self+0x94)`, with the
working index cached in byte `self+0xB`.

Per slot it reads a state word at `self+0x14` and, identically, a second one at
`self+0x1C`, plus floats `self+0x18`/`self+0x20`, and dispatches four ways for
each:

| State | Handler |
|---|---|
| `< 0xC` | `0x828F6720` -- the only writer found of the record's `+0xB4..+0xBC`, `+0xFC`, `+0x100`, `+0x104`, `+0x108` |
| `== 0x16` | `0x828F6928` |
| always | `0x828F69B8` |
| `0xC .. 0x19` | `0x828F46A8(self, state, angle)`: non-zero keeps the slot's angle, otherwise it is pulled toward 0 by `0.2` (`0x820393AC`) |

So `0xC`, `0x16`, `0x1A` are pose states, not part or entity ids, and the
`> 0xC` arm cannot reach `0x828F6720` at all: its only branch sits behind two
compares of the same `cr6`, so it is dead.

### The angles are degrees, in 22.5-degree sectors

`0x828F46A8` (668 bytes, jump table `0x828F4708`, parts `0xD..0x19`) is the
reach/angle predicate over that record, and it compares the angle at `+0x108`
against `22.5`, `67.5`, `112.5` and `157.5` (`0x821352D8`, `0x820296F8`,
`0x82026304`, `0x820296E4`) -- 360/16 steps. That is independent of the
producer's `atan2 -> x57.295776 -> wrap +-360` pipeline and agrees with it: the
record's `+0x104`/`+0x108` are degrees.

### The one player-level facing: `player+0xDC4`

`0x828EB178` (492 bytes) computes a body facing and stores it at
`player+0xDC4`:

1. two attachment vec3s for part `player+0xD61`, through `0x828E4650` and
   `0x828E6DB0`;
2. their difference, `atan2` (`0x831D17C0`), `x57.295776` (`0x83DD8438`),
   wrapped to `[0, 360)` (`360.0` at `0x82042C94`), then `0x828E5888` (a
   wrapped angular difference, `180.0` at `0x82019DBC`);
3. latched by bit 0 of byte `player+0xD60`: set, and the function returns
   immediately on the next call.

The pair is `player+0xD61`/`player+0xD62`, default `0x1F` ("none"), set by
`0x828ED580(partA, partB)` and cleared by `0x828ED5F0`. A full-`.text` scan of
the 16-bit displacement shows the only `stfs 0xDC4` is `0x828EB178` and the
only `lfs 0xDC4` is `0x828EB368`, which compares the angle against degree
thresholds to pick the body animation state. Callers stay in one family
(`0x828EFC28`/`0x828EFAA8` -> `0x828ED580`/`0x828ED5F0`, `0x828EE760` ->
`0x828EB368` -> `0x828EB178`, `0x828ED7B0` -> `0x828EB178`), so the engine does
compute a real body yaw in degrees, but it is a locomotion-selector input and is
not published to any reader outside that family.

`0x828EFC28` is where the pair is chosen: `(partA, partB, two floats, flags,
object, mode)`. It resets the pair, records the part in the bitset at
`+0xD5C` (count at `+0xD58`), writes the container's `+0xB0`/`+0xB1` bytes and
clears a bit in its `+0xAE` halfword, sets the pitch limit at `+0x240` to the
larger of the two floats, and on one flag calls `0x828EC148`/`0x828E8DF8` with
`22.5` degrees, writes `+0x2D0`/`+0x2D4`/`+0x2D8` and `3` at `+0xCBE`, then
finally calls `0x828ED580`. Two more instances of the same pattern:
`0x828EC450` derives a heading from parts `+0x2B0`/`+0x2B1` into `+0x310`,
beside the attachment world position at `+0x304..+0x30C`; and `0x828F9F38`
derives a heading at `0x828FA7F8..0x828FA8D8` from parts `pose+9` and
`host+0x2B0` and feeds its slots. It reads neither `+0xDC4` nor `+0x104`.

### What this changes, and what it does not

The wheel still has no live body yaw to read: the obvious fields (`+0x104` on
the per-joint record, `+0xDC4` on the player) are write-only as far as the rest
of the image is concerned. So `PlayerOrientation.assumed(side)` remains the
compiled path, and `PlayerOrientation.fromYaw`'s contact-line assumption is
still unverified. Deriving a signal needs either a dump diff
(`PES17_DUMP_GUEST`) or the concrete target of `vtable+0x1C`.

Not verified in this pass: the class of `*(player+0x2A4 + 4)`; whether
`0x828F9F38`'s `self` is the player object (they share `+0xAC`/`+0xB0` reads,
but their callers differ); the meaning of `+0xD61` vs `+0xD62` and the
`+0xD98` latch.

### The next clues (same pass)

`0x828EFC28` is the chooser behind that pair: `(partA, partB, two floats, flags,
object, mode)`. It resets the pair through `0x828ED5F0`, zeroes `+0xD48`, bumps
the count at `+0xD58` and sets bit `partA` in the `+0xD5C` bitset, writes the
container's own ids at `+0x2B0`/`+0x2B1` (clearing a bit in its `+0x2AE` halfword
when they change), sets the pitch limit at `+0x240` to the larger of the two
floats, and only when one flag is set calls `0x828EC148` and `0x828E8DF8`, writes
`+0x2D0`/`+0x2D4`/`+0x2D8` and `3` at `+0xCBE`, and then calls
`0x828ED580(partA, partB)`.

So the attachment container the whole family works on is now readable:

| Offset | What | Evidence |
|---|---|---|
| `+0x0` | vtable (`+0x04` is a reset, called by both setters) | `0x828ED5A8` |
| `+0x4` | the per-part object whose `vtable+0x1C` answers a part's offset | `0x828E4670` |
| `+0xA` | halfword, a used-part bitset | `0x828EFD10`, `0x828EFD38` |
| `+0xC`, `+0xD` | the container's own part pair, i.e. `player+0x2B0`/`+0x2B1` | `0x828EFCFC`, `0x828EFD48` |
| `+0x60..+0x68` | resolved attachment world position (player: `+0x304..+0x30C`) | `0x828EC5C0` |
| `+0x6C` | its heading in degrees (player: `+0x310`) | `0x828EC58C` |

`player+0x2A4` is that container inline, which is why `0x828E4650` is always
handed `player+0x2A4`, and why its `+0xC`/`+0xD` are `player+0x2B0`/
`player+0x2B1`. The player keeps a *second* pair at `+0xD61`/`+0xD62`, the one
`0x828EB178` reads.

The `vtable+0x1C` scan did not resolve the class, and the static route stops
here. Treating every run of consecutive `.text` pointers in `.data`/`.rdata` as
a vtable gives, per run length, 2,873 arrays and 880 distinct `[0x1C]` entries
at 12 or more, 3,159/1,032 at 8 or more, 3,453/1,093 at 6 or more and
3,690/1,209 at 4 or more. Nothing in any of those sets qualifies: none of the
469 that resolve to a `.pdata` function writes a three-float result through its
out argument or reads `+0x1C`/`+0x28` of the object within its first 80
instructions, and all 73 slot-`0x1C` targets under 80 bytes are ordinary small
virtuals that delegate -- `832671E0` scales a call into its own `+0x1C`,
`83B68F90` looks a value up by id `0x1C` and returns 0, `8246C120` wraps
`0x831CE980`. A shape-based pass cannot single that slot out: it would also
miss a function that copies its out argument into a saved register, and the
container may not even be the C++ object this reading assumes.

So static discovery is exhausted for `vtable+0x1C`, and the class of
`*(player+0x2A4 + 4)` stays unknown. If the live engine heading is ever
pursued, the route is the dump diff above (`PES17_DUMP_GUEST`): stand the
carrier still, turn 90 and 180 degrees, and read the field that steps while its
neighbours hold still. No offset in this document is inferred from this scan,
and none should be.

## Checks

`tests/match_state_test.cpp` (ctest `match-state`) pins the classification, the
event for each transition, that a repeated flow name is not a change, that an
empty name leaves the state alone, that a pause keeps the match it paused, and
that a reset leaves nothing behind. The JVM suite covers the app side's
compilation only; the push itself needs a phone.
