# Building from source

Builds require JDK 17, Android SDK platform 35 and build-tools 35. The runtime payload is not committed; stage a verified prebuilt bundle or prepare the pinned upstream sources using `scripts/stage-runtime.sh`. Stage into a disposable build copy: the script replaces generated payload directories. The web UI build is memory-intensive and should not run on a low-memory host.

```bash
export ANDROID_HOME=/path/to/android-sdk
./gradlew :app:testDebugUnitTest :app:compileReleaseKotlin
scripts/stage-runtime.sh --bundle-dir /path/to/verified-dist-android
scripts/android-build.sh release
```

Release APKs are unsigned unless the private signing environment is configured. A different signing key cannot update an existing installation. The experimental native shim is omitted by default; see [limitations](LIMITATIONS.md). Never commit keys or passwords.
