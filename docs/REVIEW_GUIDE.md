# Review guide

This guide covers source review and local validation. Debug APKs are available on the [Releases page](https://github.com/kimo-park/opencode-android/releases); CI builds payload artifacts but does not package APKs. A basic launch and chat have been reported on one Android phone. See [VALIDATION.md](VALIDATION.md) for the current status and remaining device tests.

## 0. Orientation (5 minutes)

Read in order: `README.md` (diagram + layout), `docs/ARCHITECTURE.md` (design + feature
matrix), `docs/LIMITATIONS.md` (exclusions + unverified register). The Kotlin shell is
~10 files under `app/src/main/java/ai/opencode/android/`; everything upstream lives in
the pinned v2.4.4 checkout the build scripts consume (not vendored here — see §4).

## 1. Verify the upstream patches (10 minutes)

```bash
git clone --branch v2.4.4 --depth 1 https://github.com/anomalyco/opencode.git /tmp/oc
cd /tmp/oc && git apply --check /path/to/repo/patches/*.patch && git apply /path/to/repo/patches/*.patch
```

All three must apply cleanly. Then review each diff (`git diff` in /tmp/oc):
- `0001` ripgrep: env override `OPENCODE_RG_PATH` before executable discovery/download;
- `0002` git: env override `OPENCODE_GIT_PATH`;
- `0003` shell: `/system/bin/sh` prepended to candidates (Android has no `/bin/sh`).
Check: all three are additive; with the env vars unset the desktop code path is
byte-identical in behavior.

## 2. Run the unit tests (JDK 17+, Android SDK; Gradle 8.11.1 wrapper included)

```bash
./gradlew -Poc.build.shim=false :app:testDebugUnitTest
```

What they pin:
- `SessionCookieTest` — the Kotlin HMAC port reproduces the **exact** session tokens of
  `packages/server/src/auth.ts` (two fixed vectors; vector 1 was additionally confirmed
  against a live server run: cookie accepted, HTTP 200; garbage cookie → 401).
- `ServerEnvTest` — the launch contract: command shape (`libocbun.so --smol index.js
  serve --hostname 127.0.0.1 --port p`), `OPENCODE_PASSWORD`, `OPENCODE_*_PATH` wiring,
  PATH order (nativeLibraryDir first), LD_PRELOAD only when the shim is enabled,
  XDG/HOME confinement to app data.
- `RuntimeStagerTest` — extraction re-runs only on version change.

CI (`.github/workflows/ci.yml` → `kotlin-source-checks`) runs the same tests plus
`:app:compileReleaseKotlin` on a clean runner — check the Actions tab for the current
status; a green compile + tests is the source-level "it builds" evidence (explicitly
*not* proof of device function).

## 3. Review the Android shell code (30 minutes)

Key files and what to check in each:

| File | Check |
|---|---|
| `server/ServerEnv.kt` | pure function; env matches what upstream reads (`Global.home`=HOME, `which()` PATH search, auth env names — cross-check against `packages/core/src/global.ts`, `packages/core/src/util/which.ts`, `packages/server/src/auth.ts` in the v2.4.4 clone) |
| `server/ServerController.kt` | spawn → health-poll → restart/backoff/port-fallback; log capture; no view dependencies (testable) |
| `server/OcServerService.kt` | FGS type `specialUse` + manifest subtype property; wake lock acquired only while RUNNING; STOP action terminates the child |
| `MainActivity.kt` | WebView settings (JS+DOM storage, no file access); cookie pre-seed before loading a credential-free loopback URL; external URLs → browser; back-button; file chooser → SAF with persistable permissions; download → SAF re-fetch with Basic auth |
| `platform/OcPlatformBridge.kt` | every `@JavascriptInterface` method is thread-safe (no view access on the bridge thread); delivery via `post{}`; matches `proguard-rules.pro` keeps |
| `server/RuntimeStager.kt` | marker-last extraction (crash-safe); version gate |
| `server/SessionCookie.kt` | compare line-by-line with `packages/server/src/auth.ts` (sign/issueSession/sessionCookieName) |
| `app/src/main/cpp/oc_shim.c` | interposes only `close_range`; EBADF-tolerant loop; CLOEXEC path uses fcntl |
| `AndroidManifest.xml` | loopback-only cleartext config; FGS permissions; no CAMERA; `MANAGE_EXTERNAL_STORAGE` optional+documented |

## 4. Review the build pipeline (30 minutes)

- `scripts/build-android.ts` vs upstream `packages/cli/script/build.ts`: diff them.
  The only intended differences: no `compile` step; `target: "bun"`; externals for
  `@opentui/core-*` platform natives; Android stubs (fff, iroh, pty-binding); the
  Scalar/Swagger stubs and ws-reexport plugin are copied verbatim from upstream.
- `scripts/build-app-archive.ts`: drives the upstream archive pipeline unchanged.
- `scripts/stage-runtime.sh` + `scripts/versions.env`: sha256 pins (computed
  2026-12-03 from upstream release/registry assets — re-verify with
  `sha256sum` if you download the same assets); ELF checks (bun interp = linker64,
  rg/pty static); staging layout matches `ServerEnv`'s expectations.
- `app/build.gradle.kts`: `useLegacyPackaging = true` is load-bearing (W^X extraction);
  `minSdk 30 / targetSdk 35`; ABI splits; NDK shim optional via `-Poc.build.shim=false`.

## 5. Smoke-test the JS payload without a phone (15 minutes, needs bun 1.4.x + 3 GB disk)

The bundle targets Bun. Use a compatible desktop Bun version and run it from the bundle directory so the UI archive's relative path resolves:

```bash
# after scripts/stage-runtime.sh (or CI artifacts opencode-server-bundle + web-ui-archive):
cd /path/to/opencode/packages/cli/dist-android
HOME=/tmp/oc-home TMPDIR=/tmp OPENCODE_PASSWORD=test-pw \
  bun --smol ./index.js serve --hostname 127.0.0.1 --port 4999 &
curl -u opencode:test-pw http://127.0.0.1:4999/openapi.json | head   # 162 paths on v2.4.4
curl http://127.0.0.1:4999/ -o /dev/null -w '%{http_code}\n'          # 200 once the real UI archive is embedded
```

**Already verified in the build environment (2026-12-03):** bundle built (624 files,
25 MB); server started under desktop Bun; `/openapi.json` → 200 with 162 paths;
`/api/info` → 200 with a Python-computed session cookie; garbage cookie → 401;
`?auth_token=` and Basic auth accepted. With the *empty* archive (built via
`--skip-web-ui`) `/` returns 500 — expected; embed the real archive (CI artifact) for
a 200 + full UI.

## 6. What is NOT verifiable at source level (be skeptical, in this order)

1. **On-device boot**: reported working on one phone; compatibility with other Android versions and devices remains to be checked. The published debug APK does not include the optional shim.
2. **LSP/MCP runtime downloads** — downloaded binaries in writable data are not
   exec-legal (W^X); per-server behavior unknown (LIMITATIONS #9 — highest-risk gap).
3. **UI rendering in WebView** — a basic chat worked on one phone; other devices and UI flows remain to be tested.
4. **bun-pty staging** (LIMITATIONS #6) and **git-less degraded mode** (#1).
5. **OEM background-kill behavior** (#13).

`docs/VALIDATION.md` records exactly what was verified here vs. what remains open.

## 7. Suggested follow-up work (if the review passes)

- Extend testing beyond the initial phone chat: check the notification, a shell tool call, an rg search, and whether a session survives a restart; repeat on additional devices.
- Resolve LIMITATIONS #9 by staging 1–2 common LSP servers as jniLibs binaries if
  upstream exposes per-server path envs.
- Optional: CI job compiling the NDK shim (`externalNativeBuildDebug` with NDK present)
  to keep `oc_shim.c` compile-checked.