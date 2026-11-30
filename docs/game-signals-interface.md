# Gameplay-state signals: the native interface

What the engine tells the Android layer about the match, for the touch macros that
come next (Double Touch first). Versioned, read-only, snapshot-based, and UNKNOWN
wherever this build has no traced source.

Interface version **1**. Declared in [`runtime/game_signals.h`](../runtime/game_signals.h),
produced in [`runtime/game_signals.cpp`](../runtime/game_signals.cpp), read over JNI by
[`NativeBridge.nativeGameSignals`](../android/app/src/main/java/com/pes2017/recomp/NativeBridge.kt)
and mirrored for the app in [`GameSignals.kt`](../android/app/src/main/java/com/pes2017/recomp/GameSignals.kt).

## What is delivered in this build, and what is not

| Group | Field | Source in this build |
| --- | --- | --- |
| Pose | `x, y, z, yaw, pitch` | The title's local-client chain (`runtime/title.h`). Its five constants are still **0**, so the read compiles out and the group is UNKNOWN. |
| Facing | `facing` | Derived from pose + attacking direction. UNKNOWN without both. |
| Movement | `movement` | Derived from pose velocity + attacking direction. `Stationary` needs no direction. |
| Attacking direction | `attack` | **No source.** UNKNOWN. |
| Possession | `possession` | **No source.** UNKNOWN. |
| Player / team ids | `playerId, teamId` | **No source.** UNKNOWN. |
| Freshness | `freshness, tick, ageTicks` | Live: one tick per pad poll. |

A macro must therefore treat UNKNOWN as "do not act". This is the same discipline
the pad already follows: the defending pad is switched by hand because the title
does not report possession (`docs/touch-controls.md`).

Nothing here is guessed. The camera is not the player's heading
(`docs/game-state-signals.md` explains why), the score is not the attacking
direction, and which team the user picked is not possession.

## Units and coordinates

* **World**: the title's own units -- the ones `setviewpos` and the route files use.
  `x` and `y` are the ground plane, `z` is height. No metre conversion is
  established anywhere in this project.
* **Yaw**: degrees, counter-clockwise from +X, the same convention as
  `player::Where` and the walk's turn helper.
* **Pitch**: degrees, positive looking *down*.
* **Tick**: one pad poll. The title polls player 1's pad at least once a guest
  frame (`runtime/kernel/input.cpp`, `XamInputGetState`), which is where the
  sample is taken.
* **Attacking direction is normalised**: forward is always toward the opponent's
  goal. The app never learns whether the user's team plays left-to-right this
  half; `forwardX()` is +1 (attacking +X) or -1 (attacking -X) or 0 (unknown).

## Enums (numeric values are the ABI)

| Enum | Values |
| --- | --- |
| `Side` (possession) | 0 Unknown, 1 UserTeam, 2 Opponent, 3 Loose |
| `AttackDirection` | -1 Left, 0 Unknown, 1 Right |
| `Facing` | 0 Unknown, 1 TowardOpponentGoal, 2 TowardOwnGoal, 3 Sideways |
| `Movement` | 0 Unknown, 1 TowardOpponentGoal, 2 TowardOwnGoal, 3 Lateral, 4 Stationary |
| `Freshness` | 0 Unknown, 1 Valid, 2 Stale |

Validity flags (bitfield, `flags` field): bit 0 pose, bit 1 possession, bit 2
attacking direction, bit 3 player/team, bit 4 "this snapshot was read whole".

## Rules, as implemented

* **Facing** is the *body's* heading. Within 45 degrees of the opponent's goal is
  `TowardOpponentGoal`, within 45 of your own is `TowardOwnGoal`, anything else is
  `Sideways`. Unknown without a pose or without an attacking direction.
* **Movement** is the velocity in the same normalised frame. Under
  `kStationaryUnitsPerTick` (0.05 world units a tick) is `Stationary` -- and it is
  `Stationary` even when the attacking direction is unknown, because that answer
  does not need it. More across than along is `Lateral`.
* **Possession**: a carrier on the user's team is `UserTeam`, another team is
  `Opponent`, no carrier is `Loose`. A carrier with no known user team is
  `Unknown` -- a coin toss is not an answer.
* **Freshness**: a snapshot older than `kStaleAfterTicks` (6 polls, a fifth of a
  second at 30 Hz) is `Stale`, and its validity bits are cleared on the way out,
  so an app that forgets to check still cannot act on it.

## The transport

```kotlin
val out = LongArray(GameSignals.FIELDS)          // 14
val version = NativeBridge.nativeGameSignals(out) // 1, or 0 with no snapshot
val snapshot = GameSignals.read()                 // null on version mismatch
```

`nativeGameSignals(jlongArray out): jint` copies the fields and returns the ABI
version. It never blocks, never allocates and never touches the simulation. It is
safe to call from the touch thread at any rate; `GameSignals.read()` is the Kotlin
wrapper that checks the version and the flags.

Field order, as `jlong` (constants in the header, `signals::Index`):

| # | Field | Unit |
| --- | --- | --- |
| 0 | version | 1 |
| 1 | flags | bitfield above |
| 2 | freshness | enum |
| 3 | tick | pad polls |
| 4 | age | polls since the snapshot |
| 5 | possession | enum |
| 6 | attacking direction | -1/0/1 |
| 7 | facing | enum |
| 8 | movement | enum |
| 9 | player id | 0 = none |
| 10 | team id | 0 = none |
| 11 | yaw | millidegrees |
| 12 | x | milli world units |
| 13 | y | milli world units |

Floats are scaled integers so one long carries each field exactly and the app
needs no second array.

## Threading

The producer is the guest thread, on player 1's pad poll. Readers are app
threads. `signals::Store` is a seqlock over two snapshots: the writer marks the
sequence odd, fills its buffer, marks it even; a reader copies the buffer its
sequence names and re-takes the sequence, retrying a bounded eight times and then
reporting "no answer". No locks, no allocation, no blocking -- and
`tests/game_signals_test.cpp` runs a writer and a reader together and asserts that
no snapshot was ever read torn and that the tick never went backwards.

## How to fill the rest (the seam)

Both remaining groups need the title's match structures, which no constant in this
tree names. `runtime/game_signals.cpp` has one function for them,
`ReadMatchState(Values&)`, and the header documents what it must set. The work is:

1. Derive the local client's chain (`T_DATA_ClientStates`, `T_CLIENT_VALID`,
   `T_CLIENT_ORIGIN`, `T_CLIENT_ANGLES`) from the title's own `viewpos`
   (`sub_821237C0`), the arithmetic `player::Locate` already spells out. Setting
   those five numbers in `runtime/title.h` activates the pose read that is already
   written; `facing` and `movement` then start answering too.
2. Trace the match object for: the ball's owner (or none), the owner's team, the
   user's team, and the user team's attacking direction for the half. Fill
   `possession` with `ClassifyPossession` and `attack` directly, and set
   `kPossessionValid` / `kAttackValid`.
3. Nothing else changes: the fields, the enum values, the wire format and the
   Kotlin mirror stay as they are. If a field has to be added, bump
   `kAbiVersion` and `GameSignals.VERSION` together -- an old APK then shows
   nothing rather than a wrong answer.

Until step 1 is done, `runtime/title.h`'s five constants stay 0 and the interface
answers UNKNOWN. That is the correct state, not a bug.

## Tests

`tests/game_signals_test.cpp` (ctest `game-signals`, 59 checks): possession
validity including the unknown-team and loose-ball cases, coordinate
normalisation for both halves, attacking direction, facing at and past the 45°
boundaries, movement in every direction plus stationary-with-unknown-direction,
the packed fields (signed direction, milli scaling, flags), the unread store, a
stale snapshot's cleared flags and age, the store's basics and reset, and the
two-thread torn-snapshot check.

Host-only: no phone has read this interface. Nothing about it is device-verified.

## What this is not

Not a macro implementation. Double Touch and the rest stay out of this pass; this
is the signal layer they will be written against.
