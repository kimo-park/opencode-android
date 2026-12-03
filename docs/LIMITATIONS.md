# Limitations, exclusions, and known risks

Every deviation from upstream behavior, with its precise technical blocker and the
best working alternative implemented. Nothing here is silently dropped; anything that
*could* work but is unverified is marked **UNVERIFIED**.

## 1. git is not bundled

**Blocker:** opencode's VCS layer shells out to `git`. There is no canonical static
`arm64-android` git build upstream; building one requires a full NDK cross-compilation
of git + its dependencies (expolock, PCRE…) — out of scope for a source port, and
`/system/bin/git` does not exist on stock Android.
**Implemented alternative:** `OPENCODE_GIT_PATH` override (patch 0002) + staging hook
(`OPENCODE_GIT_BIN`/`OPENCODE_GIT_URL` in `scripts/versions.env` → `libocgit.so`). A
user-supplied static git binary (e.g. from a Termux package) works immediately.
**Degraded behavior without git:** upstream treats a missing git executable as "no VCS"
— directory listing, editing, search, and non-git workflows are unaffected; repo
awareness (branch info, diffs, git-based checkpoints) is unavailable. **UNVERIFIED**
which upstream features degrade vs. hard-fail; the code path returns "no executable"
which upstream handles, but no on-device run has exercised it.

## 2. bash is not bundled

**Blocker:** same as git — no canonical static bash-for-android in common distribution.
**Implemented alternative:** patch 0003 makes the shell selector use `/system/bin/sh`
(toybox sh — POSIX, present on every Android device). `OPENCODE_BASH_BIN` staging hook
exists for a real bash (its `.so` would need to be exec-legal; a Termux-built bash
requires Termux's libs → not viable standalone; a static musl bash would work).
**Degraded behavior:** agent commands run under toybox `sh`: no arrays, `[[ ]]`,
`local`, or bash-only builtins. The agent is prompted by the system to write portable
commands; most real-world shell usage works. **UNVERIFIED** against the actual tool
prompts (upstream prompts assume a POSIX shell already — bash-specific syntax only
appears when the model emits it).

## 3. fff file-finder backend is stubbed

**Blocker:** `@ff-labs/fff-bun` resolves platform natives (`@ff-labs/fff-bin-android-*`
exists as an optional dep, but the loader has no Android platform detection and the
native `libfff_c.so` was never verified loadable under Bun-for-Android).
**Implemented alternative:** build-time stub reports "unavailable" through upstream's
documented seam (`fff.ts` `available:false`); `filesystem/search.ts` falls back to the
ripgrep layer. Search remains fully functional (rg is staged); only the faster fff
backend is gone.

## 4. Iroh machine-link is stubbed

**Blocker:** `machine/iroh-binding.ts` dlopens a native Iroh binding with no Android
build. Upstream already treats `undefined` as "Iroh unavailable".
**Impact:** machine pairing / remote worker features are unavailable; the phone runs
its own server solo. Core agent functionality is unaffected.

## 5. Native file watcher → fs.watch fallback

**Blocker:** `@parcel/watcher` has no Android prebuild; its loader catches binding
failures and returns undefined by design.
**Impact:** file-watching tools use Node/Bun `fs.watch` (inotify). Large monorepos can
hit inotify instance/watch limits; prior art (bun-on-termux projects) reports
unreliable watches under those limits. `OPENCODE_PARCEL_WATCHER_PATH` remains
available if a compatible binding is ever staged. **UNVERIFIED** at scale on device.

## 6. Ephemeral PTY (bun-pty) is best-effort

**Blocker:** `bun-pty` is a bundler-only package (main = `src/index.ts`) whose native
`librust_pty_arm64_musl.so` must be dlopen'd from app data. That is exec-legal
(dlopen from `app_data_file` is allowed), but the package's loader resolves its .so
relative to package internals — whether that survives extraction into
`filesDir/runtime/node_modules/bun-pty` is **UNVERIFIED**.
**Implemented alternative:** the bundle keeps `bun-pty` external; the lazy `#pty`
import fails soft, so ephemeral PTY sessions degrade without affecting startup. The
**persistent PTY** path (primary for terminal tools) uses the staged static
`opencode-pty` musl binary via `OPENCODE_PTY_BIN` and is the supported route.

## 7. No camera/video capture in the WebView

The manifest declares only `RECORD_AUDIO` (voice input in the chat UI).
`onPermissionRequest` grants AUDIO when permitted and denies CAMERA/VIDEO. No blocker
beyond scope: the upstream web UI's mic button is the only capture use observed.

## 8. `bun cc()` / TinyCC is unavailable

**Blocker:** official Bun-for-Android builds ship without the bundled C compiler
(known from the termux-bun repackaging project). Only matters if a plugin tries to
compile C at runtime via Bun's `cc()`; the staged JS bundle pre-builds everything, so
core functionality is unaffected. **UNVERIFIED** for third-party plugins.

## 9. LSP servers and stdio MCP servers download at runtime

**Blocker (partial):** upstream downloads LSP server binaries (npm/GitHub releases) at
first use into `Global.bin` (`filesDir/home/.cache/bin`) and **execs them**. Files in
writable app data are NOT exec-legal for targetSdk ≥ 29 (W^X). Whether the downloaded
LSP/MCP payloads are exec'd directly (fails) or via a Node/Bun wrapper (works — bun is
exec-legal and can run .js) depends per-server.
**Implemented alternative:** none automatic. The server itself runs fine; agent coding
features that require an LSP will likely fail on device until a per-server workaround
exists. **UNVERIFIED** — flagged as the highest-risk functional gap. (A follow-up could
stage the common LSP servers as jniLibs .so with `OPENCODE_*` overrides, analogous to
rg/pty, if such env seams exist per server.)

## 10. close_range shim scope

The NDK shim emulates `close_range(2)` via `/proc/self/fd` scan + `close()` loop:
not atomic w.r.t. other threads (upstream usage is single-threaded at call sites),
ignores `CLOSE_RANGE_UNSHARE`. Default-enabled only on API 31–32 (where the zygote
seccomp trap was observed); toggleable in Settings. If a future Android version traps
it again, flipping the toggle is a user-visible fix without a reinstall.

## 11. x86_64 emulator images with 16 KB pages

`@opencode/pty-linux-x64-musl` is not 16 KB-page aligned (`p_align 0x1000`). The
arm64 payload (the actual device target) is 16 KB-clean (0x10000). Running the x86_64
split on a 16 KB-page emulator may fail to map libocpty.so. arm64 is unaffected.

## 12. Single server instance, fixed port

One port per install (default 4096, Settings-editable, auto-fallback +1 on bind
conflict). No multi-workspace/multi-server management — matching upstream's own
single-instance-per-port model.

## 13. OEM background-kill aggressiveness

Foreground service + partial wake lock + `START_STICKY` + boot receiver cover stock
behavior. Aggressive OEM killers (MIUI, ColorOS, …) may still stop the service; the
app restarts it on next launch. **UNVERIFIED** per-OEM.

## 14. Deliberate non-goals (upstream-parity notes)

- **No APK/AAB in this repo** (delivery constraint, not technical).
- **No payload auto-update**: reinstalling a new APK updates the staged payload
  (RuntimeStager re-extracts on VERSION change). In-app update would violate the
  no-download-exec model (downloaded code isn't exec-legal).
- **Electron/Rune desktop shell**: ~0% reusable on Android; replaced by the ~1.5k LOC
  Kotlin shell + WebView, per the `Platform`-seam analysis (the web UI already runs
  against a loopback server with zero IPC needs).
- **Termux dependency**: rejected by design (the whole point is standalone, no-root).

## Unverified-assumptions register (device-level)

1. Bun-for-Android starts under `ProcessBuilder` from nativeLibraryDir (expected: yes —
   exec-legal + bionic interp; the close_range trap is the known startup hazard, hence
   the shim).
2. Server-spawned children (rg, pty, sh) inherit the exec-legal environment (expected:
   yes — all targets are in nativeLibraryDir or /system/bin).
3. The real UI archive renders correctly in a modern WebView (expected: yes — it is the
   same archive the desktop sidecar serves to its Chromium; WebView ≥ 10 on Android 11+
   matches the esnext target).
4. Asset-extraction performance: ~25 MB bundle + optional bun-pty extracted on first
   launch (one-time, version-gated).
5. `bun --smol` memory behavior on low-RAM phones (flag kept from the build script;
   tunable in ServerEnv if needed).