package ai.opencode.android.server

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest

/**
 * Prepare the named bash entry point without touching an existing user file.
 * Caller must separately require user opt-in and a successful guest probe.
 */
internal object LinuxShellPaths {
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
        return ServerEnv.LinuxShell(link.toString(), proot.path, loader.path, rootfs.path, tmp.path, workspace.absolutePath)
    }
}
