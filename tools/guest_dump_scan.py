#!/usr/bin/env python3
"""Find the player's heading in PES17_DUMP_GUEST snapshots by subtraction.

`PES17_DUMP_GUEST=<path>` writes, every few seconds, the title's image
(`<path>.NN`) and the memory its pointers lead into (`<path>.NN.chase`, one
`_CHASE`-byte chunk per line of `<path>.NN.ptrs`, `<guest address> <chunk>`).
Two snapshots of the same player standing still but facing differently differ in
the one float that is the body angle -- and in nothing else within a few words
of it -- so the heading can be read off the difference, without a disassembly.

This script reads those files and lists:

  * every float whose value stepped by (about) 90 or 180 degrees between two
    snapshots while the eight words around it held still, whether it lives in
    the title's image or in the heap memory a pointer leads into, and
  * for a float in the heap, the pointer whose chunk contains it and the image
    words that hold that pointer -- the global that leads to the player, which
    is what `runtime/title.h` needs.

Usage:

    tools/guest_dump_scan.py dump.00 dump.01              # one turn
    tools/guest_dump_scan.py dump.00 dump.01 dump.02      # right, 90, 180
    tools/guest_dump_scan.py --index dump                 # every snapshot
    tools/guest_dump_scan.py --all dump.00 dump.01        # no quiet-neighbour filter
    tools/guest_dump_scan.py --region chunk dump.00 dump.01
    tools/guest_dump_scan.py --raw dump-a.bin dump-b.bin  # pause-menu dumps

The files the runtime writes are big-endian, as the guest keeps them, and the
image's length is its file size; `--base` says where it starts (the runtime's
default, `0x82000000`, unless `PES17_DUMP_GUEST_BASE` was set).

A whole-bank dump (`--raw`, the pause menu's **Dump guest memory**) is the
image and the heap in one file, so it has no `.ptrs` list: the pointer that
leads to a candidate is read back out of the image's own words.

Reading guest memory while the title runs can catch a half-written value; a
candidate that appears in only one pair, or whose neighbours also moved, is a
torn read or an unrelated counter rather than the heading. That is why the
report prints the pointer evidence, and why three snapshots (right, 90, 180)
say more than two.
"""

import argparse
import array
import math
import os
import struct
import sys

# Where `runtime/guest_memory.h` ends the bank, so the last chased chunk can be
# shorter than the rest, exactly as the writer made it.
BANK_END = 0xA0000000


def read_words(raw):
    """The big-endian words of a block of guest memory, as floats."""
    words = array.array("f")
    words.frombytes(raw[: len(raw) - len(raw) % 4])
    if sys.byteorder == "little":
        words.byteswap()
    return words


def read_pointers(path):
    """`<snapshot>.ptrs`: one `<guest address> <chunk index>` per line, in order."""
    out = []
    if not os.path.exists(path):
        return out
    with open(path, "r", encoding="utf-8", errors="replace") as handle:
        for line in handle:
            parts = line.split()
            if len(parts) < 2:
                continue
            try:
                out.append((int(parts[0], 16), int(parts[1])))
            except ValueError:
                continue
    return out


class Snapshot:
    """One `<path>.NN` and the memory its pointers led into."""

    def __init__(self, path, base, chase):
        self.path = path
        with open(path, "rb") as handle:
            self.image = handle.read()
        self.base = base
        self.image_words = read_words(self.image)
        self.pointers = read_pointers(path + ".ptrs")
        self.chunks = {}          # guest address of the chunk -> its bytes
        chunk_bytes = b""
        if os.path.exists(path + ".chase"):
            with open(path + ".chase", "rb") as handle:
                chunk_bytes = handle.read()
        size = chase if chase else (len(chunk_bytes) // len(self.pointers) if self.pointers else 0)
        self.chunk_size = size
        for pointer, index in self.pointers:
            start = index * size
            piece = chunk_bytes[start: start + size]
            if piece:
                self.chunks[pointer] = piece
        self.words = {pointer: read_words(piece) for pointer, piece in self.chunks.items()}
        self.order = [pointer for pointer, _ in self.pointers]


def wrap(delta, period):
    """Signed difference inside a circle, so +180 is not reported as -180."""
    return (delta + period / 2.0) % period - period / 2.0


def classify(first, second, targets, tolerance):
    """How far the angle stepped, in degrees, or None if it is not one.

    A heading is kept in degrees (`0..360`, or `-180..180`) or in radians; a
    value alone cannot say which, so both readings are tried and the one that
    matches a requested step is reported with its unit.
    """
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


def scan_region(raw_a, words_a, raw_b, words_b, base, targets, tolerance, quiet):
    """Words of one block that stepped by an angle while their surroundings held."""
    hits = []
    limit = min(len(words_a), len(words_b))
    for index in range(limit):
        first = words_a[index]
        second = words_b[index]
        if first == second:
            continue
        if not (math.isfinite(first) and math.isfinite(second)):
            continue
        offset = index * 4
        if quiet:
            before = offset - quiet * 4
            after = offset + 4
            if before < 0 or after + quiet * 4 > len(raw_a) or after + quiet * 4 > len(raw_b):
                continue
            if raw_a[before:offset] != raw_b[before:offset]:
                continue
            if raw_a[after:after + quiet * 4] != raw_b[after:after + quiet * 4]:
                continue
        found = classify(first, second, targets, tolerance)
        if found:
            unit, delta, target = found
            hits.append({"address": base + offset, "offset": offset,
                         "first": first, "second": second,
                         "unit": unit, "delta": delta, "target": target})
    return hits


def scan_pair(a, b, targets, tolerance, quiet, region):
    """Every candidate in two snapshots, tagged with the block it was found in."""
    hits = []
    if region in ("all", "image"):
        for hit in scan_region(a.image, a.image_words, b.image, b.image_words,
                               a.base, targets, tolerance, quiet):
            hit["block"] = "image"
            hit["pointer"] = None
            hits.append(hit)
    if region in ("all", "chunk"):
        for pointer in sorted(set(a.chunks) & set(b.chunks)):
            piece_a, piece_b = a.chunks[pointer], b.chunks[pointer]
            size = min(len(piece_a), len(piece_b))
            for hit in scan_region(piece_a[:size], read_words(piece_a[:size]),
                                   piece_b[:size], read_words(piece_b[:size]),
                                   pointer, targets, tolerance, quiet):
                hit["block"] = "chunk"
                hit["pointer"] = pointer
                hits.append(hit)
    return hits


# The pause menu's whole-bank dump (`guest_dump.bin`): the image starts at
# 0x82000000 and the heap ends at 0xA0000000 (runtime/guest_memory.h).
HEAP_BASE = 0x84100000
# Windows keep the scan to a few hundred MB of Python memory rather than two
# 480 MB arrays of words.
WINDOW = 16 * 1024 * 1024


def held_in_image(image, base, address, chunk):
    """Image words whose value points into the chunk that holds `address`.

    A whole-bank dump has no `.ptrs` list, so the pointer the title followed
    is read back out of the image: an aligned word at most one chunk before
    the hit, whose value is itself a heap address.
    """
    found = []
    for at in range(0, len(image) - 3, 4):
        value = struct.unpack(">I", image[at:at + 4])[0]
        if value % 4 == 0 and value >= HEAP_BASE and 0 < address - value < chunk:
            found.append(base + at)
            if len(found) >= 6:
                break
    return found


def scan_raw(args):
    """Two whole-bank dumps compared the way two snapshots are."""
    if len(args.snapshots) < 2:
        print("need at least two dumps to compare", file=sys.stderr)
        return 2
    for path in args.snapshots:
        if not os.path.exists(path):
            print("missing dump: %s" % path, file=sys.stderr)
            return 2
    base = int(args.base, 0)
    chunk = int(args.chase, 0) if args.chase is not None else 0x400
    targets = [float(text) for text in args.step.split(",") if text.strip()]
    quiet = 0 if args.all else args.quiet
    first = args.snapshots[0]
    image = b""
    with open(first, "rb") as handle:
        image = handle.read(min(os.path.getsize(first), max(0, HEAP_BASE - base)))
    for other in args.snapshots[1:]:
        size = min(os.path.getsize(first), os.path.getsize(other))
        print("\n%s -> %s: whole-bank dumps, %08X..%08X" % (first, other, base, base + size))
        hits = []
        with open(first, "rb") as a, open(other, "rb") as b:
            for start in range(0, size, WINDOW):
                a.seek(start)
                b.seek(start)
                raw_a, raw_b = a.read(WINDOW), b.read(WINDOW)
                hits += scan_region(raw_a, read_words(raw_a), raw_b, read_words(raw_b),
                                    base + start, targets, args.tolerance, quiet)
        if args.region == "image":
            hits = [hit for hit in hits if hit["address"] < HEAP_BASE]
        elif args.region == "chunk":
            hits = [hit for hit in hits if hit["address"] >= HEAP_BASE]
        print("  %d candidate heading float(s)" % len(hits))
        if not hits:
            print("  none. Stand still, turn the body, and take another pair -- or "
                  "widen --tolerance / pass --all if the structure is packed tight.")
        for hit in (hits[: args.top] if args.top else hits):
            print("  %08X  %10.3f -> %10.3f  %+8.2f %s (step %g)"
                  % (hit["address"], hit["first"], hit["second"], hit["delta"],
                     hit["unit"], hit["target"]))
            if hit["address"] >= HEAP_BASE:
                leaders = held_in_image(image, base, hit["address"], chunk)
                if leaders:
                    print("      pointed at from %s"
                          % ", ".join("%08X" % value for value in leaders))
                else:
                    print("      no image word points into its chunk")
    return 0


def where_held(snapshot, address, limit=6):
    """Guest addresses whose word is exactly `address`: what leads to it."""
    needle = struct.pack(">I", address)
    found = []
    raw = snapshot.image
    start = 0
    while len(found) < limit:
        at = raw.find(needle, start)
        if at < 0:
            break
        if at % 4 == 0:
            found.append(("image", snapshot.base + at))
        start = at + 1
    if len(found) >= limit:
        return found
    for pointer in snapshot.order:
        raw = snapshot.chunks.get(pointer)
        if not raw:
            continue
        at = raw.find(needle)
        while at >= 0 and len(found) < limit:
            if at % 4 == 0:
                found.append(("chunk %08X" % pointer, pointer + at))
            at = raw.find(needle, at + 1)
        if len(found) >= limit:
            break
    return found


def expand(names, index_path):
    """Snapshot image paths, in order, from a base name, an `.index`, or both."""
    if not index_path:
        return names
    base = index_path[:-len(".index")] if index_path.endswith(".index") else index_path
    images = []
    with open(base + ".index", "r", encoding="utf-8", errors="replace") as handle:
        for line in handle:
            if line.startswith("#"):
                continue
            for field in line.split():
                if field.startswith("image="):
                    images.append(field[len("image="):])
    return images


def describe(hit):
    if hit["block"] == "chunk":
        return "chunk %08X +0x%X" % (hit["pointer"], hit["offset"])
    return "image"


def main(argv):
    parser = argparse.ArgumentParser(
        description="List candidate heading floats in PES17_DUMP_GUEST snapshots, "
                    "with the pointer that leads to them.")
    parser.add_argument("snapshots", nargs="*",
                        help="snapshot images (`dump.00`, `dump.01`, ...) or, with "
                             "--index, the name PES17_DUMP_GUEST was given")
    parser.add_argument("--index", metavar="PATH", default=None,
                        help="read every snapshot an `.index` file names, in order")
    parser.add_argument("--base", default="0x82000000",
                        help="guest address the image starts at (default 0x82000000)")
    parser.add_argument("--chase", default=None,
                        help="bytes per chased chunk (default: the chunk file's size "
                             "divided by the pointer count)")
    parser.add_argument("--region", choices=["all", "image", "chunk"], default="all",
                        help="which memory to search (default all)")
    parser.add_argument("--step", default="90,180",
                        help="angle steps to look for, in degrees (default 90,180)")
    parser.add_argument("--tolerance", type=float, default=5.0,
                        help="how far a step may be off, in degrees (default 5)")
    parser.add_argument("--quiet", type=int, default=4,
                        help="words before and after that must be unchanged (default 4)")
    parser.add_argument("--top", type=int, default=0,
                        help="print at most this many candidates per pair (default all)")
    parser.add_argument("--all", action="store_true",
                        help="drop the quiet-neighbour filter, for a snapshot whose "
                             "structure is packed tight")
    parser.add_argument("--verbose", action="store_true",
                        help="describe each snapshot as it is read")
    parser.add_argument("--raw", action="store_true",
                        help="the arguments are whole-bank dumps (`guest_dump.bin` "
                             "from the pause menu's Dump guest memory), not snapshots: "
                             "the image and the heap in one file, with no `.ptrs` list")
    args = parser.parse_args(argv)

    if args.raw:
        return scan_raw(args)

    paths = expand(args.snapshots, args.index)
    if len(paths) < 2:
        print("need at least two snapshots to compare", file=sys.stderr)
        return 2

    base = int(args.base, 0)
    targets = [float(text) for text in args.step.split(",") if text.strip()]
    chase = int(args.chase, 0) if args.chase is not None else 0

    loaded = []
    for path in paths:
        if not os.path.exists(path):
            print("missing snapshot: %s" % path, file=sys.stderr)
            return 2
        snapshot = Snapshot(path, base, chase)
        loaded.append(snapshot)
        if args.verbose:
            print("%s: image %d bytes = %08X..%08X, %d pointers, %d bytes per chunk"
                  % (path, len(snapshot.image), base, base + len(snapshot.image),
                     len(snapshot.pointers), snapshot.chunk_size))

    first = loaded[0]
    print("guest image %08X..%08X (%d bytes), %d snapshot(s), regions: %s"
          % (base, base + len(first.image), len(first.image), len(loaded), args.region))

    with_evidence = []
    for other in loaded[1:]:
        hits = scan_pair(first, other, targets, args.tolerance,
                         0 if args.all else args.quiet, args.region)
        # A candidate whose float lives in chased memory and whose pointer an
        # image word holds is the finished chain; print those first.
        annotated = []
        for hit in hits:
            leader = where_held(first, hit["pointer"]) if hit["block"] == "chunk" else []
            annotated.append((hit, leader))
        annotated.sort(key=lambda pair: (-len(pair[1]), pair[0]["block"] != "chunk",
                                         -abs(pair[0]["delta"]), pair[0]["address"]))
        if args.top:
            annotated = annotated[: args.top]
        print("\n%s -> %s: %d candidate heading float(s)"
              % (first.path, other.path, len(hits)))
        if not hits:
            print("  none. Stand still, turn the body, and take another pair -- or "
                  "widen --tolerance / pass --all if the snapshot is a tight struct.")
        for hit, leader in annotated:
            print("  %08X  %-18s %10.3f -> %10.3f  %+8.2f %s (step %g)"
                  % (hit["address"], describe(hit), hit["first"], hit["second"],
                     hit["delta"], hit["unit"], hit["target"]))
            if hit["block"] == "chunk":
                if leader:
                    print("      pointer %08X is held at %s"
                          % (hit["pointer"],
                             ", ".join("%08X (%s)" % (address, where) for where, address in leader)))
                    with_evidence.append((hit, leader))
                else:
                    print("      pointer %08X is held by no word in this snapshot"
                          % hit["pointer"])

    if len(loaded) > 2 and with_evidence:
        print("\nthe same address in every pair (the narrowest list to work from):")
        steps = {}
        for hit, leader in with_evidence:
            steps.setdefault(hit["address"], []).append(hit["delta"])
        for address, deltas in sorted(steps.items()):
            if len(deltas) == len(loaded) - 1:
                print("  %08X  steps %s" % (address, ", ".join("%+.1f" % d for d in deltas)))

    print("\nThe chain, read off one line: the chunk pointer is the client state, the word "
          "that\nholds it is the global (`T_DATA_ClientStates`), and the offset inside the "
          "chunk is\nwhere the angles sit (`T_CLIENT_ANGLES`); the three floats before them "
          "are the\norigin (`T_CLIENT_ORIGIN`). Confirm on a fourth snapshot taken mid-turn "
          "before\nwriting the constants into runtime/title.h.")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
