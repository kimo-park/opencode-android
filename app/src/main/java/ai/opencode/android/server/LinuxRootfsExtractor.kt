package ai.opencode.android.server

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.PosixFilePermission
import java.util.zip.GZIPInputStream

/**
 * Extracts a verified rootfs into a NEW empty private staging directory. Symlinks
 * are created only after regular files; tar hardlinks are copied as independent
 * regular files because Android app storage may forbid hardlink creation. Absolute
 * guest symlinks are rewritten relative to the guest root, never the host root.
 *
 * The caller must verify the archive digest before calling and validate the staged
 * filesystem before promotion. Enabling the shell requires a separate guest probe.
 * This does not defend against simultaneous malicious modification by another same-UID process.
 */
internal object LinuxRootfsExtractor {
    const val MAX_FILES = 50_000
    const val MAX_UNPACKED = 512L * 1024 * 1024
    private const val MAX_LINKS = 10_000
    private data class Link(val path: Path, val target: String, val hard: Boolean)
    private data class Mode(val path: Path, val mode: Int)
    data class Result(val entries: Int, val bytes: Long)

    fun extract(input: InputStream, staging: Path, active: () -> Boolean = { true }): Result {
        val root = staging.toAbsolutePath().normalize()
        require(Files.isDirectory(root, NOFOLLOW_LINKS) && !Files.isSymbolicLink(root)) { "Missing staging directory" }
        Files.newDirectoryStream(root).use { require(!it.iterator().hasNext()) { "Staging directory is not empty" } }
        val names = HashSet<Path>()
        val links = ArrayList<Link>()
        val directories = ArrayList<Mode>()
        var entries = 0
        var bytes = 0L
        fun resolve(name: String): Path {
            require(name.length <= 4096 && '\u0000' !in name && !name.startsWith('/')) { "Invalid archive path" }
            require(name.split('/').none { it == ".." }) { "Archive path escapes root" }
            val path = root.resolve(name).normalize()
            require(path.startsWith(root)) { "Archive path escapes root" }
            return path
        }
        fun parentSafe(path: Path) {
            var current = root
            val parent = path.parent ?: root
            for (part in root.relativize(parent)) {
                current = current.resolve(part)
                if (Files.exists(current, NOFOLLOW_LINKS)) {
                    require(Files.isDirectory(current, NOFOLLOW_LINKS) && !Files.isSymbolicLink(current)) { "Unsafe parent" }
                } else Files.createDirectory(current)
            }
        }
        GZIPInputStream(input, 65536).use { gzip ->
            TarArchiveInputStream(gzip).use { tar ->
                while (true) {
                    check(active()) { "Extraction cancelled" }
                    val entry = tar.nextTarEntry ?: break
                    require(entry.isCheckSumOK && !entry.isSparse) { "Corrupt or sparse tar entry" }
                    entries++
                    require(entries <= MAX_FILES) { "Too many entries" }
                    val path = resolve(entry.name)
                    if (path == root) {
                        require(entry.isDirectory) { "Invalid root entry" }
                        continue
                    }
                    require(names.add(path)) { "Duplicate archive entry" }
                    require(entry.size >= 0 && entry.size <= MAX_UNPACKED - bytes) { "Archive too large" }
                    parentSafe(path)
                    when {
                        entry.isDirectory -> {
                            if (!Files.exists(path, NOFOLLOW_LINKS)) Files.createDirectory(path)
                            require(Files.isDirectory(path, NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) { "Directory conflict" }
                            directories.add(Mode(path, entry.mode))
                        }
                        entry.linkFlag == 0.toByte() || entry.linkFlag == '0'.code.toByte() -> {
                            var count = 0L
                            Files.newOutputStream(path, CREATE_NEW, WRITE).use { out ->
                                val buffer = ByteArray(32768)
                                while (true) {
                                    check(active()) { "Extraction cancelled" }
                                    val n = tar.read(buffer)
                                    if (n < 0) break
                                    count += n
                                    require(count <= entry.size && bytes + count <= MAX_UNPACKED) { "Invalid entry size" }
                                    out.write(buffer, 0, n)
                                }
                            }
                            require(count == entry.size) { "Truncated archive entry" }
                            bytes += count
                            setMode(path, entry.mode)
                        }
                        entry.isSymbolicLink || entry.isLink -> {
                            require(entry.size == 0L && links.size < MAX_LINKS) { "Invalid link" }
                            require(entry.linkName.length in 1..4096 && '\u0000' !in entry.linkName) { "Invalid link target" }
                            links.add(Link(path, entry.linkName, entry.isLink))
                        }
                        else -> throw IllegalArgumentException("Unsupported archive entry")
                    }
                }
            }
        }
        for (link in links.filter { it.hard }) {
            check(active()) { "Extraction cancelled" }
            val target = resolve(link.target.removePrefix("/"))
            require(target != root && Files.isRegularFile(target, NOFOLLOW_LINKS) && !Files.isSymbolicLink(target)) { "Invalid hardlink target" }
            parentSafe(target)
            parentSafe(link.path)
            // Android may deny hard links in an app's private directory. Materialize
            // a separate file instead, counting its bytes toward the extraction cap.
            // This intentionally does not preserve shared-inode semantics.
            val size = Files.size(target)
            require(size <= MAX_UNPACKED - bytes) { "Archive too large" }
            var copied = 0L
            Files.newInputStream(target, NOFOLLOW_LINKS).use { source ->
                Files.newOutputStream(link.path, CREATE_NEW, WRITE).use { out ->
                    val buffer = ByteArray(32768)
                    while (true) {
                        check(active()) { "Extraction cancelled" }
                        val n = source.read(buffer)
                        if (n < 0) break
                        copied += n
                        require(copied <= size && copied <= MAX_UNPACKED - bytes) { "Invalid hardlink size" }
                        out.write(buffer, 0, n)
                    }
                }
            }
            require(copied == size) { "Truncated hardlink target" }
            Files.setPosixFilePermissions(link.path, Files.getPosixFilePermissions(target, NOFOLLOW_LINKS))
            bytes += copied
        }
        for (link in links.filterNot { it.hard }) {
            check(active()) { "Extraction cancelled" }
            val guestTarget = if (link.target.startsWith('/')) root.resolve(link.target.trimStart('/')).normalize()
                else link.path.parent.resolve(link.target).normalize()
            require(guestTarget.startsWith(root)) { "Symlink target escapes root" }
            parentSafe(link.path)
            // Relative targets also avoid allowing direct host access outside the guest.
            val relativeTarget = link.path.parent.relativize(guestTarget).toString().ifEmpty { "." }
            Files.createSymbolicLink(link.path, java.nio.file.Paths.get(relativeTarget))
        }
        for (dir in directories.sortedByDescending { it.path.nameCount }) setMode(dir.path, dir.mode)
        return Result(entries, bytes)
    }

    private fun setMode(path: Path, mode: Int) {
        val bits = listOf(
            256 to PosixFilePermission.OWNER_READ, 128 to PosixFilePermission.OWNER_WRITE, 64 to PosixFilePermission.OWNER_EXECUTE,
            32 to PosixFilePermission.GROUP_READ, 16 to PosixFilePermission.GROUP_WRITE, 8 to PosixFilePermission.GROUP_EXECUTE,
            4 to PosixFilePermission.OTHERS_READ, 2 to PosixFilePermission.OTHERS_WRITE, 1 to PosixFilePermission.OTHERS_EXECUTE,
        )
        Files.setPosixFilePermissions(path, bits.filter { mode and it.first != 0 }.map { it.second }.toSet())
    }
}
