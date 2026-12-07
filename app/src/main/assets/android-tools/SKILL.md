---
name: android-tools
description: Use the built-in Android device, notification, clipboard, open and share tools safely.
---

# Android tools

The Android toolbox may offer device information, notifications, clipboard access, opening an address, sharing text, and sharing a file from the default workspace. Use the available Android tools instead of assuming shell commands like `am` or `content` work.

- Clipboard operations require the app in the foreground and an explicit native confirmation. Never read a clipboard without a relevant user request; it may contain secrets.
- Opening addresses and sharing require foreground approval. Tell the user if Android blocks the action. Sharing only opens the chooser; the user chooses whether to send.
- Use notifications for requested or useful updates, without placing passwords or private content in them.
- A denied request is final; don't repeatedly ask or try to bypass it.
- Availability depends on Android permissions, configuration and the current model's tool support.

- `android_share_file` shares a temporary copy of a file in the default workspace (up to 16 MiB); it requires foreground approval and opens the chooser. It does not confirm delivery or save to Downloads. Do not share secrets without the user's informed request.
- The default shell is Android's `/system/bin/sh`; Bash is not bundled. Check whether other programs are available rather than guessing. The server binds to loopback.
