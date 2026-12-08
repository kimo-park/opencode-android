# Release roadmap and validation record

## Current baseline

- Latest regular release: [Android .9](https://github.com/kimo-park/opencode-android/releases/tag/v2.4.4-android.9). Android .8 and .9 were promoted to regular releases at the owner's request after the owner reported both work on their phone. .7 remains a prerelease. A release label is not proof of complete testing or a security audit.
- Owner reports .7 file sharing worked; .8 and .9 work. Their on-phone agent reports .9 installed, new tools available and external storage information visible. These are reports, not independent maintainer tests. The report says .9 archive, save-to-Downloads, sharing, diagnostics and notifications were not individually tested.
- .9 passed 59 host JVM tests; ARM64 and x86_64 APKs were verified non-debuggable, same package and certificate as prior .3–.8 releases, unchanged permissions, and identical .8 runtime/native payloads. No phone was connected to the build workspace. The .9 skill is staged separately; data preservation and all upgrade paths still need specific checks.
- This is a living checklist: implementation, host verification and device verification are distinct states. Record the exact version and device when updating status.

## P0 — trust and data safety

- [ ] Review JavaScript bridge exposure to WebView frames and navigation, external-content policy, callbacks, permissions and deep links. Current navigation restrictions do not prove frame isolation.
- [ ] Server output is still written to an app-private raw log; filtering in some display/logcat paths is best-effort and may miss secrets. Investigate bounded logging, retention and safer defaults without deleting existing data. Require human review before sharing diagnostics.
- [ ] Audit exact shipped components and third-party licenses/source-offer obligations before wider distribution. Decide a license for the port with the owner; do not assume or apply one without authorization.
- [ ] Verify existing signing key backup is encrypted, recoverable and held outside the repository. Protect API tokens and provider credentials; rotate any suspected exposed credentials.
- [ ] Design and test user-controlled backup/restore. Explicitly state what is included; default away from secrets, previews/conflicts and destructive overwrites. An archive of workspace files is not a session/provider backup.

## P1 — device reliability and file workflows

- [ ] Test .9 archive with a three-file project, inspect ZIP, hidden-file/symlink/size limits and unchanged originals.
- [ ] Test .9 save to Downloads (exact bytes, filename, duplicate/cancel/failure behavior), 64 MiB sharing and receiver permissions, notification tap and disabled-notification behavior. Review diagnostics without publishing private details. Test approval and denial paths.
- [ ] Reproduce attachment problems using images and documents from multiple providers, including cancellation, picker lifecycle and upload/model behavior.
- [ ] Investigate user-selected file import, arbitrary destination save and blob downloads; scope and approvals first.
- [ ] Investigate reported legacy `/api/pty` HTTP 500 without breaking the working persistent terminal. Obtain a user-approved redacted trace.
- [ ] Test in-place upgrade, data preservation, provider connections, terminal, rotation, back, background/resume and process restart on specific device/build combinations.

## P2 — larger product work (not shipped)

- [ ] Safe `android_render_page`: determine WebView isolation, local URL/network restrictions, user consent, cancellation and resource limits; confirm model image ingestion end to end. Shipped code advertises image reads, not universal vision compatibility.
- [ ] Opt-in agent control of Pocket Preview: define authenticated connection, user-approved project scope and revocation; live folder/share are not agent control.
- [ ] Investigate existing OpenCode change review, restore points, task progress/stop, notifications and permissions before adding mobile UI. Preserve upstream features, permission boundaries and user changes.
- [ ] Improve diagnostic visibility and optional privacy-reviewed reports. A fully automatic task-finished observer is not present.
- [ ] Investigate stale project records safely, Git HTTPS limitations, project instructions and other ideas without automatically deleting data or duplicating upstream behavior.

## Working practice

Follow [MAINTAINER_RELEASE_PROCESS.md](MAINTAINER_RELEASE_PROCESS.md) for every owner-requested update. Status and a test report belong in release notes; do not claim untested features work. The Android shell and tools should remain a narrow compatibility layer where feasible, and no heavy Vite build should run on a low-memory workspace.
