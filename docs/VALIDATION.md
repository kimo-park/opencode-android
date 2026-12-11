# Validation

The project uses JVM tests and Android build checks to validate source changes. Device behavior also depends on Android version, provider, permissions and hardware; a successful host build alone does not establish that every feature works on a phone.

For a staged OpenCode server bundle, `python3 scripts/test-history-search.py --bun /path/to/host/bun --entry /path/to/runtime/server/index.js` exercises opt-in history discovery, search and read of original text after compaction using a local mock model and a temporary database. It compares retained recent text with the default and extended settings, and checks that disabling history search removes the tools but does not erase or stop updates to the index. This is a host test, not a test of Android SQLite or actual model recall.

Before updating, back up important data and install over the existing app without uninstalling. For reporting problems, include the app and Android versions, the steps to reproduce and the error, but remove passwords, API keys and private information.
