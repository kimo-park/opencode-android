package ai.opencode.android.server

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest

/**
 * Prepare the named bash entry point without touching an existing user file.
 * Caller must separately require user opt-in and a successful guest probe.
 *
 * The launcher path is always derived from the current install's nativeLibraryDir
 * (passed in by the caller on every server start), so an APK update that moves the
 * native libraries simply yields a new managed shell directory.
 */
internal object LinuxShellPaths {

    /**
     * Remove a stale tmp launcher script left by older workaround fixes. Only the
     * exact managed path is considered, and only a regular file or symlink is
     * removed; a directory at that path is left untouched. Returns true when a
     * stale file was deleted. Safe to call on every server start.
     */
    fun removeStaleTmpLauncher(filesDir: File): Boolean {
        val stale = File(filesDir, "tmp/opencode/oclinux.sh").toPath()
        if (!Files.exists(stale, NOFOLLOW_LINKS)) return false
        if (Files.isDirectory(stale, NOFOLLOW_LINKS) && !Files.isSymbolicLink(stale)) return false
        return try {
            Files.delete(stale)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun prepare(filesDir: File, nativeDir: File, workspace: File): ServerEnv.LinuxShell {
        fun regular(name: String): File = File(nativeDir, name).absoluteFile.also {
            require(it.isFile && !Files.isSymbolicLink(it.toPath())) { "Missing packaged Linux runtime component" }
        }
        val launcher = regular("liboclinuxshell.so")
        val proot = regular("libproot.so")
        val loader = regular("libproot-loader.so")
        fun checkedDirectory(parent: File, name: String, create: Boolean): File = File(parent, name).absoluteFile.also {
            if (create && !Files.exists(it.toPath(), NOFOLLOW_LINKS)) {
                try { Files.createDirectory(it.toPath()) } catch (_: java.nio.file.FileAlreadyExistsException) { /* Verify below. */ }
            }
            require(Files.isDirectory(it.toPath(), NOFOLLOW_LINKS) && !Files.isSymbolicLink(it.toPath())) { "Invalid Linux directory" }
        }
        require(Files.isDirectory(filesDir.toPath(), NOFOLLOW_LINKS) && !Files.isSymbolicLink(filesDir.toPath())) { "Invalid app storage" }
        val linuxDir = checkedDirectory(filesDir, "linux-userland", false)
        val rootfs = checkedDirectory(linuxDir, "rootfs", false)
        require(Files.isRegularFile(File(rootfs, ".opencode-rootfs").toPath(), NOFOLLOW_LINKS)) { "Linux rootfs not installed" }
        require(workspace.isDirectory && !Files.isSymbolicLink(workspace.toPath())) { "Workspace missing" }
        val tmp = checkedDirectory(linuxDir, "tmp", true)
        val digest = MessageDigest.getInstance("SHA-256").digest(launcher.path.toByteArray())
            .take(12).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val managed = checkedDirectory(filesDir, "linux-shell", true)
        val parent = checkedDirectory(managed, digest, true).toPath()
        val link = parent.resolve("bash")
        if (!Files.exists(link, NOFOLLOW_LINKS)) {
            try { Files.createSymbolicLink(link, launcher.toPath()) }
            catch (_: java.nio.file.FileAlreadyExistsException) { /* Verify below. */ }
        }
        check(Files.isSymbolicLink(link) && Files.readSymbolicLink(link) == launcher.toPath()) { "Refusing to replace an existing shell" }
        pruneStaleShellDirs(managed, digest)
        return ServerEnv.LinuxShell(link.toString(), proot.path, loader.path, rootfs.path, tmp.path, workspace.absolutePath)
    }

    /**
     * Best-effort removal of managed shell directories left behind by previous
     * installs (their launcher paths no longer exist). Only our own
     * `<24-hex-digest>/bash` symlink shape is removed; unexpected content stays.
     */
    private fun pruneStaleShellDirs(managed: File, currentDigest: String) {
        val entries = managed.listFiles() ?: return
        for (entry in entries) {
            if (entry.name == currentDigest) continue
            if (!Regex("[0-9a-f]{24}").matches(entry.name)) continue
            if (Files.isSymbolicLink(entry.toPath()) || !Files.isDirectory(entry.toPath(), NOFOLLOW_LINKS)) continue
            val link = entry.toPath().resolve("bash")
            if (Files.exists(link, NOFOLLOW_LINKS) && Files.isSymbolicLink(link)) {
                runCatching { Files.delete(link) }
            }
            // Deletes only when empty; unexpected extra content is left untouched.
            runCatching { Files.delete(entry.toPath()) }
        }
    }
}
