#!/usr/bin/env python3
"""Find MTE (memory tagging) instructions in an ELF shared library.

MTE is ARMv8.5 and optional: a core without it executes `stg`/`ldg`/`irg`/...
as an UNDEFINED instruction, which is SIGILL. This engine targets the ARMv8.0-A
baseline, so an MTE instruction may only appear behind a real runtime capability
check -- `getauxval(AT_HWCAP2)` with the HWCAP2_MTE bit -- that skips it on a
core which does not report the extension. Anything else is a defect.

    tools/find_mte_instructions.py libpes17.so            # report
    tools/find_mte_instructions.py --expect-none lib.so   # exit 1 if unguarded

`--expect-none` is the gate: it fails on any MTE instruction that is not
dominated by a getauxval/HWCAP2_MTE test. A guarded one is reported and passes,
because the check is what makes it safe on an ARMv8.0 core, not the absence of
the instruction.

Where the one in this engine comes from: libunwind's

    if (stage2 && cieInfo.mteTaggedFrame)
      for (p = sp & ~0xf; p < cfa; p += 16)  asm(".arch armv8.5-a\\n"
                                                 ".arch_extension memtag\\n"
                                                 "stg %0, [%0]");

in DwarfInstructions::stepWithDwarf (aarch64). The CIE test alone is not a
capability test -- it says the frame was built by code compiled with tagging,
not that this CPU has the extension -- so the engine links a libunwind whose
condition also reads HWCAP2_MTE:

    if (stage2 && cieInfo.mteTaggedFrame && hasMemoryTagging())

tools/build_libunwind.sh reproduces that archive; tools/libunwind-mte-guard.patch
is the change. The instruction that shipped in the 2026-12-04 engine had only
the CIE test (a `stg x8, [x8]` at .text 0x7f5d5bc) and this gate fails it.

Needs capstone + pyelftools (no NDK, no device, no GPU):

    python3 -m venv /tmp/cs && /tmp/cs/bin/pip install capstone pyelftools
    /tmp/cs/bin/python tools/find_mte_instructions.py --expect-none libpes17.so
"""
import argparse
import sys

try:
    import capstone
    from elftools.elf.elffile import ELFFile
except ImportError as exc:  # pragma: no cover - depends on the host
    sys.exit(f"missing module: {exc.name} (see this file's docstring)")

from find_lse_instructions import dyn_imports, stub_symbol

MTE = {
    "stg", "stzg", "st2g", "stz2g", "ldg", "ldgm", "stgm",
    "irg", "addg", "subg", "gmi", "ldgv", "stgv",
}

# HWCAP2_MTE: bit 18 of the AT_HWCAP2 word.
HWCAP2_MTE_BIT = 18

# Disassemble in chunks: capstone keeps the whole buffer a call is given, and a
# 74 MB .text is enough to be killed on a 4 GB machine while a build is running.
# Every AArch64 instruction is 4 bytes, so a 4 MB-aligned chunk never splits one.
CHUNK = 4 << 20

# How far back a capability check may sit from the instruction it guards.
WINDOW = 0x120


def exec_sections(elf):
    for section in elf.iter_sections():
        if section.header.sh_flags & 0x4 and section.header.sh_size:  # SHF_EXECINSTR
            yield section.name, section.header.sh_addr, section.data()


def find_sites(base, blob, md):
    """Streaming sweep: yields (address, mnemonic, operand text).

    Instructions are never collected: 18 M of them do not fit in memory.
    """
    for start in range(0, len(blob) & ~3, CHUNK):
        piece = blob[start:start + CHUNK]
        for insn in md.disasm(piece, base + start):
            if insn.mnemonic in MTE:
                yield insn.address, insn.mnemonic, insn.op_str


def context(base, blob, address, md, back=WINDOW, ahead=0x40):
    """The instructions around `address`, and its index in them."""
    lo = max(base, address - back)
    hi = min(base + len(blob), address + ahead)
    insns = list(md.disasm(blob[lo - base:hi - base], lo))
    for index, insn in enumerate(insns):
        if insn.address == address:
            return insns, index
    return insns, None


def branch_target(insn):
    try:
        return int(insn.op_str.split("#")[-1], 16)
    except ValueError:
        return None


def capability_guard(insns, index, sections, md, imports):
    """The runtime HWCAP2_MTE test that keeps this instruction off a core
    without memory tagging, or None.

    Accepted shape, as clang emits it for the guarded libunwind:

        bl   getauxval            ; AT_HWCAP2 (w0 = 0x1a)
        tbz  w0, #0x12, <past>    ; skip when the MTE bit is clear

    and, where the compiler materialises the bit first, an `and`/`tst` against
    the same bit followed by a `cbz`/`cbnz` that skips the instruction. The
    branch must skip over the instruction, so the guarded path is the one that
    reads the capability and the fallback is the one that does not execute it.
    """
    site = insns[index].address
    for back in range(1, index + 1):
        test = insns[index - back]
        if test.mnemonic not in ("cbz", "cbnz", "tbz", "tbnz"):
            continue
        target = branch_target(test)
        if target is None or target <= site:      # must jump past the site
            continue
        if test.mnemonic in ("tbz", "tbnz"):
            try:
                bit = int(test.op_str.split("#")[1].strip().rstrip(","), 16)
            except (IndexError, ValueError):
                continue
            if bit != HWCAP2_MTE_BIT:
                continue
        else:
            # A boolean: it has to come from masking the auxv word with the MTE
            # bit no further back than this window.
            masks = False
            for deeper in insns[max(0, index - back - 8):index - back]:
                if deeper.mnemonic in ("and", "ands", "tst", "ubfx") and \
                        (f"#0x{(1 << HWCAP2_MTE_BIT):x}" in deeper.op_str or
                         f"#0x{HWCAP2_MTE_BIT:x}" in deeper.op_str):
                    masks = True
                    break
            if not masks:
                continue
        for deeper in range(back + 1, index + 1):
            call = insns[index - deeper]
            if call.mnemonic == "bl" and call.op_str.startswith("#"):
                name = stub_symbol(sections, md,
                                   int(call.op_str.lstrip("#"), 16), imports)
                if name == "getauxval":
                    return (f"{call.address:#x}: bl getauxval -> "
                            f"{test.address:#x}: {test.mnemonic} {test.op_str}")
    return None


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("library", help="the built .so to read (never a source file)")
    parser.add_argument("--expect-none", action="store_true",
                        help="exit 1 if any MTE instruction is unguarded")
    parser.add_argument("--quiet", action="store_true", help="only the verdict")
    args = parser.parse_args()

    md = capstone.Cs(capstone.CS_ARCH_ARM64, capstone.CS_MODE_ARM)
    sites = []
    with open(args.library, "rb") as handle:
        elf = ELFFile(handle)
        sections = [(base, blob) for _, base, blob in exec_sections(elf)]
        imports = dyn_imports(elf)
    with open(args.library, "rb") as handle:
        elf = ELFFile(handle)
        for name, base, blob in exec_sections(elf):
            for address, mnemonic, operands in find_sites(base, blob, md):
                sites.append((name, base, blob, address, mnemonic, operands))

    unguarded = []
    if not args.quiet:
        print(f"MTE instructions in {args.library}: {len(sites)}")
    for name, base, blob, address, mnemonic, operands in sites:
        insns, index = context(base, blob, address, md)
        guard = capability_guard(insns, index, sections, md, imports) if index is not None else None
        if guard is None:
            unguarded.append(address)
        if args.quiet:
            continue
        print(f"  {name} {address:#x}: {mnemonic} {operands}")
        print(f"      capability guard: {guard}" if guard
              else "      capability guard: NONE -- this core would take SIGILL")

    if unguarded:
        print(f"FAIL: {len(unguarded)} MTE instruction(s) with no HWCAP2_MTE check; "
              f"a core without memory tagging executes one as SIGILL")
        return 1
    if not args.quiet:
        print(f"ok: {len(sites)} MTE instruction(s), all behind getauxval(AT_HWCAP2) "
              f"and the HWCAP2_MTE bit" if sites
              else "ok: no MTE instruction in this library")
    return 0


if __name__ == "__main__":
    sys.exit(main())
