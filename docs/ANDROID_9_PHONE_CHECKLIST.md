# Android .9 — focused phone checklist

The owner reports .8 and .9 work, and their on-phone agent reports .9 and its new tools are available. The cases below were not individually confirmed in that report. Use a disposable project and dummy files; **do not use passwords, keys or personal files**. Keep originals and back up important phone data before upgrades. Do not uninstall or clear app data to force installation.

Record the device, Android version, app version and pass/fail/cancel for each test. An approval dialog or chooser opening is not proof a file was delivered.

1. **Archive:** Ask the agent to create a ZIP from a disposable default-workspace folder with three known files. Verify the ZIP entries and exact content; ensure the original files remain. Check a hidden test file is excluded by default and included only when explicitly requested. Try an invalid path and confirm nothing outside the workspace is read or modified.
2. **Downloads:** Ask it to save the ZIP; check the approval text, deny once and verify no saved file, then allow. Find `Downloads/OpenCode` in the system Files app and check the ZIP opens and matches the original. The exact notification behavior depends on permission, channel and installed viewers.
3. **Share:** Send a small non-sensitive file through the chooser to a known destination. Confirm the receiving app actually gets correct bytes. Test cancel/deny. Test larger files and the 64 MiB boundary only with enough free space and disposable data.
4. **Notifications:** Allow notifications if desired; request a non-sensitive test notification and tap it. Confirm the app opens. Disable the channel and verify the tool reports its limitation.
5. **Diagnostics:** Open Settings → Review and share diagnostics, review all text, then cancel. Try the agent tool with denial. Only share a report if you have inspected it; filtering may miss private information. Do not post it publicly.
6. **Existing features:** Verify projects, sessions, provider connections, terminal, attachment picker, rotation, background switching and restart. Only report an upgrade as verified when data and features were checked; a successful launch alone is not a full upgrade test.
7. **If something fails:** Write down the tool name, exact action and visible error, Android version and file type. Remove secrets before sharing any screenshot or log. Never paste API keys, passwords, session content, bearer tokens or private data.
