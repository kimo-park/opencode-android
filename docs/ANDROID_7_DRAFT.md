# Android .7 development build

This is a development build, not independently verified on a phone. It retains the .6 signing key and package ID, and stages its runtime beside the .6 runtime; it does not remove the prior runtime, home, workspaces, sessions or provider settings. A separate device backup is still recommended before installing any update. Free storage is needed for the second runtime and APK installation. Do not uninstall the app to update: uninstalling can remove app-private data.

## Changes to test

- WebView file picker normalizes missing, comma-separated and unsupported MIME filters and resolves its callback when the activity closes. Selecting a file still depends on Android's document provider and the OpenCode UI/model; actual attachment success is not established by a host test.
- `android_share_file` requests foreground approval then asks Android to share a private cache copy of one file inside the default workspace. Maximum 16 MiB. It is limited to that workspace, not all project locations. The recipient and final delivery are up to the user. Successful share copies may remain in app cache until Android clears it; original files are not removed.
- Downloads from the authenticated loopback server no longer forward credentials to other origins or follow redirects; success and failure are reported. `blob:` downloads are **not supported** yet. The save picker uses a generic binary MIME type. A failed save might leave an incomplete document at the chosen destination.
- Settings show available storage and whether bundled executable files are present, not whether they run successfully. Existing server logs can contain sensitive information and should not be shared without review.

## Device verification needed

Install over .6 using the same signing key, never by uninstalling. First make a separate backup of projects and settings. Test picking images and documents from multiple providers, cancellation and rotation; attach to a model that supports the relevant file type. Test download success and failures, and sharing a workspace file after allow and deny. Confirm existing sessions, projects, provider configuration, terminal and .6 tools still work. These tests cannot be replaced by JVM tests.

Plan mode, change review/undo, task dashboard, automatic notifications, file import tool, direct save-file tool, all-project sharing and permissions dashboard remain future work or investigation, not completed features.
