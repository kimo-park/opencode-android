package ai.opencode.android.tools

import java.io.File
import java.nio.file.Files
import java.nio.file.FileVisitResult
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream
import java.util.zip.ZipFile

/** Operations are limited to the default workspace and never replace existing output. */
internal object WorkspaceFiles {
    private const val MAX_ENTRIES = 10_000
    private const val MAX_BYTES = 200L * 1024 * 1024
    data class ExtractResult(val directory: File, val files: Int, val bytes: Long)
    private val extracting = AtomicBoolean(false)

    // Never intentionally follow links during cleanup. A same-UID process can still
    // race path operations; this is not a security boundary against hostile concurrency.
    internal fun removeTemporaryTree(root: Path) {
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.deleteIfExists(file)
                return FileVisitResult.CONTINUE
            }
            override fun postVisitDirectory(dir: Path, error: java.io.IOException?): FileVisitResult {
                if (error != null) throw error
                Files.deleteIfExists(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    fun input(root: File, requested: String): File {
        val base = root.canonicalFile.toPath()
        require(requested.isNotBlank() && !requested.contains('\u0000')) { "Invalid path" }
        val raw = File(requested).toPath()
        val absolute = if (raw.isAbsolute) raw.normalize() else base.resolve(raw).normalize()
        require(absolute.startsWith(base) && absolute != base) { "Path must be inside the default workspace" }
        var item = base
        for (part in base.relativize(absolute)) {
            item = item.resolve(part)
            require(!Files.isSymbolicLink(item)) { "Symlinks are not supported" }
        }
        require(Files.isRegularFile(absolute, LinkOption.NOFOLLOW_LINKS)) { "File not found" }
        return absolute.toFile()
    }
    fun exports(root: File): Path {
        val base = root.canonicalFile.toPath()
        require(Files.isDirectory(base, LinkOption.NOFOLLOW_LINKS)) { "Workspace unavailable" }
        val dir = base.resolve("exports")
        require(!Files.isSymbolicLink(dir)) { "Exports folder cannot be a symlink" }
        Files.createDirectories(dir)
        require(Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) { "Exports folder unavailable" }
        return dir
    }
    fun extract(root: File, requested: String, active: () -> Boolean = { true }): ExtractResult {
        check(extracting.compareAndSet(false, true)) { "Another extraction is in progress" }
        try { return extractOnce(root, requested, active) } finally { extracting.set(false) }
    }

    private fun extractOnce(root: File, requested: String, active: () -> Boolean): ExtractResult {
        val archive = input(root, requested)
        require(archive.length() <= 64L * 1024 * 1024) { "ZIP exceeds 64 MiB" }
        // Do not mistake an arbitrary file for an empty ZIP.
        Files.newInputStream(archive.toPath(), LinkOption.NOFOLLOW_LINKS).use { src ->
            val signature = ByteArray(4)
            require(src.read(signature) == 4 && signature[0] == 0x50.toByte() && signature[1] == 0x4b.toByte() &&
                ((signature[2] == 3.toByte() && signature[3] == 4.toByte()) || (signature[2] == 5.toByte() && signature[3] == 6.toByte()))) { "Not a ZIP archive" }
        }
        // Validate the central directory too; a four-byte signature alone is not a ZIP.
        val directory = ZipFile(archive).use { zip ->
            require(zip.size() <= MAX_ENTRIES) { "Too many ZIP entries" }
            zip.entries().asSequence().map { Triple(it.name, it.size, it.crc) }.toList()
        }
        val exports = exports(root)
        val temp = Files.createTempDirectory(exports, ".unzip-")
        val out = exports.resolve("unpacked-${UUID.randomUUID()}")
        var count = 0; var bytes = 0L; var entries = 0
        try {
            Files.newInputStream(archive.toPath(), LinkOption.NOFOLLOW_LINKS).use { raw ->
                ZipInputStream(raw).use { zip ->
                    while (true) {
                        check(active()) { "Extraction cancelled" }
                        val entry = zip.nextEntry ?: break
                        entries++; require(entries <= MAX_ENTRIES && entries <= directory.size) { "ZIP directory mismatch" }
                        val expected = directory[entries - 1]
                        val name = entry.name
                        require(name == expected.first) { "ZIP directory mismatch" }
                        require(name.isNotBlank() && name.length <= 1024 && !name.contains('\u0000') && !name.contains('\\') && !name.startsWith('/')) { "Invalid ZIP path" }
                        val parts = name.trimEnd('/').split('/')
                        require(parts.isNotEmpty() && parts.size <= 64 && parts.none { it.isBlank() || it == "." || it == ".." || it.length > 255 }) { "Invalid ZIP path" }
                        val destination = temp.resolve(parts.joinToString("/")).normalize()
                        require(destination.startsWith(temp) && destination != temp) { "Invalid ZIP path" }
                        if (entry.isDirectory) {
                            // ZipInputStream.closeEntry() drains unread bytes. Reject directory
                            // entries with data instead of decompressing them outside the byte
                            // limit and cancellation loop. Check both the central directory and
                            // the actual stream, since archive metadata can be forged.
                            require(expected.second == 0L && zip.read() == -1) { "ZIP directory contains data" }
                            Files.createDirectories(destination)
                        } else {
                            Files.createDirectories(destination.parent)
                            Files.newOutputStream(destination, java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE).use { output ->
                                val buf = ByteArray(32 * 1024)
                                while (true) {
                                    check(active()) { "Extraction cancelled" }
                                    val n = zip.read(buf); if (n < 0) break
                                    bytes += n; require(bytes <= MAX_BYTES) { "ZIP exceeds 200 MiB uncompressed" }
                                    output.write(buf, 0, n)
                                }
                            }
                            count++
                        }
                        zip.closeEntry()
                        require(entry.size == expected.second && entry.crc == expected.third) { "ZIP directory mismatch" }
                    }
                    require(entries == directory.size) { "ZIP directory mismatch" }
                }
            }
            check(active()) { "Extraction cancelled" }
            Files.move(temp, out)
            return ExtractResult(out.toFile(), count, bytes)
        } finally { if (Files.exists(temp, LinkOption.NOFOLLOW_LINKS)) removeTemporaryTree(temp) }
    }
}
