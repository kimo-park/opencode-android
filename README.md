# OpenCode for Android

An independent Android port of [OpenCode](https://github.com/anomalyco/opencode). Code with an AI agent, manage files, and use a terminal and Git—directly on your phone.

[Download](https://github.com/kimo-park/opencode-android/releases/latest) · [Preview releases](https://github.com/kimo-park/opencode-android/releases) · [Build from source](docs/BUILDING.md) · [Report an issue](https://github.com/kimo-park/opencode-android/issues)

<p align="center">
  <img src="assets/screenshots/home.jpg" alt="OpenCode Android home screen" width="30%" />
  <img src="assets/screenshots/chat.jpg" alt="Chatting with the OpenCode agent" width="30%" />
  <img src="assets/screenshots/changes.jpg" alt="Git changes in OpenCode Android" width="30%" />
</p>

## Get started

1. Download the ARM64 APK from the [latest release](https://github.com/kimo-park/opencode-android/releases/latest). Most phones use ARM64; x86-64 builds are also available.
2. Install the APK, then connect a model provider and start a session.

Requires **Android 11 or later**. The server runs locally; online models require an internet connection and may incur provider charges.

> **Upgrading from .1 or .2?** These builds have different signing keys and cannot update directly to .3 or later. Back up your data before uninstalling.

## Features

- AI-assisted coding, file editing, and change tracking
- On-device server and terminal
- Bundled Git for local repositories and worktrees
- [Android tools](docs/ANDROID_TOOLS.md) in the .6 preview

Git HTTPS remotes are not bundled. Builds are debug-signed and intended for sideloading. See [limitations](docs/LIMITATIONS.md) and [Git details](docs/BUNDLED_GIT.md).

## About

This is an independent community project, not an official OpenCode app. OpenCode and bundled components have their own licenses; this port does not yet have a separate license file.
