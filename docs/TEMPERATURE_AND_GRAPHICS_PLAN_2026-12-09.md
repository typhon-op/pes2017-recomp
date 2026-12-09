# PES 2017 Android (tfix21) — Temperature Limit, Graphics Comparison and Consolidated Improvement Plan

**Status:** planning and investigation only. No source, UI, engine, APK or commit
was changed. Nothing here is an implementation.

**Repository:** `typhon-op/pes2017-recomp` — branch **`tfix21`**, HEAD **`1d96a25`**.

**Date:** 2026-12-09.

## Competitor reference used

| | |
|---|---|
| Filename | `PES-2018-PORT-ANDROID-VM-GAMEDROID-1.0-06.12.1803.apk` |
| Size | 134,399,798 bytes |
| SHA-256 | `2825a342abc49ec3cdc280269c559b5ba9f0a38a44894175d441f8716556a088` |
| Package | `com.pes2018.port`, versionCode 489243 |
| Source | the Dropbox link given in the request (`dl=1`) |

It is a PES 2018 application and is used **only** as a feature and implementation
reference. Our engine is not replaced by it.

## How to read this document

1. **Part 1** — the Temperature Limit design: setting, sensor order, policy,
   first performance audit, test plan.
2. **Part 2** — the `vkDeviceWaitIdle` risk: what one scene-scale move really
   costs, four ways to retire render targets, the recommended deferred scheme.
3. **Part 3** — the competitor APK, internal resolution and FPS limits, the
   black-texture investigation, shadows, drivers, the landscape dashboard, the
   consolidated Temperature Limit, the audit and the test plan.

Every number is either read from a file or absent. No benchmark is invented and
no performance improvement is claimed.

---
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

### 2.1 The scale path, verified line by line (round 2, 2026-12-09)

This closes the first open question of part 3: what the eight menu values really
do. Every step below was read in the current tree.

1. **Menu to preference.** `GraphicsOptions.INTERNAL_SCALE` is
   `{50, 75, 100, 125, 150, 175, 200, 300}`; `Prefs.renderScale` stores the
   percent.
2. **Preference to switch.** `GameActivity.applyOptions()` sends
   `PES17_SCALE = String.format("%.2f", prefs.renderScale / 100.0)`, so 50 ->
   `"0.50"` and 150 -> `"1.50"`. This happens once, before the runtime starts
   (`nativeSetOption` is `setenv` only, `jni.cpp:349`).
3. **Switch to engine value.** `env::Real("PES17_SCALE", 1.0)` ->
   `vk::scale::Requested()`: clamp to 0.5-3.0, `round(asked/0.25)*0.25`.
4. **Half-step substitution.** `Select()` then, if the value is exactly 0.5 or
   1.5, moves it one quarter toward 1x (0.5 -> 0.75, 1.5 -> 1.25) and sets
   `halfStep`. Commit `b11aaab` introduced this; its message records the device
   evidence: "from kick-off the pitch and every player are black while the
   interface draws normally", with every resolve and write-back reported clean at
   1.5x. That is the exact source state behind the black-texture reports, and it
   is **older than the workaround**.
5. **Image-limit substitution.** Above 1x, `Select()` also lowers the value by a
   quarter until `4096 * scale <= maxImageDimension2D`. On a 4096-pixel device
   that takes 1.25 and above back to 1.0; the flag is `supported`, not
   `halfStep`.
6. **What the engine draws.** `g.scale = applied`, and
   `HostOf(guest, surfaceScale) = HostSize(guest, surfaceScale, g.scale)`: **every**
   image extent, every
   resolve copy, every rectangle and every write-back is multiplied by the
   applied scale (`renderer_state.h:634-644`, `scale_math.h`). `surfaceScale` is
   the scene scale, and only for surfaces at least 1152 title pixels wide
   (`SceneScaleFor`, `renderer_state.h:662`).
7. **What Android shows.** `GetScaleInfo()` reports `requested`, `applied`,
   `width`, `height`, `maxImageDimension`, `supported`;
   `NativeBridge.nativeScaleReport()` reads it, and `SettingsActivity` shows
   either
   "N — Applied" or "N (this run draws M)". The app therefore **does disclose**
   the drawn scale, but the menu option still reads 150 %, and the engine does
   not tell the app **why** (half step or image limit), because `ScaleInfo` has
   no field for it.
8. **Presets, saved values, in-match changes.** Presets set the scene percent
   and, only in `LOWEST`, pin the internal scale to 100 % (`DeviceProfile.kt`),
   so no preset sends 0.5 or 1.5. A saved percent is always one of the eight. An
   in-match change is not possible: the switch is read once at start. So the
   substitution affects exactly one path: the player choosing 50 % or 150 %.

**Answers to the four questions.** The substitution exists because those two
scales once rendered a black pitch and black players on a device. Android does
show the drawn scale beside the request, but not the reason, and the option
itself still says 50 % or 150 %. The value that reaches the renderer is the
quarter-rounded request; the value that sizes render targets is the **applied**
value after both substitutions. Presets and saved values behave like the menu;
in-match changes do not exist.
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
  4096 tall **in title pixels**, then `MakeImage` multiplies by the scale
  (`HostOf`). A 3328-row surface therefore asks for 4992 rows at 1.5x. This is
  arithmetic, not a confirmed failure; see the limit check below.

**The 3328 x 1.5 claim, checked.** The arithmetic is right: 3328 * 1.5 = 4992.
What it needs to fail is `maxImageDimension2D < 4992`. The common mobile GPUs
expose 8192 (Mali-G52 class) or 16384 (Adreno 650 class), and the engine already
reports the real value at start, in its own warning that names the limit. So
this can only be the cause on a device whose
limit is below 4992, and it cannot explain a failure at 0.5x at all (3328 * 0.5
= 1664). **H1 is therefore downgraded: possible on a few devices, not the
explanation for both half steps.** The first device log must print
`maxImageDimension2D`; that one number decides it.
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
| H1 | A surface's scaled extent passes `maxImageDimension2D` at 1.5x (the 3328-row crowd atlas, 4992 rows), and the failed allocation is skipped silently | it needs a device limit below 4992, and it cannot explain 0.5x (1664 rows) | print `maxImageDimension2D` and log every `MakeImage` failure with its size; `PES17_DUMP_TARGETS` at 1.5x. **Downgraded, not the likely cause** |
| H2 | At 0.5x, a small surface rounds below the size the title samples, so a fetch reads a texel the resolve never wrote (the `exact` corner copy path) | 0.5 halves every small size; 0.75 keeps more | `PES17_TRACE_DRAWS` on the first frame that bounces; compare the resolve copy sizes |
| H3 | A resolve copy's scale disagrees with the draw's scale for one pass, and the shader's inverse-scale factor makes the sample land outside the image | scale is uniform, but 0.5 and 1.5 are the two where the *inverse* factor is exactly 2 or 2/3 | `NoteCopyScale` already logs it: run at 0.5/1.5 with logging on |
| H4 | Half steps hit a depth/stencil resolve path (multisampled scene at 2x/4x) whose rectangle rounding leaves the scene's resolve empty | the world pass is the multisampled one, and it is what goes black | `PES17_DUMP_TARGETS`, then read the depth and colour twins |
| H5 | Something in the app sends a value the engine rounds unexpectedly (e.g. a preset writing 0.5 while `sceneScaleExplicit` is false) | the failure is reported per label, not per scale | read `renderer: PES17_SCALE=` and `PES17_SCENE_SCALE=` in the log |

### 3.1 Required behaviour, and the evidence that would decide the cause

**Required behaviour.** Every one of the eight scales must draw players, pitch,
stadium, crowd and interface correctly, and the engine must either draw the
scale the player chose or refuse it with a visible reason. A scale that is drawn
as another scale is not supported, whatever the menu says. FPS and thermal rules
may lower the *scene* scale, never the internal scale, so they can never hide a
rendering defect.

**Why the cause is still open, stated plainly.** The only device evidence on
record is `b11aaab`'s: black pitch and players, normal interface, all resolves
and write-backs reported clean. That is consistent with "the scene drew but its
result was not visible", and it rules out a failed resolve *reporting*, but it
does not distinguish a scene that never drew (viewport, scissor, skipped draws)
from one that drew into a surface that reads black. No hypothesis above has
device evidence yet, and H1 has just been weakened by arithmetic.

**The evidence that would settle it**, cheapest first:

1. **Device limit.** One number from the current build's log:
   `maxImageDimension2D`. It kills or confirms H1 and fixes the matrix's `*` rows.
2. **Skip counts at each scale.** The renderer already counts draws skipped by
   reason. Compare the counters at 0.5 / 0.75 / 1.5 / 1.25 on the same scene. A
   jump in "render target allocation" points at H1; a jump in scissor/viewport
   reasons points at H4; no jump at all points at sampling (H2, H3).
3. **A reproduction switch.** A test build with `PES17_SCALE_NO_HALFSTEP=1` that
   draws the raw half step. Without it the defect cannot be reproduced on the
   current build at all, because the current build never draws 0.5 or 1.5. This
   switch is diagnostic only and is not shipped on by default.
4. **Target dumps at the two scales.** `PES17_DUMP_TARGETS` on the reproduction
   build, on the first frame that goes black: the scene colour, its depth, its
   twin and the resolve copy. That says whether the pass wrote anything and
   whether the copy sampled the right image.
5. **Draw trace of one black frame.** `PES17_TRACE_PASSES` plus
   `PES17_TRACE_DRAWS` for a handful of frames: pass sizes, scissors, viewports,
   and which target each went to.

Until those five exist, the plan treats the black scene as **an unresolved
defect with a working workaround**, not as a known bug with a known fix.

**What the competitor adds, and what it does not.** Their `PES_RENDER_SCALE` is
applied with a minimum target pitch and a scale filter, and they can turn
"scaled textures" off (`PES_NO_SCALED_TEXTURES`). That is a real architectural
difference and the best lead for a *fix design*: keep guest-visible pitch and
scale only what is drawn. It is not proof of our cause, and it is not proposed
as a rewrite until the five pieces of evidence above exist — rewriting the
scaler to match theirs would be a much larger change than finding our own bug.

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

### 8. The 32-entry / 64 MB retirement limit, resolved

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
- **Why 32 entries was enough, and why 64 MB was not.** At 1x a full-frame
  scene surface is 1280x2048 RGBA8 = 10 MB, plus the same as depth; at 2x it is
  2560x4096 = 42 MB each, and at 3x 3840x6144 = 94 MB each. **One retired
  generation at 3x can exceed 64 MB by several times**, so a 64 MB cap would be
  hit by the first move on a device that allows it. The revised rule is: the
  byte cap is `max(64 MB, 1.5 x the live target bytes)` with a hard ceiling of
  512 MB, and a record larger than the cap is retired on its own (it is allowed
  to exceed the cap, it is simply the only entry until it clears). The entry cap
  stays at 32, which is far more than a 3 s cooldown can produce.
- **Proof obligations for "nothing is destroyed while referenced".** Each is a
  property of the code, and each has a test:
  P1 only the consumer thread mutates `g.targets` and the retirement list;
  P2 the recorder has made every call naming the image (`vk::record::Done`);
  P3 the GPU has finished the submission that names it (slot serial, fence);
  P4 the legacy framebuffer cache is cleared and texture-cache sets that bind a
  retired view are retired (`InvalidateFramebuffers`, `ForgetSets`);
  P5 the presenter only ever reads the present images, never a retired target;
  P6 the capture and dump paths submit and wait before reading (`Submit(true)`),
  so no pointer leaves their call;
  P7 no `Target*` is stored beyond the draw or the call that took it;
  P8 the flush never waits and the caps only postpone a new transition;
  P9 on device loss nothing is destroyed: `OnDeviceLost` ends the run.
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
bookkeeping: entry cap, byte cap, `max(64 MB, 1.5 x live)` rule, ordering,
backpressure, one oversized record), an `ImageOptions` test for the new shadows
row and the Native entry, and a dashboard/theme contrast test.

**Resolution verification matrix.** Arithmetic from the verified formula
(`round(guest * surfaceScale * applied)`, `HostSize` floor of 1), for the two
surfaces whose title sizes are known from the source and `docs/performance.md`:
the frame (1280x720), the scene colour+depth (1280x2048), and the crowd atlas
(3328 rows; its width is not recorded anywhere I could read, so its row count is
the column that matters). "Drawn" is what the engine actually uses.

| UI | Requested | Rounded | Drawn (this tree) | Why | Frame | Scene 1280x2048 | Atlas 3328 rows | Image limit needed above 1x |
|---|---|---|---|---|---|---|---|---|
| 50 % | 0.50 | 0.50 | **0.75** | half step | 960x540 | 960x1536 | 2496 | - |
| 75 % | 0.75 | 0.75 | 0.75 | - | 960x540 | 960x1536 | 2496 | - |
| 100 % | 1.00 | 1.00 | 1.00 | - | 1280x720 | 1280x2048 | 3328 | - |
| 125 % | 1.25 | 1.25 | 1.25* | image limit may step it to 1.00 | 1600x900 | 1600x2560 | 4160 | 5120 |
| 150 % | 1.50 | 1.50 | **1.25** | half step | 1920x1080 | 1600x2560 | 4160 | 6144 |
| 175 % | 1.75 | 1.75 | 1.75* | image limit may lower it | 2240x1260 | 2240x3584 | 5824 | 7168 |
| 200 % | 2.00 | 2.00 | 2.00* | image limit may lower it | 2560x1440 | 2560x4096 | 6656 | 8192 |
| 300 % | 3.00 | 3.00 | 3.00* | image limit may lower it | 3840x2160 | 3840x6144 | 9984 | 12288 |

\* unless `maxImageDimension2D` is smaller, in which case the documented
step-down applies. Two rows follow from this table and must be checked on a
device: at 300 % the atlas needs **9984 rows**, which exceeds an 8192-limit
device; at 200 % it needs 6656. So "3x works" and "2x works" are claims about
specific devices, not about the engine.

All scales use the same formats: colour `R8G8B8A8_UNORM` or
`A2B10G10R10_UNORM_PACK32` (`renderer_targets.cpp` `ColourFormatFor`), depth
`D24_UNORM_S8_UINT` or `D32_SFLOAT_S8_UINT` (chosen from the device), and the
title's 2x/4x surfaces are multisampled when the device can resolve depth.
Resolve and presentation sizes are the frame's size at 1:1 (the present image is
`presentWidth x presentHeight`); every resolve copy is sized like its source
surface. **Allocation results, framebuffer completeness and skip counts are not
verifiable from source**: they are one line each in a device log, and the test
below records them.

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

Next steps, in order, all still unimplemented. Steps 1-2 are evidence, 3-6 are
code, 7 is the dashboard, and each step depends on the one before it. The
first-launch installation screen (part 4) is a **separate track**: it touches no
engine code, so it can start before step 1 and run beside it.

1. **Evidence first.** Run the current build at 50 / 75 / 100 / 125 / 150 % on
   the phone that reported the black scene; record `maxImageDimension2D`, the
   drawn scale, the skip counters and a CAPTURE screenshot of each.
2. **Instrument, do not fix.** Add the `MakeImage` failure log with the requested
   size and the device limit, and the diagnostic `PES17_SCALE_NO_HALFSTEP=1`
   switch. Reproduce the black scene at 0.5 and 1.5, then take the dumps and
   traces of 3.1. Only now is there a named cause.
3. **Fix the named cause**, with the eight-scale screenshot test as the gate.
   Remove the `halfStep` substitution one scale at a time, only after that
   scale has drawn correctly on a device.
4. **Deferred retirement** (part 2, with this round's proof obligations P1-P9
   and the revised byte cap). It has no dependency on the black-texture work and
   can be reviewed in parallel, but it lands before step 5.
4. Implement part 2's deferred retirement and its three invalidation calls.
5. **Temperature policy** (part 1) on top of step 4. It depends on retirement:
   a temperature-triggered move would otherwise idle the device mid-match.
6. **Rename the vertex-shadow row**, then investigate the real shadow toggle with
   a capture of the shadow passes. Do not add the toggle before the capture.
7. **The landscape dashboard**, themes and background: the only part that touches
   no engine code, so it can ship on its own and does not wait for any of the
   above. Driver validation and its status row go with it, in the same UI round.

**Blockers.** (a) No device run has been recorded for this plan, so every visual
and performance statement above is a prediction. (b) The black-scene cause needs
step 2's reproduction build. (c) The crowd atlas width and the real device
`maxImageDimension2D` are needed to finish the matrix's `*` rows. (d) The cost of
one allocation set is unmeasured. None of these blocks the dashboard work.

Nothing in this section is a measurement, and no performance claim is made.


## Part 4 (2026-12-09, round 3): the first-launch installation screen, in landscape, redesigned (planning only)

New requirement from the project owner. Planning only: no layout, string,
manifest or installation code is changed by this document.

### 1. The screen this task is about

It is `InstallActivity` with `EXTRA_REQUIRED`, opened from `HomeActivity` when no
game is installed. It is the only page before any game file exists, and its
layout is `res/layout/activity_install.xml`. Today it is a vertical strip of
cards inside a `ScrollView`, opened with `screenOrientation="fullUser"`, so it
follows the phone's rotation.

**The reference screenshot arrived (round 4).** It is one tall capture made of
three bands of the same page scrolled by hand, taken on a phone in portrait. It
shows the page's real hierarchy and its button style. It also shows two layout
defects that the redesign must fix, and one thing that is not the app at all.

Every statement below is marked with where it comes from:
[**S**] seen in the screenshot, [**D**] a decision this plan takes, [**O**] still
open and needing a check.

What the screenshot shows, in order, top to bottom [**S**]:

1. The page title "Install the game files", bold and left-aligned, then a grey
   two-line hint under it (`install_game`, `install_hint`). In the capture the
   title sits under the status bar, and the hint's last words run past the right
   edge ("...and the .cpk").
2. A wide card with **LANGUAGE** in small bold capitals, the grey
   `install_language_hint` under it, and **English** at the right in blue italic,
   with a hairline under the row.
3. The section label **CHOOSE HOW TO INSTALL** in small grey capitals.
4. A card whose inner box is outlined: a blue ring radio mark, then "Disc image
   (.iso)" in bold, then the grey hint, then **two stacked full-width blue
   buttons** - "CHOOSE WITH THE FILES APP" and "BROWSE THE PHONE'S STORAGE".
5. A second card: a solid blue folder icon, "Extracted game folder" in bold, the
   grey hint, then one blue button, "COPY AN EXTRACTED GAME FOLDER (NO PERMISSION
   NEEDED)".
6. A pale status strip: "Nothing chosen yet." (`no_source`).
7. A full-width **INSTALL** button, grey and disabled until a source exists.

What is not the app [**S**]: small triangle, dot and square marks repeat down
the right margin of all three bands, at different heights in each. They are the
capture tool's overlay. Do not copy them, and do not treat them as a scrollbar.

Two defects to fix, not to copy [**S**]: text is clipped at the right edge, and
content scrolls under the status bar. Both are acceptance criteria below
(A13, A14).

### 2. Orientation: landscape, for the whole flow

| Screen | Now | After |
|---|---|---|
| `InstallActivity` | `fullUser` | `sensorLandscape` |
| `FileBrowserActivity` (Browse from this page) | `fullUser` | `sensorLandscape` |
| `dialog_language` and `InstallCompleteDialog` | follow the page | follow the page (landscape) |
| `HomeActivity`, settings, dashboard | `fullUser` | **unchanged** |

Keep `configChanges="orientation|screenSize|screenLayout|keyboardHidden|uiMode|density"`
on the activity: the lock means no rotation, and the list keeps the install
running through a density or locale change. Use `sensorLandscape`, not
`landscape`, so the player may put the phone down either way round.

**The one real risk.** `InstallActivity.onDestroy` cancels a running install and
closes the copy stream. Locking the orientation removes rotation-driven
recreation, but a locale change still recreates the page by design
(`Localization.ensure` + `AppCompat`), and the language row is disabled while
busy, so a running install cannot be torn down that way either. The redesign
must not add any other recreation path, and the acceptance test below checks a
running install across a screen-off/wake and a language row tap while idle.

### 3. The visual design, from the screenshot

**The direction changed, and this is why.** Round 3 proposed the crystal
material. The screenshot shows the real page: **flat white, pale grey cards and
vivid blue buttons with a hard dark outline and an offset pale-blue shadow**.
That is the look to build. The crystal material stays where it already is - the
completion card (`bg_install_card`) and the driver page - so the installer's last
screen hands over to the same product. Do not paint the installer crystal blue.
[**S**][**D**]

**Colour.** Sampled by eye from the capture; treat each hex as approximate until
A5's measurement confirms it [**S**][**O**]:

| Token | Light | Dark | Used for |
|---|---|---|---|
| page | `#FFFFFF` | `#0A1120` (`pes_page_dark`) | the page behind everything |
| card | `#F5F7FA` with `#E3E7EE` 1 dp rim | `#101A2B` with `#22314A` | the LANGUAGE card, the two source cards |
| inset | `#FFFFFF` with `#DFE4EC` 1 dp rim | `#0C1524` with `#1E2B40` | the outlined box inside the ISO card |
| ink | `#111318` | `#E9EEF6` | titles, button labels |
| hint | `#6B7280` | `#9AA7BC` | the grey explanations |
| accent | `#1B6FE8` | `#2F86FF` | buttons, radio ring, folder icon, the language value |
| accent pressed | `#1359C4` | `#1F6BD6` | a button under the finger |
| button edge | `#101418` | `#04070C` | the 1.5 dp outline on every blue button |
| button shadow | `#BBD5F7` | `#12325C` | the offset block behind a blue button |
| disabled | `#8A8F9B`, white label | `#3A4250`, `#8C97A8` label | INSTALL before a source |
| error edge | `#DC0014` (`pes_red`) | `#FF7A8A` (`pes_red_light`) | the error panel |

The vivid blue is the one strong colour on the page; nothing else competes with
it. That is what makes the page read as a game installer and not as a settings
list [**S**].

**Geometry.** Page margin 16 dp; card padding 14 dp; 14 dp between cards; 10 dp
between a card's two buttons. Corner radius 4 dp on cards, 2 dp on buttons - the
screenshot's corners are close to square, so a rounded-pill look would be wrong
[**S**][**D**]. Cards are full width inside the margin.

**Composition, and what it becomes in landscape.** The screenshot's stack is a
single column in a portrait window. In landscape the same stack is kept, in the
same order, as the **left column at 640 dp maximum**, and the space beside it
becomes a summary rail:

- **Left column (56-64 % of the width, capped at 640 dp).** Title, hint, LANGUAGE
  row, CHOOSE HOW TO INSTALL, ISO card with its two buttons, folder card with its
  button, the `all_files` permission row, the `source` status strip, and INSTALL
  at the foot of the column. This is the screenshot, unchanged in order [**S**].
- **Right rail (the rest, hidden below `sw600dp`).** A slim brand panel: "PES
  2017" wordmark, "GAME FILES", the three-step indicator (1 SOURCE, 2 COPY,
  3 KICK OFF) with the current step in the accent, and the free-space line. It
  is new [**D**] and it is what makes the page feel designed rather than
  stretched; it holds no control.
- **Bottom bar.** INSTALL sits at the foot of the left column, not across the
  whole width: across the whole width it would be a 1200 dp button on a tablet
  [**D**]. `cancel` appears beside it at 25 % width while busy.

**Buttons, exactly.** Every blue button is a `layer-list` of two shapes:

1. the shadow: the shadow colour, inset 6 dp from the left and 6 dp from the top,
   so it shows along the right and bottom;
2. the face: the accent fill, 1.5 dp `button edge` stroke, 2 dp radius, with
   left and top padding that keep the label centred in the face.

The label is `sans-serif-condensed`, 15 sp, bold, italic, all caps, white, 0.04
letter spacing, centred, one line, with 12 dp horizontal padding so a long
translation wraps to two lines instead of being cut [**S**]. Minimum height
52 dp (the screenshot's buttons are about that), INSTALL 56 dp. Drawables:
`bg_install_primary` and `bg_install_primary_pressed`, plus
`bg_install_disabled` for INSTALL [**D**].

**Icons.** The ISO card's radio mark is a 24 dp ring: 2 dp accent stroke, 8 dp
accent dot when selected, empty ring when not. The folder card's icon is a solid
accent folder, 24 dp. Reuse `ic_install_iso` and `ic_install_folder` if their
shapes match the capture; otherwise add `ic_install_radio` and keep the existing
two as the card glyphs [**S**][**O**]. Both stay decorative
(`importantForAccessibility="no"`); the card title is the name.

**Typography.** `sans-serif-condensed` throughout [**S**]: page title 28 sp bold,
section label 12 sp bold all caps with 0.06 letter spacing, card title 18 sp
bold, hint 13 sp with 1.35 line spacing, language value 16 sp bold italic in the
accent, button label 15 sp bold italic all caps, status strip 13 sp regular,
INSTALL 17 sp bold all caps. No new font asset.

**States**, in the order the page shows them:

| State | What the player sees |
|---|---|
| Idle, no source | Cards lit; INSTALL grey and flat; status strip reads `no_source`; step 1 lit |
| Source chosen | The path in the status strip, ellipsised in the middle so the drive and the file name both survive; INSTALL blue with its shadow |
| Copying a document | Both source cards hidden as today; progress stage in their place: the size being copied, a 4 dp accent bar, `cancel` at 25 % width |
| Installing | Progress stage with the file name and percent from `nativeInstallProgress`; the bar's fill is the accent, its track the card colour |
| Waiting for permission | The `all_files` row stands alone with one line of explanation and one button; the source cards stay visible and enabled |
| Error | An inline panel with a 2 dp `error edge` left border and the existing message; the existing dialog still shows; INSTALL usable again |
| Complete | The existing `InstallCompleteDialog` card, crystal, unchanged in content, KICK OFF and CLOSE |

**Motion.** Pressing a blue button moves its face 2 dp right and 2 dp down into
its shadow and the shadow disappears, 90 ms, which is the sticker press the
outline style implies [**D**]. Nothing else moves. No looping background
animation. Respect the system animator duration scale.

**Selection and focus.** Mandatory, because this is the first page a controller
player meets: a focus ring of 2 dp `#0A2A5C` inside the button face, and for the
cards a 1 dp accent rim. The radio mark is the card's selected state.

**Crystal material, superseded.** The paragraph that followed in round 3 - reuse
`pes_crystal_page_top` to `pes_crystal_page_bottom`, `bg_crystal_panel` and
`pes_crystal` `#6FE9FF` for the whole page - is withdrawn for `InstallActivity`
by the screenshot. It still applies to the driver page and `bg_install_card`.

### 4. Size and aspect adaptation

The screen must work from a 320 dp-tall landscape window (a small phone in
split screen) to a tablet at 2.2:1. Rules:

- The left column is a `ScrollView` that fills the height; INSTALL is pinned at
  its foot, so it is never below the fold.
- No fixed card heights. The cards grow with text; the column scrolls instead.
- The column is capped at 640 dp. On a wide tablet the rail takes the surplus;
  the buttons never become wider than 640 dp.
- The window's insets are applied as padding to the page root (`fitsSystemWindows`
  or an insets listener), so the title is never under the status bar and no
  button runs under a cutout: the two defects the screenshot shows.
- Above `sw600dp` the rail shows the step indicator and the free-space line;
  below it, the rail is gone and the column is centred.
- Long translations (German, French, Indonesian) are the test, not English.
- Support font scale 1.0-2.0: at 2.0 the page must still scroll, not clip.
- Support RTL (`supportsRtl` is already true): the rail moves to the right, the
  step arrow points the other way, and the source cards' icons mirror.

### 5. What must not change

This is a visual and layout change. The contract, by id, is exactly the
controls the class binds today:

| Id | Function that must survive |
|---|---|
| `language_row`, `language_value` | `LanguagePicker.show`, `refreshLanguage`, `Prefs` persistence |
| `pick` | `ACTION_OPEN_DOCUMENT`, `importDocument`, the size/free-space warning |
| `pick_folder` | `OpenDocumentTree`, `importTree`, `default.xex` hash check |
| `choose` | `FileBrowserActivity`, `useSource`, `EXTRA_PATH` |
| `all_files` | `GameFolder.accessIntent`, the legacy permission prompt, its GONE/VISIBLE rule |
| `source` | `no_source` / `chosen` text |
| `begin` | `updateBegin` gating, the 7 GB check, `nativeInstall` |
| `progress`, `progress_text` | `nativeInstallProgress` polling every 250 ms, `installing`, `copying*` strings |
| `cancel` | `nativeCancelInstall`, stream close |
| `back_button` | the back callback, the "install still running" dialog, `finishAffinity` when required |

Not to be touched at all: `runtime/install/install.cpp`, the `game/` target
path, `default.xex` and `.cpk` assumptions, `Prefs.gameDirectory`, the manifest
permissions, `GameFilesInstallActivity` and `PatchImportActivity` (a different
flow), and every string key. New strings may be added; none may be removed or
renamed.

### 6. Order, files, and what is deliberately out of scope

1. Add the landscape variant of `activity_install.xml` (same ids, same order of
   focus) and the drawables the design needs: `bg_install_primary`,
   `bg_install_primary_pressed`, `bg_install_disabled`, `bg_install_inset`,
   `bg_install_status`, plus `ic_install_radio` if the existing icons do not
   match the capture. No Kotlin change is required for the layout itself.
2. Flip the two manifest entries to `sensorLandscape`.
3. Optional, needs a decision: a free-space readout on the rail. It needs a few
   lines in `InstallActivity` (`StatFs`, already imported) and no new
   permission. It is not part of the visual requirement, so it is proposed, not
   planned.
4. Out of scope: the dashboard (part 3 section 6), the game's own UI, the patch
   installers, and any change to install behaviour. No new install method, no
   hidden old one.

### 7. Acceptance criteria

A1. On a fresh install the first screen comes up in landscape and stays there
through source selection, permission, copying, installing, error and
completion.
A2. All ten preserved functions work exactly as on today's build, by the same
paths, with the same strings and the same target folder.
A3. Landscape from 320 dp to 2.2:1 shows every control without horizontal
scrolling; the page scrolls instead of clipping.
A4. At font scale 2.0 and in all eight languages nothing is cut off, and no
label overlaps another.
A5. Light and Dark Mode both read correctly, with contrast at least 4.5:1 for
body text and 3:1 for large text.
A6. Every control is at least 48 dp tall, reachable by TalkBack in reading
order, and named (the two source icons stay decorative with
`importantForAccessibility="no"`).
A7. A running install survives screen off/on and does not restart; leaving via
Back still asks first and still cancels.
A8. Cancelling leaves the partial copy, and starting again carries on (the
string already promises this).
A9. Wrong game, no space and unreadable source each show the existing message
in the new error panel, and the player can try again without restarting the app.
A10. Completion still opens `InstallCompleteDialog`; KICK OFF starts the game,
CLOSE returns to the launcher, and `EXTRA_AUTO_START` still skips the dialog.
A11. The language row still rebuilds the page in the new language and the chosen
source survives the rebuild.
A12. No layout warning in logcat (`requested size ... too large`, missing
constraint) and no new `StrictMode` disk read on the main thread.
A13. No text, button or card crosses the window's right edge at any test size.
The screenshot's clipped hint and clipped "English" are the failure this
forbids; the language value must fit on one line, and the hint must wrap.
A14. Nothing is drawn under the status bar or a cutout: the title starts below
the inset, and the back strip stays visible.
A15. The ISO card shows exactly two stacked full-width buttons, Files then
Browse, in that order; the folder card shows one; none is moved into a menu.
A16. Every primary button uses the outlined, offset-shadow face; pressing moves
it 2 dp into the shadow; disabled is flat grey with no shadow. A button that
loses its outline is a failed A16.
A17. The language row is full width, shows the value in accent italic at the
right, and the whole row is the tap target.
A18. The idle state matches the screenshot's hierarchy side by side: title,
hint, LANGUAGE, CHOOSE HOW TO INSTALL, ISO card, folder card, status strip,
INSTALL - in that order, with the rail as the only addition.

### 8. Testing requirements

Manual, on a device, because this is visual: the eight languages, two themes,
font scale 1.0 and 2.0, three window sizes (small landscape phone, large phone,
tablet), one 2.28:1 window, RTL, one full install from an ISO, one from an
extracted folder, one cancel and resume, one no-space case, one
wrong-`default.xex` case. Screenshots of the idle, copying, error and complete
states go with the review, and the idle one is compared with the reference
capture at the same scale for A18. Layout Inspector for A3, A6, A13 and A14.
No automated test can judge A5 or A9's wording, but `layout` inflation can be
covered by the existing layout tests, which should be extended to inflate the
landscape variant at 320 dp, 411 dp and 800 dp heights and assert that `begin`
and `cancel` are inside the window and that no child's right edge exceeds the
parent's.

### 9. Blockers and open design questions

Resolved: the reference screenshot is now in hand, so the visual direction is no
longer blocked; the crystal-material proposal is withdrawn for this page.

Still open, and each is small:

U1. The exact accent blue. `#1B6FE8` is read from a compressed capture; the
designer should sample the original or approve the value.
U2. Italic or upright button labels. The capture looks italic; the PES HUD is
italic, so the plan says italic. One line to change if the owner disagrees.
U3. The rail. It is new, it holds no control, and it can be dropped without
affecting any acceptance criterion except A18's "rail is the only addition".
U4. Dark Mode has no reference capture. The table's dark values are derived from
`pes_page_dark` and the crystal ink; they need one screenshot review.
U5. Whether `ic_install_iso` and `ic_install_folder` are close enough to the
screenshot's glyphs, or `ic_install_radio` is needed.
U6. No device run exists, so A1-A18 are predictions, and the contrast figures in
the colour table are estimates until A5 measures them.


