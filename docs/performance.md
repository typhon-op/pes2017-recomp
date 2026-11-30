# In-match performance on the phone (Galaxy S20 FE, Adreno 650)

Measured with the `play` controller macro (Settings: CAPTURE button / `MACRO` broadcast) so every run
is the same input from game start to a match. Tools added for it:

- `files/gpu_timing` (or `PES17_GPU_TIMING=1`): GPU timestamps around every render pass; a
  `gpu:` line every 600 frames lists the costliest pass kinds (size, samples, depth) and ms a frame.
- `files/yield_tuning` ("<sleep us> <free yields>") and `PES17_YIELD_SLEEP_US`: back-off for the
  guest's `NtYieldExecution` spin loops (`runtime/kernel/yield_backoff.h`).
- `files/small_passes` (or `PES17_SMALL_PASSES=1`): render passes open over what their draws touch (a clearing rectangle is sized from its own corners, `ClearRectangleReach`). Off by default: it clipped the crowd to a rectangle.
- `files/scene_scale`, `files/no_msaa`: existing overrides.

## What was found

- The limit in a match is heat. At skin 47-48 C (thermal status CRITICAL) the GPU is held to 305-400 MHz and
  the big CPU cores to about 1.5 GHz, and fps swings 42-60 between identical runs. A cool phone ran 57-60.
- CPU: a quarter of all cycles are the guest's yield spin loops (kernel `sched_yield`) on the main thread and
  three workers. Sleeping in them cut cycles by a fifth at 100 us but cost about 6 fps (the waits are latency
  critical); a gentle variant (30 us after 20000 yields) changed nothing. Off by default.
- GPU: about 8 ms a frame in 20-22 passes. Three `960x1536` passes cost about 1 ms each and the `960x624`
  ones about 0.4 ms each. The `960x1536` surface is the scene's colour+depth at 0.75 scale, 2048 rows tall in
  the title's pixels, while the picture is 540. They began with a clear rectangle whose scissor is the whole
  surface, so passes now take their size from the rectangle's corners. The scene passes are 960x576 now
  (about 1 ms each, so most of that cost is the shading, not the load/store), total pass time fell about 20%
  (about 11-12 ms to 9-10 ms a frame), fps did not move beyond the run-to-run noise (47 vs 47, 40 vs 43),
  and the match picture in a CAPTURE screenshot looks right.
- Pipeline/shader cache writes were throttled to one in 30 s (they were every 5 pipelines, on the draw thread
  and under the pipeline-build lock): the cutscene start froze for about 5 s while a warmup compiled.

- `PES17_STREAM_TRACE=1` (or `files/stream_trace`): `stream:` lines for the title's own asset
  streaming (`runtime/stream_trace.h`): each guest file read (thread, core, file, fread ms), each
  texture first uploaded or restaged, and every 500 ms each thread's ms running and ms runnable
  (sampled from `/proc/self/task/*/stat`; this kernel has no schedstat, and a thread name is cut
  to 15 characters, so two guest threads can share one). Measured on the S20 FE, cold start: the
  loader thread (`dt*_x36.cpk` reads, 78 MB in 30 s after MatchSetup) spends 0.3 s in `fread` and
  sleeps on a futex for about 25 s of that, so streaming is paced by the game, not by the disk or
  by core starvation; `PES17_PINNING=off` changed nothing for it. Texture work on the command
  thread is small (decode+read+stage about 1.2 s for the whole session). What a player sees as
  popping is the game's own sequence of loads; the visible hitching and missing draws of a cold
  start came from pipeline builds (see the bundled shader seed in shaders.md).

## Heat cuts added 2026-10-26 (S20 FE)

Each trades a little quality or latency for less work, since heat is what limits a match. None
has had its effect on temperature measured yet (see the test below).

- **Spin waits sleep when the frame has room** (`runtime/kernel/yield_backoff.h`). A quarter of
  the CPU went to the guest's yield spin loops. With `PES17_YIELD_SLEEP_US` unset, they now sleep
  up to 100 us once they spin, but only under an FPS limit below 60 (the spin only waits out the
  limiter) or while Android reports thermal status MODERATE or worse (from the thermal listener,
  `nativeSetThermalStatus`). At 60 on a cool phone they stay plain yields, since sleeping there
  cost about 6 fps. An explicit `PES17_YIELD_SLEEP_US`, or `files/yield_tuning`, fixes the cap;
  0 turns it off. The game log's `yield:` line says which mode is on. The S20 FE still has a
  `files/yield_tuning` of `0 32` from earlier measuring, which keeps this off there.
- **Anisotropic filtering capped at 4x on Android** (`PES17_MAX_ANISO`, `texture_cache.cpp`,
  default set in `android/perf.cpp`). The title asks for up to 16x; the slanted pitch and stands
  are most of the frame. The far end of the pitch is a little softer. `PES17_MAX_ANISO=16` gives
  the old look, `1` the cheapest.
- **Frame generation** (`PES17_FRAMEGEN=1`, Settings > Graphics > Frame generation). The game
  draws 30 frames a second and the window shows a frame made from each two real ones between
  them, so the 60 Hz screen stays smooth for about half the guest and scene work. The made
  frame costs a few compute passes (0.23 ms on an M3 Pro; not timed on a phone yet) and adds one
  real frame of latency. Pitch, camera and players move at 60, and so does the ball: the
  renderer reads its exact position from its draw. What the motion search cannot follow (fast
  limbs, the ball's shadow) is shown whole at 30. The S20 FE showed 61 fps on screen with the
  game at 30 fps, and the user found the ball smooth. Design, results and what was dropped:
  [frame-generation.md](frame-generation.md).

The test still to run, on a cool, unplugged phone with the `play` macro, about 5 minutes in a
match each, temperatures from `dumpsys thermalservice` (SKIN, AP) every 10 s: 60 fps; 30 fps;
30 fps with frame generation. 30 against 60 says what halving the work saves; frame generation
against plain 30 says what the made frames cost. Note: the S20 FE dropped off USB three times
when hot and under `adb shell screenrecord`; record with the phone's own recorder instead.

## The adaptive scene scale: the heat rule and the load rule (2026-11-30, source only)

Settings > Graphics & performance: **Lower quality when hot** (`PES17_HEAT_SCALE`) and
**Lower quality when the GPU falls behind** (`PES17_LOAD_SCALE`, marked Experimental;
`PES17_DYNAMIC_SCALE` turns on both). One controller owns both --
`dynscale::Controller`, `runtime/gpu/vulkan/dynamic_scale.h`, configured in
`renderer.cpp` with `ConfigureFor(ceiling, 8, frame_rate::Limit())` -- so they cannot
fight: the heat rule only produces a *ceiling*, and the load rule moves the scale under
it. The ceiling is the player's own Match render quality (`PES17_SCENE_SCALE`) rounded to
a sixteenth, the floor is 8/16 (640x360), and the scale is counted in sixteenths of
1280x720 (12 = 960x540). Only full-frame surfaces -- 1152 of the title's pixels and up --
are drawn at it; shadow maps, effect buffers and kit compositions keep their size. All of
it needs 1x internal resolution: at 2x and 3x (`PES17_SCALE`) `dynscale::Applies` is false,
the controller is never configured, and the app dims both rows
(`GraphicsOptions.sceneScaleApplies`). With both rules off nothing runs at all.

### The two inputs, and a third one that is weaker

- **Heat** is Android's own status (`PowerManager.currentThermalStatus`, through
  `nativeSetThermalStatus`): a listener stores it in an atomic, so there is no polling, no
  temperature file and no threshold of this port's own. A status has to *hold* before it
  moves the picture, and the level it has held to is reported separately from the level the
  phone reports (`ThermalStatus()` against `PendingThermalStatus()`). The table: nothing
  below MODERATE, a quarter of the room at MODERATE, half at SEVERE, all of it from
  CRITICAL. It is a ceiling, not a target -- a GPU with no room still goes lower.
- **Load** is the render passes' own GPU clock: Vulkan timestamp queries around every pass,
  summed per frame (`renderer_frame.cpp`, `CollectPassTimings`), fed only from frames with
  ten timed passes or more. So it is GPU work, not a frame time: a match whose CPU or
  present is the limit does not lose resolution over it. On a device that cannot timestamp
  (`timestampComputeAndGraphics`) the load rule is turned off at start-up, and says so in
  the log.
- **Total frame time** is a third, weaker signal (`NoteFull`, the interval between finished
  frames, world frames only). It can never lower the scale; it can only hold a step up
  back, because a bigger picture would not give a late frame back. A window counts as late
  at 1.15x the selected target and clear again under 1.05x, and a single frame over eight
  periods is a gap -- a load, a pause -- that restarts the window instead of becoming its
  verdict.

### The windows are seconds, not frames

Every window is milliseconds turned into frames for the selected FPS limit, so a 30 fps
match decides as fast as a 60 fps one: 90 frames was 1.5 s at 60 and 3 s at 30, and a
status held a full second at 30 against half of one at 60. The pass budget is that limit's
frame period times 0.78 -- what is left is the resolve, the present and the CPU's
recording, which do not follow the scale.

| Limit | Pass budget | Decision window | Thermal hold | Minimum interval |
|---|---|---|---|---|
| 30 | 26.00 ms | 45 f | 15 f | 30 f |
| 35 | 22.29 ms | 53 f | 18 f | 35 f |
| 40 | 19.50 ms | 60 f | 20 f | 40 f |
| 45 | 17.33 ms | 68 f | 23 f | 45 f |
| 50 | 15.60 ms | 75 f | 25 f | 50 f |
| 55 | 14.18 ms | 83 f | 28 f | 55 f |
| 60 | 13.00 ms | 90 f | 30 f | 60 f |

So 20 ms of pass time is over a 60 fps budget and comfortably under a 30 fps one; neither
is measured against a hardcoded 30. A run with no limit (`PES17_FPS_LIMIT=0`) is budgeted
at 60, the panel's own rate.

### How the scale moves

- **Over budget for a window:** down, at least one sixteenth and at most three, to the step
  whose cost -- the square of the scale -- fits 92% of the budget.
- **Eight consecutive frames over 1.5x the budget** (the match intro, a cutscene): straight
  to the fitting step at once, then nothing for 0.4 s. A frame under the threshold breaks
  the run, so one slow frame -- a shader's first draw, an upload -- cannot move the picture.
- **Calm windows with room to spare:** up one step, after three calm windows -- six while
  the phone is at MODERATE or above, because a step up is heat put back. After a sudden
  drop the way back is one calm window, to the highest step that fits, or six of them while
  warm.
- **After any change** two windows are ignored (the new images' first frames are not a
  verdict), and no second change comes within one second. A hotter thermal status is
  exempt: obeying heat late is the thing the rule exists to avoid.
- **The heat rule advances on every presented frame.** The hold counts presented frames,
  not frames that redrew the world, so a phone that heats up over a menu or a cutscene has
  already been obeyed when the match resumes. What waits for a world frame is the rebuild.

### What a change costs, and how it is kept rare

`ApplySceneScale` runs at a frame boundary **after a frame that drew the world** -- the
frame whose new surfaces are about to be drawn -- and asks `dynscale::NeedsRescale` which
surfaces qualify (full-frame, image at another scale). When none do, it does not even wait
for the device. When one does, `RetireBeforeDestroy()` submits, drains the recorder and
waits once for the whole change, then destroys those surfaces; the next draw into each
makes it at the new size. Resolve copies at the old scale are replaced lazily on their next
resolve, one wait each, because a copy still in a ring may be what a later fetch reads.

Preallocating the surfaces at the floor and drawing a smaller picture into them is
deliberately not done: `Target::scale` is part of an image's identity -- resolve copies,
fetches and the present blit normalise their coordinates over the image, so an image bigger
than the frame reads the wrong part of it. A cache of colour and depth at two scales is
also 15-60 MB with MSAA, which is what the low-memory presets exist to avoid.

### Reading it in a log

At start-up: `renderer: the scene scale moves with the phone's heat and the GPU time:
8/16 to 12/16, passes under 13.0 ms of a 60 fps frame` -- the floor, the player's scale and
the budget for the selected limit. On each change: `renderer: the scene scale is now 0.5 of
1280x720 (640x360), was 0.75 (3 full-frame surfaces rebuilt, heat status 3)`. The `fstats:`
line carries the thermal status beside the frame percentiles.

### Checks, and what is not verified

`tests/dynamic_scale_test.cpp` (193 checks, header-only) covers every limit from 30 to 60,
pressure and recovery at each, the CPU-bound veto, the hold and a status that flips, both
rules together, the minimum interval, menus and loads, the rebuild rule, and the 2x/3x
interaction. It runs in `ctest` with the rest of the suite
(`ctest --test-dir build-tests -E '^bc$'`).

**No device has run any of this.** The policy is arithmetic that has been tested; that it
holds a hot phone's frame time steadier is unmeasured, and the run that would answer it is
the one "Lowest preset against Low" describes: same match, same macro, three interleaved
pairs, `fstats:` plus `dumpsys thermalservice`.

## CPU Pinning: Automatic vs Wide (MediaTek, not yet measured)

Settings > Performance > CPU Pinning (`CpuPinning.kt`) offers two of the engine's
own pinning modes and nothing else: **Automatic** (the default) sends no value
for `PES17_PINNING`, so the runtime keeps the role pinning every number in this
file was taken under, and **Wide** sends `PES17_PINNING=wide`, which also lets
the title's own threads use the worker cluster. `shared`, `big`, `render` and
`off` are left out because the POCO section of [PORTING.md](PORTING.md) records
a regression or no benefit for each. Whether Wide earns its place on a phone
that is not the POCO is unmeasured; this is the plan that settles it.

**Hypothesis.** On a 1+3+4 part the title's sixty-odd threads share the three
performance cores and the busy ones wait about as long as they run. Wide adds
the little cluster to the mask. If that diagnosis is right, the guest threads'
*runnable* time should fall and fps p10 should hold or rise. If the little
cores are too slow for latency-critical work, the median may hold while p10 and
the per-second `worst` fall -- which is a reason to delete the option, not to
tune it.

**Before the first run.** Record the topology, or the result cannot be
interpreted:

    adb shell cat /proc/cpuinfo | grep -c processor
    adb shell 'for c in /sys/devices/system/cpu/cpu*/cpufreq/cpuinfo_max_freq; do echo $c $(cat $c); done'
    adb shell getprop ro.product.model      # two phones are used here; confirm it is the one you mean

Phone cool (CPU sensor under ~40 C in `dumpsys thermalservice`), unplugged,
`files/macros/.remote_control` present, `macros` set up as the other runs do.

**The run.** `tools/ab_window.sh` waits for the state (`Match/MatchIdle`) and
then a fixed window, which is what makes runs comparable; it writes the env
pairs you give it to `files/env_override`, so the mode is chosen without
touching the settings UI. Interleave, never block:

    export ANDROID_SERIAL=<serial>
    export MACRO=play OUT=/tmp/pin_ab
    tools/ab_window.sh auto-1
    tools/ab_window.sh wide-1 PES17_PINNING=wide
    tools/ab_window.sh auto-2
    tools/ab_window.sh wide-2 PES17_PINNING=wide
    tools/ab_window.sh auto-3
    tools/ab_window.sh wide-3 PES17_PINNING=wide

Three pairs is the minimum. One config varied about +/-7 fps median run to run
on the S20 FE, and a macro's late scene is not the same scene every time, so
only scene-matched windows count -- the same reason `tools/crowd_windows.py`
exists. `W0` (default 125 s after playback starts) and `MEASURE` (default 80 s)
select the window; a run that never reached `Match/MatchIdle` or logged no fps
is invalid and is repeated.

**What to record, per run.** The `pinning:` line from `game.log` (it is not in
the script's summary, which only reads the window), then from the script's own
output: window median and
the `worst` column of `perf: N fps ... ms a frame waiting for the GPU`, the
draws a frame (scene match), the per-thread CPU (`cpu% of a core`), the clocks
and the CPU temperature. Two of its fields are Adreno/S20 FE shaped and will be
empty or wrong on a MediaTek part: the `cpu0/3/4/7` clock sample and the
`devfreq-13000000.mali` cooling level -- read the clusters from the topology
above instead.

**The two measurements that decide it** are both in that output already:

- **The mode the runtime took**: one `pinning:` line per run in `game.log` --
  `pinning: PES17_PINNING="wide" taken as wide; clusters prime 0x80 perf 0x70
  worker 0xf` -- the value received, how it was read (`auto` for the empty value
  the row sends for Automatic), and the cluster masks the ordering was built
  from. Check it before reading any other number: a run whose line is missing,
  or says `auto` when it was meant to be `wide`, is a broken run and not a
  result.
- **Affinity** (`<label>.aff`): `Cpus_allowed_list` for `pes17`, the GPU ring
  consumer, the presenter and a guest thread -- the per-thread result of that
  decision, and the thing to compare when the same mode is set two ways.
- **Runnable against running**: with `PES17_STREAM_TRACE=1` the log's `stream:`
  lines give each thread's ms running and ms runnable every 500 ms. That ratio
  is the measurement the POCO notes used to call the threads starved, and this
  kernel has no schedstat, so it is the only run-queue evidence available.

**Also check the app path, once per mode.** The settings row does not write
`env_override`: `GameActivity` calls `nativeSetOption("PES17_PINNING", ...)`
before the runtime starts. Pick each radio button in the app, run
`tools/ab_window.sh` with no pairs, and compare the `affinity:` line with the
`env_override` run of the same mode -- the `pinning:` line must read `auto` for
Automatic and `wide` for Wide in both -- and the two paths' affinities must
agree, with the choice surviving `am force-stop` and a relaunch. This is the
only check that the row itself works on a device.

**Decision rule.** Keep Wide only if, across the three pairs, its median is not
below Automatic's and its p10/`worst` are not worse. Drop it if either fails,
whatever the means say, and do not change the default on the strength of a
single pair.

**A second device class.** The mode assumes a distinct little cluster. Repeat
once on a phone of a different shape (4+4, 2+6, or a Dimensity with different
cluster sizes): on a symmetric part Wide should behave like Automatic, and a
run that shows otherwise means the mask is not what the notes describe.

## Frame times against Winlator Mali (audit, 2026-11-28 -- nothing measured here)

A player reports this port's frame rate is less stable than the same title in
Winlator Mali Bionic 1.2.1 on a MediaTek phone. No phone ran any of this: what
follows is what the code says, the instrumentation added so the report can be
answered with numbers, and the comparison to run. Nothing here is a claim that
frame times improved.

### What the two actually do

Winlator Mali's own notes describe its presentation: a native EGL renderer
(`renderer/egl.cpp`) replacing the old stack, with "cached blit targets and
native synchronization fences", and OpenGL/EGL frames shared with a Vulkan
compute device through `AHardwareBuffer` rather than copied. Its commit history
is the more useful part: an "FPS limiter: releases spaced 1/limit apart, late
frames released at once" and a "one beat per new game frame" pacing change, and
then a **revert** of "Frame pacing: with an FPS limit, game frames are presented
on an even vsync-aligned beat (eglPresentationTimeANDROID)". It tried putting
every present on the panel's boundary and took it back out.

This port does the opposite on purpose: `pacing.h` places each frame's deadline
on the display's measured boundary (`NextBoundary`), the swapchain is FIFO, and
at 60 the guest's blank follows the panel through `VK_KHR_present_wait`
(`presenter.cpp`, `SawDisplayed`). That is a good design for a title that hits
its rate, and a poor one for a title that sits *at* it: a frame that misses the
boundary by a millisecond waits a whole refresh, so 58 fps of work becomes 60
and 30 alternating. The shape of the complaint matches that mechanism -- and so
does Winlator's revert.

### The audit

Rendering and presentation, in the order a frame goes:

- **Presentation mode is FIFO, always** (`presenter.cpp`: `info.presentMode`),
  with `minImageCount = max(caps.minImageCount, 2)` and `kFramesInFlight = 2`.
  FIFO is the only mode with a guaranteed present; a frame that misses its
  refresh is shown a refresh later. This is the single most likely source of
  "unstable" that is not the GPU's fault, and it is now selectable for a test
  (`PES17_PRESENT_MODE`, below). No default was changed.
- **The renderer never writes an image the presenter is reading**: a frame is
  handed over through a bounded queue (`ShowImage`) and the render thread waits
  on `vk::WaitUntilTaken` (`renderer_resolve.cpp`) for the copy to be submitted,
  bounded at 250 ms so a hidden window cannot hold the guest. This is a real
  synchronisation point, but it is per frame and bounded, not a stall.
- **Copies**: one full-frame GPU blit per present (`DrawPicture`, bilinear, or
  FSR then a 1:1 copy). There are no CPU-side frame copies on the hot path --
  the overlay's `memcpy` runs once per picture, not per frame. Nothing here to
  remove.
- **Blocking calls**: `vkAcquireNextImageKHR(..., UINT64_MAX)` and the slot
  fence wait in `Acquire()` are where the presenter sleeps a refresh; both are
  on the presenter's own thread, and the guest does not wait on them. The
  `vkDeviceWaitIdle` calls are lifecycle only (surface replaced, teardown,
  texture-cache eviction, upscaler/framegen init), never per frame.
- **Frame pacing**: `frame_rate.h` and `pacing.h`; at 60 no software pacer runs
  and the title retires frames at the blank; at 30-55 the pacer aligns to the
  panel and `PES17_PACING=compatibility` restores the old independent clock,
  which is close to what Winlator settled on. `PES17_TRACE_PACING` writes the
  present timeline.
- **Texture loading, streaming, audio, input**: `PES17_STREAM_TRACE=1` measured
  the streaming as paced by the title itself (loader asleep on a futex, not on
  the disk or on core starvation), texture work on the command thread at about
  1.2 s a session, and the cold-start hitching attributed to pipeline builds.
  `stutters.h` already attributes every >25 ms world-frame gap to shader
  translation, pipeline builds, texture reads, GPU waits, occlusion reads or
  ring batches, and counts frames lost by length.
- **What was missing** is the number the report is actually about: no
  percentile, no 1% low, no spike count. `stutters` counts; the pacing trace
  prints mean/min/max; neither separates a smooth 55 from a 60 with a hitch
  every second.

### What was added

- `runtime/frame_stats.h`: a window of frame intervals (1024, halved when full)
  answering mean, p50/p90/p99, worst, the 1% low (mean of the slowest
  hundredth) and the count over 1.5x and 2x the run's own target. Pure
  arithmetic; `tests/frame_stats_test.cpp` checks it (29 checks) without a
  phone.
- One `fstats:` line per 600 presents in `game.log` (about ten seconds at 60,
  twenty at 30), with the resolution, the limit, the present mode and the
  phone's thermal status beside the numbers. A gap over 500 ms (a load, a menu,
  a pause) restarts the window instead of becoming its worst frame.
- `PES17_PRESENT_MODE=fifo|mailbox|immediate`: the present mode is now chosen
  from the environment, checked against what the surface lists, and logged with
  the full list at swapchain creation. **Unset is FIFO, so behaviour is
  unchanged**; this exists to test the FIFO hypothesis on a phone. Mailbox is
  the driver's "show the newest frame at the next refresh" mode: a late frame
  is replaced rather than queued, which is the closest Vulkan equivalent to
  what Winlator's revert chose.
- `vk::renderer::ThermalStatus()`, so the line can say what the phone was doing.

Deliberately not added: frame generation changes, CPU affinity changes, or a
new "performance mode". None of them is evidence-backed for this question.

### The comparison to run

Same phone, same match, same macro, same resolution and limit, one variable at
a time; three interleaved pairs per cell, as in the CPU Pinning plan above. The
two cells that matter are `fifo` against `mailbox`, at 60 first (where the
mechanism above bites) and then at 45.

    adb shell am force-stop com.pes2017.recomp
    adb shell "echo PES17_PRESENT_MODE=mailbox > /sdcard/Android/data/com.pes2017.recomp/files/env_override"
    # ... run the macro, then from the log:
    adb shell "grep -E 'fstats:|pinning:|vulkan: present mode' /sdcard/Android/data/com.pes2017.recomp/files/game.log"

Record per run: the `fstats:` fields (fps, p50/p99, 1% low, spikes over 1.5x
and 2x, duplicated blanks, frames dropped), `dumpsys thermalservice` CPU/skin
temperature at start and end, and the resolution the app asked for. Run every
supported limit -- 30, 35, 40, 45, 50, 55, 60 -- for whichever presentation mode
the first comparison favours, because the pacer's behaviour changes with the
limit (30 presents in order, 35/45/55 alternate blanks).

**What would justify changing a default**: mailbox (or Compatibility pacing)
showing a lower p99 and a better 1% low at the same limit, on the same scene, in
at least two of three pairs -- not a higher mean. The reverse result deletes
`PES17_PRESENT_MODE` rather than keeping it as a switch nobody should use.

## Lowest preset against Low at 30 FPS (Helio G85, not yet measured)

Settings > Graphics > presets has a fourth, **Lowest**, for the phone this port is
reported unplayable on: a Helio G85 (Mali-G52 MC2, 2x A75 + 6x A55, 4-6 GB) at
30 FPS. It is offered, never detected -- a G85 still classifies as Low -- and it
is the Low preset with every lever at the cheapest value the pages already
offer: a 50% scene, 1x internal scale, no MSAA, no FSR, 1x anisotropy, the
vertex shadow buffer skipped (`PES17_NO_SHADOW`), the crowd off
(`PES17_NO_CROWD`), the 30 FPS limit, and the heat and load rules left on. The
table with every value and the option it reaches is in PROJECT_HANDOFF.md.
Nothing here has been measured on a G85: 30 FPS is the target, not a result.

**Hypothesis.** 30 FPS is a 33.3 ms frame. Against Low, Lowest removes four
GPU-costs: a sixth of the scene's pixels (60% -> 50%, plus 1x internal scale),
the vertex shadow buffer, half the pitch's anisotropy samples, and the crowd.
If the G52 is the limit, Lowest's p99 and 1% low should improve at the same
limit and the distribution should narrow -- fewer frames over 1.5x (50 ms) and
2x (66.7 ms) of the target, fewer duplicated blanks -- and `gpu:` pass time
(`PES17_GPU_TIMING=1`) should fall. If the 2x A75 CPU is the limit, the fps
numbers will sit flat between the two presets and the p99 will not move; that is
also a result, and it would mean the preset is a memory and heat saving rather
than a frame-rate one, and should be described that way.

**One confound to record first.** The runtime turns the vertex shadow off by
itself when MemTotal is 6 GB or less (`perf.cpp`). On a 4 or 6 GB G85, Low may
already be running without it, so the shadow term cancels and the difference
between the presets is the scene, the anisotropy and the crowd only. Read the
run's first lines to see whether it did, and if the comparison is meant to
include the shadow, force it for both runs (`files/env_override` with
`PES17_NO_SHADOW=1` for Low) rather than trusting the automatic rule.

**The run.** Same phone, same match, same macro, one variable: the preset button.
Three interleaved pairs, never a block, and the same 30 FPS limit in both:

    # Settings > Graphics: press Lowest, relaunch, then
    tools/ab_window.sh lowest-1
    # press Low, relaunch, then
    tools/ab_window.sh low-1
    # and so on, six runs in all

`ab_window.sh` waits for `Match/MatchIdle` and then a fixed window, so a run
that never reached the match, or logged no fps, is invalid and is repeated.
Keep the pacing on Auto and the resolution the app asks for unchanged: the
preset is the only variable.

**What to record, per run.** The `fstats:` line (fps, p50/p90/p99, 1% low,
frames over 1.5x and 2x of 33.33 ms, duplicated blanks, dropped frames, the
resolution and limit it prints); `dumpsys thermalservice` CPU and skin
temperature at the start and end of the window; and with `PES17_GPU_TIMING=1`
the `gpu:` pass total, which is the direct evidence that the GPU had less work.
Three pairs minimum: one Low run varied about +/-7 fps median on the S20 FE, and
a 30 FPS match has fewer frames in a window to average over.

**Decision rule.** Keep Lowest, and say so in the settings, only if its p99 and
1% low beat Low's at the same limit in at least two of three pairs -- or if it
markedly lowers `gpu:` pass time at equal stability, in which case it is a heat
and memory preset and the text must say that instead of implying a higher frame
rate. If neither holds on a G85, remove the preset rather than keep a fourth
button nobody should press.

**A second device class.** The preset is vendor-free, so repeat once on the
weakest phone to hand that is not Mali (an Adreno 610 or a PowerVR): the same
values should help or be neutral there, and a run that shows a regression means
one of the four cuts is wrong for that part, not that the preset belongs to one
vendor.

## Leads not tried yet (workload and heat)

- **Sun shadow map at a lower resolution.** The shadow map is one 1024x2048 depth surface holding two
  cascades, filled by two resolves a frame ([rendering.md](rendering.md)). Targets already carry
  their own scale (`target.scale`, set from `SceneScaleFor` in renderer_targets.cpp), and texture
  fetches normalise over the image, so a half-size shadow image would be sampled in the right place.
  What has to move with it: the resolve rectangles and the row a second resolve lands on
  (`resolveSurfaces`, renderer_resolve.cpp), and the passes' viewport and scissor. The cost is the
  title's own filtering: its PCF offsets and depth bias are in 1024-texel units, so shadows get softer
  and may shimmer or acne. Check with a CAPTURE screenshot and `files/gpu_timing` (shadow passes'
  ms) before keeping it; a switch such as `PES17_SHADOW_SCALE=0.5` keeps it optional.
- **The ball's shadow under frame generation:** it is held at 30 while the ball moves at 60. The
  renderer could find the shadow's draw the way it finds the ball's and place it the same way.


## Cross-device audit, 2026-11-30 (source only -- nothing below was measured)

Reports from five phone families -- POCO F1 (SD845/Adreno 630), Snapdragon 8 Gen 1
(Adreno 730), Helio G with Mali, Dimensity 8200 Ultimate, and pauses that freeze the
game -- were investigated in the source. This section records what the code says, what
was changed, and what still needs a phone. **No part of it is a confirmed device fix:**
there is no phone, emulator, NDK or generated `ppc/` source in the environment this was
written in, so the native engine could not be rebuilt and the four fixes below have run
only as host tests.

### What was wrong, by symptom

**Black players after the first few kits.** `renderer_resolve.cpp` wrote a resolve
destination back into guest memory at most twelve times over the whole run, then stopped
for good. A load composes about 25 kits through a handful of scratch destinations
([PORTING.md](PORTING.md)), so the thirteenth-and-later player reads zeroed guest memory:
a black kit, a black player. The same rule tried to recognise per-frame effects, which
is why the cap was there -- 697 write-backs in the first frames of a match cost 740 ms --
but a lifetime count cannot tell a composition from an effect. It is now
`gpu/vulkan/writeback_policy.h`: a destination is written back every time it is used, and
becomes an effect only after thirty frames in a row, or forty resolves within sixty,
counted over one use of the destination. Every one of those thresholds is a *permission*
to write more, never a reason to write less: two idle frames, a change of surface size, a
frame number going backwards, the title's match flow changing, and the debug switch all
start the count again.

And an effect's frames are **held, not dropped**. The pixels stay in the resolve copy, and
when the destination stops being resolved for a frame or two -- which is what the end of a
run looks like, because an effect resolves every frame -- every held frame whose copy is
still intact is copied out. That is what closes the one sequence the earlier rule had to
document as a limitation: a composition whose first resolve is the very next frame after
an effect, on the same destination, at the same size. It is still held for a frame rather
than written at once, so the effect's own frames are not all copied out, but it lands. The
hold is three frames deep because the renderer keeps three resolve copies per destination;
a composition that interrupts an effect with more than three consecutive resolves at the
same size would lose the earliest of them, which is the one shape the resolve stream still
cannot tell apart. Detecting it: `resolve: <addr> is a screen effect after N resolves in 60
frames` names every destination that became one, and `files/no_writeback_cap` writes back
everything for an A/B run.

**Helio G: no worker split at all.** `platform.cpp` decided which cores were "big" from
the clock alone, at 75% of the fastest. On a 2+6 part (six A55 at 1.8 GHz, two A75 at
2.0) every core passes that test: `perf` held all eight cores and `worker` was identical
to it, so the audio thread and shader warmup were assigned a mask that moved nothing and
the split the design describes never existed on those phones. Which cores are fast is
what `cpu_capacity` is for; `runtime/cpu_topology.h` now splits on capacity (60% of the
fastest core's capacity), with the old clock rule (95% prime, 75% performance) as the
fallback for kernels that do not publish it. The masks are logged once per run:

    pinning: PES17_PINNING="..." taken as auto; clusters prime 0xC0 perf 0xC0 worker 0x3F (0xFF by clock) of 8 cores, from capacity

That line is the first thing to read in a Helio G report: `perf 0xFF` means detection
still failed on that kernel.

Two deliberate limits on what that change may move. The renderer's threads keep the
*clock's* performance mask, not the capacity one, because the POCO X7 Pro measurement
that showed pinning them costs 60 fps was taken under the clock rule and moving them
would invalidate it. The title's own threads keep every core when the capacity split
leaves fewer than four in `perf` (the measured 1+3+4 already spent as long queued as
running on three), so on a 2+6 Helio G they still run on all eight -- only audio and
warmup move, and they move off the two cores that were reporting as the fast ones.

**Freezes after a while, memory growth.** `TextureCache::Evict` had two passes and both
can come back empty -- one needs textures unused for 120 frames, the other textures not
bound in the current frame -- while the frame being recorded holds the rest. After
`onTrimMemory` the budget can drop to a quarter of what the device was judged able to
hold, so the cache could sit hundreds of megabytes over a limit the app had already
reported to Android; LMKD then kills the process, which is what "stuck after a while"
looks like from outside. A final pass now evicts oldest-first down to the budget. That
pass kept only what the recording frame had bound, which could free a texture a submission
still on the GPU was sampling -- its Vulkan objects are destroyed a frame after it is
released, and the memory behind them goes to the next upload. The fix asked the wrong
question at first: how many frames can be in flight (the renderer's three slots plus the
one being recorded), when the submission a frame is in is what matters, and a GPU that has
fallen behind has more in flight than the count says. Each image now records the submission
that will name it (`lastBoundSerial = CurrentSubmission() + 1`), and only an image whose
serial the renderer reports as `CompletedSubmission()` is a candidate for release. A
GPU-side stall therefore keeps its textures, however long it lasts.

**Diagnostics that were charged to players.** `GameActivity` set `PES17_STUTTERS=1` on
every run; the detector times the ring consumer's hot path and walks every guest thread,
and only a run with Developer tools on now pays for it. `fstats:` (percentiles per 600
presents, and the present mode) and `PES17_PRESENT_MODE` were documented but missing from
the tree; the repository's own `patches/tfix6-frame-stats-and-present-mode.patch` was
applied to restore them, so a report from now on carries p50/p90/p99, the 1% low rather
than a mean, and which present mode was in use.

**A fence that never signals.** Every wait that a command-stream frame depends on is
bounded: 2 s then 5 s for a frame slot (`renderer_frame.cpp`, and the set-up clear in
`renderer_targets.cpp`), 5 s for a texture upload (`texture_cache.cpp`) and for a resolve
dump (`renderer_diagnostics.cpp`). A miss is now treated as a hung GPU rather than a slow
one, because the command buffer, command pool, staging buffer and images that submission
names can never be recorded into, waited on or freed again: the slot keeps `inFlight`, the
pool refuses to begin another buffer, a staging buffer the lost copy may still be reading
is leaked instead of returned to the pool, and `vk::pipeline::TimedOut` reports once and
ends the run the way a lost device does. Before this, `renderer_targets.cpp`,
`renderer_diagnostics.cpp` and `texture_cache.cpp` logged a miss and then waited with
`UINT64_MAX`; the last two then freed the buffer the pending copy was reading. A run that
ends with `the GPU has stopped answering fences` was hung, not slow. The presenter's own
waits (`presenter.cpp`) stay unbounded on purpose: they are on the window thread, which
nothing but a 250 ms `WaitUntilTaken` ever waits for, and a swapchain cannot be rebuilt
while its images may still be in use.

The one unbounded wait left on the command-stream path is `vkDeviceWaitIdle` in
`RetireBeforeDestroy` (`renderer_frame.cpp`), which runs before an image is replaced. It
cannot be bounded without breaking what it is for -- destroying the image is only valid
once nothing uses it, and a timeout would be a promise the code cannot keep. If a report
ends there, the log's last lines are the answer rather than a fix.

### By device

- **POCO F1, SD845/Adreno 630.** 4+4 with 1024/512 capacity: the split is unchanged
  (`prime 0xF0`, `perf 0xF0`, `worker 0x0F`), so nothing here is expected to change on
  that phone. The reported stuck loading is *not* reproduced or explained by the code
  read. What the audit did remove are the three waits that could turn a stall into a
  permanent one (the target set-up, the dump and the upload, above), so a stall on that
  phone now ends the run with a line naming the wait instead of freezing the guest. The
  plausible causes left are a Vulkan device/swapchain that fails once (the presenter logs
  and falls back), a first-use pipeline compile stall, and the Adreno BC software decode
  path (that hardware has no BC sampling; the fallback work in `bc_decoder.cpp` is what
  covers it). What decides between them: `vulkan:` device and
  format lines, the first `fstats:` window, `pipeline cache`/`shader` lines around the
  stall, and `tex: ... BC ...` lines.
- **Samsung Galaxy S21 -- two different phones under one name.** The international
  SM-G991B/B-DS is an Exynos 2100 with a Mali-G78 MP14; the US/Canada/Korea/China
  SM-G991U/U1/W/N/0 is a Snapdragon 888 with an Adreno 660. The report to chase is
  "stuck at loading", like the POCO F1's, and nothing in the source says which of the two it
  was -- so the run starts with the identity capture in
  [device-validation.md](device-validation.md#6-samsung-galaxy-s21----identity-first), and the
  two candidates are read differently: on the Exynos the first thing to check is whether
  `pinning:` says `perf 0xFF` or `from clock` (a 1+3+4 with a Mali), and the BC path is the
  software decoder; on the Adreno the POCO F1 checklist applies unchanged. No workaround
  was added for either, because a report that does not say which phone it is cannot justify
  one.
- **Snapdragon 8 Gen 1, Adreno 730.** 1+3+4; `prime 0x80`, `perf 0xF0`, `worker 0x0F`,
  unchanged. The black players are the write-back cap above and are fixed by it; the BC
  decode cost is unchanged and remains software on Adreno unless `PES17_FORCE_BC_HW=1`
  proves the driver samples BC (it does not on the Adrenos tested).
- **Helio G (any).** The cluster split is the finding above. 2+6 parts now have a real
  worker mask; 4+4 parts and the 1+3+4 G99s behave as before. Low FPS itself is not
  addressed here: these parts are GPU-weak, and the settings that matter are the scene
  scale and shadow switch `perf.cpp` already applies by memory size.
- **Dimensity 8200 Ultimate (1+3+4, 3.1/3.0 GHz).** `prime` and `perf` are the same four
  cores under both rules, so the engine's placement is not the difference between it and
  a phone that reports good FPS. It is either GPU-bound (Mali-G610 MC6) or thermally
  limited; the `fstats:` line, `PES17_GPU_TIMING=1` `gpu:` pass time, and
  `dumpsys thermalservice` decide which. Nothing was changed for this phone on the
  strength of a report alone.
- **Freezes after switching apps.** Pause/resume already stops the presenter thread and
  drops the swapchain; the audit found no lock inversion between the ring consumer, the
  presenter and the audio thread, so the memory pass above is the one concrete leak
  found. A hang that survives it needs the log from the run: `stutters:` (with
  Developer tools on) names the thread that stopped drawing, and the last `fstats:`
  window before it shows whether it was already degrading.

### Validation

`tests/cpu_topology_test.cpp` (36 checks: 845, G85, G99, 8 Gen 1, 8200, clock-only,
uniform, fallback) and `tests/writeback_policy_test.cpp` (91 checks: a load's 25 kits, a
kit's three-resolve burst, a per-frame effect, a composition immediately after an effect at
the same size -- one resolve and a three-resolve burst -- a composition that pauses first,
the same reuse at another surface size, two resolves in one frame, a destination reused for
another scene, a scene transition through `Reset()`, a frame number going backwards, and
the `no_writeback_cap` switch) run on the host and are in `tests/CMakeLists.txt`. They
pass, as do `game_signals_test` (59 checks, the interface in
[game-signals-interface.md](game-signals-interface.md)), `match_state_test` (43),
`frame_stats_test` (29) and the BC decoder's 513,330 checks. The per-device runs they cannot replace are in
[device-validation.md](device-validation.md).

### Building it

None of the above is in an engine that exists yet. Every fix is in `runtime/*.cpp` or
`runtime/gpu/vulkan/*.cpp`, which compile into `libpes17.so`; the recompiled guest code
(`ppc/`) is untouched, so the library must be rebuilt but the disc does not have to be
recompiled again. A build that packages the pinned prebuilt engine
(`-PprebuiltNative`, which is what CI does) carries the old library and none of this,
whatever this tree says.

The engine that ships stays built without diagnostics, because `fstats:`, `stutters:`
and the reports cost frames. The device runs in
[device-validation.md](device-validation.md) need the other build:

    DIAGNOSTICS=1 ./build.sh          # the checkpoint library, with the log lines
    ./build.sh                        # the shipping engine (what release_engine.sh calls)

The one app-side change here (`PES17_STUTTERS` only with Developer tools on) needs only
the apk rebuilt, not the library.
