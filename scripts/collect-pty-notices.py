#!/usr/bin/env python3
"""Collect pinned Android PTY dependency notices into a new output directory.

This gathers upstream license files and metadata; it is not a substitute for a
full distribution/license audit. Requires the same Rust toolchain as the PTY build.
Usage: python3 scripts/collect-pty-notices.py OUTPUT_DIR
"""
import hashlib
import json
import re
import shutil
import subprocess
import sys
from pathlib import Path


def main():
    if len(sys.argv) != 2:
        raise SystemExit("Usage: collect-pty-notices.py OUTPUT_DIR")
    root = Path(__file__).resolve().parent.parent
    manifest = root / "third_party/android-bun-pty/rust-pty/Cargo.toml"
    out = Path(sys.argv[1])
    if out.exists() or out.is_symlink():
        raise SystemExit("Output already exists; refusing to overwrite it")
    rust_version = subprocess.check_output(["rustc", "--version"], text=True).strip()
    if rust_version != "rustc 1.85.1 (4eb161250 2025-03-15)":
        raise SystemExit("Rust 1.85.1 is required")
    packages = {}
    for target in ("aarch64-linux-android", "x86_64-linux-android"):
        data = json.loads(subprocess.check_output([
            "cargo", "metadata", "--format-version", "1", "--locked",
            "--filter-platform", target, "--manifest-path", str(manifest),
        ], text=True))
        resolved = {node["id"] for node in data["resolve"]["nodes"]}
        for package in data["packages"]:
            if package["id"] in resolved:
                packages[package["id"]] = package
    compiler = Path(subprocess.check_output(["rustc", "--print", "sysroot"], text=True).strip())
    rust_licenses = compiler / "share/doc/rust"
    for name in ("COPYRIGHT", "LICENSE-MIT", "LICENSE-APACHE"):
        if not (rust_licenses / name).is_file():
            raise SystemExit("Rust toolchain license files are missing")
    entries = []
    for package in packages.values():
        name, version = package["name"], package["version"]
        if not re.fullmatch(r"[A-Za-z0-9_.+-]+", name) or not re.fullmatch(r"[A-Za-z0-9_.+-]+", version):
            raise SystemExit("Invalid dependency name or version")
        directory = Path(package["manifest_path"]).parent
        if name == "rust-pty":
            files = [directory / "LICENSE-bun-pty-MIT"]
            license_name = "MIT (bun-pty)"
        else:
            files = sorted(x for x in directory.iterdir() if x.is_file() and x.name.lower().startswith(("license", "copying", "notice")))
            license_name = package.get("license") or "See included license files"
        if not files or any(not x.is_file() for x in files):
            raise SystemExit(f"Missing license file for {name} {version}")
        entries.append((name, version, license_name, files))
    entries.sort(key=lambda x: (x[0], x[1]))
    out.mkdir(parents=True, exist_ok=False)
    for name, version, license_name, files in entries:
        dest = out / f"{name}-{version}"
        dest.mkdir(exist_ok=False)
        (dest / "PACKAGE.txt").write_text(f"Package: {name}\nVersion: {version}\nDeclared license: {license_name}\n", encoding="utf-8")
        for src in files:
            shutil.copyfile(src, dest / src.name)
    rust_dest = out / "rust-toolchain-1.85.1"
    rust_dest.mkdir(exist_ok=False)
    for name in ("COPYRIGHT", "LICENSE-MIT", "LICENSE-APACHE"):
        shutil.copyfile(rust_licenses / name, rust_dest / name)
    lock_hash = hashlib.sha256(manifest.with_name("Cargo.lock").read_bytes()).hexdigest()
    (out / "README.txt").write_text(
        "License and copyright files for the Android bun-pty build and its resolved dependencies.\n"
        "Generated from Cargo.lock for both Android targets, plus Rust toolchain notices.\n"
        "Other components of the app have separate licensing and notice requirements.\n",
        encoding="utf-8",
    )
    (out / "CARGO-LOCK-SHA256.txt").write_text(lock_hash + "\n", encoding="ascii")
    # Sorted checksums make staging deterministic and allow a build to reject
    # missing or changed notice files. This is not an overall license audit.
    checksums = []
    for file in sorted(p for p in out.rglob("*") if p.is_file()):
        rel = file.relative_to(out).as_posix()
        checksums.append(f"{hashlib.sha256(file.read_bytes()).hexdigest()}  {rel}\n")
    (out / "MANIFEST.sha256").write_text("".join(checksums), encoding="ascii")
    print(f"Collected notices for {len(entries)} packages and the Rust toolchain in {out}")


if __name__ == "__main__":
    main()
