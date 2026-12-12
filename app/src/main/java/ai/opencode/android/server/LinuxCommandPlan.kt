package ai.opencode.android.server

/**
 * Command construction for a potential local Linux userland. This is not wired to
 * the server: installation, consent, runtime validation and cancellation are still
 * required before enabling it. PRoot is a compatibility layer, not a sandbox.
 */
internal object LinuxCommandPlan {
    data class Input(
        val proot: String,
        val loader: String,
        val rootfs: String,
        val temporary: String,
        val workspace: String,
        val workingDirectory: String,
        val command: String,
    )
    data class Plan(val argv: List<String>, val environment: Map<String, String>)

    fun build(input: Input): Plan {
        fun path(value: String): String {
            require(value.startsWith('/') && value.length > 1) { "Expected an absolute non-root path" }
            require(value.none { it == ':' || it == '\u0000' || it == '\n' || it == '\r' }) { "Unsupported path" }
            require(!value.contains("//") && value.split('/').none { it == "." || it == ".." }) { "Non-normalized path" }
            return value.trimEnd('/')
        }
        val proot = path(input.proot)
        val loader = path(input.loader)
        val rootfs = path(input.rootfs)
        val temporary = path(input.temporary)
        val workspace = path(input.workspace)
        val cwd = path(input.workingDirectory)
        require(cwd == workspace || cwd.startsWith("$workspace/")) { "Working directory outside workspace" }
        require(input.command.isNotEmpty() && '\u0000' !in input.command) { "Empty or invalid command" }
        val arguments = listOf(
            proot, "--rootfs=$rootfs", "--cwd=$cwd", "-0", "--kill-on-exit", "--link2symlink",
            "--bind=/dev", "--bind=/proc", "--bind=/sys", "--bind=$workspace:$workspace",
            "/bin/sh", "-c", input.command,
        )
        return Plan(arguments, mapOf(
            "PROOT_LOADER" to loader,
            "PROOT_TMP_DIR" to temporary,
            "HOME" to "/root",
            "USER" to "root",
            "TMPDIR" to "/tmp",
            "PATH" to "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "TERM" to "xterm-256color",
        ))
    }
}
