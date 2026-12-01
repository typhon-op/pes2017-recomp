#!/usr/bin/env bash
# Auto vs Off on a real phone, measured rather than estimated: one launch and one
# match per mode, the same match both times (tools/to_match.sh drives to the
# same Exhibition kick-off), then the runtime's own numbers out of game.log plus
# adb's memory and thermal readings.
#
#   tools/mali_ab.sh                 # auto, then off
#   tools/mali_ab.sh auto off auto   # any order, repeated as given
#
# env:
#   DEVICE=<adb serial>   needed when more than one phone is attached
#   WINDOW=<seconds>      match window measured per mode (default 60)
#   OUT=<dir>             where the logs and the summary go (default /tmp/mali-ab)
#
# The mode is forced with files/env_override (runtime/android/perf.cpp reads it
# before the renderer starts), so a run is one process start with exactly the
# mode it was given and no tapping through Settings. An env_override the phone
# already had is put back on exit, and nothing is uninstalled, no cache is
# cleared and the texture store is left in place: the first mode of a pair is the
# cold cache, a repeat of it is the warm one.
#
# Install the build under test first (the debug APK, or tools/deploy.sh).
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"
PKG=com.pes2017.recomp
F=/sdcard/Android/data/$PKG/files
LOG=$F/game.log
WINDOW=${WINDOW:-60}
OUT=${OUT:-/tmp/mali-ab}
MODES=${*:-auto off}
[ -n "${DEVICE:-}" ] && export ANDROID_SERIAL=$DEVICE
A=(adb ${DEVICE:+-s "$DEVICE"})

command -v adb >/dev/null || { echo "adb is not on PATH"; exit 1; }
command -v python3 >/dev/null || { echo "python3 is needed for the summary"; exit 1; }
"${A[@]}" devices | grep -qw device || { echo "no device attached (set DEVICE=<serial>)"; exit 1; }
[ -x tools/to_match.sh ] || { echo "tools/to_match.sh is missing"; exit 1; }

mkdir -p "$OUT"
: >"$OUT/summary.tsv"

# What the phone is, so the report cannot be read as another device's numbers.
{
    for p in ro.product.model ro.board.platform ro.build.version.release ro.hardware.vulkan; do
        printf '%s=%s\n' "$p" "$("${A[@]}" shell getprop $p | tr -d '\r')"
    done
} | tee "$OUT/device.txt"

# Put back whatever env_override the phone had; the pair is measured through ours.
had_override=0
if "${A[@]}" shell "[ -f $F/env_override ]" >/dev/null 2>&1; then
    had_override=1
    "${A[@]}" pull "$F/env_override" "$OUT/env_override.before" >/dev/null
fi
restore() {
    if [ "$had_override" = 1 ]; then
        "${A[@]}" push "$OUT/env_override.before" "$F/env_override" >/dev/null
    else
        "${A[@]}" shell "rm -f $F/env_override" >/dev/null 2>&1 || true
    fi
}
trap restore EXIT

for mode in $MODES; do
    case $mode in auto|off|on) ;; *) echo "unknown mode '$mode' (auto, off, on)"; exit 1 ;; esac
    echo "== $mode: launching and driving to kick-off"
    "${A[@]}" shell "echo PES17_MALI_COMPAT=$mode > $F/env_override"
    "${A[@]}" shell am force-stop $PKG
    if ! tools/to_match.sh "$OUT/$mode" 0 kickoff >"$OUT/$mode-drive.txt" 2>&1; then
        echo "   could not reach kick-off (see $OUT/$mode-drive.txt)"
        tail -3 "$OUT/$mode-drive.txt" || true
        continue
    fi
    echo "== $mode: measuring ${WINDOW}s of the match"
    sleep $((WINDOW / 2))
    pid=$("${A[@]}" shell pidof $PKG:game | tr -d '\r')
    "${A[@]}" shell "dumpsys meminfo ${pid:-$PKG}" >"$OUT/$mode-meminfo.txt" 2>&1 || true
    "${A[@]}" shell "cat /sys/class/thermal/thermal_zone*/temp 2>/dev/null" | tr -d '\r' >"$OUT/$mode-temp.txt" || true
    sleep $((WINDOW - WINDOW / 2))
    # The run's own section of game.log (the engine marks every launch).
    marker=$("${A[@]}" shell "grep -n '^===== new run' $LOG | tail -1 | cut -d: -f1" | tr -d '\r')
    "${A[@]}" exec-out "tail -n +${marker:-1} $LOG" >"$OUT/$mode-game.log"
    # The record behind Settings > Graphics, read with the debug build's run-as.
    "${A[@]}" shell "run-as $PKG cat files/mali_compat_status.txt" >"$OUT/$mode-status.txt" 2>/dev/null || true
    tr -d '\r' <"$OUT/$mode-status.txt" >"$OUT/$mode-status.clean" 2>/dev/null || true
    python3 - "$mode" "$OUT/$mode-game.log" "$OUT/$mode-status.clean" \
        "$OUT/$mode-meminfo.txt" "$OUT/$mode-temp.txt" "$OUT/summary.tsv" <<'PY'
import os, re, sys

mode, log_path, status_path, mem_path, temp_path, tsv = sys.argv[1:7]
log = open(log_path, errors="replace").read()
status = open(status_path, errors="replace").read() if os.path.exists(status_path) else ""

def field(name):
    m = re.search(rf"^{name}=(.*)$", status, re.M)
    return m.group(1).strip() if m else ""

mali_line = next((l for l in log.splitlines() if "vulkan: mali compatibility" in l), "")
if not mali_line:
    print(f"{mode}: no 'vulkan: mali compatibility' line -- the run did not reach the renderer")
    print(f"{mode}\tmissing\t\t\t\t\t\t\t", file=open(tsv, "a"))
    sys.exit(0)
ran = re.search(r"mali compatibility (\w+)", mali_line)
if ran and ran.group(1) != mode:
    print(f"{mode}: WARNING the run says '{ran.group(1)}' -- a stale env_override or the app reset it")

active = {"1": "yes", "0": "no"}.get(field("active"), "?")
perf = [float(m.group(1)) for m in re.finditer(r"perf: ([0-9.]+) fps", log)]
windows = [(int(a), int(b)) for a, b in re.findall(r"tele: fps (\d+) worst (\d+)", log)]
win_fps = [w[0] for w in windows]
worst = min((w[1] for w in windows), default=0)
store = next((l.strip() for l in log.splitlines() if "tex: store" in l), "tex: store no stats")
astc = next((l.strip() for l in log.splitlines() if "tex: bc->astc" in l), "tex: bc->astc no transcodes")

pss_mb = ""
if os.path.exists(mem_path):
    m = re.search(r"^\s*TOTAL(?: PSS)?:?\s+(\d+)", open(mem_path, errors="replace").read(), re.M)
    if m:
        pss_mb = f"{int(m.group(1)) / 1024:.0f}"
temp_c = ""
if os.path.exists(temp_path):
    values = [int(v) for v in open(temp_path, errors="replace").read().split() if v.strip().isdigit()]
    if values:
        temp_c = f"{max(values) / 1000:.1f}"

mean = f"{sum(perf) / len(perf):.1f}" if perf else ""
low = str(min(win_fps)) if win_fps else ""
worst_fps = str(worst) if worst else ""
worst_ms = f"{1000 / worst:.1f}" if worst else ""

print(f"--- {mode} ---")
print(f"  {mali_line.strip()}")
print(f"  status record: mode={field('mode') or '?'} active={active}")
print(f"  fps: mean {mean or 'n/a'} over {len(perf)} window(s); lowest window {low or 'n/a'};"
      f" worst frame {worst_fps or 'n/a'} fps / {worst_ms or 'n/a'} ms")
print(f"  memory: {pss_mb or 'n/a'} MB PSS; temp {temp_c or 'n/a'} C")
print(f"  {astc}")
print(f"  {store}")
with open(tsv, "a") as f:
    f.write("\t".join([mode, active, mean, low, worst_fps, worst_ms, pss_mb, temp_c]) + "\n")
PY
done

"${A[@]}" shell am force-stop $PKG >/dev/null 2>&1 || true

echo
echo "== Auto vs Off (mean fps and memory are averages over the same match window)"
python3 - "$OUT/summary.tsv" <<'PY'
import sys
rows = [l.rstrip("\n").split("\t") for l in open(sys.argv[1]) if l.strip()]
head = ["mode", "active", "mean fps", "low win", "worst", "worst ms", "PSS MB", "temp C"]
width = [max(len(head[i]), *(len(r[i]) if i < len(r) else 0 for r in rows)) for i in range(len(head))]
print("  ".join(h.ljust(width[i]) for i, h in enumerate(head)))
for r in rows:
    print("  ".join((r[i] if i < len(r) else "").ljust(width[i]) for i in range(len(head))))
print("\nA difference inside the window-to-window spread is inconclusive, not an improvement.")
PY
