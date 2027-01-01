package ai.opencode.android.server

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/**
 * Confirm-gated cleanup of generated Linux guest data: the guest temp directory
 * contents and the guest APT archive cache. Only contents are removed; the target
 * directories themselves stay. Symlinks are deleted as links and never followed,
 * and nothing outside the two managed targets is touched.
 */
internal object LinuxCleanup {

    data class Preview(val tmpBytes: Long, val tmpFiles: Int, val aptBytes: Long, val aptFiles: Int) {
        val totalBytes: Long get() = tmpBytes + aptBytes
        val totalFiles: Int get() = tmpFiles + aptFiles
    }

    data class Result(val deletedFiles: Int, val deletedBytes: Long, val failures: Int)

    private fun targets(filesDir: File): Pair<File?, File?> {
        val base = File(filesDir, "linux-userland")
        if (!Files.isDirectory(base.toPath(), NOFOLLOW_LINKS) || Files.isSymbolicLink(base.toPath())) {
            return null to null
        }
        fun managed(path: File): File? =
            path.takeIf { Files.isDirectory(it.toPath(), NOFOLLOW_LINKS) && !Files.isSymbolicLink(it.toPath()) }
        return managed(File(base, "tmp")) to managed(File(base, "rootfs/var/cache/apt/archives"))
    }

    fun preview(filesDir: File): Preview {
        val (tmp, apt) = targets(filesDir)
        val (tmpBytes, tmpFiles) = tmp?.let { measure(it) } ?: (0L to 0)
        val (aptBytes, aptFiles) = apt?.let { measure(it) } ?: (0L to 0)
        return Preview(tmpBytes, tmpFiles, aptBytes, aptFiles)
    }

    fun clean(filesDir: File): Result {
        val (tmp, apt) = targets(filesDir)
        var deletedFiles = 0
        var deletedBytes = 0L
        var failures = 0
        for (root in listOfNotNull(tmp, apt)) {
            val dirs = mutableListOf<File>()
            val stack = mutableListOf(root)
            while (stack.isNotEmpty()) {
                val dir = stack.removeAt(stack.size - 1)
                val children = dir.listFiles() ?: continue
                for (child in children) {
                    val path = child.toPath()
                    when {
                        Files.isSymbolicLink(path) -> {
                            if (runCatching { Files.delete(path) }.isSuccess) deletedFiles++ else failures++
                        }
                        Files.isDirectory(path, NOFOLLOW_LINKS) -> {
                            dirs.add(child)
                            stack.add(child)
                        }
                        else -> {
                            val size = if (Files.isRegularFile(path, NOFOLLOW_LINKS)) child.length() else 0L
                            if (runCatching { Files.delete(path) }.isSuccess) {
                                deletedFiles++
                                deletedBytes += size
                            } else failures++
                        }
                    }
                }
            }
            // Deepest directories first so emptied parents can be removed too.
            for (dir in dirs.sortedByDescending { it.toPath().nameCount }) {
                runCatching { Files.delete(dir.toPath()) }.onFailure { failures++ }
            }
        }
        return Result(deletedFiles, deletedBytes, failures)
    }

    private fun measure(root: File): Pair<Long, Int> {
        var bytes = 0L
        var files = 0
        val stack = mutableListOf(root)
        while (stack.isNotEmpty()) {
            val dir = stack.removeAt(stack.size - 1)
            val children = dir.listFiles() ?: continue
            for (child in children) {
                val path = child.toPath()
                when {
                    Files.isSymbolicLink(path) -> files++
                    Files.isDirectory(path, NOFOLLOW_LINKS) -> stack.add(child)
                    Files.isRegularFile(path, NOFOLLOW_LINKS) -> {
                        files++
                        bytes += child.length()
                    }
                    else -> files++
                }
            }
        }
        return bytes to files
    }
}
