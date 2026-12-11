# Device capture checklist — Revision 8 (2026-12-11)

One build covers every run below: the APK in §"Build under test". Install it
once, then work through the groups in order. Group A gives E3 and E5 the data
they need; the other groups prove the remaining open tasks.

Build under test: `V0.3.0-drivers`, versionCode 68, SHA-256
`9e3a25795b940043d9275b01c57bbb4f361e60a91cbf10931daaad2c4ff20a70`,
59,085,895 B. It carries the E4 engine (`18295a33…`). No device has run it yet.

Files to return for every run: `game.log` (app private files: `/sdcard/Android/data/com.pes2017.recomp/files/game.log`),
`logcat`, the screenshots named below, and `driver_status.txt` when it exists.

## Group A — the captures E3 and E5 need (do these first)

### A1. D17 — Half Crowd (E3)

1. Settings → Image: set Crowd to **FULL**. Start a match in a stadium at
   daytime. Play 20 seconds. Screenshot the stand. Save `logcat`.
2. Repeat with **HALF**, same stadium, same camera. Screenshot the same stand.
3. Repeat with **NONE**.
4. Repeat HALF at night, and in a replay and a cutscene.

Environment: `PES17_CROWD_LEVEL` is written by the setting; do not set it by
hand. If you want the dump, run, before starting the match:

```
adb shell "setprop debug.pes17.crowd 1"
```

and return `files/crowd/*.bin` if `tools/crowd_dump.sh` wrote any.

Expected: FULL shows the normal crowd; HALF shows **fewer spectators in the same
stand, still moving at the normal rate**; NONE shows an empty stand. The atlas
copy must still run, so no stand is white or empty at HALF.

Pass: HALF has visibly fewer people and no missing atlas; NONE is empty; FULL is
unchanged. Fail: HALF looks like FULL, or is empty, or is "the same crowd
animated less".

Return: three screenshots per stadium (FULL/HALF/NONE), night and replay shots,
`game.log` with the per-frame `crowd` counters.

### A2. D9 — sun shadow pass (E5)

1. Start a match with shadows **on** and `PES17_GPU_TIMING=1`, then `2>`, `3>`.
   Wait 30 seconds, note the values, quit.
2. For the identification step, also set `PES17_DUMP_TARGETS=1` for one match
   and return the dump folder.

```
adb shell am force-stop com.pes2017.recomp
adb shell am start -n com.pes2017.recomp/.MainActivity
```

`PES17_GPU_TIMING` is set in `files/` as the runtime's own switch
(`PES17_*` environment: put it in `files/gpu_timing` if the build reads files
instead — check `docs/switches.md` in the build you run).

Expected: the log shows pass timings. The sun-shadow pass is the pass whose
time disappears when the proposed switch is on; the depth prepass stays.

Pass: the pass is named by hash, its time is gone with the switch on, and the
prepass time remains. Fail: two passes cannot be separated, or the prepass also
disappears.

Return: logs from both runs and the dump folder.

## Group B — 120 Hz and refresh (D16, A11/E7)

Phone: a 120 Hz panel. Set Settings → Performance → frame rate to **120**.

Expected: log line `vulkan: out=120 real=60 limit=60 made=on`; the panel stays
at 120 Hz; a 90-minute match takes the same wall time as at 60 FPS; `perf:
real=… made=…` shows about 60 and 60.

Pass: same match speed, 120 presents a second, no rate above 61 other than 120.
Fail: the match runs faster, or the log says the output stays 60.

Return: `game.log`, two match timings, 20-minute temperature readings.

## Group C — drivers (D13, D14)

1. Import one Adreno package and one Mali package. Select the correct one.
   Start a match. Read `driver_status.txt`.
2. Repeat with a PowerVR and an Xclipse package, and one package that does not
   fit this phone.

Expected: `state=custom` only when a driver really loaded; a refusal shows its
reason; an import never reads as active.

Pass: `custom` on the matching driver; honest `fallback`/`unsupported` reason
on the others; no crash.

Return: `driver_status.txt`, `game.log`, screenshots of the driver page.

## Group D — the rest

| Run | Action | Expected | Return |
|---|---|---|---|
| D1 | Baseline: 3 runs on a Snapdragon and 3 on a Mali phone, same settings | fps and temperature recorded | logs, `fps.sh` output |
| D2 | Eight scales, 50–300% | `nativeScaleReport` rows match the picture | screenshots, logs |
| D3 | 0.5× and 1.5× with `PES17_DUMP_TARGETS=1` | the black frame is gone with `PES17_SCALE_NO_HALFSTEP=1` | dumps, logs |
| D4 | Force a scale change every 3 s with `PES17_STUTTERS=1` | no stutter, memory high-water stable, no lost images | logs with `perf: retire …` |
| D5 | Import a Linux `.so`; capture a BC-heavy scene | import refused; picture correct | logs, screenshots |
| D6 | Temperature limit 0/42/40/38, cool and hot | picture follows the lower ceiling | logs, temperatures |
| D10 | Pad screenshot; Arabic and German long words | layout holds | screenshots |
| D11 | Install over the previous build | settings and saves survive | logs |
| D12 | Clean install of the delivered APK | starts, menu is landscape | screenshots |
| D15 | Cold install vs second launch | first-match time and seed hits recorded | logs |
| D18 | Heat rule on/off, cooler on/off, limit 0/42/40/38 | log names the winning ceiling | logs |
| D19 | Two sprint colours in match and preview | halo only with RB plus sprint | screenshots |
| D20 | Switch all ten languages; Indonesian absent; saved `id` becomes English | English fallback, RTL correct | screenshots |

D4 is the acceptance run for E4: the `perf: retire` line must show retired and
flushed counts rising and held entries bounded, with no hitch at each change.

## Status after the delivery build (2026-12-11)

E3 and E5 are implemented and host-tested, so D17 and D9 are now **validation**,
not identification:

- **D17**: check that level 1 still shows the atlas (stands are not white or
  empty), that the crowd is sparser but does not flicker, and that the log line
  `crowd: … atlas > 0` appears every frame. Compare FULL, HALF, NONE.
- **D9**: run once with `PES17_SUN_SHADOW_OFF=0` and once with `=1`. The second
  run must show no player or stadium sun shadows, the scene must still draw its
  depth correctly (no holes or z-fighting), and no frame may be black. Timings
  for the shadow pass should disappear with the switch on.
