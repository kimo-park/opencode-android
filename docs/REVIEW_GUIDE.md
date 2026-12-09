# Reviewing the project

Start with the [architecture](ARCHITECTURE.md), [Android tools](ANDROID_TOOLS.md) and [known limitations](LIMITATIONS.md). The Android app is under `app/`; build scripts and upstream compatibility patches are under `scripts/` and `patches/`.

With JDK 17 and Android SDK 35 installed, run `./gradlew :app:testDebugUnitTest :app:compileReleaseKotlin`. Host tests and successful builds do not replace testing on Android devices. See [building](BUILDING.md) for payload and signing requirements.
