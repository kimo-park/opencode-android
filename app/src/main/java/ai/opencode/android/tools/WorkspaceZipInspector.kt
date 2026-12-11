package ai.opencode.android.tools

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/** Read-only inspection of workspace ZIPs; no archive content is extracted. */
internal object WorkspaceZipInspector {
    private const val MAX_ARCHIVE_BYTES = 64L * 1024 * 1024
    private const val MAX_EXPANDED_BYTES = 200L * 1024 * 1024
    private const val MAX_NAME_CHARS = 2_000_000L
    private const val MAX_PAGE_SIZE = 100
    private val inspecting = AtomicBoolean(false)

    data class Entry(val name: String, val nameTruncated: Boolean, val size: Long, val compressedSize: Long, val directory: Boolean, val pathAccepted: Boolean)
    data class Result(
        val entries: Int, val files: Int, val declaredBytes: Long, val unknownSizes: Int,
        val unsafePaths: Int, val pathConflicts: Int, val directoriesWithData: Int,
        val offset: Int, val items: List<Entry>, val verified: Boolean, val verifiedBytes: Long?,
    )
    private data class Expected(val name: String, val size: Long, val crc: Long)

    fun inspect(root: File, requested: String, offset: Int, limit: Int, verify: Boolean, active: () -> Boolean = { true }): Result {
        check(inspecting.compareAndSet(false, true)) { "Another ZIP inspection is in progress" }
        try { return inspectOnce(root, requested, offset, limit, verify, active) }
        finally { inspecting.set(false) }
    }

    private fun inspectOnce(root: File, requested: String, offset: Int, limit: Int, verify: Boolean, active: () -> Boolean): Result {
        require(offset >= 0 && limit in 1..MAX_PAGE_SIZE) { "Offset must be nonnegative; limit must be 1 to 100" }
        val archive = WorkspaceFiles.input(root, requested)
        require(archive.length() <= MAX_ARCHIVE_BYTES) { "ZIP exceeds 64 MiB" }
        val expected = ArrayList<Expected>()
        val items = ArrayList<Entry>()
        val seen = HashSet<String>()
        val filePaths = HashSet<String>()
        var files = 0; var unsafe = 0; var conflicts = 0; var dirsWithData = 0; var unknown = 0
        var total = 0L; var nameChars = 0L
        ZipFile(archive).use { zip ->
            require(zip.size() <= WorkspaceZipPaths.MAX_ENTRIES) { "Too many ZIP entries" }
            val it = zip.entries()
            while (it.hasMoreElements()) {
                check(active()) { "Inspection cancelled" }
                val entry = it.nextElement()
                val name = entry.name
                nameChars += name.length
                require(nameChars <= MAX_NAME_CHARS) { "ZIP entry names are too large" }
                val parts = runCatching { WorkspaceZipPaths.parts(name) }.getOrNull()
                if (parts == null) unsafe++
                else {
                    val key = parts.joinToString("/")
                    if (!seen.add(key)) conflicts++
                    if (!entry.isDirectory) filePaths.add(key)
                }
                if (entry.isDirectory) {
                    if (entry.size > 0) dirsWithData++
                } else files++
                if (entry.size < 0) unknown++
                else {
                    require(total <= Long.MAX_VALUE - entry.size) { "Invalid ZIP sizes" }
                    total += entry.size
                }
                if (expected.size >= offset && items.size < limit) {
                    var display = name.take(512)
                    if (display.lastOrNull()?.isHighSurrogate() == true) display = display.dropLast(1)
                    items.add(Entry(display, display.length < name.length, entry.size, entry.compressedSize, entry.isDirectory, parts != null))
                }
                expected.add(Expected(name, entry.size, entry.crc))
            }
        }
        // Find file-as-parent conflicts without retaining a set of every path prefix.
        conflicts += seen.count { path ->
            var separator = path.indexOf('/')
            var found = false
            while (separator >= 0 && !found) {
                found = path.substring(0, separator) in filePaths
                separator = path.indexOf('/', separator + 1)
            }
            found
        }
        var actualBytes: Long? = null
        if (verify) {
            require(total <= MAX_EXPANDED_BYTES) { "ZIP exceeds 200 MiB uncompressed" }
            var index = 0; var bytes = 0L
            Files.newInputStream(archive.toPath(), LinkOption.NOFOLLOW_LINKS).use { raw ->
                ZipInputStream(raw).use { zip ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        check(active()) { "Inspection cancelled" }
                        val entry = zip.nextEntry ?: break
                        require(index < expected.size && entry.name == expected[index].name) { "ZIP directory mismatch" }
                        while (true) {
                            check(active()) { "Inspection cancelled" }
                            val n = zip.read(buffer)
                            if (n < 0) break
                            bytes += n
                            require(bytes <= MAX_EXPANDED_BYTES) { "ZIP exceeds 200 MiB uncompressed" }
                        }
                        zip.closeEntry()
                        require(entry.size == expected[index].size && entry.crc == expected[index].crc) { "ZIP directory mismatch" }
                        index++
                    }
                    require(index == expected.size) { "ZIP directory mismatch" }
                }
            }
            actualBytes = bytes
        }
        return Result(expected.size, files, total, unknown, unsafe, conflicts, dirsWithData, offset, items, verify, actualBytes)
    }
}
