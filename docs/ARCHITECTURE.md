# Architecture

## Design principle

Run the **unmodified upstream OpenCode runtime** on-device, and add only the narrowest
Android compatibility layer around it. Everything the desktop sidecar does with a
compiled Bun executable + Electron shell, this port does with the **official
Bun-for-Android executable** + a **Kotlin foreground service** + a **WebView showing
the real web UI** the server already serves.

```
Kotlin shell (this repo, ~1.5k LOC)
  ├── MainActivity        WebView host: loopback UI, session-cookie bootstrap,
  │                       SAF file chooser, permission bridge, downloads, deep links,
  │                       back-button, external-browser handoff for OAuth
  ├── SettingsActivity    port / autostart / shim / password / logs / permissions
  ├── OcServerService     foreground service (specialUse + partial wake lock)
  ├── ServerController    spawn, health-poll, restart w/ backoff + port fallback,
  │                       log ring + file log
  ├── ServerEnv           pure builder for the server process command + environment
  ├── ServerConfig        persisted port/autostart/shim/password
  ├── SessionCookie       Kotlin port of server/src/auth.ts HMAC scheme (test vectors)
  ├── RuntimeStager       extracts assets/runtime → filesDir/runtime (version-gated)
  ├── OcPlatformBridge    @JavascriptInterface "AndroidBridge" (server control, SAF,
  │                       notifications, vibrate, log tail)
  └── BootReceiver        autostart after reboot

Upstream (unmodified except patches/)
  ├── packages/cli        entrypoint (bundled from src/index.ts; `serve` handler)
  ├── packages/server     Hono/Effect HTTP API, auth, SSE, web-ui archive serving
  ├── packages/core       agents, tools, sessions, storage (SQLite), ripgrep layer,
  │                       shell selection, git discovery, PTY layers
  ├── packages/ai         provider integrations (75+ providers, AI SDK)
  ├── packages/app        SolidJS web UI (served by the server as an archive)
  └── packages/ui         shared UI components

Vendored runtime binaries (jniLibs, exec-legal on Android)
  ├── libocbun.so         official bun-linux-<arch>-android (bionic, interp=linker64)
  ├── libocrg.so          ripgrep 15.2.0 static musl
  ├── libocpty.so         @opencode/pty 0.6.0 linux-<arch>-musl static
  ├── libocshim.so        NDK-built close_range LD_PRELOAD shim (optional)
  └── libocgit/libocbash  optional, user-supplied (no canonical android builds exist)
```

## Boot sequence on device

1. `MainActivity` starts `OcServerService` (foreground, `specialUse` + subtype property).
2. Service → `ServerController.start()`:
   - `RuntimeStager.ensureStaged()` extracts `assets/runtime/**` → `filesDir/runtime`
     (version-gated by `assets/runtime/VERSION`; marker written last, so a crash
     mid-extract forces a clean redo).
   - `ServerEnv.build()` composes the launch: `libocbun.so --smol runtime/server/index.js
     serve --hostname 127.0.0.1 --port <p>` with `HOME`/`XDG_*` under `filesDir`,
     `OPENCODE_PASSWORD`, `OPENCODE_PTY_BIN`/`OPENCODE_RG_PATH` → nativeLibraryDir,
     `PATH` = nativeLibraryDir first, `LD_PRELOAD` = shim (when enabled).
   - `ProcessBuilder.start()` → exec from nativeLibraryDir, with the working directory set to the server bundle directory so the UI archive's relative path resolves.
   - Health-poll loop: authenticated HTTP 200 with an HTML content type = up; 90 s timeout; fast-exit → port+1 retry; crashes → retry/backoff, surfaced in the notification + overlay.
3. Once healthy, `MainActivity` seeds the `opencode_session_<port>` cookie (Kotlin HMAC,
   30-day expiry, same scheme as `server/src/auth.ts`) and loads
   `http://127.0.0.1:<port>/` without putting credentials in the URL.
4. The server serves the SolidJS SPA from its embedded archive — the **real desktop-class
   UI**, talking to the API on the same origin exactly like the web/desktop builds.
5. Server logs flow: process stdout → logcat + `filesDir/logs/server.log` + 500-line ring
   (Settings screen + `AndroidBridge.getLogTail()`).

## Why nativeLibraryDir (the W^X analysis)

Android 10+ (targetSdk ≥ 29) SELinux policy removes `execute_no_trans` on
`app_data_file` (writable app data: `/data/data`, `/sdcard`) for `untrusted_app`.
Files **extracted from the APK** into `/data/app/*/lib/<abi>/` carry `apk_data_file`,
which *keeps* `execute` + `execute_no_trans` for `untrusted_app`
(agnostic-apollo/Android-Docs "app-data-file-execute-restrictions"; the Termux
NLnet proposal describes the same sanctioned pattern). Consequences baked into this
design:

- Every executable (bun, rg, pty, optional git/bash) ships as `jniLibs/<abi>/lib*.so`
  and is exec'd from `ApplicationInfo.nativeLibraryDir`.
- `packaging.jniLibs.useLegacyPackaging = true` is **required**: without on-disk
  extraction the .so stays compressed in the APK and can never be exec'd.
- The bun-for-Android binary must keep `PT_INTERP=/system/bin/linker64` (PackageManager
  refuses to extract libs with foreign interpreters); `stage-runtime.sh` verifies this
  with an ELF scan, plus static-ness for rg/pty.
- `dlopen` from app data remains legal for all `untrusted_app` domains — that's why
  `bun-pty`'s `.so` can live under `filesDir` (assets extraction) even though it can't
  be exec'd there.
- No root, no `targetSdk 28` downgrade, no Termux dependency, no syscall-level hacks
  beyond the optional seccomp shim.

## The three upstream patches (full text in `patches/`)

| Patch | File | Change | Why |
|---|---|---|---|
| 0001 | `core/src/ripgrep/binary.ts` | honor `OPENCODE_RG_PATH` before `findExecutable`/download | staged static rg must win; no runtime downloads on device |
| 0002 | `core/src/util/git-executable.ts` | honor `OPENCODE_GIT_PATH` | same, for user-supplied git |
| 0003 | `core/src/shell/select.ts` | prepend `/system/bin/sh` to candidates instead of assuming `/bin/sh` | Android has no `/bin/sh`; toybox sh at `/system/bin/sh` |

All three are additive env-var checks / candidate-list changes; none alter behavior on
desktop platforms (env unset ⇒ identical code path).

## Build-time adaptation (scripts/, not upstream source)

- `scripts/build-android.ts` — mirrors upstream `packages/cli/script/build.ts` (same
  entrypoints, same plugin stack: solid transform, app-archive virtual module, plugin
  runtime, ws re-export fix, simulation graph verify) but stops before `bun compile`:
  output is a **Bun-target ESM bundle** (`target: "bun"`) runnable by any Bun runtime,
  including Bun-for-Android. Android-specific stubs inside the build:
  - `@ff-labs/fff-bun` → stub reporting unavailable (search falls back to ripgrep);
  - `machine/iroh-binding.ts` → `undefined` (upstream already treats undefined as
    "Iroh unavailable");
  - `persistent-pty/pty-binding.ts` → `undefined` (runtime provides `OPENCODE_PTY_BIN`);
  - `effect` Scalar/Swagger doc bundles → tiny stubs (copied verbatim from upstream
    build.ts — they save ~6.5 MB and are filtered from the archive anyway);
  - `@opentui/core-*` platform natives → external (TUI never runs on-device; bundling
    would drag hundreds of MB of native binaries into a JS output).
- `scripts/build-app-archive.ts` — standalone driver for the upstream web-UI archive
  pipeline (`packages/app` vite build → `AppArchive.encode`).
- `scripts/stage-runtime.sh` + `scripts/versions.env` — pinned, checksum-verified
  payload download/extraction/staging (see BUILDING.md).

## Auth model

Unchanged upstream scheme: `OPENCODE_PASSWORD` env → Basic auth / `?auth_token=` /
signed session cookie (`opencode_session_<port>`, 30-day TTL, key =
HMAC-SHA256(password, "opencode-session-v1")). The Android app generates a 48-hex-char
password per install (`ServerConfig`) and pre-seeds the cookie from Kotlin (port pinned by
HMAC test vectors in `SessionCookieTest`). The WebView URL does not contain credentials.
Password rotation revokes all sessions (upstream property). Server binds loopback only.

## Feature status matrix

The matrix describes upstream features reused or intended by the port, not a guarantee that each feature works on Android. Only a basic launch and chat have been reported working on one phone; see [validation](VALIDATION.md) and [limitations](LIMITATIONS.md).

| Capability | Status | Notes |
|---|---|---|
| Chat/agent sessions, history, persistence | ✅ reused | upstream storage (SQLite + files) under `filesDir/home` |
| Tool execution (bash, edit, read/write, search…) | ✅ reused | shell via `/system/bin/sh` (patch 0003); search via staged rg (patch 0001) |
| Command execution & subprocess management | ✅ | Bun-for-Android spawns normally; W^X-legal exec paths |
| Real SolidJS web UI (desktop-class) | ✅ reused | served from embedded archive; verified bundle serves 162 API paths |
| LSP integration | ✅ reused | upstream downloads LSP servers on demand — **unverified on device** (network + exec of downloaded binaries hits W^X; see LIMITATIONS #12) |
| MCP (stdio + SSE) | ✅ reused | stdio MCP servers spawn as subprocesses (same W^X caveat) |
| 75+ model providers / API-key auth | ✅ reused | OAuth links open in external browser (WebView hands off) |
| PTY (persistent) | ✅ staged | static musl `opencode-pty` via `OPENCODE_PTY_BIN` |
| PTY (ephemeral, bun-pty) | ⚠️ best-effort | staged from checkout; dlopen-legal but loader-path unverified on device |
| File search (fff fast path) | ❌ stubbed | no Android build of fff; ripgrep fallback (documented seam) |
| Git integration | ⚠️ user-supplied | no canonical static android git; `OPENCODE_GIT_BIN` staging path exists; degraded mode untested |
| Native file watcher | ⚠️ fallback | `@parcel/watcher` absent → `fs.watch` (inotify limits on big repos) |
| Machine link / remote workers (Iroh) | ❌ stubbed | no Android native binding; device runs solo |
| TUI (`opencode tui`) | ❌ n/a | WebView UI is the interface; opentui natives not built for Android |
| SAF folder picking / file import-export | ✅ new | file chooser → SAF; downloads → SAF; bridge `pickDirectory` |
| Foreground service + wake lock | ✅ new | specialUse FGS, partial wake lock while running |
| Session cookie auth from Kotlin | ✅ new + tested | HMAC vectors pinned against TS reference |
| Back button / deep links / notifications | ✅ new | standard Android shell behavior |
| `close_range` seccomp workaround | ✅ built | NDK shim, default-on for API 31/32, toggleable |
| Auto-update of payload | ❌ | no updater; reinstall updates payload (RuntimeStager re-extracts on version change) |

## Data & privacy

All state under app-private storage: sessions/storage (`filesDir/home/.local/share`),
config (`filesDir/home/.config/opencode`), logs, extracted runtime. `allowBackup=false`
(the password + provider credentials must not leak into backups). No telemetry beyond
upstream's (which is config-disableable). Network: loopback server + provider API calls
made by the runtime itself; the WebView is locked to loopback (external origins are
handed to the system browser).