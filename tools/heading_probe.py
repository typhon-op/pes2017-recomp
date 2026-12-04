#!/usr/bin/env python3
"""heading_probe.py -- find the player's body heading in pause-menu guest dumps.

Reads the whole-bank `guest_dump.bin` files the debug build writes (the pause
menu's **Dump guest memory**: guest 0x82000000..0xA0000000, big-endian, one
480 MiB file per dump) and answers four questions without any other tool:

  scan    Which floats stepped by an angle between two dumps, and which word in
          the image points at each one?  (The chain `runtime/title.h` needs.)

  probe   What are the words around a given address, laid out against the
          documented client block: validity word, x,y,z origin, pitch, yaw?

  track   Two or more dumps in the order they were taken: what moved in each
          consecutive pair, tabulated with a verdict.  Four dumps
          (still, still, turned, turned) give the full check; three
          (facing, turned, still) also work, and --control names which pair had
          no input so a turn pair is never mistaken for the control.

  shape   One dump, no turn, no second file: every word in the image that points
          at a block shaped like the client state -- nonzero validity, three
          finite position floats, a pitch inside -90..90 -- so the chain is
          found by the shape `player::Locate` already tests rather than by a
          difference.  A turn is not needed because the shape is what a diff
          was only ever a shortcut for.

Standard library only, Python 3.8+, no network, nothing written to disk.
Termux:  pkg install python

Reading a dump takes a few seconds per 100 MiB; `scan` skips every 256 KiB block
the two dumps share byte-for-byte, so only the parts that actually changed are
looked at.

Examples (all paths are plain files on the phone):

    python3 heading_probe.py shape dump1.bin
    python3 heading_probe.py scan dump1.bin dump2.bin
    python3 heading_probe.py scan --chase 0x40000 dump1.bin dump2.bin
    python3 heading_probe.py probe --at 0x91BCC9D8 0x91BF5418 dump1.bin dump2.bin
    python3 heading_probe.py track still1.bin still2.bin turn1.bin turn2.bin
    python3 heading_probe.py track --control 0 facing.bin turned.bin still.bin

Note: nothing here proves a candidate is the heading.  `scan` finds values that
behave like one; `probe` checks the block shape of an address; `track` checks the
latch; `shape` searches for the block that already has the documented shape.
Write a constant into `runtime/title.h` only when the evidence agrees, and
confirm the pick with a write watchpoint (`files/watch_guest`) before trusting
it.
"""

import argparse
import array
import collections
import math
import os
import struct
import sys

# runtime/guest_memory.h: the dump starts at the image base, the heap begins at
# kHeapBase, and the bank ends at kHeapEnd.
BASE_DEFAULT = 0x82000000
HEAP_BASE_DEFAULT = 0x84100000
BANK_END = 0xA0000000

# Compare in 256 KiB blocks: a block the two dumps share byte-for-byte cannot
# hold a changed float, so it is skipped without reading it as words.
BLOCK = 256 * 1024
# Read this much either side of a block so the quiet-neighbour filter can see
# across the block boundary instead of skipping the edge words.
PAD = 64


# ---------------------------------------------------------------- primitives

def floats_of(raw):
    """The big-endian words of a block, as floats (the guest's own layout)."""
    words = array.array("f")
    words.frombytes(raw[: len(raw) - len(raw) % 4])
    if sys.byteorder == "little":
        words.byteswap()
    return words


def ints_of(raw):
    """The big-endian words of a block, as unsigned 32-bit integers."""
    words = array.array("I")
    words.frombytes(raw[: len(raw) - len(raw) % 4])
    if sys.byteorder == "little":
        words.byteswap()
    return words


def wrap(delta, period):
    """Signed difference inside a circle, so +180 is not reported as -180."""
    return (delta + period / 2.0) % period - period / 2.0


def classify(first, second, targets, tolerance):
    """How far the value stepped, in degrees, or None if it is not an angle.

    A heading is kept in degrees (0..360 or -180..180) or in radians; a value
    alone cannot say which, so both readings are tried and the one matching a
    requested step is reported with its unit.
    """
    if not (math.isfinite(first) and math.isfinite(second)):
        return None
    if max(abs(first), abs(second)) <= 720.0:
        delta = wrap(second - first, 360.0)
        for target in targets:
            if abs(abs(delta) - target) <= tolerance:
                return "deg", delta, target
    if max(abs(first), abs(second)) <= 2.0 * math.pi + 0.01:
        delta = wrap(second - first, 2.0 * math.pi)
        for target in targets:
            if abs(abs(math.degrees(delta)) - target) <= tolerance:
                return "rad", math.degrees(delta), target
    return None


def scan_region(raw_a, words_a, raw_b, words_b, base, targets, tolerance, quiet,
                lo=0, hi=None):
    """Words in [lo, hi) that stepped by an angle while their neighbours held."""
    hits = []
    limit = min(len(words_a), len(words_b))
    first_word = (lo + 3) // 4
    last_word = limit if hi is None else min(limit, hi // 4)
    for index in range(first_word, last_word):
        first = words_a[index]
        second = words_b[index]
        if first == second:
            continue
        offset = index * 4
        if quiet:
            before = offset - quiet * 4
            after = offset + 4
            if before < 0 or after + quiet * 4 > min(len(raw_a), len(raw_b)):
                continue
            if raw_a[before:offset] != raw_b[before:offset]:
                continue
            if raw_a[after:after + quiet * 4] != raw_b[after:after + quiet * 4]:
                continue
        found = classify(first, second, targets, tolerance)
        if found:
            unit, delta, target = found
            hits.append({"address": base + offset, "first": first,
                         "second": second, "unit": unit, "delta": delta,
                         "target": target})
    return hits


def compare(path_a, path_b, base, size, targets, tolerance, quiet, progress):
    """Every candidate between two dumps, block by block (unread blocks skipped)."""
    hits = []
    total = max(1, size)
    done = 0
    with open(path_a, "rb") as fa, open(path_b, "rb") as fb:
        for start in range(0, size, BLOCK):
            span = min(BLOCK, size - start)
            read_at = max(0, start - PAD)
            read_len = min(size, start + span + PAD) - read_at
            fa.seek(read_at)
            fb.seek(read_at)
            raw_a = fa.read(read_len)
            raw_b = fb.read(read_len)
            done += span
            if progress and done % (16 * 1024 * 1024) < BLOCK:
                sys.stderr.write("\r  read %d/%d MiB" % (done >> 20, total >> 20))
                sys.stderr.flush()
            if len(raw_a) != len(raw_b):
                break
            if raw_a == raw_b:
                continue
            lo = start - read_at
            hits += scan_region(raw_a, floats_of(raw_a), raw_b, floats_of(raw_b),
                                base + read_at, targets, tolerance, quiet,
                                lo=lo, hi=lo + span)
    if progress:
        sys.stderr.write("\r  read %d/%d MiB\n" % (total >> 20, total >> 20))
    return hits


def pointer_evidence(path, base, heap_base, hits, chase, image_limit=None):
    """For each candidate, the image words whose value points into its window.

    The runtime reads the client state through a pointer in the image, so a word
    at most `chase` bytes below a heap candidate, holding a heap address, is how
    the chain starts.  A whole-bank dump has no `.ptrs` list, so this is read
    back out of the image's own words.
    """
    out = {hit["address"]: [] for hit in hits}
    if not hits:
        return out
    windows = [(hit["address"] - chase, hit["address"], hit["address"])
               for hit in hits]
    size = min(os.path.getsize(path), image_limit or (heap_base - base))
    if size <= 0:
        return out
    with open(path, "rb") as handle:
        for start in range(0, size, BLOCK):
            handle.seek(start)
            raw = handle.read(min(BLOCK, size - start))
            for index, value in enumerate(ints_of(raw)):
                if value < heap_base or value & 3:
                    continue
                at = base + start + index * 4
                for low, high, address in windows:
                    if low < value <= high and len(out[address]) < 200:
                        out[address].append(at)
    return out


def read_words_at(path, base, addresses, count_before, count_after):
    """A window of words around each address in one dump: [(rel, addr, int, float)]."""
    out = {}
    with open(path, "rb") as handle:
        for address in addresses:
            start = address - count_before * 4
            handle.seek(start - base)
            raw = handle.read((count_before + count_after) * 4)
            if len(raw) < (count_before + count_after) * 4:
                out[address] = None
                continue
            ints = struct.unpack(">%dI" % (count_before + count_after), raw)
            flts = struct.unpack(">%df" % (count_before + count_after), raw)
            out[address] = [(index - count_before, address + (index - count_before) * 4,
                             ints[index], flts[index])
                            for index in range(count_before + count_after)]
    return out


def fmt_mib(size):
    return "%.1f MiB" % (size / (1024.0 * 1024.0))


def sizes_of(paths):
    return [os.path.getsize(path) for path in paths]


def check_paths(paths):
    for path in paths:
        if not os.path.exists(path):
            print("missing dump: %s" % path, file=sys.stderr)
            return False
    return True


# -------------------------------------------------------------------- scan

def do_scan(args):
    if len(args.dumps) < 2:
        print("scan needs at least two dumps: scan A.bin B.bin [C.bin ...]",
              file=sys.stderr)
        return 2
    if not check_paths(args.dumps):
        return 2
    base = int(args.base, 0)
    heap_base = int(args.heap_base, 0)
    chase = int(args.chase, 0)
    targets = [float(text) for text in args.step.split(",") if text.strip()]
    quiet = 0 if args.all else args.quiet
    limited = int(args.max_size, 0) if args.max_size else None
    reference = args.dumps[0]
    ref_size = sizes_of([reference])[0]
    print("reference %s, %s, base %08X, heap %08X, chase 0x%X"
          % (reference, fmt_mib(ref_size), base, heap_base, chase))

    for other in args.dumps[1:]:
        size = min(ref_size, sizes_of([other])[0])
        if limited:
            size = min(size, limited)
        print("\n%s -> %s   (%s compared)" % (reference, other, fmt_mib(size)))
        hits = compare(reference, other, base, size, targets, args.tolerance,
                       quiet, args.progress)
        if args.heap_only:
            hits = [hit for hit in hits if hit["address"] >= heap_base]
        elif args.image_only:
            hits = [hit for hit in hits if hit["address"] < heap_base]
        print("  %d candidate heading float(s)" % len(hits))
        if not hits:
            print("  none.  Nothing changed by ~%s degrees outside its neighbours;"
                  % ",".join("%g" % t for t in targets))
            print("  check the dumps differ at all (md5sum), or widen --step / --tolerance.")
            continue
        hits.sort(key=lambda hit: (-abs(hit["delta"]), hit["address"]))
        if args.top:
            hits = hits[: args.top]
        evidence = {}
        if not args.no_pointers:
            evidence = pointer_evidence(reference, base, heap_base, hits, chase,
                                        int(args.image_limit, 0) if args.image_limit else None)
        for hit in hits:
            print("  %08X  %10.3f -> %10.3f  %+8.2f %s (step %g)"
                  % (hit["address"], hit["first"], hit["second"], hit["delta"],
                     hit["unit"], hit["target"]))
            if hit["address"] < heap_base or args.no_pointers:
                continue
            leaders = evidence.get(hit["address"]) or []
            if leaders:
                more = (" (+%d more, %d in total)" % (len(leaders) - 6, len(leaders))
                        if len(leaders) > 6 else "")
                print("      image word(s) pointing into [%08X, %08X): %s%s"
                      % (hit["address"] - chase, hit["address"],
                         ", ".join("%08X" % value for value in leaders[:6]), more))
            else:
                print("      no image word points into [%08X, %08X)"
                      % (hit["address"] - chase, hit["address"]))
        if args.everything:
            print("\n  the same address in every pair (the narrowest list):")
            seen = {}
            for hit in hits:
                seen.setdefault(hit["address"], []).append(hit["delta"])
            for address in sorted(seen):
                deltas = seen[address]
                print("    %08X  %s" % (address, ", ".join("%+.2f" % d for d in deltas)))
    return 0


# ------------------------------------------------------------------- probe

def do_probe(args):
    if not check_paths(args.dumps):
        return 2
    base = int(args.base, 0)
    addresses = [int(piece, 0) for group in args.at for piece in group.split(",") if piece]
    before = int(args.before, 0) // 4
    after = int(args.after, 0) // 4
    labels = {-5: "validity", -4: "x", -3: "y", -2: "z", -1: "pitch", 0: "yaw"}
    for address in addresses:
        print("\n== %08X   client block: validity at -0x14, origin x,y,z at "
              "-0x10..-0x8,\n            pitch at -0x4, yaw at +0x0" % address)
        for path in args.dumps:
            rows = read_words_at(path, base, [address], before, after)[address]
            print("   %s" % path)
            if rows is None:
                print("     (past the end of this dump)")
                continue
            for rel, at, integer, value in rows:
                note = labels.get(rel, "")
                print("     %+03X  %08X  %10d   %14.6f   %s"
                      % (rel * 4, at, integer, value, note))
            block = {rel: value for rel, _, integer, value in rows}
            origin = [block.get(-4), block.get(-3), block.get(-2)]
            pitch = block.get(-1)
            validity = next((integer for rel, _, integer, value in rows if rel == -5), 0)
            problems = []
            if len({integer for _, _, integer, _ in rows}) == 1:
                problems.append("every word in the window is the same value "
                                "(filler, not a record)")
            if len(set(validity.to_bytes(4, "big"))) == 1:
                problems.append("validity word %08X is a repeated byte (filler)" % validity)
            if not validity:
                problems.append("validity word is zero")
            tiny = [name for name, value in zip("xyz", origin)
                    if value is not None and math.isfinite(value) and abs(value) < 1e-20]
            if tiny or (pitch is not None and math.isfinite(pitch) and abs(pitch) < 1e-20):
                problems.append("origin/pitch are denormals, not positions "
                                "(%s ~ 1e-28: filler)"
                                % ",".join(tiny or ["pitch"]))
            for name, value in zip("xyz", origin):
                if value is None or not math.isfinite(value):
                    problems.append("%s is not finite" % name)
                elif abs(value) >= 1e6:
                    problems.append("%s is %.1f, past the reader's 1e6 limit" % (name, value))
            if pitch is None or not math.isfinite(pitch):
                problems.append("pitch is not finite")
            elif abs(pitch) > 90.0:
                problems.append("pitch %.2f is outside -90..90" % pitch)
            if problems:
                print("     -> not the documented shape: %s" % "; ".join(problems))
            else:
                print("     -> shape fits: validity %08X, origin (%.2f, %.2f, %.2f), "
                      "pitch %.2f" % (validity, origin[0], origin[1], origin[2], pitch))
    return 0


# ------------------------------------------------------------------- shape

def pointer_words(path, base, start, stop, heap_base, bank_end, progress=False):
    """{target: [address of the word holding it]} for words pointing into the heap.

    The runtime reaches the client state through a pointer in the image
    (`T_DATA_ClientStates`, one word), so the image is the default source.  A
    block that is itself a pointer (a table of clients) is found only with
    --anywhere, which reads the heap as well.
    """
    found = collections.defaultdict(list)
    stop = min(stop, base + os.path.getsize(path))     # guest address, not bytes
    start = max(start, base)
    done = 0
    with open(path, "rb") as handle:
        for at in range(start, stop, BLOCK):
            span = min(BLOCK, stop - at)
            handle.seek(at - base)
            raw = handle.read(span)
            if len(raw) < span:
                break
            done += span
            if progress and done % (16 * 1024 * 1024) < BLOCK:
                sys.stderr.write("\r  scanned %d MiB" % (done >> 20))
                sys.stderr.flush()
            for index, value in enumerate(ints_of(raw)):
                if value < heap_base or value >= bank_end or value & 3:
                    continue
                found[value].append(at + index * 4)
    if progress:
        sys.stderr.write("\r  scanned %d MiB\n" % (done >> 20))
    return found


def read_client_block(path, base, target):
    """The six words of the documented block, or None when the dump ends early."""
    before, after = 5, 1                      # -0x14 .. +0x4, in words
    handle = open(path, "rb")
    try:
        handle.seek(target - before * 4 - base)
        raw = handle.read((before + after) * 4)
    finally:
        handle.close()
    if len(raw) < (before + after) * 4:
        return None
    values = struct.unpack(">6f", raw)
    return {"validity": struct.unpack_from(">I", raw, 0)[0],
            "x": values[1], "y": values[2], "z": values[3],
            "pitch": values[4], "yaw": values[5],
            "words": struct.unpack(">6I", raw)}


def shape_problems(block):
    """Why a block is not the client state, as short labels; [] when it fits.

    The first three are `player::Locate`'s own tests (`runtime/player.cpp`): a
    nonzero validity word, positions the reader accepts, and a pitch it does not
    reject.  The rest are what the dump diff kept hitting instead: a word of one
    repeated byte, and an integer read as a float (a denormal near 1e-39), which
    is exactly the `0xDEAD / 0x10009 / 0x860` record header `probe` prints.
    """
    problems = []
    validity = block["validity"]
    if not validity:
        problems.append("validity zero")
    elif len(set(validity.to_bytes(4, "big"))) == 1:
        problems.append("validity %08X is one repeated byte (filler)" % validity)
    for name in ("x", "y", "z", "pitch", "yaw"):
        value = block[name]
        if not math.isfinite(value):
            problems.append("%s not finite" % name)
        elif value != 0.0 and abs(value) < 1e-20:
            problems.append("%s denormal, an integer read as a float" % name)
    if problems:
        return problems
    for name in ("x", "y"):
        if abs(block[name]) >= 1e6:
            problems.append("%s past the reader's 1e6" % name)
    if abs(block["pitch"]) > 90.0:
        problems.append("pitch %.2f outside -90..90" % block["pitch"])
    if abs(block["yaw"]) > 360.0:
        problems.append("yaw %.3f outside +-360" % block["yaw"])
    return problems


def shape_score(block):
    """How much the values look like a player on a pitch, not just a shape."""
    score = 0.0
    if 0 < block["validity"] <= 0xFFFF:
        score += 2.0                       # a flag, not an address
    ground = math.hypot(block["x"], block["y"])
    if 1.0 <= ground <= 20000.0:
        score += 3.0                       # the title's world units
    if abs(block["z"]) <= 2000.0:
        score += 1.0
    if -60.0 <= block["pitch"] <= 60.0:
        score += 1.0
    if 0.0 <= block["yaw"] < 360.0:
        score += 2.0                       # degrees, counter-clockwise from +x
    return score


def do_shape(args):
    if len(args.dumps) != 1:
        print("shape reads one dump: shape dump1.bin", file=sys.stderr)
        return 2
    if not check_paths(args.dumps):
        return 2
    dump = args.dumps[0]
    base = int(args.base, 0)
    heap_base = int(args.heap_base, 0)
    bank_end = int(args.bank_end, 0)
    size = os.path.getsize(dump)
    end = base + size
    if heap_base >= end:
        print("this dump ends at %08X, before the heap starts at %08X; pass "
              "the right --heap-base/--base" % (end, heap_base), file=sys.stderr)
        return 2

    stop = end if args.anywhere else min(heap_base, end)
    sources = pointer_words(dump, base, base, stop, heap_base, bank_end, args.progress)
    targets = sorted(sources)
    print("dump %s, %s, base %08X, heap from %08X, bank end %08X"
          % (dump, fmt_mib(size), base, heap_base, bank_end))
    print("  %d word(s) in the %s point into the heap (%d distinct block%s)"
          % (sum(len(v) for v in sources.values()),
             "whole dump" if args.anywhere else "image", len(targets),
             "" if len(targets) == 1 else "s"))
    if args.max_pointers and len(targets) > args.max_pointers:
        print("  only the first %d are read; --max-pointers raises that (0 reads all)"
              % args.max_pointers)
        targets = targets[: args.max_pointers]

    hits = []
    rejects = collections.Counter()
    for number, target in enumerate(targets):
        if args.progress and number % 2000 == 1999:
            sys.stderr.write("\r  block %d/%d" % (number + 1, len(targets)))
            sys.stderr.flush()
        block = read_client_block(dump, base, target)
        if block is None:
            continue
        problems = shape_problems(block)
        if problems:
            rejects[problems[0]] += 1
            continue
        hits.append((shape_score(block), target, block, sources[target]))

    if not hits:
        print("\nno block fitted.  %d candidate(s) read, rejected as:" % len(targets))
        for why, count in rejects.most_common(8):
            print("   %6d  %s" % (count, why))
        print("\n  nothing was changed.  Next, in order:")
        print("   - --anywhere, for a chain whose pointer lives in the heap, not the image")
        print("   - probe the header of the record family the diff found (validity "
              "0xDEAD), in case the layout here is the title's own and not viewpos's")
        print("   - files/watch_guest on the 4 KiB page of the best candidate, to see "
              "which sub_ writes it at all")
        return 1

    hits.sort(key=lambda hit: (-hit[0], hit[1]))
    print("\n%d block(s) fit the documented shape, best first:" % len(hits))
    for score, target, block, globals_at in hits[: args.top]:
        leaders = ", ".join("%08X" % at for at in globals_at[:6])
        more = (" (+%d more)" % (len(globals_at) - 6)) if len(globals_at) > 6 else ""
        print("\n%08X   score %.1f   pointed at by %d word(s): %s%s"
              % (target, score, len(globals_at), leaders, more))
        print("    validity %08X   origin (%9.3f, %9.3f, %9.3f)   pitch %7.2f   yaw %8.3f"
              % (block["validity"], block["x"], block["y"], block["z"],
                 block["pitch"], block["yaw"]))
        if args.words:
            print("    words    %s" % " ".join("%08X" % word for word in block["words"]))
        if 0.0 <= block["yaw"] < 360.0:
            print("    yaw is in 0..360, the title's own convention; the global is "
                  "above and +0x0 is the field")
        elif -180.0 <= block["yaw"] <= 180.0:
            print("    yaw is in -180..180: the title wraps somewhere; check it against "
                  "a second dump before writing it down")
        if not 0.0 <= block["pitch"] <= 90.0 and abs(block["pitch"]) > 1e-9:
            print("    pitch is negative: the sign the reader assumes is unproven")
    print("\n%d candidate(s) read; %d fitted, %d rejected.  A fit is still only "
          "a shape -- confirm the writer (files/watch_guest) or a second dump "
          "before a constant goes into runtime/title.h."
          % (len(targets), len(hits), len(targets) - len(hits)))
    if args.verdict:
        print("rejected, by first failing check:")
        for why, count in rejects.most_common(8):
            print("   %6d  %s" % (count, why))
    return 0


# ------------------------------------------------------------------- track

def do_track(args):
    if len(args.dumps) < 2:
        print("track needs at least two dumps, in order", file=sys.stderr)
        return 2
    if not check_paths(args.dumps):
        return 2
    base = int(args.base, 0)
    heap_base = int(args.heap_base, 0)
    targets = [float(text) for text in args.step.split(",") if text.strip()]
    quiet = 0 if args.all else args.quiet
    sizes = sizes_of(args.dumps)
    pairs = [(args.dumps[index], args.dumps[index + 1])
             for index in range(len(args.dumps) - 1)]

    moves = []                 # one dict address -> delta per pair
    for index, (path_a, path_b) in enumerate(pairs):
        size = min(sizes[index], sizes[index + 1])
        print("\npair %d: %s -> %s" % (index + 1, path_a, path_b))
        hits = compare(path_a, path_b, base, size, targets, args.tolerance, quiet,
                       args.progress)
        deltas = {hit["address"]: hit for hit in hits}
        moves.append(deltas)
        print("  %d candidate heading float(s)" % len(hits))

    addresses = sorted({address for deltas in moves for address in deltas})
    if not addresses:
        print("\nnothing moved by an angle in any pair", file=sys.stderr)
        return 1

    table = []
    for address in addresses:
        values = []
        for path in args.dumps:
            raw = read_words_at(path, base, [address], 0, 1)[address]
            values.append(raw[0][3] if raw else float("nan"))
        deltas = [moves[index].get(address, {}).get("delta") for index in range(len(moves))]
        table.append((address, values, deltas))

    # The verdicts describe the pattern the dumps show; they do not assume which
    # pair held the turn, because a three-shot sequence (facing, turned, still)
    # puts the turn in pair 1 and the settling in pair 2.  Only the pair the user
    # names as having no input is used to reject a candidate.
    # A pair can only be called noise against a pair that had no input.  Four
    # dumps (still, still, turned, turned) make pair 1 that control by default;
    # with two or three dumps nothing is assumed, because a three-shot turn
    # sequence puts the turn in pair 1.
    if args.control is not None:
        control = args.control
    else:
        control = 1 if len(args.dumps) >= 4 else 0
    print("\n%-10s  %-5s  %s" % ("address", "tag", "values, in the order the dumps were given"))
    if control and 1 <= control <= len(pairs):
        print("%10s  %-5s  (pair %d is the no-input control)" % ("", "", control))
    else:
        print("%10s  %-5s  (no control pair assumed: pass --control N if one pair had no "
              "input)" % ("", ""))
    for address, values, deltas in table:
        moved = [index for index, delta in enumerate(deltas) if delta is not None]
        if control and 1 <= control <= len(deltas) and (control - 1) in moved:
            verdict = "noise: stepped in pair %d, which had no input" % control
        elif len(moved) == 1:
            where = moved[0] + 1
            after = ("held in pair %d" % (where + 1) if where < len(deltas)
                     else "no later pair to check")
            verdict = "BEST: stepped only in pair %d, %s" % (where, after)
        elif len(moved) > 1:
            verdict = ("stepped in pairs %s: a repeated turn, or an angle still easing"
                       % ", ".join(str(index + 1) for index in moved))
        else:
            verdict = "no step in any pair"
        tag = "noise" if verdict.startswith("noise") else "cand"
        print("%08X  %-5s  %s" % (address, tag,
                                  " ".join("%10.3f" % value for value in values)))
        print("%10s  %-5s  %s" % ("", "steps",
                                  " ".join("%+10.2f" % delta if delta is not None else "         ."
                                           for delta in deltas)))
        print("%10s  %s" % ("", verdict))

    if args.pointers:
        print("\npointer evidence for every candidate (chase 0x%X):"
              % int(args.chase, 0))
        chase = int(args.chase, 0)
        fake = [{"address": address} for address, _, _ in table]
        leaders = pointer_evidence(args.dumps[0], base, heap_base, fake, chase,
                                   int(args.image_limit, 0) if args.image_limit else None)
        for address, values, deltas in table:
            found = leaders.get(address) or []
            more = (" (+%d more)" % (len(found) - 6)) if len(found) > 6 else ""
            print("  %08X  %s" % (address, ", ".join("%08X" % v for v in found[:6]) + more
                                  if found else "no image word points into its window"))
    return 0


# --------------------------------------------------------------------- cli

def main(argv):
    parser = argparse.ArgumentParser(
        description="Find the player's body heading in whole-bank guest dumps "
                    "(pause menu: Dump guest memory).")
    sub = parser.add_subparsers(dest="command")

    def common(target):
        target.add_argument("dumps", nargs="+", help="whole-bank guest_dump files, in order")
        target.add_argument("--base", default=hex(BASE_DEFAULT),
                            help="guest address the dump starts at (default 0x82000000)")
        target.add_argument("--heap-base", default=hex(HEAP_BASE_DEFAULT),
                            help="where the heap starts (default 0x84100000)")
        target.add_argument("--step", default="90,180",
                            help="angle steps to look for, in degrees (default 90,180)")
        target.add_argument("--tolerance", type=float, default=5.0,
                            help="how far a step may be off, in degrees (default 5)")
        target.add_argument("--quiet", type=int, default=4,
                            help="words either side that must be unchanged (default 4)")
        target.add_argument("--all", action="store_true",
                            help="drop the quiet-neighbour filter")
        target.add_argument("--progress", action="store_true",
                            help="show read progress on stderr (default off, keeps output clean)")

    scan = sub.add_parser("scan", help="candidates between dumps, with pointer evidence")
    common(scan)
    scan.add_argument("--chase", default="0x4000",
                      help="how far below a hit a pointer may point (default 0x4000; "
                           "the runtime's own default, 0x400, is too narrow)")
    scan.add_argument("--image-limit", default=None,
                      help="only search this many bytes of the image for pointers")
    scan.add_argument("--max-size", default=None,
                      help="compare only this many bytes (default: the whole dump)")
    scan.add_argument("--top", type=int, default=0, help="print at most this many hits")
    scan.add_argument("--no-pointers", action="store_true",
                      help="skip the pointer search (much faster)")
    scan.add_argument("--heap-only", action="store_true", help="heap addresses only")
    scan.add_argument("--image-only", action="store_true", help="image addresses only")
    scan.add_argument("--everything", action="store_true",
                      help="also list addresses common to every pair")
    scan.set_defaults(func=do_scan)

    probe = sub.add_parser("probe", help="words around an address, as the client block")
    common(probe)
    probe.add_argument("--at", action="append", required=True, metavar="ADDRESS",
                       help="guest address, e.g. --at 0x91BCC9D8 --at 0x91BF5418 "
                            "(repeatable; commas also work)")
    probe.add_argument("--before", default="0x20", help="bytes to show before (default 0x20)")
    probe.add_argument("--after", default="0x10", help="bytes to show after (default 0x10)")
    probe.set_defaults(func=do_probe)

    shape = sub.add_parser("shape", help="one dump: every image pointer whose block fits the client shape")
    common(shape)
    shape.add_argument("--bank-end", default=hex(BANK_END),
                       help="where the bank ends (default 0xA0000000)")
    shape.add_argument("--anywhere", action="store_true",
                       help="take pointer words from the whole dump, not just the image "
                            "(slower; for a chain held in the heap)")
    shape.add_argument("--max-pointers", type=int, default=0,
                       help="read at most this many distinct blocks (default 0: all of them)")
    shape.add_argument("--top", type=int, default=25, help="print at most this many fits")
    shape.add_argument("--words", action="store_true",
                       help="also print the six 32-bit words of each block")
    shape.add_argument("--verdict", action="store_true",
                       help="also count the checks that rejected the rest")
    shape.set_defaults(func=do_shape)

    track = sub.add_parser("track", help="still, still, turned, turned: what moved, when")
    common(track)
    track.add_argument("--control", type=int, default=None, metavar="N",
                       help="1-based pair number taken with no input (default: pair 1 "
                            "when four or more dumps are given, none otherwise); "
                            "0 disables the noise check")
    track.add_argument("--pointers", action="store_true",
                       help="also print pointer evidence for every candidate")
    track.add_argument("--chase", default="0x4000", help="pointer window (default 0x4000)")
    track.add_argument("--image-limit", default=None,
                       help="only search this many bytes of the image for pointers")
    track.set_defaults(func=do_track)

    args = parser.parse_args(argv)
    if not getattr(args, "func", None):
        parser.print_help()
        return 2
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
