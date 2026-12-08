# Maintainer release process

This project is an independent Android port; it is not an official OpenCode app. This checklist makes releases repeatable. It is a workflow, not a claim that all steps have already been automated.

## 1. Plan and protect

- Track proposals, fixes and device verification separately in [RELEASE_ROADMAP.md](RELEASE_ROADMAP.md). Confirm scope before coding. An owner-requested update means a new version and GitHub release unless explicitly stated otherwise.
- Work on `main` with small, reviewable commits; inspect the working tree first. Do not discard local changes, overwrite the owner's files, re-clone or re-patch an existing upstream checkout.
- Back up source and relevant notes, verify the backup, and keep it separate from signing material. A source backup is **not** a backup of phone projects, sessions, settings or provider credentials. The user must control phone backups and installation.
- Never expose signing keys, passwords, tokens, private logs or diagnostic reports in source, CI, release artifacts, screenshots or chat. Keep a securely stored encrypted off-device copy of the existing signing key; verify the recovery procedure without publishing it. The existing unencrypted backup requires careful private handling and an encrypted backup should be created by the owner.

## 2. Implement and test

- Preserve `ai.opencode.android`, the existing signing certificate, `useLegacyPackaging=true`, user projects, sessions, providers and existing runtime directories. Any package/key migration needs explicit approval and a safe migration plan.
- Do not auto-delete, overwrite or migrate user data. Use scoped access and foreground approval for consequential Android actions; report cancellation, failures and uncertainty honestly.
- Run JVM unit tests and release compilation. Test security boundary changes, error paths, limits and pre-existing state, not only happy paths. Run the relevant phone checklist on supported devices where available; record device, Android version, build, actual steps and results.
- Never run the Vite/`packages/app` web build on a low-RAM host. Reuse the pinned/verified existing upstream checkout and payload; any payload rebuild requires appropriate resources and separate verification. Existing CI's heavy bundle build is manual-only. Do not add a downloaded binary without validating origin, integrity, compatibility and license obligations.

## 3. Build and independently verify

- Increase both `versionCode` and `versionName`; build non-debuggable APKs for ARM64 and x86_64 with the same key as the installed builds. Use the release pipeline's existing secret-handling mechanism; never put a key into CI or Git without a separately reviewed secure plan.
- Verify signature, package, version, minimum SDK, ABI, debug flag, manifest permissions, `extractNativeLibs`, native runtime and skill contents. Record SHA-256 for each APK. When reusing payloads, compare the actual APK entries, not just version labels.
- Install **over** a previous version on test devices after a user-controlled backup; verify projects, sessions, providers, terminal, background/resume, picker, sharing and sensitive approvals. Do not uninstall or clear data to force an upgrade. Android generally blocks downgrading a version code.
- If no device or test evidence is available, say so and list what is unverified. A successful host build is not proof of Android behavior.

## 4. Publish and follow up

- Publish release notes describing exactly what changed, what is verified, limits/security risks, ABI downloads, install advice and checksums. Use a prerelease for unverified work; promote to regular only when the owner decides, without overstating testing. Regular release status is not a security certification.
- Validate assets and hashes after upload. Verify the intended GitHub tag and **latest** regular release, and do not mutate prior artifacts or silently replace keys.
- Update the roadmap and validation record with user/device reports attributed to their source. Keep known issues open until independently reproduced and addressed. Review incidents privately and avoid publishing sensitive information.
