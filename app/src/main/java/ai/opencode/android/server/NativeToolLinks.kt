package ai.opencode.android.server

import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest

/**
 * Names for tools that Android unpacked from the APK. The links point at the
 * packaged executables; no downloaded binary is made executable. Does not
 * protect against simultaneous modification by another process with our UID.
 */
internal object NativeToolLinks {
    private val tools = linkedMapOf(
        "bun" to "libocbun.so",
        "rg" to "libocrg.so",
        "jq" to "libocjq.so",
        "ffmpeg" to "libocffmpeg.so",
        "ffprobe" to "libocffprobe.so",
    )

    /** Never overwrite existing files, and reject extra names in the PATH directory. */
    fun prepare(filesDir: File, nativeDir: File): File? {
        val root = filesDir.toPath().toAbsolutePath().normalize()
        val native = nativeDir.toPath().toAbsolutePath().normalize()
        require(Files.isDirectory(root, NOFOLLOW_LINKS) && !Files.isSymbolicLink(root))
        require(Files.isDirectory(native, NOFOLLOW_LINKS) && !Files.isSymbolicLink(native))
        val available = tools.mapNotNull { (name, target) ->
            val path = native.resolve(target)
            if (Files.isRegularFile(path, NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) name to path else null
        }.toMap()
        if (available.isEmpty()) return null
        val key = (listOf(native.toString()) + available.map { "${it.key}:${it.value.fileName}" }).joinToString("\n")
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        fun checkedDir(path: java.nio.file.Path) {
            if (!Files.exists(path, NOFOLLOW_LINKS)) {
                try { Files.createDirectory(path) } catch (_: FileAlreadyExistsException) { /* Verify below. */ }
            }
            require(Files.isDirectory(path, NOFOLLOW_LINKS) && !Files.isSymbolicLink(path))
        }
        val managed = root.resolve("packaged-tool-links")
        checkedDir(managed)
        val dir = managed.resolve(digest)
        checkedDir(dir)
        require(':' !in dir.toString()) { "Invalid PATH directory" }
        Files.newDirectoryStream(dir).use { entries ->
            require(entries.all { it.fileName.toString() in available.keys }) { "Unexpected file in tool directory" }
        }
        for ((name, target) in available) {
            val link = dir.resolve(name)
            if (!Files.exists(link, NOFOLLOW_LINKS)) {
                try { Files.createSymbolicLink(link, target) } catch (_: FileAlreadyExistsException) { /* Verify below. */ }
            }
            require(Files.isSymbolicLink(link) && Files.readSymbolicLink(link) == target) { "Conflicting tool link" }
        }
        return dir.toFile()
    }
}
