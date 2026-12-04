# Handoff: finding the player's heading in PES 2017 (Xbox 360 -> Android ARM64 recomp)

Written at the end of a session. The next agent starts with **no other context**; this file
is it. Read `docs/game-state-signals.md` (section "The player's position and facing") and
`tools/guest_dump_scan.py` next, then this file's "Immediate next steps".

Nothing here is derived from a guess. Every address below came out of a real
`tools/guest_dump_scan.py --raw` run on two whole-bank dumps taken on the phone.

---

## 1. Repo & branch rules (do not break these)

- Branch is **`tfix10` at HEAD `dc4cd91`**. Local branch name in this workspace is
  `freebuff/56f16ddd831a2880e0a7eef5`; it points at the same commit. Push with
  `cloud_git push branch: "tfix10"` (the default would use the local branch name).
- The working tree has **uncommitted diagnostic/tool edits**: `GameActivity.kt`, the eight
  `strings.xml` locale files, `docs/PORTING.md`, `docs/game-state-signals.md`,
  `docs/switches.md`, `tools/guest_dump_scan.py`, plus the tracked rebuild
  `android/app/build/outputs/apk/debug/app-debug.apk`. Nothing has been committed or pushed.
- **Do NOT run `git checkout`, `git reset`, `git revert`, or `git cherry-pick`** on `tfix10`
  or `HEAD`. No branch surgery, no new branches. Do not touch the sibling worktrees of other
  chats.
- **Keep `pes/default.xex` and `pes/default.pe` untracked and out of git commits.** They are
  the title's own files; they never go in a commit.
- **Do NOT build or upload new APKs unless explicitly asked.** The user is on mobile data:
  every APK download and every ~480 MiB `.bin` dump costs them. **Never upload a `.bin` dump
  file**; only scan *text* output is ever shared.
- A stray remote branch `freebuff/56f16ddd831a2880e0a7eef5` still exists on the remote (same
  commit as `dc4cd91`). Deleting it was offered and never authorized; do not delete it.
- Session limits in this cloud worktree: 2 vCPU, 4 GiB RAM. `ppc/` (the generated recompiled
  guest tree, ~1,600 units) is **not** in the workspace and `pes/default.xex` is not either,
  so the engine cannot be relinked here. The shipped engine is a release build
  (`PES17_DIAGNOSTICS=0`), so `PES17_DUMP_GUEST` timed snapshots are compiled out of it
  (verified: no `PES17_DUMP_GUEST` / `guest dump:` strings in `libpes17.so`).

## 2. Dump & scan pipeline

### The debug APK (already built; do not rebuild)

- Uploaded to Gofile: **https://gofile.io/d/xd1vOne8** (58,000,412 bytes, debug-signed,
  packaged `libpes17.so` sha256 `391a7aede47211e91aa0dc387836278946db3286a919ef400239d43e92abd31c`).
- It has a new pause-menu row **`Dump guest memory`, directly below `Edit controls`** (and
  above Skill facing fallback / skill debug HUD / Left stick / macro / touch / gamepad / QG /
  HUD / Quit). It writes `<external>/dump_guest` as `"82000000 1E000000"`, and the always-built
  file watcher (`runtime/gpu/debug_watch.cpp`) writes the whole bank,
  `0x82000000..0xA0000000`, to `<external>/guest_dump.bin`.
- Phone paths:
  - request: `/storage/emulated/0/Android/data/com.pes2017.recomp/files/dump_guest`
  - dump: `/storage/emulated/0/Android/data/com.pes2017.recomp/files/guest_dump.bin`
  - **~0.5 GB free space is needed per dump** (the dump is ~480 MiB).
- The row triggers the release engine's file watch; it does **not** trigger the diagnostics
  `PES17_DUMP_GUEST` timer (that one is compiled out of the shipped `libpes17.so`, see
  `docs/switches.md`, `docs/game-state-signals.md`).

### The scanner

`tools/guest_dump_scan.py` — the working-tree version has a `--raw` mode for these full-bank
`guest_dump.bin` files (no `.ptrs` list, so the leading pointer is read back out of the image
words; the scan is windowed at 16 MiB to keep memory bounded).

```bash
# two whole-bank dumps
tools/guest_dump_scan.py --raw dump1.bin dump2.bin
# pointer evidence with a wider window (the default is only 0x400)
tools/guest_dump_scan.py --raw --chase 0x4000  dump1.bin dump2.bin
tools/guest_dump_scan.py --raw --chase 0x40000 dump1.bin dump2.bin
```

The script takes the **first file as the reference** and compares it with each of the rest
(`scan_raw`, `for other in args.snapshots[1:]`). Defaults: `--step 90,180`, `--tolerance 5`,
`--quiet 4` words either side unchanged, `--base 0x82000000`, raw-mode `--chase 0x400`.

An untouched copy of the tool is on Gofile too: https://gofile.io/d/7NNi1w1e
(18,734 bytes, md5 `30763237d6ab90eed523d8829cadc8f9`).

### The two dumps and their scan output

- `dump1.bin` — the player **facing the opponent**.
- `dump2.bin` — the same player after a **180-degree turn**, facing his own GK ("gave back").
- Captured in **training mode**: the user passed the ball to a player, his team on the left
  side, facing the opponent, captured `dump1`, then used the **touchscreen left stick** to
  turn the player 180 so he faced his own GK, and captured `dump2`.
- The user states the turn was **180 degrees, not 90 degrees**. (The scan result disagrees
  with that reading — see "Open question" below. Treat the user's statement as the input and
  the scan as the observation; do not silently pick one.)

Scan text, `scan_1_vs_2.txt` (verbatim):

```text
dump1.bin -> dump2.bin: whole-bank dumps, 82000000..A0000000
  12 candidate heading float(s)
  91BCC9D8     330.000 ->    150.000   -180.00 deg (step 180)
      no image word points into its chunk
  91BF5418     330.000 ->    150.000   -180.00 deg (step 180)
      no image word points into its chunk
  91C1EB08     260.000 ->    350.000    +90.00 deg (step 90)
      no image word points into its chunk
  91D7363C     130.000 ->     40.000    -90.00 deg (step 90)
      no image word points into its chunk
  91D7369C     130.000 ->     40.000    -90.00 deg (step 90)
      no image word points into its chunk
  91D737FC     130.000 ->     40.000    -90.00 deg (step 90)
      no image word points into its chunk
  9225DE54     130.000 ->    220.000    +90.00 deg (step 90)
      no image word points into its chunk
  922775D0     126.262 ->     31.500    -94.76 deg (step 90)
      no image word points into its chunk
  92277E70     117.243 ->     29.250    -87.99 deg (step 90)
      no image word points into its chunk
  92277F6C     101.417 ->     11.456    -89.96 deg (step 90)
      no image word points into its chunk
  9227816C     101.417 ->     11.456    -89.96 deg (step 90)
      no image word points into its chunk
  922782CC     101.417 ->     11.456    -89.96 deg (step 90)
      no image word points into its chunk
```

`tail_scan.txt` is **the last 10 lines of the same run**: it starts at `91C1EB08`, so it
**omits the first two candidates** (`91BCC9D8`, `91BF5418`) and contains no new information.

## 3. Current candidates and findings

**12 candidates total**, all heap addresses (`0x91…`, `0x92…`, i.e. above
`kHeapBase 0x84100000` and below `kHeapEnd 0xA0000000`, `runtime/guest_memory.h`) — all
plausible places for a client record; none is a global in the image.
**All 12 show `no image word points into its chunk`**, which is a false negative, not a
result: in raw mode the pointer window defaults to `--chase 0x400`
(`tools/guest_dump_scan.py`, `scan_raw`), the same value as the runtime's `kChaseDefault`
(`runtime/guest_dump.cpp`), so a block deeper than 1 KiB into the record is missed.

- **Primary 180-degree candidates** (`330.000 -> 150.000`, `-180.00 deg`): **`91BCC9D8` and
  `91BF5418`**. They are `0xE8A40` (~952,896 bytes) apart, so they are two *different heap
  objects*, not a field and its in-record copy. A 180-degree step is sign-invariant, so the
  report's `-180` is the wrap, not the turn direction; no third snapshot is needed for sign.
  One of them would be `T_CLIENT_ANGLES + 4`; the other is a second live angle (the doc's
  candidates: the camera, whose pose the runtime only writes intent for and never reads, or a
  second player's record).
- **Ten ~±90-degree entries**: `91C1EB08`, `91D7363C`, `91D7369C`, `91D737FC`, `9225DE54`,
  `922775D0`, `92277E70`, `92277F6C`, `9227816C`, `922782CC`. The user confirms the turn was
  180, not 90.
- Against `docs/game-state-signals.md`: the producer of the body yaw is
  `atan2 -> x57.295776 -> wrap to [0,360)` (`0x828EB178`; the same numbers `player::Locate`
  reads at `runtime/player.cpp:735–742`). Therefore (a) a 180-degree turn must move the yaw
  by ±180, so a field that steps ±90 is not the body yaw; and (b) an `atan2`-derived float is
  essentially never an exact integer twice, so `330.000/150.000`, `260.000/350.000`,
  `130.000/40.000`, `130.000/220.000` look like a quantized/snapping writer, while
  `126.262/31.500`, `117.243/29.250`, `101.417/11.456` look like real `atan2` output.
  Those two observations cannot both be true of one turn, which is the open question.

The documented client block layout (this is the check to run around a candidate `A`; `A` is
the yaw):
`[validity word] [x] [y] [z] [pitch] [yaw]` — i.e. `pitch` at `A-4`, `x,y,z` at
`A-16..A-8`, the validity word before that, nonzero once a player exists and zero in menus.
`player::Locate` also rejects a non-finite value and any `|x|,|y| >= 1e6`.

### Open question (do not paper over it)

The user says 180 degrees; the scan's ~±90 family says roughly 90. The touchscreen stick turns
continuously and "facing my GK" is a visual estimate, so the applied angle is unconfirmed. The
one way to settle it is a third state captured at a known, non-cardinal angle (30 or 45) — see
next steps. This is why no candidate is written into `runtime/title.h`: all five constants there
are still `0` (`T_DATA_ClientStates`, `T_CLIENT_VALID`, `T_CLIENT_ORIGIN`, `T_CLIENT_ANGLES`),
and `ball::Read`'s `PlayerFacing` is therefore unavailable in the shipped engine. Guessing an
offset would put a wrong answer where the app currently gets a correct silence.

## 4. Immediate next steps (zero new dumps first)

1. **Re-run the scanner on the existing `dump1.bin` / `dump2.bin`** with wider pointer windows
   — `--chase 0x4000` and `--chase 0x40000` — and look for a `0x82…` word (the
   `T_DATA_ClientStates` global). If one global shows up for both `91BCC9D8` and
   `91BF5418`, that word is the chain's entry and the record is pinned; if it shows up for the
   ~90 family instead, the reading flips. No new dump, no upload.
2. **Inspect the neighbourhood of `91BCC9D8` and `91BF5418`** in both dumps — `A-0x20` for
   `0x28` bytes (or wider), i.e. `x,y,z` at `A-16..A-8` and `pitch` at `A-4` — and check it
   against the documented layout above. The 4-word quiet filter already guarantees the
   neighbours are unchanged; what is still unchecked is that they *look like* an origin triple
   (`|x|,|y| < 1e6`, not zero, not a tiny integer) with a plausible pitch and a nonzero
   validity word in front of them. One-liner used for this:

   ```bash
   python3 - <<'PY'
   import struct
   BASE, addrs, files = 0x82000000, (0x91BCC9D8, 0x91BF5418), ("dump1.bin", "dump2.bin")
   for a in addrs:
       print("== %08X" % a)
       for name in files:
           with open(name, "rb") as f:
               f.seek(a - BASE - 0x30); raw = f.read(0x40)
           wi, wf = struct.unpack(">16I", raw), struct.unpack(">16f", raw)
           for i in range(16):
               print("  %08X  %12.3f  %08X  %s" % (a - 0x30 + 4*i, wf[i], wi[i], name))
   PY
   ```

3. **How the turn was performed** — already answered: touchscreen left stick, training mode,
   after passing the ball, 180 degrees (user's words). Do not ask this again; only ask them to
   confirm the *applied angle* (see step 4) if the checks above stay ambiguous.
4. **Only if needed, one third capture (text output only, never the `.bin`):** stand still, no
   input, and take a pair ~2 s apart (the control: anything moving there is noise, not
   facing); then a 30- or 45-degree turn with the left stick, a dump right after release and
   one ~2 s later. The control pair removes counters/easing; the settled pair separates the
   latched body yaw (the doc says `0x828EB178` sets a latch bit at `player+0xD60` and returns
   immediately after) from animation- and camera-driven angles that keep easing. A true
   `atan2` yaw follows 45.0x; a snapping writer gives exactly 45.000.

Do not relink the engine or write `runtime/title.h` constants until a candidate has passed
the layout check, the pointer check and the arbitrary-angle check. Do not upload APK or dump
files. Keep `pes/default.xex` and `pes/default.pe` out of git.

## 5. Useful file inventory

| Path | What it is |
|---|---|
| `docs/game-state-signals.md` | the doc this handoff references: the client chain, `player::Locate`'s reads, the `atan2` pipeline, the dump guidance |
| `runtime/player.cpp` (`Locate` ~735–742, `ball::Read` ~926–941) | the exact reads a derived chain must satisfy |
| `runtime/title.h` | the five placeholders, all `0`; the only place the derived addresses go |
| `tools/guest_dump_scan.py` | the scanner, incl. the `--raw` mode added this session; `--chase` default `0x400` |
| `runtime/gpu/debug_watch.cpp` (~113–131) | the always-built `dump_guest` watcher the pause-menu row drives |
| `runtime/guest_dump.cpp` | the `PES17_DUMP_GUEST` timer, behind `#if PES17_DIAGNOSTICS` (off in the shipped engine) |
| `android/.../GameActivity.kt` (`pauseScreen`, after `editControls`) | the `Dump guest memory` row and `dumpGuestMemory()` |
| `docs/switches.md`, `docs/PORTING.md` | the switches table and the files/ command table, both updated for the row |
| `tools/heading_probe.py` | the Termux-ready scanner/prober that does everything in section 4 in one file (see section 6) |

## 6. `tools/heading_probe.py` (the tool to hand the user next)

A single standard-library-only Python 3 file the user runs in Termux on the phone, so no `.bin`
file and no APK ever leaves the device. Four subcommands:

- `shape D.bin` — **one dump, no turn**: every word in the image (or with `--anywhere`, the
  whole dump) that points at a block shaped like the client state, i.e. `player::Locate` read
  as a search instead of a reader: nonzero validity word, three finite position floats, a pitch
  inside −90..90, a yaw inside ±360; filler (`0xDEAD` headers, integers read as floats) and
  values past the reader's limits are rejected and counted with `--verdict`. Each fit prints
  the word(s) that point at it — that word is `T_DATA_ClientStates` — with `--words` for the raw
  six. This is the pass that needs no second dump; run it first.
- `scan A.bin B.bin` — candidate heading floats between two dumps, with pointer evidence; the
  pointer-chase window defaults to **0x4000** (not the runtime's too-narrow 0x400) and can be
  widened to `--chase 0x40000`. Blocks the two dumps share byte-for-byte are skipped, so a
  480 MiB pair is a few seconds of reading, not minutes.
- `probe --at 0xADDR ...` — dumps the words around an address against the documented client
  block (`validity -0x14`, `x,y,z -0x10..-0x8`, `pitch -0x4`, `yaw +0x0`) and says whether the
  shape fits or is filler/denormal/wrong, per `player::Locate`.
- `track D1 D2 [D3 [D4]]` — **two or more** dumps, compared as *consecutive* pairs (nothing is
  fixed at four). Four dumps (still, still, turned, turned) give control / turn / settle. Three
  dumps work too: `--control N` names the pair that had no input, defaulting to pair 1 only
  when four or more dumps are given, so a three-shot (facing, turned, still) sequence is never
  branded noise. Verdicts: `noise` (stepped in the pair with no input), `BEST` (stepped in
  exactly one pair and held in the next), `stepped in pairs N, M` (repeated turn or an angle
  still easing). Blind spot: only angle-sized steps (within `--tolerance` of `--step`) count, so
  a slowly easing camera reads as “held”.

Published copies (the workspace copy is the source of truth):
sha256 `2319a99dd90a3d0777a313152cc41b5c9a7fcae320791250f3954398bbee8f42`, 34,944 bytes
(md5 `f9d3bb7aa5c025ed0062ffd0433d6279`), 2026-12-04; test-covered against synthetic dumps
(180/45 degree bursts, decoy filtered by the quiet-neighbour rule, filler window rejected,
2/3/4-dump `track` verdicts, 480 MiB pair scanned in 2.7 s and a 4-dump `track` in 1.4 s on
this VM with cached files; `shape` finds a planted block through a global, through a heap-held
pointer with `--anywhere`, rejects `0xDEAD`-header filler and out-of-range pitch as the first
failing check, and scans a 480 MiB dump in 0.4 s).

- Direct file (filebin, `?download` needed, 6 days) — **use this bin**; the older
  `pes17heading2026` copy is the three-subcommand version and is stale:
  <https://filebin.net/pes17shape2026/heading_probe.py?download>
- Gofile page (this build; anonymous downloads get the web page only):
  <https://gofile.io/d/oC3fkLEC>

Termux, once: `pkg install python`, then
`mkdir -p ~/storage/shared/pes17dumps && cd ~/storage/shared/pes17dumps`, download, and
`echo '<sha256>  heading_probe.py' | sha256sum -c -` before running it. Note Gofile serves only
its web page to anonymous clients (the API answers `error-notPremium`), which is why the
one-liner uses the filebin link; the Gofile page is the browser fallback.

Nothing in this tool guesses: it reports what the dumps contain and where the documented
checks fail. It does not write `runtime/title.h` — only a human-authorized edit does that.
