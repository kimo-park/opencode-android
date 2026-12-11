#!/usr/bin/env python3
"""Check 64-bit ELF LOAD and RELRO program headers for 16 KiB page alignment.

This is a narrow build-time check, not an Android compatibility or ELF security audit.
"""
import argparse
from pathlib import Path
import struct
import sys

PAGE = 16384
PT_LOAD = 1
PT_GNU_RELRO = 0x6474E552
PF_WRITE = 2
MACHINES = {"arm64": 183, "x86_64": 62}
HEADER = struct.Struct("<16sHHIQQQIHHHHHH")
PROGRAM = struct.Struct("<IIQQQQQQ")


def check(path: Path, machine: str, require_relro: bool = False):
    size = path.stat().st_size
    with path.open("rb") as source:
        raw = source.read(HEADER.size)
        if len(raw) != HEADER.size:
            raise ValueError("truncated ELF header")
        ident, kind, arch, version, _entry, phoff, _shoff, _flags, ehsize, entsize, count, *_ = HEADER.unpack(raw)
        if ident[:7] != b"\x7fELF\x02\x01\x01" or version != 1 or kind != 3 or arch != MACHINES[machine]:
            raise ValueError("expected little-endian 64-bit shared object of requested architecture")
        if ehsize != HEADER.size or entsize != PROGRAM.size or not count or count > 4096 or phoff > size or count * entsize > size - phoff:
            raise ValueError("invalid program header table")
        source.seek(phoff)
        entries = [PROGRAM.unpack(source.read(entsize)) for _ in range(count)]
    loads, relros = [], []
    for kind, flags, offset, vaddr, _paddr, filesz, memsz, align in entries:
        if kind not in (PT_LOAD, PT_GNU_RELRO):
            continue
        if filesz > memsz or offset > size or filesz > size - offset or vaddr + memsz >= 1 << 64:
            raise ValueError("invalid segment bounds")
        if kind == PT_LOAD:
            if align < PAGE or align & (align - 1) or (offset - vaddr) % align:
                raise ValueError("LOAD segment is not 16 KiB aligned")
            loads.append((flags, vaddr, vaddr + memsz))
        else:
            relros.append((vaddr, vaddr + memsz))
    if not loads:
        raise ValueError("no LOAD segment")
    if require_relro and not relros:
        raise ValueError("GNU_RELRO segment missing")
    for start, end in relros:
        containing = [(flags, lo, hi) for flags, lo, hi in loads if flags & PF_WRITE and lo <= start and end <= hi]
        if len(containing) != 1:
            raise ValueError("RELRO must fit exactly one writable LOAD segment")
        if end % PAGE:
            protected_end = ((end + PAGE - 1) // PAGE) * PAGE
            if end != containing[0][2] or any(flags & PF_WRITE and lo < protected_end and hi > end for flags, lo, hi in loads):
                raise ValueError("RELRO ends inside a 16 KiB page before writable data")
    return len(loads), len(relros)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--machine", choices=sorted(MACHINES), required=True)
    parser.add_argument("--require-relro", action="store_true")
    parser.add_argument("file", type=Path)
    args = parser.parse_args()
    try:
        loads, relros = check(args.file, args.machine, args.require_relro)
    except (OSError, ValueError, struct.error) as exc:
        print(f"ELF alignment check failed: {exc}", file=sys.stderr)
        return 1
    print(f"ELF program headers: {loads} aligned LOAD, {relros} RELRO; runtime compatibility not verified")
    return 0


if __name__ == "__main__":
    sys.exit(main())
