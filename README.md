# OpenCode for Android

**Your AI coding workspace, right on your phone.**

OpenCode for Android brings the [OpenCode](https://github.com/anomalyco/opencode) coding agent to Android. Chat with an AI, work on files, use a terminal and manage local Git projects—all without a computer, root or Termux.

[Download for Android](https://github.com/kimo-park/opencode-android/releases/tag/v2.4.4-android.6) · [Report an issue](https://github.com/kimo-park/opencode-android/issues) · [Build from source](docs/BUILDING.md)

> **Early access:** This is an experimental, debug-signed build for testing. It works on the phone used for development, but more devices and workflows still need testing.

## Screenshots

<p align="center">
  <img src="assets/screenshots/home.jpg" alt="OpenCode Android home screen" width="30%" />
  <img src="assets/screenshots/chat.jpg" alt="Chatting with the OpenCode agent" width="30%" />
  <img src="assets/screenshots/changes.jpg" alt="Git changes in OpenCode Android" width="30%" />
</p>

## Get started

1. Download the [ARM64 APK](https://github.com/kimo-park/opencode-android/releases/download/v2.4.4-android.5/OpenCode-android.5-arm64.apk) for most modern Android phones. For x86-64 devices and emulators, get the [x86-64 APK](https://github.com/kimo-park/opencode-android/releases/download/v2.4.4-android.5/app-x86_64-debug.apk).
2. Open the APK and allow installation from your browser or file manager if Android asks.
3. Open the app, choose a model or connect a provider, and start a session.

You'll need **Android 11 or later**, an internet connection for online AI providers, and space for the roughly 107 MB ARM64 download and extracted runtime.

> **Upgrading from `.1` or `.2`?** Those builds use different signing keys and can't be updated directly to `.5`. Uninstalling deletes app data, so back up anything important first. Builds `.3` and `.4` use the same signing key as `.5`.

## What you can do

- Chat with an AI agent about your project.
- Read and edit files, run commands, and view changes.
- Use the terminal and bundled Git for local repositories and worktrees.
- Start and stop the on-device server from the app.

The server runs on your phone, but **online models use your selected provider**. Provider limits, charges and privacy terms still apply. Features may vary by model and device.

## Good to know

- Git is experimental and currently supports local workflows only; HTTPS remotes aren't bundled. Bash isn't bundled.
- Chat, file editing, the Changes list, terminal and worktree creation have been exercised on a test phone. Other devices and more complex workflows need more testing.
- The app runs a foreground service, which can use battery and memory. Stop the server in **Server settings** when you're done.
- This is an independent community project—not an official OpenCode app.

See [known limitations](docs/LIMITATIONS.md), [validation](docs/VALIDATION.md), [Git details](docs/BUNDLED_GIT.md), and the [.6 Android tools guide](docs/ANDROID_TOOLS.md) for more information. When reporting an issue, please remove passwords, API keys and personal information from logs.

## License

OpenCode and bundled components have their own licenses. This Android port doesn't yet have a separate license file; please ask the repository owner before assuming terms for reuse or contributions.
