# Known limitations

This is an experimental Android port. Bundled Git is intended for local workflows and does not support HTTPS remotes; Bash is not bundled. Android can restrict execution of downloaded native tools, and some LSP, MCP and terminal workflows may not work. Background work and notifications also depend on Android and device settings.

Archives and diagnostic reports may contain sensitive information. The app's log filtering is best-effort, not a guarantee that secrets are removed. Android 12/12L compatibility is unverified, and the .9 release does not include the optional native shim. The x86_64 terminal helper may not run on devices using 16 KB memory pages. Builds .1 and .2 use different signing keys from .3 and later; uninstalling can erase app data, so back up important data before changing versions.
