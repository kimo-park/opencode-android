# Android .9 — file tools and diagnostics test release

> Historical pre-promotion notes. The owner later reported .8 and .9 work and requested both be made regular releases; their phone agent reports .9 tools are available but had not individually tested archive, Downloads, sharing, diagnostics or notifications. See [RELEASE_ROADMAP.md](RELEASE_ROADMAP.md) and [ANDROID_9_PHONE_CHECKLIST.md](ANDROID_9_PHONE_CHECKLIST.md) for current status.

This is an independent OpenCode Android port, not an official upstream release. This build is a **prerelease** and has not been tested on a phone. It is not completion of the larger update.

## New and improved

- `android_archive`: create a ZIP in the default workspace's `exports/`, without overwriting an existing ZIP. Hidden files are excluded unless explicitly requested; source paths must be workspace-relative, symlinks are rejected, exports are skipped, and traversal, uncompressed size and ZIP output are bounded (20,000 traversed entries, 200 MiB input, 64 MiB output). This is not a complete project or sessions backup; included files may contain secrets.
- `android_save_downloads`: after native foreground approval, copy a workspace file up to 64 MiB to `Downloads/OpenCode` with a distinct name, using MediaStore and without modifying the original. Incomplete entries are removed if the operation fails. A notification to open the saved file is submitted only when available; device/provider behavior needs testing. The tool reports the URI, not proof that a viewer opened it.
- `android_share_file`: limit raised to 64 MiB; error messages explain the workspace restriction and limit. It still needs native approval and a share chooser. Opening a chooser is not proof of delivery.
- `android_notify`: tapping an ordinary notification opens the app; it does not deep-link to a session. Skill guidance suggests using it when appropriate for long work or needed input. There is no automatic task completion observer and Android may suppress notifications.
- `android_export_diagnostics` and a Settings action: review a bounded diagnostic report before deciding whether to open the share chooser. Filtering is best-effort and can miss sensitive information; inspect the report carefully. App version, basic device/storage details, selected non-secret server configuration, and recent log tail are included. The chooser itself does not prove delivery.
- Best-effort log filtering for settings, the WebView log bridge and app logcat output. This is not a guarantee that logs contain no private data. URL query strings, the known server password and several common token patterns are filtered; other sensitive data may remain. Existing on-device logs are not deleted or automatically rewritten.
- Limit main WebView navigation to the effective loopback server; external links go to suitable external apps. Do not claim complete JavaScript bridge isolation: Android's bridge can be exposed to frames, and additional security review/device testing remains necessary. Deep-link contents are no longer deliberately logged.
- Separately stage the updated Android skill in a new managed directory. Existing runtime and its old skill are not overwritten. The .7 runtime remains unchanged and continues to be used.
- Device information includes approximate free primary external storage. No new Android permissions were added.

## Still incomplete

The larger update is **not finished**. Attachment and save flows need phone testing; a general system picker import tool, arbitrary destination save and blob export are not added. The legacy PTY 500 needs diagnosis, and broader file-sharing/approval cases remain unverified. `android_render_page` is not implemented: the shipped runtime's bundled read tool advertises images and constructs image file content, but this has not been tested end-to-end with a vision-capable model or on Android. A renderer needs an isolated design, safe local URL policy, lifecycle handling and device tests. Agent control of Pocket Preview, task cockpit, change review/undo and comprehensive permission controls remain open. A full security, license and third-party notice audit has not been completed.

## Verification

59 JVM tests passed. APKs are non-debuggable, use the existing app ID and signing certificate, retain `useLegacyPackaging`, and their runtime and native-library entries match .8. Correction: these APKs do not include the optional seccomp shim; compatibility on Android 12/12L has not been verified. No upstream UI build or payload rebuild was performed. The updated skill is bundled separately. No Android device was connected, so the .7 → .9 update, tool discovery, skill staging, MediaStore, notification, diagnostics sharing, WebView navigation, 64 MiB limits and lifecycle behavior need real-device tests. Back up important phone data first; do not uninstall or clear data to force an update. Normal downgrades are blocked by Android.
