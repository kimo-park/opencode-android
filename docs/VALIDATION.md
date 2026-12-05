# Validation

## Current status

- `v2.4.4-android.2` was installed on one Android phone: the interface loaded and a basic chat received a reply. This is a limited user-reported test, not comprehensive device validation.
- Both debug APKs were built locally; 25 JVM unit tests passed and release Kotlin compiled. The APKs were published as a GitHub pre-release.
- The blank-page issue in `v2.4.4-android.1` was reproduced on a computer as HTTP 500 caused by the UI archive's relative path. With the corrected working directory, Bun 1.4.4 served the page and JavaScript assets successfully; a session cookie authenticated an API request, and a request without it was rejected.
- Android file operations, shell commands, skills, LSP/MCP, PTY behavior, long-running tasks, and broader device compatibility remain unverified or incompletely tested.

## Historical source-level validation (2026-12-03)

The following results describe the original Debian 13 x86_64 build environment with Bun 1.4.5. At that time there was no Android SDK or test device in that environment and no APK had been built. This historical snapshot predates the APK releases and phone test above.

### Verified at that time

| # | Check | Result |
|---|---|---|
| 1 | Upstream patches apply to v2.4.4 | `git apply` clean on all three (`git apply --check` passed pre-apply) |
| 2 | Server bundle builds (Bun target) | `bun run script/build-android.ts --skip-web-ui` → **624 files, 25 MB** in `dist-android`, entry `index.js` present; `target: "bun"` fixed the browser-target `child_process` failure; `@opentui/core-*` externals fixed the platform-native resolution errors; effect Scalar/Swagger stub matched verbatim to upstream `build.ts` |
| 3 | Bundle **runs** under Bun | `bun --smol dist-android/index.js serve --hostname 127.0.0.1 --port …` → `server listening on http://127.0.0.1:<p>` |
| 4 | API surface | `GET /openapi.json?auth_token=…` → **200**, **162 paths** under `/api/*` |
| 5 | Auth: session cookie | Python-computed cookie (exact `auth.ts` algorithm) → `GET /api/info` → **200** `{"version":"2.4.4",…,"capabilities":{"persistentPty":true}}`; garbage cookie → **401** |
| 6 | Auth: query + Basic | `?auth_token=base64("opencode:<pw>")` → 200; `Authorization: Basic` accepted |
| 7 | HMAC vectors | `sign("oc-test-password","1767225600")` = `dLUPgi3Q-wgUUTc1YhAO049j7BkqKoQ2h3vXg7zWc10` — identical from the TS reference, Python, and the pinned Kotlin test vectors (`SessionCookieTest`) |
| 8 | Payload checksums | sha256 computed 2026-12-03 from upstream assets for bun-android (arm64/x64 zips), ripgrep 15.2.0 musl (arm64/x64), opencode-pty 0.6.0 musl (arm64/x64) — pinned in `scripts/versions.env` |
| 9 | ELF facts | bun-android zips contain bionic binaries (staging script asserts `PT_INTERP=/system/bin/linker64`); ripgrep + opencode-pty musl builds are **static, no interpreter**; arm64 variants are 16 KB-page clean (`p_align 0x10000`), x64 pty is `0x1000` (documented, LIMITATIONS #11) |
| 10 | Empty-archive behavior | With `AppArchive.encode([])` (the `--skip-web-ui` build), `/` → 500 while API routes work — confirms the UI archive is the only missing piece for the full-UI path |
| 11 | **Full payload staging** | `scripts/stage-runtime.sh` executed end-to-end: bun-android zips (both ABIs) sha256-verified; ELF checks passed (`libocbun.so` interp = `/system/bin/linker64`; rg/pty static); rg + opencode-pty extracted-binary sha256 verified against `versions.env`; staged to `jniLibs/{arm64-v8a,x86_64}` (115 MB / 122 MB) + `assets/runtime` (55 MB incl. bun-pty + VERSION `2.4.4+bun1.4.4`) |
| 12 | **CI-built payload serves the real UI** | CI `payload-build` artifacts (run 47190329728) staged via the same script; serving the CI bundle under desktop Bun: `GET /` → **200 text/html 9730 bytes** (the real SolidJS `index.html`), `GET /_assets/index-*.js` → **200**, `GET /api/info` → **200** `{"version":"2.4.4",…}` with a Python-computed session cookie |
| 13 | **CI green: compile + unit tests** | Run 47193812619 (commit `02a5bdf`): all three jobs ✅ — `patches-apply`, `kotlin-source-checks` (`:app:testDebugUnitTest` + `:app:compileReleaseKotlin`, BUILD SUCCESSFUL), `payload-build`. The Kotlin sources compile cleanly against `android.jar` + Kotlin 2.x; two platform quirks were fixed along the way and are commented in-code: `android.jar`'s `java.lang.Process` has no `pid()` (reflection used, display-only), and `ConsoleMessage`'s `sourceId()`/`lineNumber()` are plain methods, not JavaBean getters |

### Historical build-environment constraints

- **Web UI archive not built locally**: the `packages/app` vite/rolldown build exceeds
  this container's memory (node killed at ~1.3 GB RSS twice; third attempt with
  `--max-old-space-size=896` + minify-off thrashed the 2 GB box for ~50 min and was
  terminated). **Workaround that succeeded:** the repo's CI `payload-build` job
  (ubuntu-latest, 16 GB) built the archive + bundle-with-archive; both artifacts were
  downloaded and staged locally via `scripts/stage-runtime.sh --bundle-dir <ci-bundle>`
  — validated end-to-end (item 12 above). Reviewers can reproduce with any 3 GB+
  machine or the same CI job.
- **No Android SDK/Gradle/NDK/device** in the environment → no Gradle build, no
  instrumentation, no emulator run. Kotlin compile + unit tests are validated via CI
  (green as of run 47193812619 — item 13). For local packaging, `scripts/
  android-local-toolchain.sh` + `scripts/android-build.sh` provision an SDK outside
  the repo and assemble an APK (docs/BUILDING.md step 3). CI does not package APKs;
  debug-signed APKs have since been built locally and published.
- **No swap possible** (container lacks CAP_SYS_ADMIN) — hence the memory ceiling above.

### Device-level checks outstanding at the time

Items 1 and 2 below were subsequently observed to work in one basic phone test; the other checks still require further validation.

1. Bun-for-Android exec + boot on a real device (W^X analysis says the nativeLibraryDir
   path is legal; the close_range shim covers the known startup trap).
2. WebView rendering of the real UI archive (same archive desktop serves — expected fine).
3. LSP/MCP server downloads + exec (W^X hazard, LIMITATIONS #9 — highest risk).
4. bun-pty staging resolution, git-less degraded mode, fs.watch limits, OEM kills.

## Reproducing the verified items

See `docs/REVIEW_GUIDE.md` §5 (payload smoke test) and §2 (unit tests). The CI runs on
every push: `patches-apply`, `kotlin-source-checks` (compile + tests), `payload-build`
(bundle + archive artifacts). Current CI status: see the repo's Actions tab.