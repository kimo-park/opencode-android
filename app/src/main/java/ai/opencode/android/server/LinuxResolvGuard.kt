package ai.opencode.android.server

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/**
 * Guards the managed guest resolv.conf slot so the DNS monitor can always publish
 * it as a regular file. Unknown content is never recursively deleted: a non-empty
 * directory blocking the slot is renamed aside instead.
 */
internal object LinuxResolvGuard {

    /**
     * Ensure [target] is absent or a regular file. Returns the aside location when a
     * non-empty directory was renamed away, otherwise null.
     */
    fun ensureRegularFileSlot(target: File): File? {
        val path = target.toPath()
        if (!Files.exists(path, NOFOLLOW_LINKS)) return null
        if (Files.isRegularFile(path, NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) return null
        if (Files.isSymbolicLink(path)) {
            Files.delete(path)
            return null
        }
        if (Files.isDirectory(path, NOFOLLOW_LINKS)) {
            try {
                Files.delete(path)
                return null
            } catch (_: java.nio.file.DirectoryNotEmptyException) {
                // Fall through and rename the blocking directory aside.
            }
            val parent = target.parentFile ?: return null
            var aside = File(parent, target.name + ".invalid-" + System.currentTimeMillis())
            var attempt = 0
            while (Files.exists(aside.toPath(), NOFOLLOW_LINKS)) {
                attempt += 1
                aside = File(parent, target.name + ".invalid-" + System.currentTimeMillis() + "-" + attempt)
            }
            Files.move(path, aside.toPath())
            return aside
        }
        Files.delete(path)
        return null
    }
}
