#!/usr/bin/env bash
# Build an APK with a locally provisioned toolchain. Refuses to run without
# ANDROID_HOME (CI never packages APKs — see docs/LIMITATIONS.md; this is the
# local-developer path on a machine with real RAM).
#
# Usage:
#   ANDROID_HOME=~/android-sdk scripts/android-build.sh debug
#   OC_BUILD_SHIM=true ANDROID_HOME=~/android-sdk scripts/android-build.sh release
set -euo pipefail
cd "$(dirname "$0")/.."

VARIANT="${1:-debug}"
case "$VARIANT" in debug|release) ;; *) echo "usage: android-build.sh [debug|release]" >&2; exit 2;; esac

if [ -z "${ANDROID_HOME:-}" ]; then
  cat >&2 <<'EOF'
error: ANDROID_HOME is not set.
Provision a local toolchain first (JDK 17+ required):
  scripts/android-local-toolchain.sh ~/android-sdk
  export ANDROID_HOME=~/android-sdk
EOF
  exit 1
fi

# The optional close_range shim needs NDK+cmake; off by default so APK builds
# work on SDKs without the NDK. Set OC_BUILD_SHIM=true (and install the NDK via
# android-local-toolchain.sh) to build libocshim.so into the APK.
SHIM_FLAG="${OC_BUILD_SHIM:-false}"

if [ "$SHIM_FLAG" != "true" ] && [ ! -f app/src/main/jniLibs/arm64-v8a/libocbun.so ]; then
  echo "==> runtime payload not staged; staging it"
  scripts/stage-runtime.sh
fi

echo "==> :app:assemble$VARIANT (oc.build.shim=$SHIM_FLAG)"
./gradlew ":app:assemble$VARIANT" "-Poc.build.shim=$SHIM_FLAG" --no-daemon \
  -Dorg.gradle.jvmargs="-Xmx3g -XX:MaxMetaspaceSize=768m"

find app/build/outputs/apk -name "*.apk" -printf '%p  (%s bytes)\n'