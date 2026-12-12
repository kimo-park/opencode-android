#!/usr/bin/env bash
# Experimental ARM64 shell launcher; user opt-in and a guest probe are required.
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ndk="${ANDROID_NDK_HOME:-${ANDROID_HOME:-}/ndk/27.2.12479018}"
tools="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
compiler="$tools/aarch64-linux-android30-clang"
[[ -x "$compiler" ]] || { echo 'Android NDK r27c required (set ANDROID_NDK_HOME).' >&2; exit 1; }
python3 "$root/scripts/test-linux-shell.py"
mkdir -p "$root/.staging-cache" "$root/app/src/main/jniLibs/arm64-v8a"
tmp="$(mktemp "$root/.staging-cache/linux-shell.XXXXXXXX")"
trap 'rm -f "$tmp"' EXIT
"$compiler" -std=c11 -O2 -Wall -Wextra -Werror -fPIE -pie \
    -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384 \
    "$root/app/src/main/cpp/linux_shell.c" -o "$tmp"
"$tools/llvm-strip" --strip-unneeded "$tmp"
# Keep the build output synchronized with LinuxRuntimeIntegrity. If source,
# toolchain or flags change, review and update both pins deliberately.
expected=b18e85684029f501bb20addd01ebb6d144660b6bdacdee1e38c744b6ec0ca030
[[ "$(sha256sum "$tmp" | cut -d' ' -f1)" == "$expected" ]] || { echo 'Linux launcher hash differs from the reviewed pin' >&2; exit 1; }
dest="$root/app/src/main/jniLibs/arm64-v8a/liboclinuxshell.so"
if [[ -e "$dest" ]]; then
    cmp -s "$tmp" "$dest" || { echo "Refusing to replace existing $dest" >&2; exit 1; }
else
    cp "$tmp" "$dest"
fi
echo 'Experimental Linux shell launcher staged; release and device validation remain outstanding.'
sha256sum "$dest"
