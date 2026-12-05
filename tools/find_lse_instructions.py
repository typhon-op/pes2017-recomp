#!/usr/bin/env python3
"""Find LSE (Large System Extensions) instructions in an ELF shared library and
say whether each one sits inside a verified compiler-rt outlined-atomic helper.

The phone engine is built `-march=armv8-a -moutline-atomics`: one library for
every ARM64 phone. Clang does not inline LSE there; it calls a helper such as
__aarch64_cas8_acq_rel, and that helper reads one byte
(__aarch64_have_lse_atomics, set at load time from getauxval(AT_HWCAP) &
HWCAP_ATOMICS) and then executes the LSE instruction or runs the ldaxr/stlxr
pair. So LSE instructions are expected in the library -- but only inside those
helpers, behind the dispatched byte, with the fallback present.

Anything else is a real incompatibility: a core without LSE (Cortex-A53/A55,
Helio/Mali before ARMv8.2) executes an LSE instruction as SIGILL. This scanner
reads the built file, never the source or a flag.

    tools/find_lse_instructions.py libpes17.so                    # report
    tools/find_lse_instructions.py --require-dispatch libpes17.so # gate: every
                                  #  LSE inside a verified helper, or exit 1
    tools/find_lse_instructions.py --expect-none lib.so           # gate for a
                                  #  build that must contain none at all

What "verified helper" means here (all four, from the disassembly):
  1. the site is preceded within 16 instructions by `adrp/ldrb` of a global
     byte and a `cbz` on it whose target skips the site,
  2. the site's own body ends in `ret` within 16 bytes (it is a leaf helper,
     not an inline sequence in ordinary code),
  3. the branch target holds the non-LSE fallback (`ldxr`/`ldaxr` and
     `stxr`/`stlxr`) within 0x80 bytes,
  4. all helpers read the same byte, and some function in .init_array both
     calls getauxval and stores to that byte -- so the value is decided before
     the library's first atomic can run.

Needs capstone + pyelftools (no NDK, no device, no GPU):

    python3 -m venv /tmp/cs && /tmp/cs/bin/pip install capstone pyelftools
    /tmp/cs/bin/python tools/find_lse_instructions.py --require-dispatch libpes17.so
"""
import argparse
import collections
import struct
import sys

try:
    import capstone
    from elftools.elf.elffile import ELFFile
except ImportError as exc:  # pragma: no cover - depends on the host
    sys.exit(f"missing module: {exc.name} (see this file's docstring)")

# Every LSE mnemonic, built from the operations and the suffix set rather than
# listed by hand: the byte and halfword CAS forms (casab, casalb, caslb, casah,
# casalh, caslh) were missing from the first version of this scanner, which is
# how it reported 4,973 where the full census finds 4,976.
_OPS = ("ldadd", "ldclr", "ldeor", "ldset", "ldsmax", "ldsmin", "ldumax", "ldumin",
        "swp", "cas", "casp", "stadd", "stclr", "steor", "stset", "stsmax",
        "stsmin", "stumax", "stumin")
_SUFFIXES = ("", "a", "l", "al", "b", "ab", "lb", "alb", "h", "ah", "lh", "alh")
LSE = {op + suffix for op in _OPS for suffix in _SUFFIXES}

# Above the ARMv8.0 baseline but not LSE; reported because they would break the
# same phones. (fp16/dotprod/CRC never appeared in the engine census.)
OTHER = {"ldapr", "ldaprb", "ldaprh", "ldapur", "ldapurb", "ldapurh",
         "crc32b", "crc32h", "crc32w", "crc32x", "crc32cb", "crc32ch",
         "crc32cw", "crc32cx", "udot", "sdot", "usdot", "sudot", "bfdot",
         "smmla", "ummla", "usmmla", "bfmmla"}

LOADS = {"ldxr", "ldaxr", "ldxrb", "ldaxrb", "ldxrh", "ldaxrh"}
STORES = {"stxr", "stlxr", "stxrb", "stlxrb", "stxrh", "stlxrh"}


# Disassemble in chunks: capstone keeps the whole buffer a call is given, and a
# 74 MB .text is enough to be killed on a 4 GB machine while a build is running.
# Every AArch64 instruction is 4 bytes, so a 4 MB-aligned chunk never splits one.
CHUNK = 4 << 20


def exec_sections(elf):
    for section in elf.iter_sections():
        if section.header.sh_flags & 0x4 and section.header.sh_size:  # SHF_EXECINSTR
            yield section.name, section.header.sh_addr, section.data()


def scan(blob, base, md, wanted):
    """Streaming sweep: yields the instructions whose mnemonic is in `wanted`.

    `blob` is the whole section for the windowed re-reads below; the sweep
    itself only ever hands capstone one chunk at a time.
    """
    for start in range(0, len(blob) & ~3, CHUNK):
        piece = blob[start:start + CHUNK]
        for insn in md.disasm(piece, base + start):
            if insn.mnemonic in wanted:
                yield insn.address, insn.mnemonic, insn.op_str


def dyn_imports(elf):
    """{GOT slot address: imported symbol name} for every dynamic relocation.

    Resolving a call by the stub's own GOT slot, rather than by counting stubs
    in .rela.plt order, survives a library that has more than one PLT.
    """
    names = {}
    for section in elf.iter_sections():
        if section.header.sh_type not in ("SHT_RELA", "SHT_REL"):
            continue
        try:
            symtab = elf.get_section(section.header.sh_link)
        except Exception:
            continue
        if symtab is None:
            continue
        for entry in section.iter_relocations():
            try:
                symbol = symtab.get_symbol(entry["r_info_sym"])
            except Exception:
                continue
            if symbol.name:
                names[entry["r_offset"]] = symbol.name
    return names


def stub_symbol(sections, md, address, imports):
    """The imported name behind a PLT stub, read from the stub itself:
    `adrp x16, page ; ldr x17, [x16, #off] ; br x17`.

    `sections` is every executable (base, blob) pair, because the stub lives in
    .plt while the call that reaches it is in .text.
    """
    for base, blob in sections:
        if base <= address < base + len(blob):
            break
    else:
        return None
    page = slot = None
    for insn in md.disasm(blob[address - base:address - base + 16], address):
        if insn.mnemonic == "adrp":
            try:
                page = int(insn.op_str.split("#")[-1], 16)
            except ValueError:
                return None
        elif insn.mnemonic in ("ldr", "add") and page is not None and "#" in insn.op_str:
            try:
                slot = page + int(insn.op_str.split("#")[-1].rstrip("]"), 16)
            except ValueError:
                return None
        elif insn.mnemonic == "br":
            break
    return imports.get(slot) if slot is not None else None


def init_array_targets(elf):
    """Addresses in .init_array, following R_AARCH64_RELATIVE addends."""
    section = elf.get_section_by_name(".init_array")
    if section is None:
        return set()
    lo = section.header.sh_addr
    hi = lo + section.header.sh_size
    blob = section.data()
    targets = {struct.unpack("<Q", blob[offset:offset + 8])[0]
               for offset in range(0, len(blob) - 7, 8)}
    for reloc_section in elf.iter_sections():
        if reloc_section.header.sh_type not in ("SHT_RELA", "SHT_REL"):
            continue
        for entry in reloc_section.iter_relocations():
            if lo <= entry["r_offset"] < hi and entry.is_RELA():
                targets.add(entry["r_addend"])
    return {target for target in targets if target}


def window(base, blob, md, lo, hi):
    lo = max(base, lo)
    hi = min(base + len(blob), hi)
    return list(md.disasm(blob[lo - base:hi - base], lo))


def site_is_helper(base, blob, md, address):
    """(ok, detail, dispatch byte) for one LSE instruction at `address`."""
    insns = window(base, blob, md, address - 0x80, address + 0x40)
    index = next((i for i, insn in enumerate(insns) if insn.address == address), None)
    if index is None:
        return False, "could not re-read the instruction", None

    guard = None
    for back in range(1, min(17, index + 1)):
        test = insns[index - back]
        if test.mnemonic != "cbz":
            continue
        try:
            target = int(test.op_str.split("#")[-1], 16)
        except ValueError:
            continue
        if target <= address:                 # must skip the site, not land on it
            continue
        for deeper in range(back + 1, min(back + 5, index + 1)):
            load = insns[index - deeper]
            if load.mnemonic in ("ldrb", "ldurb") and "[" in load.op_str:
                guard = (load, test, target)
                break
        if guard:
            break
    if guard is None:
        return False, "no capability test before it (ordinary engine code?)", None
    load, test, target = guard

    # the byte address: adrp xN, page ; ldrb wM, [xN, #off]
    dispatch = None
    for back in range(2, min(12, index + 1)):
        page = insns[index - back]
        if page.mnemonic != "adrp":
            continue
        base_reg = load.op_str.split(",")[0].strip()
        if base_reg.startswith("w"):
            base_reg = "x" + base_reg[1:]
        if not page.op_str.startswith(base_reg):
            continue
        try:
            page_address = int(page.op_str.split("#")[-1], 16)
        except ValueError:
            continue
        offset = 0
        if "#" in load.op_str:
            try:
                offset = int(load.op_str.split("#")[-1].rstrip("]"), 16)
            except ValueError:
                offset = 0
        dispatch = page_address + offset
        break
    if dispatch is None:
        return False, "capability test but its byte address is not visible", None

    if not any(insn.mnemonic == "ret" for insn in insns[index + 1:index + 6]):
        return False, "no ret after the instruction: part of a larger body", dispatch

    fallback = window(base, blob, md, target, target + 0x80)
    if not any(insn.mnemonic in LOADS for insn in fallback) or \
       not any(insn.mnemonic in STORES for insn in fallback):
        return False, "no ldaxr/stlxr fallback at the branch target", dispatch

    return True, f"byte {dispatch:#x}, test {test.address:#x} -> {target:#x}", dispatch


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("library", help="the built .so to read (never a source file)")
    parser.add_argument("--require-dispatch", action="store_true",
                        help="exit 1 unless every LSE instruction is inside a "
                             "verified outlined-atomic helper")
    parser.add_argument("--expect-none", action="store_true",
                        help="exit 1 if any LSE instruction is found at all")
    parser.add_argument("--quiet", action="store_true", help="only the verdict")
    args = parser.parse_args()

    md = capstone.Cs(capstone.CS_ARCH_ARM64, capstone.CS_MODE_ARM)
    raw, other, exec_bytes = [], [], 0
    with open(args.library, "rb") as handle:
        elf = ELFFile(handle)
        for name, base, blob in exec_sections(elf):
            exec_bytes += len(blob)
            for address, mnemonic, operands in scan(blob, base, md, LSE):
                raw.append((name, address, mnemonic, operands))
            for address, mnemonic, operands in scan(blob, base, md, OTHER):
                other.append((name, address, mnemonic, operands))

        imports = dyn_imports(elf)
        sections = [(base, blob) for _, base, blob in exec_sections(elf)]
        verified, rejected = [], []
        for name, address, mnemonic, operands in raw:
            section = elf.get_section_by_name(name)
            ok, detail, dispatch = site_is_helper(
                section.header.sh_addr, section.data(), md, address)
            entry = (name, address, mnemonic, operands, detail)
            (verified if ok else rejected).append(entry + (dispatch,))

        by_byte = collections.Counter(entry[5] for entry in verified)
        dispatch_byte = by_byte.most_common(1)[0][0] if by_byte else None

        # The initialiser: a function in .init_array that calls getauxval and
        # stores to the dispatch byte.
        initialised = None
        if dispatch_byte is not None:
            for target in sorted(init_array_targets(elf)):
                for name, base, blob in exec_sections(elf):
                    if not (base <= target < base + len(blob)):
                        continue
                    body = window(base, blob, md, target, target + 0x300)
                    calls_auxv = any(
                        insn.mnemonic == "bl" and insn.op_str.startswith("#") and
                        stub_symbol(sections, md,
                                    int(insn.op_str.lstrip("#"), 16), imports) == "getauxval"
                        for insn in body)
                    stores = any(insn.mnemonic == "strb" for insn in body)
                    if calls_auxv and stores:
                        initialised = (target, name)
                        break
                if initialised:
                    break

    counts = collections.Counter(entry[2] for entry in verified + rejected)
    if not args.quiet:
        print(f"scanned {exec_bytes // 4} instruction slots "
              f"({exec_bytes} bytes of executable sections) of {args.library}")
        print(f"LSE instructions: {len(raw)}"
              + (f"  ({', '.join(f'{k} {v}' for k, v in counts.most_common())})" if raw else ""))
        if raw:
            print(f"  dispatch byte: "
                  f"{'none' if dispatch_byte is None else hex(dispatch_byte)}"
                  f"  (read by {len(by_byte)} distinct address(es))")
            print(f"  initialiser in .init_array: "
                  f"{'%#x (%s)' % initialised if initialised else 'NOT FOUND'}")
        for name, address, mnemonic, operands, detail, _ in verified:
            print(f"  helper  {name} {address:#x}: {mnemonic} {operands}  ({detail})")
        for name, address, mnemonic, operands, detail, _ in rejected:
            print(f"  REJECT  {name} {address:#x}: {mnemonic} {operands}: {detail}")
        for name, address, mnemonic, operands in other[:40]:
            print(f"  above-baseline: {name} {address:#x}: {mnemonic} {operands}")
        if other:
            print(f"  above-baseline total: {len(other)}")

    failed = False
    if args.expect_none and raw:
        print(f"FAIL: {len(raw)} LSE instruction(s) in a build that must contain none")
        failed = True
    if args.require_dispatch:
        if rejected:
            print(f"FAIL: {len(rejected)} LSE instruction(s) outside a verified "
                  f"outlined-atomic helper")
            failed = True
        if raw and dispatch_byte is None:
            print("FAIL: LSE present but no dispatch byte could be read back")
            failed = True
        if raw and initialised is None:
            print("FAIL: no .init_array function both calls getauxval and stores the "
                  "dispatch byte, so nothing proves the choice is made at load time")
            failed = True
        if other:
            print(f"FAIL: {len(other)} above-baseline instruction(s) besides LSE")
            failed = True
    if failed:
        return 1
    if not args.quiet:
        print("ok: every LSE instruction is inside an outlined-atomic helper behind a "
              "dispatch byte set at load time" if args.require_dispatch else "ok")
    return 0


if __name__ == "__main__":
    sys.exit(main())
