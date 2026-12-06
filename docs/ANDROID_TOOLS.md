# Android tools (.6)

OpenCode's Android build provides an `android_builtin` MCP server and an `android-tools` skill. An agent with tool support can use these operations:

- `android_device_info`: basic device, Android version, battery, storage, screen and active-network information (including local IPv4 when available).
- `android_notify`: submit a notification to the general notification channel. Android notification permission and the channel must be enabled.
- `android_clipboard`: get or set text. Every operation requires a foreground native confirmation. Clipboard reads may contain private information; Android can deny access even when the clipboard is not empty.
- `android_open`: ask Android to open an `http`, `https`, `mailto`, `tel`, `market` or `geo` URI. Every request requires foreground confirmation. HTTP(S) addresses must have a host and cannot contain credentials.
- `android_share`: ask Android to show its text-sharing chooser, after foreground confirmation. The user chooses whether and where to share.

Android may reject or suppress an activity launch even after `startActivity` returns; a submitted open/share request is not proof that another app appeared or that anything was sent. If OpenCode is not in the foreground, approval-based tools return an error instead of starting an activity. Notifications can also be suppressed by system settings or device-specific policies.

## Security and lifecycle

The service binds the tool server to `127.0.0.1` on a random port, with a fresh random bearer token. It rejects browser-origin requests, unexpected Host headers and unauthenticated requests. The token is passed to the OpenCode process over a parent-to-child pipe, not through its environment, command line, or user-visible configuration. Tool registration is per project location. The tool endpoint is closed when the foreground service stops.

These measures are defense in depth, not a sandbox against a compromised app process, same-UID code, or a hostile model with the app's existing shell and filesystem access. Do not assume the local token protects against all code running as the app. Native per-call confirmations are required for clipboard, opening and sharing even if OpenCode grants a persistent tool permission. The current tools do not add Android manifest permissions.

On upgrade, `.6` stages its server in a new managed runtime directory and leaves the older runtime, home, workspaces, provider configuration and user files in place. If an unexpected directory already occupies the new runtime location, startup fails rather than replacing it. Do not manually delete an old runtime unless you have checked it for user projects.

## Manual phone checks

1. Install as an update over `.5`; verify existing provider settings, sessions and workspaces are still present. Check app version in Android settings.
2. Use a model that supports tools. Confirm the Android tools and skill are available in the default project and another project.
3. Request device information and a notification; check behavior with notification permission and the general channel disabled and enabled.
4. With the app visible, test clipboard get/set; deny once and approve once. Verify the denied operation does not occur. Check behavior with an empty clipboard and with the app backgrounded.
5. Test opening an HTTPS link and sharing text. Deny and allow each; test an unsupported URI scheme. Confirm that share is not sent until the user chooses an app and completes the action.
6. Stop the server while an approval is pending, then start it again; verify the old approval cannot perform the action and tools reconnect. Test restart and background/foreground transitions.
7. Regression-check provider connectivity, Git/worktree, persistent terminal, attachment reads, session diff, file watching and automation. These need real-device verification; JVM and host integration tests cannot establish them.
