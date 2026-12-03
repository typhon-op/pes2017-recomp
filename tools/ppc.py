#!/usr/bin/env python3
"""Small PPC helpers for reading the title image (capstone, big-endian 32-bit)."""
import struct, sys, collections
sys.path.insert(0, "tools")
import title
from capstone import Cs, CS_ARCH_PPC, CS_MODE_32, CS_MODE_BIG_ENDIAN
from capstone.ppc import PPC_INS_LIS, PPC_INS_ADDI, PPC_INS_ORI

BASE = 0x82000000
IMG = title.image()
SEC = title.sections(IMG)
FUNCS = title.functions(IMG)
MD = Cs(CS_ARCH_PPC, CS_MODE_32 | CS_MODE_BIG_ENDIAN)
MD.detail = True


def off(addr):
    return addr - BASE


def word(addr):
    return struct.unpack_from(">I", IMG, off(addr))[0]


def f32(addr):
    return struct.unpack_from(">f", IMG, off(addr))[0]


def disasm(addr, count=60):
    code = IMG[off(addr): off(addr) + count * 4]
    return list(MD.disasm(code, addr))


def show(addr, count=None):
    size = FUNCS.get(addr)
    n = count or (size // 4 if size else 60)
    print(f"--- {addr:08X} ({size or '?'} bytes) ---")
    for i in disasm(addr, n):
        print(f"{i.address:08X}  {i.bytes.hex():8}  {i.mnemonic:10} {i.op_str}")


def xrefs_to(target, lo=None, hi=None):
    """Addresses of instructions that materialise `target` via lis/addi|ori (or lis/lwz)."""
    lo = lo or SEC[".text"][0]
    hi = hi or lo + SEC[".text"][1]
    hi_addr = (target >> 16) & 0xFFFF
    lo_addr = target & 0xFFFF
    hits = []
    for a in range(lo, hi - 8, 4):
        i = word(a)
        if i >> 26 != 15:          # lis
            continue
        if (i & 0xFFFF) != hi_addr:
            continue
        # the following few instructions: addi/ori with the low half, same reg
        rt = (i >> 21) & 0x1F
        for k in range(1, 5):
            j = word(a + 4 * k)
            op = j >> 26
            if op == 14 and ((j >> 21) & 0x1F) == rt:      # addi
                if (j & 0xFFFF) == lo_addr:
                    hits.append(a + 4 * k)
                    break
            elif op == 24 and ((j >> 21) & 0x1F) == rt:    # ori
                if (j & 0xFFFF) == lo_addr:
                    hits.append(a + 4 * k)
                    break
            elif op not in (15,):
                break
    return hits


def callers_of(func, lo=None, hi=None):
    """Functions (.pdata) whose body branches to `func` with a plain bl."""
    lo = lo or SEC[".text"][0]
    hi = hi or lo + SEC[".text"][1]
    rel = (func - lo) & 0x3FFFFFF
    target_word = 0x48000001 | (rel << 2)
    out = []
    starts = sorted(FUNCS)
    import bisect
    for a in range(lo, hi - 4, 4):
        if word(a) == target_word:
            i = bisect.bisect_right(starts, a) - 1
            out.append(starts[i] if i >= 0 else None)
    return sorted(set(out))


def string_at(addr):
    o = off(addr)
    end = IMG.find(b"\0", o)
    return IMG[o:end]


def find_bytes(needle):
    out, o = [], 0
    while True:
        j = IMG.find(needle, o)
        if j < 0:
            return out
        out.append(BASE + j)
        o = j + 1


if __name__ == "__main__":
    cmd = sys.argv[1]
    if cmd == "dis":
        show(int(sys.argv[2], 16), int(sys.argv[3]) if len(sys.argv) > 3 else None)
    elif cmd == "callers":
        for f in callers_of(int(sys.argv[2], 16)):
            print(f"{f:08X}  {title.label(f)}")
    elif cmd == "xref":
        for x in xrefs_to(int(sys.argv[2], 16)):
            print(f"{x:08X}")
    elif cmd == "str":
        for a in find_bytes(sys.argv[2].encode()):
            print(f"{a:08X}  {string_at(a)!r}")
    elif cmd == "info":
        print(f"code {SEC['.text'][0]:08X}+{SEC['.text'][1]:X}, {len(FUNCS)} functions")
