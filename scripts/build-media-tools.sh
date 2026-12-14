#!/usr/bin/env bash
# Build pinned ARM64 Android jq, ffmpeg and ffprobe from upstream sources.
# Requires NDK r27c, curl, make, tar, xz, autoconf-compatible shell and coreutils.
# Usage: ANDROID_NDK_HOME=/path/to/ndk/27.2.12479018 \
#        OC_MEDIA_WORK=/path/to/disposable/work bash scripts/build-media-tools.sh [--stage]
# --stage installs verified binaries and FFmpeg source in this checkout, without
# replacing any differing existing file. No downloaded code is executed on Android.
set -euo pipefail
[[ $# -le 1 && ${1:-} =~ ^(|--stage)$ ]] || { echo 'usage: build-media-tools.sh [--stage]' >&2; exit 1; }
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
NDK="${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to NDK 27.2.12479018}"
[[ -f "$NDK/source.properties" ]] && grep -q '^Pkg.Revision = 27.2.12479018' "$NDK/source.properties" || { echo 'NDK r27c required' >&2; exit 1; }
NDK="$(cd "$NDK/toolchains/llvm/prebuilt/linux-x86_64" && pwd)"
WORK="${OC_MEDIA_WORK:?Set OC_MEDIA_WORK to an empty disposable directory}"
mkdir -p "$WORK"; WORK="$(cd "$WORK" && pwd)"
[[ ! -e "$WORK/jq-1.8.2" && ! -e "$WORK/ffmpeg-9.1" ]] || { echo 'Work directory contains a previous extracted build; choose an empty work directory.' >&2; exit 1; }
cd "$WORK"
curl -fsSL --retry 3 -o jq-1.8.2.tar.gz https://github.com/jqlang/jq/releases/download/jq-1.8.2/jq-1.8.2.tar.gz
curl -fsSL --retry 3 -o ffmpeg-9.1.tar.xz https://ffmpeg.org/releases/ffmpeg-9.1.tar.xz
printf '%s\n' \
 '71b8d6e8f5fe81f6c6d0d110e3892251f6ce76ed095abd315e26e6e1193af3af  jq-1.8.2.tar.gz' \
 '1a4d394ae63d190a526cd052eb4415c156b5c5e2df37efab41a7de0b8fde2433  ffmpeg-9.1.tar.xz' | sha256sum -c -
tar -xzf jq-1.8.2.tar.gz; tar -xJf ffmpeg-9.1.tar.xz
export PATH="$NDK/bin:$PATH"
JOBS="${OC_MEDIA_JOBS:-2}"
[[ "$JOBS" =~ ^[1-9][0-9]?$ ]] || { echo 'Invalid OC_MEDIA_JOBS' >&2; exit 1; }
(
 cd jq-1.8.2
 export CC="$NDK/bin/aarch64-linux-android30-clang" AR="$NDK/bin/llvm-ar" RANLIB="$NDK/bin/llvm-ranlib" STRIP="$NDK/bin/llvm-strip"
 export CFLAGS='-O2 -fPIE' LDFLAGS='-pie -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384'
 ./configure --host=aarch64-linux-android --with-oniguruma=builtin --disable-maintainer-mode --disable-shared --disable-docs
 make -j"$JOBS"
 "$NDK/bin/llvm-strip" jq
)
(
 cd ffmpeg-9.1
 unset CC AR RANLIB STRIP CFLAGS LDFLAGS
 ./configure --prefix=/usr --target-os=android --arch=aarch64 --enable-cross-compile \
  --cc="$NDK/bin/aarch64-linux-android30-clang" --ar="$NDK/bin/llvm-ar" --nm="$NDK/bin/llvm-nm" \
  --ranlib="$NDK/bin/llvm-ranlib" --strip="$NDK/bin/llvm-strip" --sysroot="$NDK/sysroot" \
  --disable-autodetect --disable-gpl --disable-nonfree --disable-doc --disable-debug --disable-shared \
  --enable-static --enable-pic --enable-small --enable-zlib --disable-ffplay --disable-indev=android_camera --extra-cflags='-fPIE' \
  --extra-ldflags='-pie -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384'
 make -j"$JOBS" ffmpeg ffprobe
 "$NDK/bin/llvm-strip" ffmpeg ffprobe
)
printf '%s\n' \
 '4852eec6727a23c39846f37b1dade2db7bbae0321b8f0594c4a594fb183e8797  jq-1.8.2/jq' \
 '1a497bb9ffaee29bcbfcce9e2bc051bd5c9349ce59a9ce8a5fe061d420e45634  ffmpeg-9.1/ffmpeg' \
 '49979c099f9675587a6ad3d9022702e40a906c188b101da00d1b45a1da26fc40  ffmpeg-9.1/ffprobe' | sha256sum -c -
if [[ ${1:-} == --stage ]]; then
 stage() {
  local source="$1" destination="$2"
  mkdir -p "$(dirname "$destination")"
  if [[ -e "$destination" || -L "$destination" ]]; then
   [[ -f "$destination" && ! -L "$destination" ]] && cmp -s "$source" "$destination" || { echo "Refusing to replace $destination" >&2; exit 1; }
  else
   cp -- "$source" "$destination"
  fi
 }
 stage jq-1.8.2/jq "$ROOT/app/src/main/jniLibs/arm64-v8a/libocjq.so"
 stage ffmpeg-9.1/ffmpeg "$ROOT/app/src/main/jniLibs/arm64-v8a/libocffmpeg.so"
 stage ffmpeg-9.1/ffprobe "$ROOT/app/src/main/jniLibs/arm64-v8a/libocffprobe.so"
 stage ffmpeg-9.1.tar.xz "$ROOT/app/src/main/assets/licenses/media-tools/ffmpeg-source.tar.xz.bin"
 chmod 0755 "$ROOT/app/src/main/jniLibs/arm64-v8a/"liboc{jq,ffmpeg,ffprobe}.so
fi
printf '\nMedia tools built and verified; Android runtime behavior still requires device testing.\n'
