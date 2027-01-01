package ai.opencode.android.server

/**
 * Pure builder for the OpenCode server process launch (command line + environment).
 *
 * Deliberately free of Android framework types so it can be unit-tested on the JVM.
 *
 * Payload layout contract (produced by scripts/stage-runtime.sh):
 *  - [Input.bunPath]     the staged Bun-for-Android binary, extracted by PackageManager
 *                        into nativeLibraryDir as `libocbun.so` (exec permitted there;
 *                        exec from writable app data is blocked by W^X for targetSdk>=29)
 *  - [Input.entryPath]   the bundled server entry (assets/runtime/server/index.js,
 *                        extracted to filesDir by RuntimeStager)
 *  - [Input.ptyBinPath]  staged static opencode-pty (libocpty.so) — binary.bun.ts prefers
 *                        OPENCODE_PTY_BIN over anything else
 *  - [Input.rgPath]      staged static ripgrep (libocrg.so) — read by patches/0001
 *  - [Input.gitPath]     optional staged git (libocgit.so) — read by patches/0002
 */
object ServerEnv {

    /** Unused until provisioning, explicit opt-in, and a guest probe are integrated. */
    data class LinuxShell(
        val launcher: String,
        val proot: String,
        val loader: String,
        val rootfs: String,
        val temporary: String,
        val workspace: String,
        val dnsFile: String? = null,
        val sharedStorage: String? = null,
    )

    data class Input(
        val bunPath: String,
        val entryPath: String,
        val runtimeDir: String,
        val homeDir: String,
        val tmpDir: String,
        val nativeLibDir: String,
        val password: String,
        val hostname: String = "127.0.0.1",
        val port: Int = 4096,
        val ptyBinPath: String? = null,
        // Optional Android-native bun-pty FFI library for ephemeral PTYs. This is
        // separate from the persistent terminal helper in ptyBinPath.
        val bunPtyLibPath: String? = null,
        val rgPath: String? = null,
        val gitPath: String? = null,
        val shellPath: String = "/system/bin/sh",
        val shimPath: String? = null,
        val extraPathDirs: List<String> = emptyList(),
        val androidToolsUrl: String? = null,
        val androidSkillDir: String? = null,
        // Opt-in: bounded increase to OpenCode's compaction tail; not a model window change.
        val extendedContext: Boolean = false,
        // Experimental upstream history search, enabled only after explicit opt-in.
        val searchableHistory: Boolean = false,
        val linuxShell: LinuxShell? = null,
        // Opt-in user project goal/brief file, injected into new sessions via the
        // config "instructions" list (same merge mechanism as "skills").
        val goalInstructionsPath: String? = null,
    )

    data class Launch(
        val command: List<String>,
        val environment: Map<String, String>,
        val workingDir: String,
    )

    internal fun escapeJson(value: String): String = buildString {
        for (ch in value) when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\b' -> append("\\b")
            '\u000c' -> append("\\f")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch.code < 32) append("\\u%04x".format(ch.code)) else append(ch)
        }
    }

    fun build(input: Input): Launch {
        val pathDirs = buildList {
            // nativeLibraryDir first: staged executables (bun, rg, pty, optional git/bash)
            // are exec'd from there.
            add(input.nativeLibDir)
            addAll(input.extraPathDirs)
            add("${input.homeDir}/bin")
            // Android system binaries (toybox: sh, and a handful of utils).
            add("/system/bin")
            add("/system/xbin")
        }

        val environment = sortedMapOf<String, String>().apply {
            // All state stays inside app-private storage.
            put("HOME", input.homeDir)
            put("XDG_DATA_HOME", "${input.homeDir}/.local/share")
            put("XDG_CONFIG_HOME", "${input.homeDir}/.config")
            put("XDG_CACHE_HOME", "${input.homeDir}/.cache")
            put("XDG_STATE_HOME", "${input.homeDir}/.local/state")
            put("TMPDIR", input.tmpDir)
            put("OPENCODE_CONFIG_DIR", "${input.homeDir}/.config/opencode")
            // Loopback-only server auth (same scheme as the desktop sidecar).
            put("OPENCODE_PASSWORD", input.password)
            put("SHELL", input.linuxShell?.launcher ?: input.shellPath)
            input.linuxShell?.let { linux ->
                put("OC_LINUX_PROOT", linux.proot)
                put("OC_LINUX_LOADER", linux.loader)
                put("OC_LINUX_ROOTFS", linux.rootfs)
                put("OC_LINUX_TMP", linux.temporary)
                put("OC_LINUX_WORKSPACE", linux.workspace)
                linux.dnsFile?.let { put("OC_LINUX_DNS", it) }
                linux.sharedStorage?.let { put("OC_LINUX_SHARED", it) }
            }
            put("TERM", "xterm-256color")
            put("PATH", pathDirs.joinToString(":"))
            input.ptyBinPath?.let { put("OPENCODE_PTY_BIN", it) }
            input.bunPtyLibPath?.let { put("BUN_PTY_LIB", it) }
            input.rgPath?.let { put("OPENCODE_RG_PATH", it) }
            input.gitPath?.let { put("OPENCODE_GIT_PATH", it) }
            input.shimPath?.let { put("LD_PRELOAD", it) }
            if (input.androidToolsUrl != null) {
                put("OPENCODE_ANDROID_TOOLS_URL", input.androidToolsUrl)
            }
            // Compose the inline overlay once. It has higher precedence than user/project
            // config, so the optional keep override is explicitly user-controlled. Auto,
            // background and buffer settings are deliberately left untouched.
            val overlay = mutableListOf<String>()
            if (input.androidToolsUrl != null) input.androidSkillDir?.let {
                overlay.add("\"skills\":[\"${escapeJson(it)}\"]")
            }
            input.goalInstructionsPath?.let {
                overlay.add("\"instructions\":[\"${escapeJson(it)}\"]")
            }
            if (input.extendedContext) {
                overlay.add("\"compaction\":{\"keep\":{\"tokens\":30000}}")
            }
            if (overlay.isNotEmpty()) put("OPENCODE_CONFIG_CONTENT", overlay.joinToString(",", "{", "}"))
            // An experimental block in the inline overlay would mask *all* flags
            // from a user's lower-priority block. The per-flag environment override
            // changes only sqlite_fts and leaves their other flags intact.
            if (input.searchableHistory) put("OPENCODE_FLAGS", "sqlite_fts")
        }

        val command = listOf(
            input.bunPath,
            "--smol",
            input.entryPath,
            "serve",
            "--hostname", input.hostname,
            "--port", input.port.toString(),
        )
        return Launch(command, environment, input.runtimeDir)
    }
}