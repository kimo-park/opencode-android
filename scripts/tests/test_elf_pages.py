import importlib.util
from pathlib import Path
import struct
import tempfile
import unittest

spec = importlib.util.spec_from_file_location("elf_pages", Path(__file__).parents[1] / "check-elf-pages.py")
elf = importlib.util.module_from_spec(spec)
spec.loader.exec_module(elf)


def image(*, alignment=16384, machine=183, relro_end=0x8000, load_end=0x8000, relro=True, overlap=False):
    entries = [(elf.PT_LOAD, 4, 0, 0, 0, 0x400, 0x400, alignment),
               (elf.PT_LOAD, 6, 0x1000, 0x5000, 0, 0x100, load_end - 0x5000, alignment)]
    if relro:
        entries.append((elf.PT_GNU_RELRO, 4, 0x1000, 0x5000, 0, 0x100, relro_end - 0x5000, 1))
    if overlap:
        entries.append((elf.PT_LOAD, 6, 0x3000, 0x7000, 0, 0x100, 0x100, alignment))
    header = elf.HEADER.pack(b"\x7fELF\x02\x01\x01" + bytes(9), 3, machine, 1, 0, 64, 0, 0, 64, 56, len(entries), 0, 0, 0)
    data = header + b"".join(elf.PROGRAM.pack(*entry) for entry in entries)
    return data.ljust(0x4000, b"\0")


class ElfPageTest(unittest.TestCase):
    def check_bytes(self, data, machine="arm64", relro=True):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / "lib.so"
            p.write_bytes(data)
            return elf.check(p, machine, require_relro=relro)

    def test_aligned_and_relro_aligned(self):
        self.assertEqual((2, 1), self.check_bytes(image()))
        self.assertEqual((2, 1), self.check_bytes(image(machine=62), "x86_64"))

    def test_rejects_4k_and_wrong_machine(self):
        with self.assertRaisesRegex(ValueError, "LOAD"):
            self.check_bytes(image(alignment=4096))
        with self.assertRaisesRegex(ValueError, "architecture"):
            self.check_bytes(image(machine=62))

    def test_relro_end_must_be_page_aligned_or_end_of_writable_load(self):
        with self.assertRaisesRegex(ValueError, "RELRO ends"):
            self.check_bytes(image(relro_end=0x7000, load_end=0x8000))
        self.assertEqual((2, 1), self.check_bytes(image(relro_end=0x7000, load_end=0x7000)))
        with self.assertRaisesRegex(ValueError, "RELRO ends"):
            self.check_bytes(image(relro_end=0x7000, load_end=0x7000, overlap=True))

    def test_missing_relro_and_truncated_elf(self):
        with self.assertRaisesRegex(ValueError, "missing"):
            self.check_bytes(image(relro=False))
        self.assertEqual((2, 0), self.check_bytes(image(relro=False), relro=False))
        with self.assertRaises(ValueError):
            self.check_bytes(b"\x7fELF")
        with self.assertRaisesRegex(ValueError, "header table"):
            self.check_bytes(image()[:80])

    def test_invalid_segment_bounds_are_rejected(self):
        data = bytearray(image())
        # Corrupt file size for the first program header.
        struct.pack_into("<Q", data, 64 + 32, 0xFFFFFFFF)
        with self.assertRaisesRegex(ValueError, "bounds"):
            self.check_bytes(data)


if __name__ == "__main__":
    unittest.main()
