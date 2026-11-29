# Touch controls: what every control sends

This is the reference for the on-screen pad: the pad bits each control presses,
the gestures (the pass double tap, sprint, joystick modes), the compound swipe bindings,
and the complete default mapping of the sixteen action-button swipe slots.

The app never sends a *game action*. It sends the same Xbox 360 pad the title
reads natively -- a button mask, two triggers and two sticks (`NativeBridge`,
`runtime/kernel/input.cpp`) -- and PES 2017 decides what that means from the
player's situation. Every "PES action" below is therefore contextual.

Sources for the game's own scheme: the official PES 2017 manual's control pages
(cancel pass/shot is listed as **B / X / Y then A**; sprint dribble is
**left stick + RB**; short pass A, long pass/cross B, shoot X, through pass Y,
change player LB; L1/L2/R1/R2 are the modifiers for the lobbed, manual, driven
and controlled variants) and the project's own layout notes in `ControlLayout.kt`.

## The pad bits

| Bit | Xbox name | PlayStation name | PES 2017 meaning on the ball | Notes |
|---|---|---|---|---|
| `0x1000` | A | Cross (×) | Short pass; also the **cancel** button for a shot or pass | Off the ball the title decides |
| `0x2000` | B | Circle (○) | Lofted pass / cross | Double/triple tap are the low and ground crosses |
| `0x4000` | X | Square (□) | Shoot (power gauge while held, shot on release) | Chip = LB + shoot; finesse = RT during the gauge |
| `0x8000` | Y | Triangle (△) | Through pass | LB + Y is the lofted through ball |
| `0x0100` | LB | L1 | Change player | Also held as a modifier (one-two, chip, lofted through) |
| `0x0200` | RB | R1 | Sprint dribble while held; double tap is the knock-on | The MATCH stick's rim also holds it; the MENU stick sends nothing |
| trigger 0 | LT | L2 | Manual modifiers | Held by a compound swipe as an axis value |
| trigger 1 | RT | R2 | Close control; finesse shot during the gauge | Same |
| `0x0010` | START | Start | Pause | |
| `0x0020` | BACK | Select | Menu | |
| `0x0001`..`0x0008` | D-pad | D-pad | Tactics, advanced instructions with LT | Over the pitch the left stick can stand in |

## Swipe bindings

A swipe slot is a `SwipeAction` (`PadGestures.kt`): a **primary bit**, an
optional **held modifier** (LB, RB, LT or RT), an optional **double tap**, an
optional **stick flick** (`SwipeFlick`: LS/RS up, down, left or right), and a
**hold duration**. Plain single bits are the original binding and are
unchanged; the compound half is optional in `controls.json`, so a layout
written before this keeps its plain bits and an older build still reads the
file (`FORMAT_VERSION` 9).

How a compound swipe is emitted (`SwipeSequence`, scheduled by the overlay):

| Binding | What the pad sends |
|---|---|
| `A` (plain) | one press pulse of A on the lift (the existing path) |
| `LB + A` | LB down; 50 ms later LB+A; 50 ms later everything up |
| `RT + X` | right trigger 255; 50 ms later RT + X; 50 ms later both up |
| `B ×2` | B; 50 ms gap; B; clear |
| `LS Up` | left stick at full up; held for the dwell; stick back to neutral |
| `LB + RS Left` | LB down; 50 ms later LB + left stick full left; both released |

The modifier leads the button by one step so the title reads it the way it
reads a hand, the pair is held for several polls, and **every sequence ends
with an all-clear step**. A swipe on a button that is already held for a charge
is the exception: its modifier is held live beside the button (see below), so
the charge is not interrupted and the combination is already present when the
thumb lifts. The overlay also calls `ComboHold.clear()` from every
cancellation path -- lift of the next swipe, `ACTION_CANCEL`, pause, window
focus loss, the editor, the pad being hidden -- so a modifier or trigger can
never be left down. Only one compound swipe is in flight at a time; starting a
new one clears the previous one first.

The live modifier is kept down for **80 ms past the button's own lift**
(`liveSwipeTail`), because PES reads a finesse shot (R2 + shoot) as the shot comes
up and releasing both in the same push made it an ordinary shot whenever the
title's poll came after it.

Two things on the release path that used to drop fast flicks: the **lift's own
coordinates are fed to the classifier before the direction is read** (a thumb can
travel the whole way inside the `ACTION_UP` event, between two move batches, and a
gesture read from the last `ACTION_MOVE` alone looked like a tap), and the
ring sends no bit of its own, so leaving it cannot lift the bit a swipe needs in
the same frame.

A stick flick is injected after the stick's deadzone and curve: it is a
synthetic full deflection the player asked for by name, so a shaping deadzone in
front of it would swallow it. It replaces that axis for the step rather than
adding to a thumb's, because the title reads the stick's angle and two sources
adding up would send a diagonal nobody asked for. `holdMs` is the dwell the
action is held before the clearing step; the default is the poll-safe 50 ms and
the sequence clamps it to 30–600 ms.

The editor offers the whole vocabulary in two levels (`SwipeCatalogue`): a group
first — Nothing, Buttons, Double taps, Modifier + button, Stick flicks,
Modifier + stick — then that group's entries. The catalogue is 65 bindings
(none, 16 plain bits, 8 double taps, 16 modifier + face, 8 stick flicks, 16
modifier + stick), and the editor and `SwipeLabels` both read it, so a command
the pad can perform is always one the player can bind.

## Default sixteen slots

These are the shipped defaults (`ControlLayout.applyDefaultSwipes`), PES 2017's
own base + modifier scheme:

| Button | Direction | Default binding | Bits sent | PES 2017 action |
|---|---|---|---|---|
| Pass (A) | Up | LB + A | LB, then LB+A | One-two pass |
| Pass (A) | Down | LT + A | LT axis, then LT+A | Manual pass |
| Pass (A) | Left | RB + A | RB, then RB+A | Driven ground pass |
| Pass (A) | Right | RT + A | RT axis, then RT+A | Controlled pass |
| Through Pass (Y) | Up | LB + Y | LB, then LB+Y | Chipped through ball |
| Through Pass (Y) | Down | LT + Y | LT, then LT+Y | Manual through ball |
| Through Pass (Y) | Left | RB + Y | RB, then RB+Y | Lofted through ball |
| Through Pass (Y) | Right | RT + Y | RT, then RT+Y | Controlled through ball |
| Cross (B) | Up | LB + B | LB, then LB+B | Early / deep cross |
| Cross (B) | Down | B ×2 | B, gap, B | Low cross |
| Cross (B) | Left | LT + B | LT, then LT+B | Manual cross |
| Cross (B) | Right | RT + B | RT, then RT+B | Controlled curled cross |
| Shoot (X) | Up | LB + X | LB, then LB+X | Chip shot |
| Shoot (X) | Down | RT + X | RT, then RT+X | Controlled finesse shot |
| Shoot (X) | Left | LT + X | LT, then LT+X | Manual shot |
| Shoot (X) | Right | RB + X | RB, then RB+X | Driven shot |

Caveats:

- **Button swipes are direct.** A drag on an action button sends the direction
  the thumb ended on and nothing else. The fake shot's drag used to compete for
  the same gesture; it is gone, so `SwipePriority` only asks whether the
  direction was bound, and a bound direction always fires.
- **One rule for taps and swipes.** A thumb that lifts where it landed is a tap
  and sends the control's normal action through its held bit and press pulse; a
  thumb that ends 10 dp (about a sixth of a 64 dp button) away is a swipe. The
  direction is the nearest axis, so a 45-degree drag is still read rather than
  falling into a dead band, and there is **no time limit**: holding a button to
  charge and then dragging is one deliberate gesture. The ten spares (C1–C10)
  use exactly the same rule.
- **The pass press that is also the switch.** On the shipped pad the pass
  button's down swipe is the player switch (LB alone), so its press waits one
  120 ms window (`passHoldMs`) before it holds A. A flick down inside the window
  is read on its lift and sends the switch with no pass beside it; a thumb that
  simply stays down matures into the ordinary A hold, which the title reads as
  pressure while defending and as a charge while attacking. A gesture that has
  already travelled while the window ends stays a swipe for its lift too
  (`SwipeClassifier.peek`), so even a slow switch starts no pass.
  `TouchClaims.matureDeferredHolds` owns the clock; the pad only wakes it.
- **Charging with a direction.** While the thumb is down on an action button and
  a bound direction has a modifier, the modifier is held alongside the button
  (`HoldSource.SWIPE_HOLD`). A chip shot is therefore LB arriving while X is
  charging, and the lift releases both; the timed sequence is only used when the
  modifier became known as the thumb left, so the command is never sent twice.
- A floating label over the button names the live direction — "Chip Shot", "Low
  Cross", "One-Two" — and stays until the finger lifts (`drawSwipeHud`,
  `SwipeLabels`).
- A double tap and a modifier can be stored in the same slot (the data model
  allows it), but the sequence builder gives the double tap precedence. The
  editor sets one at a time.
- The sequences are timed for a title polling at 30-60 Hz: one 50 ms dwell is
  at least one poll and usually two. They have not been tuned on a device.
- The dedicated SWIPE patch uses the same bindings and the same nearest-axis
  reading; it is independent of the action buttons.
- L1/R1 and Start/Select are not swipe targets. The shoulders are the modifiers
  other swipes already hold, and the menu buttons belong to the title, so the
  editor no longer offers four directions for them.

## Double-tapping pass (the one-two)

PES 2017's one-two is **L1 + pass**. On the pad, two taps of Pass inside 220 ms
(`DoubleTap`) send that combination as a short held sequence: L1 down, L1 + pass,
then everything cleared.

The single tap is untouched. The first tap sends its pass bit as always, and the
second tap is a tap of its own, so one that misses the window degrades into two
ordinary passes rather than nothing at all. A completed pair is consumed, so
three taps are a pair and a single rather than two pairs.

Where the compound plays depends on how the press is sent. A pass button whose
press goes out at once -- the generic default, where the down swipe is a manual
pass -- plays L1 + pass at the second press, beside the bit it is already
holding. The shipped pad's pass button is deferred for its down swipe (the player
switch), so nothing has been sent when the pair completes and the compound is
played on the lift that confirms the second tap (`PassOneTwo`). A second tap
held past the 120 ms window is not a tap at all: it matures into the pass hold,
which is pressure while defending, and no compound follows it.

## Layouts and the custom toggles

The editor's **Layouts…** button (also under **More**) opens save, load and
export directly: "Save current as…", "Export current layout…", the two factory
pads, all five numbered slots (empty ones are still listed as save targets),
every named pad and "Import layout…". Export writes a `pes17-controls` envelope
to the cache and hands it to the system share sheet; import reads a document
through the system picker and applies nothing unless the whole file validates.

TG1 and TG2 each have their own **TG mapping** selector. A slot chosen there is
put on screen when the toggle is engaged: one tap swaps the pad without opening
the editor. The switch lets go of every bit and latch first, so nothing from the
old arrangement can survive into the new one. A toggle with no mapping is still
a plain latch, and the mapping is stored in the layout file as `profile`.

## The movement stick

Both modes share `StickVector` (`TouchMath.kt`): thumb offset from the socket
divided by the visible throw, clamped to the rim, screen-Y flipped for the guest.

- **Fixed** (default): the socket is the layout socket, so the stick is where
  the player learned it. The knob moves inside it; the last push is centred on
  release.
- **Move**: socket placed where the thumb lands on the left half and **stays
  fixed** while that thumb is down; lifting returns it to its layout position. A
  second thumb shares the base.

The throw is measured across the **whole socket**, not the knob's smaller
travel: a thumb on the rim is full deflection. The skill stick is the exception -- its
throw is 55 % of its socket, with a 0.05 deadzone and a 0.85 curve -- because a
skill move is a short flick to a sector rather than a pace to hold. The absolute
skill stick's last sample is held for 90 ms after the lift so the title's poll
can see a flick that began and ended between two frames.

## Sprint from the match stick's rim

Only the first movement stick (`id: "stick"`) and only the **MATCH** half of the
switch above its socket sends RB when the thumb is out at the rim. `SprintLatch`
starts the run at 0.92 of the throw and keeps it until the thumb comes back
inside 0.82, so a thumb balanced on the edge cannot chatter. The switch is the
authority, not a guess at what the title is doing: switching to MENU lets go of
the run and of RB in the same frame, switching back to MATCH lets the rim start
it again, and Stick 2 and the skill stick keep their own throws.

While a run is on, that socket wears a **blue halo** just outside its rim. The
light is the RB the pad is sending -- the rim's latch, the Sprint control, or a
latch holding RB -- so it comes on and goes off with the run itself and cannot
promise a sprint the title was never told about. It is drawn outside the rim and
changes nothing else: position, size, opacity, throw and hit area are the same
stick. It belongs to the MATCH half of the switch alone; the MENU half is the
same control drawn with the two-stage throw and sends no RB, so it never lights,
and neither Stick 2 nor the skill stick has one.

## Left stick customizations

Pause menu > **Left stick customizations**, directly below Edit controls. It is
a wrapper screen (Light and Dark Mode both), writes each change as it is made,
and never moves a control: it only changes the numbers the movement stick reads.

### The shipped stick, recorded

The Default profile is not an invented 10%/100%/Linear baseline. These are the
values the build actually used, from `TouchOverlayView.sendPad`, `Prefs` and
`SprintLatch`:

| Setting | Shipped behaviour |
|---|---|
| Inner deadzone | **0%** on the host (`DEFAULT_STICK_DEADZONE = 0`); the title's own ~14% floor (`StickShape.GUEST_FLOOR`) is the only deadzone |
| Sensitivity | **100%**: the thumb's throw is the deflection, clamped at the socket rim |
| Response curve | **Linear**: `DEFAULT_STICK_CURVE = 1`, the unshaped branch of `StickShape.apply` |
| Angle smoothing | **Off**: the direction is sent as sampled, every frame |
| Sprint | **92% press, 82% release** (`SprintLatch` defaults) of the raw throw, MATCH stage only, and only while a thumb is on the stick |
| MENU mode | The two-stage stick: movement inside the rim, **no sprint at all**, unchanged |

So the mapping into the new settings is the identity: deadzone 0%, sensitivity
100%, Linear, smoothing Off, sprint 92%. The release point is the one place the
new model has to carry an old asymmetry: Default keeps the shipped ten-point
gap (92/82); every other profile uses the four-point hysteresis the screen
promises (e.g. 82 -> 78).

`LeftStickFeel.shape` short-circuits on those Default numbers to the same
arithmetic as before (`min(magnitude, 1)` and the same 0.002 residual rule), and
`LeftStickFeel.smooth` returns its input when smoothing is Off, so Default --
and **Reset to default** -- cannot change a frame. The two-stage (MENU) stick,
the skill stick, Stick 2 and every control's coordinates and touch handling are
untouched.

### Presets

| Preset | Deadzone | Sensitivity | Curve | Smoothing | Sprint |
|---|---|---|---|---|---|
| Default (current stick) | 0% | 100% | Linear | Off | 92% |
| Balanced | 10% | 100% | Linear | Off | 82% |
| Tight Dribble | 12% | 90% | Soft Dribble | Low | 88% |
| Quick Sprint | 8% | 120% | Snappy | Off | 75% |

A preset writes all five at once; moving any slider or option afterwards marks
the profile **Custom** (the sprint latch then uses its four-point gap).

### Where it runs

`sendPad`, after `StickVector.of` and before the swipe-flick override:

1. `LeftStickFeel.shape` applies the deadzone (rescaled from the edge to the
   rim and lifted to the title's floor, so there is no jump into dead travel),
   the curve (`t^1.45` Soft, `t^0.72` Snappy, both through (0,0) and (1,1)) and
   the sensitivity (70-140%, clamped at full pace);
2. `LeftStickFeel.smooth` damps a turn sharper than 45 degrees by a share of
   the turn (Low 30%, Medium 55%), keeping the sample's magnitude, so only
   direction spikes are softened;
3. the existing swipe flick goes on top, unchanged;
4. the sprint latch reads the **raw** pre-shape throw against the profile's
   ring, so a deadzone or curve never moves where a run starts, and it still
   only exists on the MATCH stage (MENU resets it, as before).

If a runtime was built with `runtime/stick_curve.h`, the deadzone and curve are
sent through `nativeStickSettings` instead and only sensitivity and smoothing
are done in the app (one side shapes, as the rest of that path already
promises). The packaged engine predates those entry points, so the shipped path
is the app's.

### Storage and preview

Six new `Prefs` keys (`leftStickPreset`, `leftStickDeadzone`,
`leftStickSensitivity`, `leftStickCurve`, `leftStickSmoothing`,
`leftStickSprint`), each clamped on read and write; a missing or unknown value
falls back to the shipped numbers, and no existing Match/Menu key is touched.
The preview is its own view on its own screen: it shares no touch stream with
the pad. It is drawn by the pad's own `StickArt.draw`, and it passes the same
`sprintHalo` the MATCH stick does whenever its own sprint latch is engaged, so a
run lights the preview's rim with the identical blue halo (0.3.8). Nothing about
the stick's geometry, throw, hit area or the pad itself changes: the flag is
read only by that one drawing call.

## The two-stage stick

The switch above the socket (`stick_mode`) picks which throw the movement stick
reads with. It is global (`Prefs.stickStage`), one tap flips it, and it is always
on screen (`PhaseMask.ALWAYS`) so the mode can be changed in a match, in the
title's menus, or before kick-off. Nothing about it is sent to the title: it
changes the arithmetic, not the pad, and it holds no bit and no press pulse.

Its two halves are labelled with the modes rather than numbered, because "1" and
"2" never said which was which: **MATCH** is the standard throw, **MENU** the
two-stage one with the ring outside the socket.

| Mode | What the stick does |
|---|---|
| `MATCH` — normal (mode 1) | the whole socket is the throw; its rim is full pace |
| `MENU` — two-stage (mode 2) | the socket is the movement circle; a wider throw outside it, held as travel, with no ring drawn |

Mode 2's geometry (`TouchMath.StickStage`), in socket radii, on the default
150 dp stick (75 dp radius):

| Zone | Radii | Size | Bit |
|---|---|---|---|
| Movement circle (inner) | 0 – 1.00 (0–75 dp) | the larger zone | none |
| Ring (outer) | 1.00 – 1.35 (75–101 dp) | 26 dp wide, the smaller zone | none |
| Past the ring | > 1.35 | clamped | none |

The deflection is one scalar on the vector, so a direction never changes as the
thumb crosses the boundary: inside the rim `magnitude = 0.90 × d`, in the ring
`0.90 + 0.10 × (d − 1.00) / 0.35`. Continuous at the rim, monotonic, and full
pace only at the ring's far edge — the tenth the inside holds back is what the
ring adds.

Entering the ring needs `d ≥ 1.06` held for 70 ms; it is left at `d ≤ 0.94`, at
once, so a thumb balanced on the rim does not chatter in and out of it. What the
ring changes is the deflection — the tenth the inside holds back is what the
ring adds — and nothing is drawn beyond the socket. It sends no bit at all, so
no ring can press the title's R1. A lift, a phase change,
`ACTION_CANCEL`, pause, the editor, or a macro clears the stage.

Both stages grab the socket at 1.35 R. A grab that could only start inside the
drawn rim lost every thumb that landed a little wide, and the press fell through
to the pitch as a camera drag; what keeps a grab out of the ring instead is the
sample: the press is read as a thumb on the rim however wide it landed, so the
dwell clock starts on the first *move* into the ring, never on the press. The
stage, the dwell and the mapping are pinned by `TwoStageStickTest`; a retune of
any number fails there.

## Stick 2 (the second movement socket)

`stick2` is the movement stick again -- same 150 dp socket, same 1.35 R grab, same
shaping, same left axis (`value` 0) -- with **no ring of its own**: no two-stage
zone, so pushing it to its edge is still full pace. (The first stick sends no
sprint from its rim either; see above.) It is for the title's menus, where a run
is a scroll, and for dribbling that has to stay at a walking pace.

Both sticks state the same axis, so `pushState` takes the **further-deflected one**
rather than adding them: a thumb on each cannot ask for twice the deflection the
axis can carry. Everything that belongs to the movement stick's gesture keys off
`id == "stick"` -- `isTwoStage`, the rim latch and its held RB -- so a Stick 2
push can never start, end or inherit the first stick's sprint. It ships hidden
(`visible = false`) and is added from the editor's add palette, like the spares.

## The switch on auto

The pause menu's **Stick switch** row picks who moves the MATCH/MENU pill:

| Mode | Who moves the switch |
|---|---|
| Manual (default) | the player, one tap at a time |
| Auto | the game: MATCH while a match is running, MENU in the title's menus, whenever the game is paused, and while the title's own in-match menu is open |

Auto reads the engine first. The **named flow** (`runtime/match_state.h`) is
pushed the moment the title enters a procedure: `Match/...` is the match flow and
anything else is a menu, and where it has spoken it decides. The **phase**
(`nativeGamePhase`, the last name sampled twice a second) is the fallback for a
build that has not named a flow yet; a state neither has named is not an answer,
so auto leaves the switch alone there rather than guessing. The app's own pause
(`menuOpen` or the pad editor) is MENU whatever the title is doing, because a
paused match is still the match flow.

The title's own in-match menu -- Game Plan, Substitutions, the pause sheet START
opens -- stays inside the `Match/...` flow, so the engine cannot say it is up.
The pad follows the two keys that open and close it instead: a START press
toggles the sheet in a running match, and Cross is its Resume while nothing in it
has been navigated. Both are press edges, never a held key, and a START the
title spends before the ball is in play (`MatchSetup`, where it is the title's
own skip) does not open the sheet. A named flow that is not the match closes the
sheet, so the engine's answer always wins in the end.

Both presses are answered on the frame they happen: START to MENU opens the
sheet's half immediately, and START or Cross back to MATCH does the same for the
resume, with no timer, debounce or cooldown between them -- a fast open-and-close
is two transitions, in the order the player made them. The rule is one class
(`StickSwitch`) with one `decide()`, its state is what the pad actually followed,
`StickSwitchTest` drives every required sequence through it, and
`setStickStage` is the only thing that applies a stage (and does nothing when the
stage is already the one in use).

A tap on the pill while auto is on is an **override**: it stands until the game
changes state (the next kick-off, pause, menu, or the title's menu opening or
resuming), and then auto has the switch back. Auto itself is turned off only in the pause menu, so a stray tap
never takes the switch over for good.

Every move goes through one method (`setStickStage`), which lets go of the run
and the two-stage dwell before the new throw applies: switching to MENU
mid-sprint must not leave R1 down. The rule itself is `StickSwitch`, pure and
pinned by `StickSwitchTest`.

## The resting light

The controls that have a switch of their own — the six latches, the tactical
button and the two-stage switch — carry a faint red ring while they are off. It
lifts the moment one of them is switched on, and it is not drawn in the editor,
where the OFF badge and the selection ring already say what state a control is
in. Its rule lives in `ControlOffState.showsRestGlow`, so `ControlOffStateTest`
checks it without a canvas.

Momentary controls are deliberately left out. Cross, through, pass and shoot have
no on or off to be in, and a light on every action button at once turned the pad
red and made the pitch harder to read. The sticks, the d-pad, the swipe patch and
the look area steer rather than switch, so none of them carries it either.

## Dribbling on the ball

The ball-carrying controls are the pad's own, so most of them need no new
button and are listed here so nobody adds one:

- **Standard dribble.** The movement stick.
- **Sprint dribble.** Hold RB, or push the MATCH movement stick out to its rim.
- **Knock ball ahead / speed burst (2x RB).** Not a new control: it is two taps
  of the Sprint button, and the pad already sends each tap as its own press
  edge, so the title sees two presses. `TouchClaims` gives every new press a
  pulse for the next poll; the only guard is `TapCadence` (40 ms), which drops
  the *pulse* of a press that is a bounce of the one before it and never the
  hold, so two real taps (a fifth of a second apart) are untouched while a
  chattering switch cannot make one press look like two.
- **Close control (hold RT + LS).** Hold the RT control while steering. RT stays
  down for as long as the finger does; the 80 ms trigger grace only delays the
  *release*, so the ball stays close through a tap on another button. A player
  who wants it latched can turn RT's existing **toggle** switch on in the
  editor; no separate control exists, because a second RT would be the same bit
  twice.
- **Stop and face goal (LS centred, tap/hold RT).** RT with the stick at zero.
  Nothing extra: the stick's own neutral is the stop.
- **Let the ball run / dummy (hold RB, no LS).** Hold Sprint with the stick
  centred. The rim latch cannot fire without a throw, so it does not fight the
  hold, and lifting returns the pad to normal.

## The skill wheel

The skill palette is one button per move and is still there, but it is hidden by
default. The default is one **wheel** control (`id: "trick"`, 64 dp, above the
action diamond and clear of both the shoot-to-pass drag and the skill stick,
match only), because eight named buttons beside the shoot diamond is a lot of
screen for something used a few times a match.

The table behind it is the **verified PES 2017 catalogue** (fifteen entries):
the eight original moves plus inside feint, hocus pocus, reverse elastico,
reverse step over, multiple step overs, sombrero and nutmeg. Several PES names
share one entry where their right-stick halves are identical and only the
player's left stick differs. [docs/skill-moves.md](skill-moves.md) has the full
53-row verification table, the timelines, the ability gates and the list of
proposed moves that are **not** in PES 2017. The mapping evidence is the
title's command list **and** the internal `FEINT_KIND_*` enumeration recovered
from the supplied `default.xex`, which is what showed High Speed Scissors and
Draw/Open to be real commands and Cross Over Turn, Scoop Turn, Flick Up and
Drag Back Dummy to be absent from this build. No entry has been played inside
the title yet: the mappings are source-verified, the timings provisional.

- **How it fires.** Hold the control. After `TrickWheel.HOLD_MS` (120 ms) a ring
  of eight sectors opens **around the thumb's landing point**, not around the
drawn button, so the ring comes to the thumb. Slide to a sector (25% of the
radius is a deadzone that chooses nothing; each change ticks if vibration is
on) and **lift**: the move bound to that sector plays. A quick tap does
**nothing** -- it is deliberately not a shortcut for a move.
- **What it plays.** The move index goes to `nativeSkillPlay`, and the runtime
  plays it from `runtime/skill_moves.h` one guest frame at a time: the right
  stick only, or buttons (the rainbow is two R3 clicks), and never the left
  stick. Each play logs the move's left-stick hint and ability gate to the
  runtime log (`LOGI`, the `touch:` line), and the editor's move picker shows
  the same two strings beside the name (both come from the move table). The
  wheel picks; the runtime owns the input until the last frame.
- **Exit direction.** Several moves end by asking for a left-stick direction
  the player chooses ("then push left stick"). The wheel plays the first half
  and stops; the left thumb supplies the exit. The editor says so beside the
  move's name, and the ring does not drive LS at all, so movement is never
  frozen by a skill.
- **Defaults.** One move per sector, eight of the fifteen reachable out of the
  box (the rest are one binding away in the editor):

  | Sector | Direction | Move (index) |
  |---|---|---|
  | 0 | right | Ronaldo Chop (6) |
  | 1 | up-right | Elastico (7) |
  | 2 | up | Body Feint (4) |
  | 3 | up-left | Rainbow Flick (2) |
  | 4 | left | Drag Back (3) |
  | 5 | down-left | Step Over (5) |
  | 6 | down | Double Touch (0) |
  | 7 | down-right | Roulette (1) |

- **Table order is a contract.** `runtime/skill_moves.h` may be appended to and
  never reordered: a saved layout stores the indices, and the C++ side refuses
  an index it does not know. Indices 0 and 4 used to be the same script (left
  then right, which made the palette's double touch and body feint the same
  press); they are now distinct -- double touch flicks up, body feint down --
  which the sheet allows for both. Indices 8-14 are the moves the verification
  pass added; the eight default sectors keep their old indices.
- **Rainbow Flick is the pad's 2x R3.** The move is a button script
  (`ButtonSeq`), not a stick deflection: R3, release, R3, release, played in
  whole frames and merged into whatever the pad is already holding. A mirror of
  the right stick is therefore not involved.
- **Persistence and safety.** The sectors are saved as an additive `trick`
  array in `controls.json`; a layout from before the wheel keeps its defaults.
  Nothing is held while the wheel is open, so lift, `ACTION_CANCEL`, pause,
  focus loss and the editor all just close it; the runtime's own scripts end in
  a released frame. Visibility is derived, not stored: `WheelGesture.isOpen`
  answers from the owner pointer and the clock, so continuous rolling through
  sectors can never drop the ring the way the old posted-open flag did. The
  hold's one redraw tick is only a redraw; removing it cannot close the wheel.

## Camera (LOOK)

A LOOK region turns the view: drags become pixel deltas (`nativeLookDelta`) and
the runtime turns them into right-stick deflection from the finger's *speed*, so
the turn is the same distance at any touch-report rate. Sensitivity X/Y,
smoothing, invert-Y and the saturation multiplier are applied
(`nativeLookSettings`). There is no separate user deadzone for LOOK: the bridge
drops residuals under 0.002 and remaps past the engine's own 14% stick deadzone.
The region is invisible in play, outlined in the editor, movable, resizable,
hideable, and under everything else. Not device-verified.

## Attacking and defending pads

The title reports only menus or a match (`runtime/game_phase.h`, and in this
build not even that -- see the note below), and **not possession**. There is
therefore **no automatic** attack/defence switching. Each control is arranged
for both pads, the menus, or one stance.

### Choosing the pad

There is no stance control on the pitch any more: the pad is chosen by the
**Settings > Controls > Bring out the defending pad** switch, which writes
`Prefs.defendingPad`. The pause menu no longer offers the flip either. The stored
value is read when a run starts and when the activity resumes, so the chosen pad
survives a restart.

The flip has always held **no pad bit**: it changes what the labels say and which
controls are drawn and sent, never which bits a held finger is sending.

### Dual labels, and the near-thumb switch

The title already reinterprets the same four buttons by possession; the pad says
so. Each action button carries its second line (`sub2`) and draws it in place of
the attacking name while the defending pad is out:

| Button | Attacking | Defending | Defensive action |
|---|---|---|---|
| A | PASS | **PRESS** | Pressure / contain (hold); double-tap for the foot-out tackle |
| B | CROSS | **TEAM** | Teammate pressure (hold; double-tap-and-hold for more players) |
| X | SHOOT | **SLIDE** | Slide tackle |
| Y | THROUGH | **GK** | Goalkeeper rush |
| LB | LB | **SWITCH** | Player switch |
| RB | RB | RB | Sprint dribble while held (the MATCH stick's rim holds it too) |

The far top-left L1 is part of the pad in every phase and on both pads
(`PhaseMask.ALWAYS`): it shipped as an attacking control, so every menu the
engine named -- the pause sheet, a substitution screen, the walk-out -- and the
whole defending pad used to take it away and put it back a moment later. Pads
saved with the old mask, and with a defending-pad visibility switch, are levelled
on load in `ControlLayout.sanitize`, so the player's own visibility switch is the
only thing that can hide it. The defending pad keeps its own `switch` control at
the left of the diamond, holding the same LB bit: without the ball there is also
a copy under the right thumb, and a duplicate bit is harmless.

**These labels are presentation, not remapping.** The game decides what A/B/X/Y
mean from possession. The public sources also disagree on one of them: the
official PES 2016 Xbox manual puts the slide tackle on X, while a 2017 guide puts
it on B. That must be checked in the title before the labels are treated as
fact; "match-up" is not part of PES 2017's documented defensive set and is
deliberately absent here.

**Phase signal.** The engine now learns whether a match is running from the
title's own procedure switch (`runtime/pes_hooks.cpp`, `sub_82F00CE8`), which is
handed the name of each flow it enters: a name beginning `Match/` (`Match/
MatchSetup` from kick-off, `Match/MatchIdle` in play) is a match and anything
else is a menu. The engine logs the change as `phase: a match is running --
Match/MatchIdle` and passes it to the app through `onGamePhase`, so controls
marked for one phase are drawn in it. `runtime/title.h` still holds placeholders
for the title's client states (`T_DATA_ClientStates = 0`), so the guest read in
`player::NowRunning()` stays a fallback and is not reached. Pause is not a
separate signal: a paused match is still the match flow.

## The pad's look

The pad is drawn with a small shared palette (`ControlTheme`): near-black glass
under every control, a coloured rim per family, and a white specular arc on the
face buttons. Effects are **SUBTLE by default**: on a press the control settles
by 4 % over 90 ms and a soft aura in its own accent grows; on the lift the light
fades over 140 ms. There is no idle animation and no full-screen tint, so the
pitch stays readable and a resting pad costs exactly what it did before.

- `Prefs.controlFx` is `subtle` (default), `full` (adds an expanding ring) or
  `off` (flat colours, no frames). Settings → Controls → **Touch effects**
  toggles subtle/off.
- Frames are requested only while a press is inside its 90 + 140 ms window
  (`postInvalidateOnAnimation`); an idle pad does not redraw itself.
- The overlay times its own draw. If the average exceeds 6 ms over thirty
  draws for three samples in a row, effects turn themselves off for the rest
  of the session; the controls stay exactly where they are.
- Durations are fixed and short (90/140 ms), so the pad never feels like it
  is animating at the player rather than responding to them.

## Spacing and the gesture corridor

The factory pad (`PROFILE_MODERN`, 800 × 360 reference) puts the four actions
64 dp across, spread a little wider than the old diamond:
A `-110, -54`, B `-48, -110`, X `-172, -110`, Y `-110, -172` (all from the
nearest edge). With both 6 dp touch slacks counted, every diagonal pair now
clears by **7.5 dp** instead of 1–2 dp. The defending switch moved to
`-212, -45` and clears X by 4.3 dp while staying 17 dp above the bottom edge.
`PROFILE_CLASSIC` restores the previous 68 dp diamond and switch position
verbatim for anyone who preferred it.

Two rules keep it honest:

- **Nearest centre wins.** Two hit areas can still overlap by the slack. The
  control whose centre is closest to the finger is the one claimed, regardless
  of the order in the file (the old code took the first in the list).
- **Gesture corridors.** `GestureCorridor` checks each bound direction as a
  32 dp line from the button's centre: it must end inside the usable screen
  (8 dp side margin, 16 dp bottom inset) and must not pass within another
  control's radius plus slack. The editor prints "Swipe tracks clear" or the
  direction and what blocks it; `TouchGeometryTest` walks all sixteen default
  bindings and the skill ring.

## Input safety, in invariants

1. **Ownership.** A bit exists only because a pointer is claimed by the control
   that owns it; `pushState` reads claims, never raw coordinates.
2. **Movement is movement.** The stick branch writes stick axes only. The
   sprint latch writes only RB. No stick position can become A/B/X/Y.
3. **Swipes are local.** A swipe starts only on a `BUTTON` or the `SWIPE`
   patch, and is read only on that finger's lift. A finger that landed on the
   stick can never produce a swipe.
4. **The pass double tap is local.** Only a button whose **role** is `PASS` is
   read for it. Roles survive renaming, so a cosmetic label cannot move it.
5. **Choosing the pad sends nothing** and does not release another thumb's
   button; controls that leave the pad simply stop being sent.
6. **Nothing survives a cancel.** Pause, hide, focus loss and `ACTION_CANCEL`
   cancel the wheel gesture, combos, trigger grace, pulses and held arms.

## Customizing the pad

Settings → Controls → **Arrange** (or pause → Edit controls) opens the same
editor as before, with a **More…** menu on the strip:

- **Change binding…** for an action button: any pad bit, or none. The role
  follows the bit automatically (A pass, B cross, X shoot, Y through).
- **Rename…**: the printed name and the on-ball caption. Behaviour uses the
  role, not the text.
- **Different on the defending pad**: snapshots the control's current place,
  size, opacity and visibility into a defending copy. While the DEF pad is out,
  dragging and the sliders edit that copy; choose the menu again to merge it.
- **Add a control…**: restores any factory control the player removed (d-pad,
  L3/R3, skill palette, second LB, and so on). The movement stick cannot be
  removed; the look (camera) region can.
- **Remove this control.** Undo brings it back; the removal is remembered in
  the file.
- **Undo / Redo**: twenty snapshots per editing session, including drags and
  pinch-resizes.
- **Profiles…**: load the Modern or Classic factory pad, save the current pad
  under a name, or load/delete a saved profile. Profiles are plain JSON files
  beside `controls.json`.

## Saving, repair and the way back

`controls.json` is now **version 7**. Older files are migrated onto the current
defaults (positions, sizes, swipes and wheel kept; unknown ids dropped; new
controls defaulted) instead of being deleted as before. The file records the
per-stance copy, role, display names, and removed controls.

- Every `save()` rotates the previous file to `controls.backup.json`.
- If the file cannot be parsed, it is copied to `controls.broken.json` and the
  session starts on the factory pad; nothing is deleted.
- On load, the movement stick is restored if missing (the look region is
  removable), and a pad with fewer than three visible controls is treated as
  broken and reset.
- **Restore default controls** (Settings → Controls, and the editor's Reset
  all) confirms, saves the current pad as the backup, then writes the factory
  pad for the active profile.
- **Restore last backup** brings back the one generation kept.

## The d-pad and its idle fade

The d-pad is now on screen in a match as well as in the menus, at `200, 120`
(110 dp): clear of the movement stick (37 dp), the near LB (5.2 dp) and the
rest of the pad. Over the pitch it is a tactical control first, so it gets out
of the way by itself:

- After **four seconds** (`DpadAutoHide.IDLE_MS`, inside the requested 3–5 s)
  without a touch, it fades to invisible over **280 ms**. The fade is linear
  and runs on the view's own 32 ms tick; only the d-pad's alpha changes, so no
  other control dims or flickers with it.
- A tap anywhere in a ring of 1.6 × its radius plus 12 dp wakes it
  **instantly** to full opacity. A tap squarely on the invisible control only
  reveals it, so no arm fires from a shape the player cannot see; a tap in the
  wider ring still reaches its neighbour (the near LB is inside that ring), so
  the wake zone never swallows a pass or a camera drag. Touching a visible
  d-pad restarts the clock.
- While a d-pad arm is held the clock will not hide it (`dpadBits` is checked),
  and a hidden d-pad is skipped by hit testing, so the touch falls through to
  the pitch.
- In the title's menus the d-pad never fades: it is navigation there, and the
  phase check restricts the clock to `GamePhase.MATCH`.
- The editor draws it always, faded only by the usual "not on this screen"
  treatment, and entering the editor cancels the clock.
- Settings → Controls → **Auto-hide D-Pad** (on by default) turns the whole
  behaviour off, leaving it permanently visible. The preference is read live,
  so the next match honours it without a restart.

The four bits it holds, the stick stand-in and the menu behaviour are
unchanged; this only changes when the control is drawn and hit-testable.

## The right stick (RS)

The right stick is one analogue control (`id: "rs"`), drawn as the pad's stick
with `RS` in the middle, and it writes the Xbox 360 right stick's own axes --
`thumbRX`/`thumbRY` at the runtime boundary, the pair a physical pad's RS
writes. It is not a simulated d-pad and there is no second control for the same
axes: the previously added `rs_dpad` element is gone from the layout, the
editor, the saved-layout reader and this document. A layout saved while it
existed still loads: the reader skips `"id": "rs_dpad"` and any d-pad marked
`"axes": true` instead of drawing a control this build cannot honour.

- **The path.** `ACTION_DOWN`/`ACTION_POINTER_DOWN` on the socket claims the
  element for that pointer id, `ACTION_MOVE` writes `stickPositions[element.id]`
  from `StickVector.of(...)` (guest-signed: up is +1), and `pushState` reads that
  vector for every `ControlKind.STICK` with a non-zero `value`. Right-stick
  elements add into `RightStick` (`RightStick.kt`: the sum of the fingers,
  clamped to -1..1) and go to the runtime with the rest of the pad state in one
  call; nothing presses a button or invents an axis.
- **Scaling.** The app's own right-stick shaping (`StickShape.apply`, the Right
  stick deadzone and curve in Settings -> Controls) runs once, in `pushState`,
  and only when the packaged engine predates `runtime/stick_curve.h`. The
  runtime's copy is used instead when it is there, so a throw is never shaped
  twice. The default deadzone is 0, which is the arithmetic this build has
  always sent.
- **The skill flick rides on top.** With `flickSkillStick` on, the same thumb is
  also classified by `SwipeClassifier` and its flick is played as
  `nativeSkillPulses`; the analogue deflection is sent as well, every frame, so
  the title sees a held right stick rather than only a pulse. The flick used to
  suppress the axes (`flicked`), which is why the stick "did not respond": only
  the pulses arrived. `RightStickTest` pins the arithmetic with the switch on: a
  press plus a flick still puts the flick's throw on the right axes.
- **Multitouch.** Each stick's deflection belongs to the finger that claimed it,
  by Android pointer id. LS and RS are separate claims: a second finger on RS
  does not disturb LS and vice versa. `ACTION_POINTER_UP` releases only the
  pointer that lifted (and only centres that stick when it was the last finger
  on it), `ACTION_UP` ends the gesture, and `ACTION_CANCEL`, pause, focus loss,
  the editor and `releaseEverything` clear every claim and every position. A
  stick whose pointer is replaced is re-centred by that release; no other
  element's state is touched, so no axis can stick.
- **Simultaneous use** is the normal case this was fixed for: hold LS at a
  diagonal with one thumb and push RS with the other; both arrive in the same
  pad state, and lifting either leaves the other exactly where it was.
- **Not device-tested.** The axis names and signs come from the runtime's
  existing pad state (`runtime/input*` and `AndroidBridge`), and the mapping is
  covered by the JVM stick tests; the in-game right-stick commands were not run
  on a phone in this workspace.

## A physical pad, over USB/OTG or Bluetooth

A controller is the other way to state the same pad: `GamepadInput` reads it
and writes the pad state the runtime already takes (`nativePadState`), so the
title cannot tell a thumb from a stick -- one Xbox 360 pad per player either
way, merged by slot with whatever the touch pad is sending. What is mapped is
the **port's own control set**, never a game action:

| physical | port control | notes |
|---|---|---|
| left stick | LS `X`/`Y` | the guest's Y is up, Android's is down |
| right stick | RS `X`/`Y` | the axes the `rs` touch stick writes |
| LT / RT, analogue | triggers `0..255` | scaled from the axis's own range |
| L2 / R2 as buttons | triggers `0`/`255` | a DualShock 3 over USB, most pads in PS3 mode |
| A B X Y | `0x1000`..`0x8000` | the face bits above |
| LB / RB | `0x0100` / `0x0200` | |
| L3 / R3 | `0x0040` / `0x0080` | |
| START / MENU | `0x0010` | |
| SELECT / BACK | `0x0020` | |
| d-pad keys, or the hat | `0x0001`..`0x0008` | the hat is read only on a pad that reports one |

Which raw axis carries which part is **not** assumed from a name. Android does
not put a controller's parts in the same place from one device to the next, and
here the difference is not cosmetic: an Xbox 360 pad -- wired over USB/OTG or
over Bluetooth -- reports its **triggers** on `Z`/`RZ` (0..1) and its right
stick on `RX`/`RY`, while an older DirectInput-shaped pad puts the **right
stick** on `Z`/`RZ` and has no analogue triggers at all. The previous "Z first"
reading therefore took the left trigger for the right stick's X on every Xbox
and PlayStation pad and left both triggers at zero. `PadMapping` asks the
device's own ranges instead -- a stick's range is centred (-1..1) and a
trigger's starts at zero (0..1) -- decides once per device, and caches it:

| part of the port's pad | axis, in priority order |
|---|---|
| right stick | `RX`/`RY` if either is centred, else `Z`/`RZ` if either is centred, else none |
| LT | `LTRIGGER`, then `Z`, then `BRAKE`, then `THROTTLE` split in two |
| RT | `RTRIGGER`, then `RZ`, then `GAS`, then `THROTTLE` split in two |

An axis is claimed once, so a trigger is never taken from the pair the right
stick owns; `THROTTLE` is the pad that reports both triggers on one axis (+1 is
RT, -1 is LT) and is only read when no pair was found at all. The left stick is
`X`/`Y` on every pad. The table and its arithmetic are pure (`PadMapping`), in
the shape the RS d-pad and `RightStick` were written in, so `PadMappingTest`
pins each family -- Xbox, DualShock, DirectInput, a wheel, a shared trigger
axis -- without a cable.

What it settled on is said once per pad, in logcat under the `PES17.Input` tag
(`adb logcat -s PES17.Input`):

```
input: Xbox Wireless Controller (id 3) -> right stick RX/RY, LT Z / RT RZ, d-pad hat
```

A device that is plugged in and *not* being played through says so too, again
once, with the sources Android gives it and the reason:

```
input: skipped "Logitech USB Receiver" (id 7) sources KEYBOARD|MOUSE: no JOYSTICK or GAMEPAD source
input: skipped "gpio-keys" (id 4) sources KEYBOARD: built into the phone, not an external pad
input: skipped "Xbox Wireless Controller" (id 9) sources JOYSTICK|GAMEPAD: all four player slots are taken
```

`virtual device, not hardware` and `gone before its sources could be read` are
the other two reasons. Sources are named as Android names them, and a bit no
name exists for is printed as hex rather than dropped. Devices that were turned
away are read again whenever the device list changes: a pad that is unplugged
and plugged back in is explained again, one that stays in stays quiet.

One line per device, on the first event it sends, so a controller that behaves
unexpectedly can be identified before anything is changed: `no right stick`,
`no analogue triggers`, `LT/RT split on THROTTLE` and `d-pad keys` each name a
part the pad does not report the usual way.

What the same rules keep from changing:

- **The feel.** A centred axis keeps the shaping the physical path always had:
  the device's own flat zone, never below `0.08`, rescaled from the edge of that
  zone to the rim, so a stick that worked is not made twitchy and a full throw
  is still full.
- **A digital trigger survives a stick move.** Where a pad has no trigger axis,
  every motion sample says "leave that trigger alone" rather than zero, so a
  held L2 is not cleared sixty times a second by the other thumb.
- **A d-pad that is keys stays keys.** Only pads that report the hat have their
  four bits rewritten from it, so a held d-pad key is no longer dropped by the
  next stick sample.
- **Bluetooth is the same code.** A pad over Bluetooth and one over USB are one
  device class here (`isExternal`, `SOURCE_JOYSTICK`/`SOURCE_GAMEPAD`), so the
  change is the axis decision only: a Bluetooth Xbox or DualShock pad reads
  exactly the axes it read before, and a Bluetooth pad that reports the hat
  still has its hat.

Not device-tested: no USB or OTG controller was plugged into a phone in this
workspace. The axis arrangement per family comes from the platforms' own HID
mappings and is pinned by the unit test, but which family a given pad claims to
be is what a cable would settle.

## Verification

- `PadGesturesTest`: the sprint latch, the pass double tap's window and its
  consumed pair, every compound sequence (modifier lead, trigger axis, double
  tap, ending clear, mid-sequence clear), the wheel's hold and sector
  arithmetic, and the sprint tap cadence behind the 2x RB speed burst.
- `SkillWheelTest`: the fifteen named moves, the exit hints, every default
  sector bound and unique, the default wheel's sector order, and that a bad
  index is not stored.
- `tests/skill_mirror_test.cpp` (host, passing): `SkillMoves.kt`'s count, exit
  flags, left-stick hints and ability gates against `runtime/skill_moves.h`,
  so the app's copy cannot drift from the table the runtime plays.
- `tests/skill_moves_test.cpp` (host, passing): fifteen moves, every move ends,
  the directions and continuity of each verified script, the sombrero's R3 hold,
  the nutmeg's two RB presses with a release between them, the rainbow's two R3
  clicks, and the button sequencer clears.
- `SwipeBindingsTest`: all 16 default combinations, the primary bits behind
  them, independence and unbound cases.
- `DefensiveLayoutTest`: the near-thumb switch ships on the right
  pads, the four defensive names, and that the near-thumb switch does not
  overlap any other control on its own pad (a numeric clearance test, so a later
  default move fails loudly).
- `TouchGeometryTest`: the retuned diamond keeps at least 6 dp between every
  pair, every default swipe's corridor is clear, the skill ring clears every
  control on the attacking pad, the d-pad clears every control on its pad, and
  the new controls stay out of the bottom gesture inset.
- `DpadAutoHideTest`: fully visible for the whole idle window, fading from
  four seconds, linear to hidden at +280 ms, instant restore on a touch, a
  touch during the fade cancels it, and the remaining idle time counts from
  the last touch.
- `LayoutSerializationTest`: a v7 round trip keeps roles, names and the
  defending copy; a v6 file is migrated rather than dropped; a removed control
  stays removed across a reload; the stick cannot be removed; `resetAll`
  restores 64 dp modern spacing; the Classic profile is 68 dp; unreadable and
  newer files are refused without throwing.
- `StickVectorTest`: normalisation for both stick modes.
- The Kotlin tests need a JVM and Android SDK (not available in the cloud
  workspace); the C++ host checks in `tests/` pass (see `PROJECT_HANDOFF.md`).
- Not device-tested: the timing of the compound sequences, the double tap, the
  PES cancel window, and whether the title reads the trigger axis in time.

## Fitting the pad to the screen

`ScreenFit` (and `SafeAreaDp`) takes the window in dp and the system's
`systemBars() | displayCutout()` insets, and answers two questions for every
control: how big may it be, and where may its centre go. Fitting is a view of
the layout, never a save — the file keeps its fractions and dp sizes, so a pad
edited on a notched phone is the same pad on one without a notch.

A control is only ever shrunk, never grown, and never below 44 dp. Positions
are clamped so the whole circle (plus the touch slack) stays inside the safe
rectangle, which is what stops a button landing under a punch-hole camera or
the gesture bar.

## Saved layouts (slots)

Five numbered slots plus as many named layouts as the player makes, in
`LayoutStore`. A slot's file name is derived and fixed
(`controls_slot_3.json`); the name the player typed lives *inside* the layout
file, so renaming never renames a file and the list shows what was typed. A name
is sanitised only to derive an id, and the id can never contain a dot or a path
separator.

The old `controls_profile_*.json` files are folded into slots on first use, with
the name recovered from the file name. Saving over an existing slot asks first;
duplicating never lands on top of another pad.

## Import and export

`LayoutEnvelope` wraps a layout with `format: "pes17-controls"`, an envelope
version, a name, the app version, the creation time and the device size. Import
refuses: a file over 512 KB, anything that is not JSON, the wrong format tag, a
newer envelope, a newer layout version, no controls, or more than 64 controls.
A rejection names the reason and changes nothing.

Export goes through the Share Sheet (a cache file handed out read-only by the
app's `FileProvider`) or, on import, through the system document picker — the
app never needs a path it does not have permission for.

## One haptics switch

`HapticsPolicy` is the only place that decides whether a buzz may happen, and
`Haptics` is the only thing that buzzes. The pad's ticks, the compound
commands, the skill wheel and the match's own rumble all read the same switch,
which is why turning haptics off actually turns all of it off. A phone with no
motor still gets control ticks (the view's haptic feedback) but not rumble.

## OFF controls in the editor

A control switched off is not drawn in play. In the editor it is drawn at
exactly 30% (`ControlOffState.OFF_ALPHA`), with its press glow forced to none,
and with a red `#D32F2F` rounded **OFF** pill under it — the badge is above the
selection ring, so a selected off control still reads as off. The visibility
switch is labelled **On/Off**.

## Latches: the jockey button and the two toggles

A hold ends when the thumb lifts; a latch does not. Three controls latch, and
all three do it through the same state ([TouchClaims]): what is down is kept
beside the control's id, so no finger has to stay on it.

- **JCK (jockey)** is a left trigger with a switch on it: one tap holds LT, the
  next lets go. It draws as LT does, and carries the latch halo while it is on.
  Hidden until the editor turns it on.
- **TG1 / TG2** are custom latches: bind one to any bit with **Change binding**
  and it holds that bit until the second tap. Unbound, they hold nothing, which
  is why they ship hidden and empty.

While a latch is engaged the control keeps a bright ring just outside its rim
and a dot on its shoulder, in one accent colour for every toggle, so "on" looks
the same wherever it is. Everything lets go together: a pause, a reset, a control
being reset, and a stance flip all clear the latches, so a held trigger can never
outlive the pad it was set on and be invisible to the player. The OFF state is
unchanged -- an off control is still drawn at 0.30 with no glow and its badge,
latch or no latch -- and the halo is not drawn for an off control at all, since a
ring is a glow and an off control sends nothing to justify one.

## Team mentality: ATTACKING and DEFENSE

Two stacked glass pills, `mentality_atk` above `mentality_def`, both on the pitch
only (`PhaseMask.MATCH`). Green tint and a thin green border on the upper one, blue
on the lower, each with a white arrow and word over a mostly see-through body so
the pitch stays readable. Both are ordinary layout controls: they move, resize,
rename and save like everything else.

One tap sends **two presses of one d-pad arm**, a beat apart -- up twice raises the
mentality, down twice lowers it -- which is the title's own gesture, played through
the same `MacroSequencer`/`SwipeSequence` queue the compound swipes use (press at
0 ms, clear at 50, press at 100, clear at 150). Nothing is held, so no thumb can
leave a direction down, and the tap is read on the **lift**: holding one of them
sends nothing at all until it is let go, which is why a hold cannot repeat the
sequence.

`MentalityTaps` (PadGestures.kt) is the second guard. A tap that lands while a
sequence is still playing is **dropped**, not queued: two overlapping sequences
would be four presses and two mentality steps, which is a change the player never
saw themselves ask for. The lock is `SEQUENCE_MS + 120 ms`, and every cancellation
path -- a pause, the editor, a phase change -- resets it. `MentalityTapsTest` pins
all of it without a clock.

## The two tactical five-way buttons (SW1, ADV)

Same five actions as a spare -- four swipes and a centre tap -- on a control
sized for a thumb, with the title's tactical commands already bound:

| | SW1 (tactics) | ADV (advanced instructions) |
|---|---|---|
| Up | D-pad up: next preset tactic | LT + D-pad up: attack 1 |
| Down | LB + D-pad down: quick tactics | LT + D-pad down: attack 2 |
| Left | double-tap D-pad down: level down | LT + D-pad left: defence 1 |
| Right | double-tap D-pad up: level up | LT + D-pad right: defence 2 |
| Centre | custom slot (unbound) | custom slot (unbound) |

Quick tactics has no arm of its own in the title's pad, so it rides the nearest
one that does -- LB with the down arm, the modifier family the rest of the pad
uses -- and is one tap in the editor to move. The centre tap is the fifth row of
the swipe-binding dialog (**Centre tap**) and starts empty on both.

They inherit everything the pad's swipes already do: the rim chevrons (faint
where nothing is bound, solid where something is, white under the thumb that is
travelling that way), the tapered trail with its arrowhead, the direction-lock
haptic, and the corridor warning in the editor. They hold nothing themselves, so
nothing is sent until the thumb lifts.

## Input safety and the cost of a frame

**Holds are counted by source, not overwritten.** `HoldMixer` keeps one mask per
source -- `PHYSICAL_TOUCH`, `JOCKEY_TOGGLE`, `TG1_TOGGLE`, `TG2_TOGGLE`,
`MACRO_SEQUENCE` -- and the state pushed to the title is their union. Each source
states the whole truth every frame, so no bit can be lifted by a source that never
held it: SW2's `LT + arm` sequence ending cannot release the LT the jockey has
latched, and two sources on one button both have to let go before it comes up.
A latched spare or button has no source of its own and counts as the player's own
hold, so it ends with the pad.

**Compound sequences are queued, not raced.** `MacroSequencer` is a FIFO of
absolute due times. A flick that arrives while another sequence is still playing
is queued behind it -- the previous one finishes, a 50 ms gap passes, and then the
next begins -- so the title sees the commands in the order they were flicked and
never two half-sequences interleaved on the d-pad. Every beat in a sequence is the
same 50 ms dwell, which is two or three polls at the title's frame rate. One timer
drives the whole queue.

**Swipes on the tactical buttons use their own cone.** `SwipeClassifier` takes a
per-gesture dominance, so SW1/SW2 accept a flick anywhere inside 45 degrees of an
arm (`CARDINAL_DOMINANCE`), while an action button keeps the pad's 1.30 rule and
sends nothing for a diagonal. A leaning tactical flick therefore fires the arm it
leans towards instead of nothing (or, worse, its neighbour).

**Nothing measured twice.** Label widths are measured once per string at a
reference text size and scaled from that ratio, and a control's fitted pixel
geometry is cached against the inputs it was derived from (fraction, size, stance,
window, insets), so a frame does no fitting arithmetic per control. Finished swipe
trails are pruned once a frame rather than only where they happen to be drawn --
a trail whose control is no longer on screen used to keep the animation loop
asking for frames for the rest of the match -- and the d-pad's idle loop stops
outright while an arm is held and once it has faded out.

**Layouts are written atomically.** `LayoutStore.writeAtomically` writes to a
sibling `.part` file, flushes it, and renames it over the target; if the rename is
refused the target is removed before the move is retried, and the temporary never
survives a failure. A crash mid-save leaves the previous layout readable, never a
truncated one.

## Reading the pad in logcat

The overlay writes what it is sending to the title, so a stick that does nothing
or a flick that never became a shot can be seen from a phone instead of
guessed at. The tag is `PES17.Touch`:

```
adb logcat -s PES17.Touch
```

One line per pushed state names both stick throws as they are sent (after the
deadzone and curve) and every bit in the state, plus the two analogue triggers:

```
axes l=(+0.62,+0.00) r=(+0.00,-0.31) buttons=0x0100 LT=0 RT=0
```

A thumb that is moving is thinned to two lines a second (`AXIS_GAP_MS`), which
keeps a sixty-hertz stream readable; a bit that changes is printed at once,
because a press that begins and ends between two of the title's polls is the
frame a dropped shot hides in. A frame with nothing new prints nothing.

Each finished swipe gets its own line, including the ones that send nothing --
silence on the pad looks the same as a tap otherwise:

```
swipe shoot down -> LT+0x4000
swipe pass none -> nothing
```

So a dead stick shows centred axes while the thumb is on it, a dropped shot
shows its swipe line with no matching `buttons=`/`LT=` change after it, and a
title that misses a steady throw shows the axes arriving as expected. Nothing is
logged on the touch events themselves, so the rate is bounded by the pad's own
pushes.
