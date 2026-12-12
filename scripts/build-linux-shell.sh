#!/usr/bin/env bash
# Experimental ARM64 shell launcher; not yet wired to the app.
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
dest="$root/app/src/main/jniLibs/arm64-v8a/liboclinuxshell.so"
if [[ -e "$dest" ]]; then
    cmp -s "$tmp" "$dest" || { echo "Refusing to replace existing $dest" >&2; exit 1; }
else
    cp "$tmp" "$dest"
fi
echo 'Experimental Linux shell launcher staged; still not enabled in the app.'
sha256sum "$dest"
