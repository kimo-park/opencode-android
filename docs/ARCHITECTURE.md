# Architecture

The Android app runs an on-device OpenCode server with a bundled Bun runtime and displays the web interface in a WebView. A foreground service manages the server; Android-specific tools provide approved device and file actions. The server uses loopback authentication, and provider requests may still use the internet.

The Android shell lives in `app/`, runtime and compatibility scripts in `scripts/`, and upstream adaptations in `patches/`. Runtime executables use native-library packaging; keep `useLegacyPackaging=true`. See [building](BUILDING.md), [Android tools](ANDROID_TOOLS.md) and [limitations](LIMITATIONS.md).
