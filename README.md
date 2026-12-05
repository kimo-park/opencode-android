# OpenCode for Android

**Run the [OpenCode](https://github.com/anomalyco/opencode) AI coding agent on your Android phone.** This independent Android port runs the OpenCode server on the device and displays its web interface in an Android app—no separate computer, remote server, root, or Termux installation required.

[Download the Android APK](https://github.com/kimo-park/opencode-android/releases/tag/v2.4.4-android.2) · [Report a problem](https://github.com/kimo-park/opencode-android/issues) · [Build from source](docs/BUILDING.md) · [Known limitations](docs/LIMITATIONS.md)

> [!IMPORTANT]
> **Early pre-release:** the app has been opened on one Android phone and a basic chat exchange worked. Many features, devices, and longer workflows still need testing. The available APKs are debug-signed and intended for sideloading and testing—not Google Play.

This is a community project, not an official OpenCode app and not affiliated with or endorsed by the OpenCode team.

## What it does

- **Runs the server on your phone.** The app bundles Bun for Android and a build of the OpenCode server; it connects to the local server at `127.0.0.1`.
- **Shows the OpenCode web interface.** A WebView displays the upstream interface, including chat, sessions and model selection.
- **Keeps server controls accessible.** Use **Server settings** in the app to view status and logs, change the port, or stop and restart the server.
- **Works without a separate server.** It is a standalone port, rather than a mobile client that requires a server on another computer.

The server runs locally, but **AI models do not necessarily run locally**. Depending on the selected provider, prompts and other relevant data may be sent over the internet, and the provider's terms, limits and charges apply. Files and command execution are subject to Android's storage and security restrictions.

## Install

1. Open [the v2.4.4-android.2 pre-release](https://github.com/kimo-park/opencode-android/releases/tag/v2.4.4-android.2).
2. Under **Assets**, download `app-arm64-v8a-debug.apk` for most modern Android phones. The `x86_64` APK is for compatible emulators and Intel-based devices.
3. Open the downloaded APK and, if Android asks, allow your browser or file manager to install apps from that source. Complete the installation and open **OpenCode**.
4. Allow time for the first launch to unpack the runtime. Select a model/provider as required and try a chat.

**Requirements:** Android 11 or later (API 30+), a compatible 64-bit device, and available storage for the APK and extracted runtime. An internet connection is needed for online model providers and downloads.

> [!WARNING]
> The earlier `v2.4.4-android.1` APK and `v2.4.4-android.2` use different debug signing keys. Android will not install the new APK as an update over the old one. **Uninstalling the old app deletes its app-private data, including sessions and settings.** Back up anything important first. Future debug builds may also require reinstalling if their signing key changes.

Optional, if you use Android Debug Bridge on a computer:

```bash
adb install app-arm64-v8a-debug.apk
```

See the release notes for APK details and signing information. Release APKs are published on GitHub; the repository's CI checks source and builds payload artifacts, but does not package APKs.

## What has been tested?

| Check | Status |
| --- | --- |
| Basic launch, interface rendering and one chat reply | Reported working on one Android phone with `v2.4.4-android.2` |
| Local build and JVM unit tests | Debug APKs built; 25 tests passed for `v2.4.4-android.2` |
| Server and web assets | Tested with the bundled server on a computer; page and JavaScript assets returned successfully |
| File editing, command execution, skills, LSP/MCP, and long-running tasks on Android | Not comprehensively verified |
| Different Android versions, manufacturers and x86_64 devices | Not comprehensively verified |

A working chat is encouraging, but it is not proof that every coding workflow works. See [validation history](docs/VALIDATION.md) and [known limitations](docs/LIMITATIONS.md).

## Limitations and troubleshooting

- **Git and Bash are not bundled** in the pre-release APKs. Git-dependent workflows may be unavailable; shell commands use Android's `sh` and may not support Bash-specific syntax.
- **Language servers, MCP servers, terminal/PTY features, and plugins** may need executables or libraries that cannot run under Android's app restrictions. Compatibility varies and needs device testing.
- **Background work can use battery and memory.** The server uses a foreground service and a wake lock while running. Android or the device manufacturer can still stop it. Use **Server settings → Stop server** when you no longer need it; active tasks may be interrupted.
- **Blank page or startup error?** Open **Server settings**, check the status, and use **Refresh logs**. When filing an issue, include your device model, Android version, app version, steps to reproduce, and relevant logs. **Remove passwords, API keys, and other private information first.**
- The APK does not include the optional `close_range` compatibility shim. Its settings toggle cannot enable a shim that wasn't packaged.

For the full list, see [docs/LIMITATIONS.md](docs/LIMITATIONS.md).

## How it works

```text
Android app (Kotlin)
  ├─ WebView → 127.0.0.1 → OpenCode web UI
  └─ Foreground service → Bun for Android → OpenCode server
                                   └─ bundled runtime and selected tools
```

The server binds to loopback and uses a per-install password and session cookie. The app stages the bundled JavaScript and UI archive into private storage; executables are packaged as native libraries so Android can extract them into the app's native library directory. The optional `close_range` shim is disabled in the published debug APKs.

This port targets upstream OpenCode **v2.4.4** and Bun **1.4.4**. It uses three upstream compatibility patches and a small Android shell. See [architecture](docs/ARCHITECTURE.md), [build instructions](docs/BUILDING.md), and the [review guide](docs/REVIEW_GUIDE.md) for the technical details.

## Build and contribute

The source build needs JDK 17+, the Android SDK, Bun and a staged runtime payload; building the web UI archive is memory-intensive. Start with [docs/BUILDING.md](docs/BUILDING.md). The Gradle wrapper is included. With the Android SDK configured, the JVM tests can be run with:

```bash
./gradlew --no-daemon -Poc.build.shim=false :app:testDebugUnitTest
```

Issues and contributions are welcome. Please include reproduction steps and avoid posting credentials or personal data. Do not commit staged runtime binaries or signing keys.

## License and upstream

[OpenCode](https://github.com/anomalyco/opencode) is an upstream project with its own license, and bundled third-party components retain their respective licenses. **This repository currently has no separate license file for the Android port**; check with the repository owner about permissions for the port's code before redistributing or contributing under assumed terms.
