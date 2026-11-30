# Validation profiles: what to run, and what to record

One page per phone family the reports come from. None of these has been run yet; each
is the run that would turn the code audit in
[performance.md](performance.md#cross-device-audit-2026-11-30-source-only----nothing-below-was-measured)
into a device fix. Do not mark a row done from a run that did not reach a match.

## What every run records

Per run, in a note you keep next to the log:

| Field | Where it comes from |
| --- | --- |
| App build | the version in Settings, and `dumpsys package com.pes2017.recomp \| grep versionName` |
| Android version, security patch | `getprop ro.build.version.release`, `ro.build.version.security_patch` |
| GPU and Vulkan driver | `vulkan: device` line in `game.log` (name, API and driver version, portability) |
| Graphics settings | the preset and any switch you changed, written down -- not "default" |
| FPS and frame time | the `fstats:` window: fps, p50/p90/p99, 1% low, worst, over-1.5x, over-2x |
| Present mode | the same line: FIFO, MAILBOX, IMMEDIATE or the frame-generation variant |
| CPU or GPU bound | `PES17_GPU_TIMING=1`: the `gpu:` pass total per frame against the frame period |
| Thermal state | `dumpsys thermalservice` at the start, in the match, and at the end |
| Where it broke | the last `fstats:` window before a stall or a freeze, and the log lines around it |

The log is `game.log` in the app's external files directory. Pull it and the timing:

    adb shell "dumpsys package com.pes2017.recomp | grep versionName"
    adb shell "dumpsys thermalservice" > thermal-start.txt
    adb pull /sdcard/Android/data/com.pes2017.recomp/files/game.log run1.log
    # then, from the log:
    grep -E 'pinning:|fstats:|vulkan: device|vulkan: compressed textures|resolve:|textures:|gpu:' run1.log

`fstats:` needs `PES17_DIAGNOSTICS` on, which is the checkpoint/test build -
`DIAGNOSTICS=1 ./build.sh`, or `PES17_DIAGNOSTICS=ON` for the Gradle build. The
shipping engine (`./build.sh` as it is, and every pinned prebuilt engine) logs none
of this and must not be used for a report.
Developer tools in the app turns on `stutters:` as well, which is what names a thread
that stopped drawing.

## 1. POCO F1 -- Snapdragon 845, Adreno 630

- **Build:** the current checkpoint/test build (`PES17_DIAGNOSTICS=ON`).
- **Android:** the phone's stock ROM and the ROM the user reported on, separately; note
  any custom kernel, because the loading freeze may be a driver or kernel issue.
- **Expected `pinning:` line:** `clusters prime 0xF0 perf 0xF0 worker 0x0F (...) from capacity`.
  If it says `from clock` or `perf 0xFF`, stop -- the report is about detection, not
  Vulkan.
- **Settings:** Auto pacing, 60 FPS limit, scene scale as the app chooses. A second run
  with `PES17_PINNING=off`.
- **What to capture:** the whole of a cold launch to the first match -- the report is
  "gets stuck or fails to progress", so the interesting part is the first 30 seconds:
  `vulkan:` device/swapchain/format lines, `pipeline` and shader lines, the first
  `fstats:` window, `resolve:` and `textures:` lines, and where the log stops.
- **The decision:** if `fstats:` shows the frame period climbing before the stall with a
  flat `gpu:` total, it is CPU-side (pipeline compile or BC decode). If `gpu:` rises with
  it, it is the Adreno driver or the shader. If the log simply ends with no
  `fstats:` window at all, the stall is before the first presented frame and the last
  ten lines are the whole answer.

## 2. Snapdragon 8 Gen 1 -- Adreno 730

- **Expected `pinning:` line:** `prime 0x80 perf 0xF0 worker 0x0F (...) from capacity`.
- **Settings:** default, then High; a run at 60 and a run at 30.
- **What to capture:** a load's kit screens and the first match, then the same save
  loaded twice. The black-player claim is about which players appear black and when:
  the first eleven kit compositions must be correct either way, so a black player in
  the *first* eleven is a different bug from one after them. Grep `resolve:` for
  `is a screen effect` -- a composition classified as an effect is the old bug and
  `PES17_WRITEBACK=off` (the `no_writeback_cap` file) is the A/B.
- **The decision:** black players with no `screen effect` line and a clean `textures:`
  report point at the texture path (BC decode or format), not at the write-back.

## 3. Helio G series -- Mali, 2+6 and 4+4

- **Expected `pinning:` lines:** 2+6 (G85 and similar):
  `prime 0xC0 perf 0xC0 worker 0x3F (0xFF by clock) of 8 cores, from capacity`.
  4+4 (G99 and similar with four big cores): `perf` is the four big cores and `worker`
  the four little ones. A G99 whose A76s are two of eight is a 2+6 and takes the first
  line.
- **Settings:** Lowest preset, then Low, then the preset the user had; a run at 30 FPS.
  Record which preset actually reached the engine: `perf:` and `scene scale` lines in
  the log are the truth, not the button.
- **What to capture:** two matches per preset, because these parts are noisy; the
  `fstats:` windows in the second match are the ones to compare (the first carries
  shader and texture warm-up), plus `dumpsys thermalservice` before and after.
- **The decision:** a `worker 0xFF` line means the split is still a no-op and the report
  is uninformative. Otherwise compare `perf 0xC0` against `PES17_PINNING=split` (which
  hands the title's threads all eight) -- if splitting costs more than 5% of the 1% low,
  the four-core rule is wrong for that part and must be revisited, not the split.

## 4. Dimensity 8200 Ultimate -- Mali-G610 MC6

- **Expected `pinning:` line:** `prime 0xF0 perf 0xF0 worker 0x0F (...)`, `prime` from
  capacity at 95% (four A78 cores within 100 MHz of each other).
- **Settings:** default at 60, then 30; `PES17_GPU_TIMING=1`; a run with the phone cool
  (ten minutes idle) and a second after ten minutes of play.
- **What to capture:** three `fstats:` windows in a row from each run, with the
  `gpu:` pass total and `dumpsys thermalservice` between them.
- **The decision:** if the first windows are at the frame limit and later ones fall, the
  limit is thermal or power -- report the skin temperature where it starts to fall. If
  the first windows are already below the limit with `gpu:` at or over the frame period,
  it is GPU-bound and the answer is the settings (scene scale, shadows, MSAA), not
  scheduling. If `gpu:` is well under the period and the frames are still slow, it is
  CPU-side: look for `pinning:`, `stutters:` and the ring consumer's own time.

## 5. Intermittent freezes, any phone

- **What to do:** play until it happens, then, without force-stopping, pull `game.log`.
  If it is stuck now, `adb shell kill -3 <pid>` writes the Java stacks, and the threads'
  state in `/proc/<pid>/task/*/stat` still shows the native side.
- **What to record:** the last three `fstats:` windows, the last `textures:` line, whether
  the freeze followed Alt-Tab (note the `paused`/`resumed` lines), and the skin
  temperature.
- **The decision:** a `textures:` eviction burst before the freeze points at the memory
  pass; no evictions and a stalled `fstats:` points at the presenter or the ring
  consumer, and the `stutters:` line (Developer tools on) names which.

## 6. Samsung Galaxy S21 -- identity first

Two different phones carry this name, and the report does not say which one it was:

| Model | SoC | GPU | Driver to record |
| --- | --- | --- | --- |
| SM-G991B, SM-G991B/DS (international) | Exynos 2100 (1x2.9 X1 + 3x2.8 A78 + 4x2.2 A55) | **Mali-G78 MP14** | `vulkan: device` line: name and driver version |
| SM-G991U, SM-G991U1 (US), SM-G991W (Canada), SM-G991N (Korea), SM-G9910 (China) | Snapdragon 888 | **Adreno 660** | the same line |

The shipped Android is 11 at launch with up to Android 15 (One UI 7) on the S21, so the
OS version and the Mali/Adreno driver version both have to come from the phone, not from
this table.

- **Step zero, before anything else:** `adb shell getprop ro.product.model`,
  `ro.board.platform`, `ro.hardware.chipname`, `ro.build.version.release`,
  `ro.build.version.security_patch`, then the app's own `vulkan: device` line from
  `game.log`. Put all of it in the note. A run that does not say `Mali-G78` or `Adreno 660`
  is not a run of this profile.
- **The report is the POCO F1's:** it gets stuck at loading. It is *not* established that
  the two share a cause -- one is an Adreno 630 on Android 9-10 era drivers, the other is a
  Mali-G78 or an Adreno 660 on a much newer driver -- so the two runs are read separately
  and the shared symptoms are recorded as such, not as a shared diagnosis.
- **What to capture:** the whole of a cold launch to the first match, as for the POCO F1:
  `vulkan:` device/swapchain/format lines, `pinning:`, the first `fstats:` window, every
  `pipeline`/shader line around the stall, `textures:` (including any `BC` line), and the
  last ten lines when it stops. `resolve:` lines matter on the Mali: the write-back path is
  where the black-kit reports came from.
- **On the Exynos/Mali one, additionally:** whether `pinning:` says `from capacity` or falls
  back to `from clock`, and whether `vulkan: compressed textures` says hardware BC (it will
  not on a G78) -- the software decoder is then on the critical path of every kit.
- **The decision:** if the log ends before the first `fstats:` window, the stall is before
  the first presented frame and the last ten lines are the answer (device creation,
  swapchain, the first pipeline). If `fstats:` windows appear and then stop, it is a stall
  inside the frame and the `stutters:`/`GPU waits` lines say which thread. If it ends with
  `the GPU has stopped answering fences`, it is a hung driver and the line names the wait.
- **Nothing device-specific is in the source for this phone.** No Mali or Exynos workaround
  was added on the strength of a report that cannot name its own GPU.
