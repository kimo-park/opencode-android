#!/usr/bin/env bash
# Build the experimental bun-pty FFI library for Android; does not build the web UI.
# Requires Rust 1.85.1, its aarch64-linux-android and x86_64-linux-android targets,
# and Android NDK 27.2.12479018. Cargo.lock pins crates.io dependencies.
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source_dir="$root/third_party/android-bun-pty/rust-pty"
ndk="${ANDROID_NDK_HOME:-${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}/ndk/27.2.12479018}"
bin="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
[[ -x "$bin/aarch64-linux-android30-clang" && -x "$bin/x86_64-linux-android30-clang" && -x "$bin/llvm-readelf" ]] || { echo 'Android NDK 27.2.12479018 not found.' >&2; exit 1; }
[[ "$(rustc --version)" == 'rustc 1.85.1 (4eb161250 2025-03-15)' ]] || { echo 'Rust 1.85.1 is required.' >&2; exit 1; }
export CARGO_BUILD_JOBS="${CARGO_BUILD_JOBS:-1}"
export CARGO_TARGET_DIR="${CARGO_TARGET_DIR:-$root/.staging-cache/android-bun-pty}"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$bin/aarch64-linux-android30-clang"
export CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER="$bin/x86_64-linux-android30-clang"
export CC_aarch64_linux_android="$CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER"
export CC_x86_64_linux_android="$CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER"
for target in aarch64-linux-android x86_64-linux-android; do
    cargo build --manifest-path "$source_dir/Cargo.toml" --locked --release --target "$target"
done
arm="$CARGO_TARGET_DIR/aarch64-linux-android/release/librust_pty.so"
x64="$CARGO_TARGET_DIR/x86_64-linux-android/release/librust_pty.so"
for spec in "$arm:AArch64" "$x64:Advanced Micro Devices X86-64"; do
    lib="${spec%:*}"; machine="${spec#*:}"
    "$bin/llvm-readelf" -h "$lib" | grep -Fq "$machine" || { echo 'Unexpected ELF architecture.' >&2; exit 1; }
    "$bin/llvm-readelf" -h "$lib" | grep -Eq 'Type:[[:space:]]+DYN' || { echo 'Expected a shared library.' >&2; exit 1; }
    if "$bin/llvm-readelf" -d "$lib" | grep -Eq 'libc\.so\.6|libpthread\.so\.0|libutil\.so\.1|ld-linux'; then
        echo 'Refusing a library linked to desktop Linux.' >&2; exit 1
    fi
done
jni="$root/app/src/main/jniLibs"
for spec in "arm64-v8a:$arm" "x86_64:$x64"; do
    abi="${spec%%:*}"; lib="${spec#*:}"; out="$jni/$abi/libocbunpty.so"
    if [[ -e "$out" || -L "$out" ]]; then
        [[ -f "$out" && ! -L "$out" ]] && cmp -s "$lib" "$out" || { echo "Refusing to overwrite $out" >&2; exit 1; }
    fi
done
for spec in "arm64-v8a:$arm" "x86_64:$x64"; do
    abi="${spec%%:*}"; lib="${spec#*:}"; out="$jni/$abi/libocbunpty.so"
    mkdir -p "$jni/$abi"
    [[ -e "$out" ]] || cp -n "$lib" "$out"
    cmp -s "$lib" "$out" || { echo "Staged file differs: $out" >&2; exit 1; }
    sha256sum "$out"
done
echo 'Experimental PTY libraries staged. Android testing and dependency notices are required before distribution.'
