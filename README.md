# OpenCode for Android — standalone on-device agent runtime

A standalone Android port of [OpenCode](https://github.com/anomalyco/opencode) (upstream **v2.4.4**): the real agent runtime — Bun-based server, SolidJS web UI, sessions, tools, command execution — running **locally on the phone**. No PC, no remote server, no simulation. Root is never required.

> **Status: source-complete, pending device validation.** This repository is delivered for independent source review (start with [docs/REVIEW_GUIDE.md](docs/REVIEW_GUIDE.md)). No APK is packaged here by design; [docs/BUILDING.md](docs/BUILDING.md) explains how to produce the runtime payload and build from source.

## What this is

```
┌─────────────────────────── Android app (no root) ───────────────────────────┐
│  MainActivity (WebView)                                                     │
│    └─ http://127.0.0.1:<port>  ← the REAL OpenCode web UI (SolidJS SPA,     │
│         served by the server from its embedded archive — unmodified         │
│         upstream packages/app code)                                         │
│    └─ window.AndroidBridge → OcPlatformBridge (SAF picking, notifications,  │
│         server control, downloads, deep links)                              │
│                                                                             │
│  OcServerService (foreground service, "specialUse", partial wake lock)      │
│    └─ exec: nativeLibraryDir/libocbun.so  = official Bun-for-Android        │
│         └─ runs assets/runtime/server/index.js  = upstream CLI/server       │
│            bundled for the `bun` target (scripts/build-android.ts)          │
│         ├─ spawns libocrg.so  (static musl ripgrep, OPENCODE_RG_PATH)       │
│         ├─ spawns libocpty.so (static musl opencode-pty, OPENCODE_PTY_BIN)  │
│         ├─ /system/bin/sh     (patched shell fallback, patches/0003)        │
│         └─ optional LD_PRELOAD libocshim.so (close_range emulation for      │
│            Android 12/12L zygote seccomp — NDK-built, toggleable)           │
│                                                                             │
│  All state under /data/data/ai.opencode.android: home/, runtime/, tmp/,     │
│  logs/. Loopback-only HTTP server with per-install password auth (upstream  │
│  scheme; a Kotlin HMAC port pre-seeds the WebView session cookie).          │
└─────────────────────────────────────────────────────────────────────────────┘
```

Upstream code is reused as-is wherever possible: `packages/core`, `packages/server`, `packages/ai`, `packages/data`, `packages/app` (UI), `packages/ui`, and the CLI entrypoint are **unmodified except for three small compat patches** (below). The Android layer is: a Kotlin shell (~10 files), three upstream patches, two build scripts, one C shim, and Gradle glue.

## Repository layout

| Path | What it is |
|---|---|
| `app/src/main/java/ai/opencode/android/` | Kotlin app shell (activities, foreground service, server controller, session-cookie port, JS bridge) |
| `app/src/main/cpp/` | `close_range` LD_PRELOAD shim (NDK, C) |
| `app/src/main/res/`, `AndroidManifest.xml` | Resources, permissions, FGS config |
| `app/proguard-rules.pro` | Keeps for the `@JavascriptInterface` bridge |
| `app/src/test/` | JVM unit tests (auth HMAC vectors, server env contract, stager predicate) |
| `patches/` | The three upstream compat patches (ripgrep path, git path, shell fallback) |
| `scripts/build-android.ts` | Bun.build staging script → JS bundle for Bun-for-Android (upstream `build.ts` minus `compile`) |
| `scripts/build-app-archive.ts` | Standalone web-UI archive builder (same pipeline as upstream) |
| `scripts/stage-runtime.sh` | Downloads + sha256-verifies + stages native payload and JS bundle into the app |
| `scripts/versions.env` | Pinned payload versions + checksums |
| `.github/workflows/ci.yml` | Source-level CI: patch application, Kotlin compile, unit tests, bundle build (never packages an APK) |
| `docs/` | Architecture, building, limitations, review guide, validation |

## Key engineering decisions (short version)

1. **Exec strategy — nativeLibraryDir.** Android's W^X policy (Android 10+, `targetSdk>=29`) denies `execve()` of files in *writable* app data (`app_data_file`), but libraries extracted from the APK's `jniLibs` into `/data/app/*/lib/<abi>/` carry `apk_data_file`, which keeps `execute`/`execute_no_trans` for `untrusted_app`. So every executable ships as a `.so` in `jniLibs` and is exec'd from `nativeLibraryDir`. This requires `useLegacyPackaging = true` (extract to disk) — set in `app/build.gradle.kts`. No root, no targetSdk-28 downgrade, no Termux dependency.
2. **Bun-for-Android is official.** `bun-linux-aarch64-android.zip` (bionic, `PT_INTERP=/system/bin/linker64`) runs unmodified from `nativeLibraryDir`. The JS payload is a plain ESM bundle built for the `bun` target — no compilation step.
3. **The real UI, unmodified.** The CLI server serves the SolidJS app from its embedded archive exactly like the desktop sidecar; the WebView loads it over loopback with a pre-seeded session cookie (the auth scheme is ported to Kotlin and pinned by HMAC test vectors). No UI fork, no JS injection required for normal operation.
4. **Three minimal upstream patches** instead of rewrites: honor `OPENCODE_RG_PATH` / `OPENCODE_GIT_PATH` overrides (so staged static binaries are used instead of downloaded ones), and fall back to `/system/bin/sh` (Android has no `/bin/sh`).
5. **Graceful-degradation seams preserved.** fff (file finder) is stubbed → ripgrep fallback; the persistent-PTY helper comes from a staged static musl binary via `OPENCODE_PTY_BIN`; `bun-pty` (ephemeral PTYs) is staged best-effort; `@parcel/watcher` falls back to `fs.watch`; Iroh machine-link stubbed. Nothing else was removed.

Known gaps, exclusions with precise technical blockers, and unverified assumptions are documented in [docs/LIMITATIONS.md](docs/LIMITATIONS.md); the full design rationale is in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Quick start (for reviewers)

```bash
# 1. JVM unit tests (no Android SDK needed):
./gradlew :app:testDebugUnitTest

# 2. Full local build on a normal dev machine (JDK 17+, ~2 GB free disk):
#    provisions a private Android SDK outside the repo, stages the payload, assembles an APK:
scripts/android-local-toolchain.sh ~/android-sdk
export ANDROID_HOME=~/android-sdk
scripts/stage-runtime.sh --opencode-src /path/to/opencode   # needs bun 1.4.x
scripts/android-build.sh debug

# Low-RAM machines: skip step 2's web-UI build (see docs/BUILDING.md §Low-RAM);
# the CI payload-build job produces the same artifacts. Details in docs/BUILDING.md.
```

The Gradle wrapper is vendored (`gradle/wrapper/gradle-wrapper.jar`, Gradle 8.11.1), so
no bootstrap step is needed. CI never packages APKs — see docs/LIMITATIONS.md.

## License

Upstream OpenCode is MIT-licensed; this port inherits that. Vendored runtime binaries keep their upstream licenses (Bun: MIT; ripgrep: MIT/Unlicense; opencode-pty: see package).