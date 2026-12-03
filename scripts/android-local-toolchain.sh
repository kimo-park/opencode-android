#!/usr/bin/env bash
# Provision a LOCAL Android build toolchain in a directory you choose (never
# inside the repo). Useful for developing on machines with a normal amount of
# RAM; the public CI stays small (compile + unit tests only).
#
# Usage:
#   scripts/android-local-toolchain.sh ~/android-sdk              # platform + build-tools
#   OC_BUILD_SHIM=true scripts/android-local-toolchain.sh ~/sdk  # also NDK r27 + cmake (for the optional close_range shim)
#   ANDROID_HOME=~/android-sdk scripts/android-build.sh debug     # then build an APK
#
# Requirements: JDK 17+ (check: java -version). ~2 GB disk without the NDK,
# ~6 GB with it. Not the low-RAM path — CI/dev hosts with <4 GB RAM should
# build server payloads only (docs/LIMITATIONS.md).
set -euo pipefail

SDK_DIR="${1:?usage: android-local-toolchain.sh <sdk-dir>}"
WITH_NDK="${OC_BUILD_SHIM:-false}"
CMDTOOLS_ZIP="commandlinetools-linux-11076708_latest.zip"
BOOTSTRAP="$HOME/.local/share/opencode-android-bootstrap"
mkdir -p "$BOOTSTRAP" "$SDK_DIR"

if ! command -v java >/dev/null 2>&1; then
  echo "error: JDK not found. Install OpenJDK 17 or newer (sdkmanager needs it)." >&2
  exit 1
fi
JAVA_MAJOR="$(java -version 2>&1 | head -1 | sed -E 's/.*"([0-9]+).*/\1/')"
if [ "${JAVA_MAJOR:-0}" -lt 17 ]; then
  echo "error: JDK 17+ required (found $JAVA_MAJOR)." >&2
  exit 1
fi

if [ ! -f "$BOOTSTRAP/$CMDTOOLS_ZIP" ]; then
  echo "==> downloading Android command-line tools"
  curl -fL --retry 3 -o "$BOOTSTRAP/$CMDTOOLS_ZIP.part" \
    "https://dl.google.com/android/repository/$CMDTOOLS_ZIP"
  mv "$BOOTSTRAP/$CMDTOOLS_ZIP.part" "$BOOTSTRAP/$CMDTOOLS_ZIP"
fi

export ANDROID_HOME="$SDK_DIR"
export ANDROID_SDK_ROOT="$SDK_DIR"

if [ ! -x "$SDK_DIR/cmdline-tools/latest/bin/sdkmanager" ]; then
  echo "==> unpacking command-line tools"
  rm -rf "$BOOTSTRAP/cmdline-tools"
  (cd "$BOOTSTRAP" && unzip -q "$CMDTOOLS_ZIP")
  rm -rf "$SDK_DIR/cmdline-tools/latest"
  mv "$BOOTSTRAP/cmdline-tools" "$SDK_DIR/cmdline-tools/latest"
fi
SDKMANAGER="$SDK_DIR/cmdline-tools/latest/bin/sdkmanager"

echo "==> accepting licenses + installing platform-tools / android-35 / build-tools 35"
yes | "$SDKMANAGER" --licenses >/dev/null
"$SDKMANAGER" --install "platform-tools" "platforms;android-35" "build-tools;35.0.0"

if [ "$WITH_NDK" = "true" ]; then
  echo "==> OC_BUILD_SHIM=true: also installing NDK r27 + cmake 3.22.1 (~4 GB)"
  "$SDKMANAGER" --install "ndk;27.0.12077973" "cmake;3.22.1"
fi

cat <<EOF

==> done. Next steps:
  export ANDROID_HOME="$SDK_DIR"
  scripts/stage-runtime.sh --opencode-src /path/to/opencode --bundle-dir <bundle-dir>
  scripts/android-build.sh debug        # or: release

Then smoke-test on a device/emulator:
  adb install -r app/build/outputs/apk/debug/app-debug.apk
  adb shell am start -n ai.opencode.android/.MainActivity
EOF