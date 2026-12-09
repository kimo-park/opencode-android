package ai.opencode.android.tools

import java.io.File
import java.io.FilterOutputStream
import java.io.OutputStream
import java.nio.file.FileVisitResult
import java.nio.file.FileVisitOption
import java.util.EnumSet
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Bounded workspace-only ZIP. It never deletes or overwrites existing user files. */
internal object WorkspaceArchive {
    data class Limits(val entries: Int = 20_000, val inputBytes: Long = 200L * 1024 * 1024, val outputBytes: Long = 64L * 1024 * 1024)
    data class Summary(val file: File, val entries: Int, val inputBytes: Long)

    private class LimitedOutput(out: OutputStream, private val max: Long) : FilterOutputStream(out) {
        private var count = 0L
        override fun write(b: Int) { if (++count > max) throw IllegalArgumentException("Archive exceeds output limit"); out.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) {
            count += len
            if (count > max) throw IllegalArgumentException("Archive exceeds output limit")
            out.write(b, off, len)
        }
    }

    fun create(workspace: File, requested: String, name: String?, includeHidden: Boolean, limits: Limits = Limits(), active: () -> Boolean = { true }): Summary {
        require(requested.isNotBlank() && !requested.contains('\u0000')) { "Provide a workspace-relative path" }
        val relative = File(requested).toPath()
        require(!relative.isAbsolute && relative.none { it.toString() == ".." }) { "Use a workspace-relative path without .." }
        val root = workspace.canonicalFile.toPath()
        require(Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) { "Workspace unavailable" }
        val target = root.resolve(relative).normalize()
        require(includeHidden || root.relativize(target).none { it.toString().startsWith('.') }) { "Hidden paths require includeHidden" }
        require(target.startsWith(root)) { "Path outside workspace" }
        var component = root
        for (part in root.relativize(target)) {
            component = component.resolve(part)
            require(!Files.isSymbolicLink(component)) { "Symlinks are not supported" }
        }
        require(Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS) || Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) { "Workspace path not found" }
        val export = root.resolve("exports")
        require(!Files.isSymbolicLink(export)) { "The exports folder cannot be a symlink" }
        require(!target.startsWith(export)) { "Cannot archive the exports folder" }
        Files.createDirectories(export)
        val safeName = (name ?: target.fileName?.toString() ?: "workspace").removeSuffix(".zip")
        require(safeName.isNotBlank() && safeName.length <= 100 && safeName.matches(Regex("[A-Za-z0-9][A-Za-z0-9._ -]*")) && safeName != "." && safeName != "..") { "Invalid archive name" }
        val output = export.resolve("$safeName-${UUID.randomUUID().toString().take(8)}.zip")
        val temp = Files.createTempFile(export, ".archive-", ".tmp")
        var count = 0
        var visited = 0
        var total = 0L
        try {
            ZipOutputStream(LimitedOutput(Files.newOutputStream(temp), limits.outputBytes)).use { zip ->
                fun addFile(path: Path) {
                    check(active()) { "Archive cancelled" }
                    require(!Files.isSymbolicLink(path) && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) { "Only regular files are supported" }
                    count++
                    require(count <= limits.entries && count <= WorkspaceZipPaths.MAX_ENTRIES) { "Archive exceeds entry limit" }
                    val rel = if (Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) target.relativize(path).toString() else path.fileName.toString()
                    val zipName = rel.replace(File.separatorChar, '/')
                    // A backup must not silently create paths our own extractor rejects.
                    WorkspaceZipPaths.parts(zipName)
                    zip.putNextEntry(ZipEntry(zipName))
                    Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            check(active()) { "Archive cancelled" }
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            require(total <= limits.inputBytes) { "Archive exceeds uncompressed size limit" }
                            zip.write(buffer, 0, n)
                        }
                    }
                    zip.closeEntry()
                }
                if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) addFile(target)
                else Files.walkFileTree(target, EnumSet.noneOf(FileVisitOption::class.java), 128, object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                        check(active()) { "Archive cancelled" }
                        require(++visited <= limits.entries) { "Archive exceeds traversal limit" }
                        if (dir != target && (dir == export || (!includeHidden && dir.fileName.toString().startsWith('.')))) return FileVisitResult.SKIP_SUBTREE
                        require(!Files.isSymbolicLink(dir)) { "Symlinks are not supported" }
                        return FileVisitResult.CONTINUE
                    }
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        require(++visited <= limits.entries) { "Archive exceeds traversal limit" }
                        if (!includeHidden && file.fileName.toString().startsWith('.')) return FileVisitResult.CONTINUE
                        require(!attrs.isSymbolicLink && !Files.isSymbolicLink(file)) { "Symlinks are not supported" }
                        addFile(file); return FileVisitResult.CONTINUE
                    }
                })
            }
            check(active()) { "Archive cancelled" }
            Files.move(temp, output) // No REPLACE_EXISTING: never overwrite a user's existing archive.
            return Summary(output.toFile(), count, total)
        } finally { Files.deleteIfExists(temp) }
    }
}
