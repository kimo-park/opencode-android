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

if [ ! -f app/src/main/jniLibs/arm64-v8a/libocbun.so ] ||
   [ ! -f app/src/main/assets/runtime/VERSION ] ||
   [ ! -f app/src/main/assets/runtime/server/index.js ]; then
  cat >&2 <<'EOF'
error: runtime payload is not staged (need app/src/main/jniLibs/arm64-v8a/libocbun.so,
app/src/main/assets/runtime/VERSION and app/src/main/assets/runtime/server/index.js).

Run the staging script with an explicit source — it cannot guess one:
  scripts/stage-runtime.sh --opencode-src /path/to/opencode-checkout
      builds the JS bundle from the patched v2.4.4 checkout (needs bun; the
      web-UI archive step needs ~3 GB RAM — see docs/BUILDING.md), or
  scripts/stage-runtime.sh --bundle-dir /path/to/dist-android
      --with-archive /path/to/bun-app-archive-android.bin
      uses a prebuilt bundle + archive instead.

(You can bypass the payload guard with -Poc.build.allowMissingPayload=true, but
the resulting APK fails at runtime on the device.)
EOF
  exit 1
fi

# Gradle heap: the default suits a normal dev machine. On small hosts override
# via the environment, e.g.:
#   OC_GRADLE_JVMARGS="-Xmx1024m -XX:MaxMetaspaceSize=384m" scripts/android-build.sh debug
GRADLE_JVMARGS="${OC_GRADLE_JVMARGS:--Xmx3g -XX:MaxMetaspaceSize=768m}"

echo "==> :app:assemble$VARIANT (oc.build.shim=$SHIM_FLAG)"
./gradlew ":app:assemble$VARIANT" "-Poc.build.shim=$SHIM_FLAG" --no-daemon \
  -Dorg.gradle.jvmargs="$GRADLE_JVMARGS"

find app/build/outputs/apk -name "*.apk" -printf '%p  (%s bytes)\n'