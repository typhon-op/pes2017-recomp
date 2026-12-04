#!/usr/bin/env python3
"""Count ARMv8.2 LSE instructions in an ELF shared library.

LSE (Large System Extensions: cas/ldadd/swp/ldset/... with the acquire/release
suffixes) is ARMv8.2. Every core from the Cortex-A75 / Snapdragon 845 has it;
a Cortex-A53/A55 (Helio, most Mali phones) does not, and executes one of these
as SIGILL. The optimized engine is built -march=armv8.2-a, so this count is the
difference between "runs on this phone" and "crashes on the first lwarx".

    tools/find_lse_instructions.py libpes17.so            # report
    tools/find_lse_instructions.py --expect-none lib.so   # exit 1 if any found

Needs capstone + pyelftools (no NDK, no device, no GPU):

    python3 -m venv /tmp/cs && /tmp/cs/bin/pip install capstone pyelftools
    /tmp/cs/bin/python tools/find_lse_instructions.py --expect-none libpes17_v8a.so

The 2026-12-04 engine (libpes17.so, 391a7aed...) measures 4,973 LSE instructions
(4,375 casal, 496 ldaddal, 83 ldadd, 11 swpal, 4 swp, 2 cas, 2 ldaddl) out of
18,638,156 scanned. A correct ARMv8.0 build must report 0.
"""
import argparse
import collections
import sys

try:
    import capstone
    from elftools.elf.elffile import ELFFile
except ImportError as exc:  # pragma: no cover - depends on the host
    sys.exit(f"missing module: {exc.name} (see this file's docstring)")

LSE = {
    "cas", "casa", "casal", "casl", "casp", "caspa", "caspal", "caspl",
    "swp", "swpa", "swpal", "swpl",
    "ldadd", "ldadda", "ldaddal", "ldaddl", "ldclr", "ldclra", "ldclral", "ldclrl",
    "ldeor", "ldeora", "ldeoral", "ldeorl", "ldset", "ldseta", "ldsetal", "ldsetl",
    "ldsmax", "ldsmaxa", "ldsmaxal", "ldsmaxl", "ldsmin", "ldsmina", "ldsminal", "ldsminl",
    "ldumax", "ldumaxa", "ldumaxal", "ldumaxl", "ldumin", "ldumina", "lduminal", "lduminl",
    "stadd", "staddl", "stclr", "stclrl", "steor", "steorl", "stset", "stsetl",
    "stsmax", "stsmaxl", "stsmin", "stsminl", "stumax", "stumaxl", "stumin", "stuminl",
}
SHF_EXECINSTR = 0x4


def scan(path):
    decoder = capstone.Cs(capstone.CS_ARCH_ARM64, capstone.CS_MODE_ARM)
    decoder.detail = False
    counts = collections.Counter()
    instructions = 0
    examples = []
    with open(path, "rb") as handle:
        elf = ELFFile(handle)
        for section in elf.iter_sections():
            if not (section["sh_flags"] & SHF_EXECINSTR) or section["sh_size"] == 0:
                continue
            handle.seek(section["sh_offset"])
            data = handle.read(section["sh_size"])
            base = section["sh_addr"]
            for start in range(0, len(data) - (len(data) % 4), 64 * 1024):
                chunk = data[start:start + 64 * 1024]
                for address, _, mnemonic, operands in decoder.disasm_lite(chunk, base + start):
                    instructions += 1
                    if mnemonic.split(".")[0] in LSE:
                        counts[mnemonic] += 1
                        if len(examples) < 8:
                            examples.append(f"0x{address:x}: {mnemonic} {operands}")
    return instructions, counts, examples


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("library")
    parser.add_argument("--expect-none", action="store_true",
                        help="fail when any LSE instruction is present (ARMv8.0 build)")
    args = parser.parse_args()

    instructions, counts, examples = scan(args.library)
    total = sum(counts.values())
    for line in examples:
        print(f"  first at {line}")
    print(f"{args.library}: {instructions} instructions scanned, "
          f"{total} LSE instruction(s)"
          + (f", by mnemonic {dict(counts.most_common(15))}" if counts else ""))
    if args.expect_none and total:
        print("FAIL: this library cannot run on a pre-LSE (ARMv8.0) core")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
