# Building OpenCode for Android

> Debug APKs are available on the [Releases page](https://github.com/kimo-park/opencode-android/releases). The instructions below are for building from source; CI produces payload artifacts but does not package APKs. A successful Gradle build alone does not prove device functionality—see [validation](VALIDATION.md).

## Prerequisites

| Tool | Version | Needed for |
|---|---|---|
| JDK | 17 | Gradle / AGP |
| Android SDK | platform 35, build-tools 35.x | Gradle builds |
| Android NDK | 27.0.2 | only the `close_range` shim (`-Poc.build.shim=false` skips it) |
| Gradle | 8.11.1 via wrapper (or `gradle wrapper --gradle-version 8.11.1` if the wrapper jar is missing) | builds |
| Bun | 1.4.x (repo pins 1.4.4) | payload staging only |
| An **upstream opencode checkout** at tag `v2.4.4` with `patches/` applied | — | payload staging only |
| ~3 GB RAM for the web UI build | — | `build-app-archive.ts` (vite/rolldown peaks >1.3 GB; it OOM-kills on 2 GB machines — use CI or a bigger box) |

## Step 1 — prepare the upstream checkout

```bash
git clone --branch v2.4.4 https://github.com/anomalyco/opencode.git /path/to/opencode
cd /path/to/opencode
git apply /path/to/opencode-android/patches/*.patch   # the three Android compat patches
bun install                                            # deps for the host platform are enough
```

## Step 2 — stage the runtime payload

```bash
cd /path/to/opencode-android
scripts/stage-runtime.sh --opencode-src /path/to/opencode
```

The script:
1. downloads **bun-for-Android**, **ripgrep (static musl)**, and **opencode-pty (static musl)** per ABI, verifying each sha256 against `scripts/versions.env`;
2. checks each ELF (bun must have `PT_INTERP=/system/bin/linker64`; rg/pty must be static — PackageManager only extracts linker-backed libs to `nativeLibraryDir`);
3. installs them as `app/src/main/jniLibs/<abi>/libocbun.so|libocrg.so|libocpty.so`;
4. builds the web UI archive (`scripts/build-app-archive.ts` → vite build of `packages/app`) **unless** you pass `--with-archive <file>` (e.g. a CI artifact);
5. builds the server bundle (`scripts/build-android.ts` with the archive embedded);
6. copies the bundle to `app/src/main/assets/runtime/server/`, stages `bun-pty` best-effort to `assets/runtime/node_modules/`, and writes `assets/runtime/VERSION`.

Useful flags: `--bundle-dir <dist-android>` (skip building, use a prebuilt bundle), `--abis "arm64-v8a"`, `--skip-download`, `--skip-bundle`.

### Low-RAM machines

The vite step is the only memory-heavy part. Build the archive once on a 3 GB+ machine or via the repo's CI (`payload-build` job → `web-ui-archive` artifact), then:

```bash
scripts/stage-runtime.sh --opencode-src /path/to/opencode --with-archive web-ui-archive.bin
```

## Step 3 — build (optional, local only)

For a normal dev machine (JDK 17+, ~2 GB free disk), provision the Android SDK outside the repo, stage the runtime as described in Step 2, then assemble an APK:

```bash
mkdir -p ~/android-sdk/cmdline-tools
scripts/android-local-toolchain.sh ~/android-sdk   # cmdline-tools + platform 35 + build-tools 35
export ANDROID_HOME=~/android-sdk
scripts/android-build.sh debug                     # requires the runtime to be staged first
```

The toolchain helper can exit during license acceptance because it uses `yes` with `pipefail`. If it does, run `~/android-sdk/cmdline-tools/latest/bin/sdkmanager --licenses` and then `~/android-sdk/cmdline-tools/latest/bin/sdkmanager --install 'platform-tools' 'platforms;android-35' 'build-tools;35.0.0'` manually.

To also build the optional `close_range` LD_PRELOAD shim (Termux-style seccomp
experimental and not verified with Bun on Android 12–12L; needs NDK r27 + cmake, ~4 GB extra). Published .9 did not contain it, and this source defaults to omitting it:

```bash
OC_BUILD_SHIM=true scripts/android-local-toolchain.sh ~/android-sdk
OC_BUILD_SHIM=true scripts/android-build.sh release
```

Or drive Gradle directly:

```bash
./gradlew :app:assembleDebug                        # local debug APK, without the experimental shim
./gradlew :app:testDebugUnitTest                    # JVM tests; Android SDK required, no device needed
./gradlew -Poc.build.shim=true :app:externalNativeBuildRelease # optional shim compile only; requires NDK
```

`android-build.sh` requires `ANDROID_HOME` and a staged payload. CI does not package APKs; debug APKs have been built locally and published as pre-releases. Gradle release builds are unsigned by default (no release signing config in-repo). Debug keys are machine-specific: builds signed with different keys cannot update each other without uninstalling the old app, which deletes its private data.

## Payload versioning

`scripts/versions.env` pins: opencode `v2.4.4`, bun `1.4.4` (the repo's `packageManager` line), ripgrep `15.2.0`, opencode-pty `0.6.0`. All checksums were computed 2026-12-03 from the upstream release/registry assets. `assets/runtime/VERSION` records `2.4.4+bun1.4.4`; `RuntimeStager` re-extracts whenever it differs from the APK-baked version.

## What gets staged where (runtime layout on device)

```
/data/app/~~*/ai.opencode.android/lib/<abi>/     ← extracted, exec-legal (apk_data_file)
    libocbun.so  libocrg.so  libocpty.so  [libocgit.so]  [libocshim.so]
/data/data/ai.opencode.android/files/            ← writable app data (exec NOT allowed here)
    runtime/            ← assets/runtime extracted (JS bundle; dlopen-legal, exec not needed)
    runtime/node_modules/bun-pty/   (optional)
    home/               ← HOME for the server: .local/share, .config, .cache (sessions, storage)
    tmp/                ← TMPDIR
    logs/server.log     ← server output ring
```

The server process environment is built by `server/ServerEnv.kt` (unit-tested): `HOME`/`XDG_*` under `filesDir`, `OPENCODE_CONFIG_DIR`, `OPENCODE_PASSWORD`, `OPENCODE_PTY_BIN`/`OPENCODE_RG_PATH`/`OPENCODE_GIT_PATH` → `nativeLibraryDir` paths, `PATH` = nativeLibraryDir first + `home/bin` + `/system/bin`, `LD_PRELOAD` → shim only when enabled.