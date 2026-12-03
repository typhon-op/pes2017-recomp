#!/usr/bin/env python3
"""Bounded-window reference finder: `lis` then a load/addi within a few words."""
import struct, sys, bisect
sys.path.insert(0, "tools")
import title

BASE = 0x82000000
IMG = title.image()
FUNCS = title.functions(IMG)
SEC = title.sections(IMG)
TEXT_VA, TEXT_SZ = SEC[".text"]


def sites(target, window=10):
    recent = {}
    out = []
    for k in range(TEXT_SZ // 4):
        off = k * 4
        w = struct.unpack_from(">I", IMG, off)[0]
        a = TEXT_VA + off
        op = w >> 26
        rt, ra, d = (w >> 21) & 31, (w >> 16) & 31, w & 0xFFFF
        if op == 15:
            recent[rt] = (k, (w & 0xFFFF) << 16)
            continue
        if op in (32, 33, 34, 40, 41, 42, 48, 49, 50, 56, 57, 58, 14, 24):
            if ra in recent:
                at, base = recent[ra]
                if k - at <= window:
                    total = (base | d) if op == 24 else (base + d)
                    total &= 0xFFFFFFFF
                    if total == target:
                        out.append((a, op, rt))
                        if op in (14, 24):
                            recent[rt] = (k, total)
    return out


def fn_of(a):
    starts = sorted(FUNCS)
    i = bisect.bisect_right(starts, a) - 1
    return starts[i] if i >= 0 else None


if __name__ == "__main__":
    for arg in sys.argv[1:]:
        target = int(arg, 16)
        hits = sites(target)
        print(f"== {target:08X}: {len(hits)} sites")
        for a, op, rt in hits[:20]:
            f = fn_of(a)
            print(f"   {a:08X} op{op} r{rt} in {title.label(f) if f else '(no .pdata)'}")
