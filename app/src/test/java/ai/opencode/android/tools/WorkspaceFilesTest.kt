package ai.opencode.android.tools

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class WorkspaceFilesTest {
    private fun zip(root: java.io.File, vararg entries: Pair<String, String>): java.io.File {
        val file = root.resolve("site.zip")
        ZipOutputStream(file.outputStream()).use { out -> entries.forEach { (name, body) -> out.putNextEntry(ZipEntry(name)); out.write(body.toByteArray()); out.closeEntry() } }
        return file
    }
    @Test fun unpacksFilesIntoNewFolderWithoutChangingOriginal() {
        val root = Files.createTempDirectory("unpack").toFile()
        try {
            val file = zip(root, "index.html" to "hello", "sub/a.css" to "x{}")
            val original = file.readBytes(); val result = WorkspaceFiles.extract(root, "site.zip")
            assertEquals(2, result.files); assertEquals("hello", result.directory.resolve("index.html").readText())
            assertEquals("x{}", result.directory.resolve("sub/a.css").readText()); assertArrayEquals(original, file.readBytes())
            val again = WorkspaceFiles.extract(root, "site.zip"); assertNotEquals(result.directory, again.directory)
        } finally { root.deleteRecursively() }
    }
    @Test fun acceptsEmptyDirectoryEntries() {
        val root = Files.createTempDirectory("unpack").toFile()
        try {
            zip(root, "sub/" to "", "sub/file.txt" to "hello")
            val result = WorkspaceFiles.extract(root, "site.zip")
            assertEquals("hello", result.directory.resolve("sub/file.txt").readText())
            assertEquals(1, result.files)
        } finally { root.deleteRecursively() }
    }
    @Test fun rejectsDirectoryEntriesContainingDataAndRemovesPartialOutput() {
        val root = Files.createTempDirectory("unpack").toFile()
        try {
            zip(root, "good.txt" to "kept only on success", "sub/" to "hidden data")
            val error = assertThrows(IllegalArgumentException::class.java) { WorkspaceFiles.extract(root, "site.zip") }
            assertEquals("ZIP directory contains data", error.message)
            assertTrue(root.resolve("exports").listFiles()!!.isEmpty())
        } finally { root.deleteRecursively() }
    }
    @Test fun rejectsDirectoryDataEvenWhenCentralDirectoryClaimsEmpty() {
        val root = Files.createTempDirectory("unpack").toFile()
        try {
            val archive = zip(root, "sub/" to "hidden data")
            val bytes = archive.readBytes()
            val signature = byteArrayOf(0x50, 0x4b, 0x01, 0x02)
            val central = (0..bytes.size - signature.size).first { i -> signature.indices.all { bytes[i + it] == signature[it] } }
            // Central-directory uncompressed size is at offset 24 (little endian).
            for (i in 0..3) bytes[central + 24 + i] = 0
            archive.writeBytes(bytes)
            val error = assertThrows(IllegalArgumentException::class.java) { WorkspaceFiles.extract(root, "site.zip") }
            assertEquals("ZIP directory contains data", error.message)
            assertTrue(root.resolve("exports").listFiles()!!.isEmpty())
        } finally { root.deleteRecursively() }
    }
    @Test fun rejectsTraversalAndCleansItsOwnTemporaryFiles() {
        val root = Files.createTempDirectory("unpack").toFile()
        try {
            zip(root, "../escape.txt" to "bad")
            assertThrows(IllegalArgumentException::class.java) { WorkspaceFiles.extract(root, "site.zip") }
            assertFalse(root.parentFile.resolve("escape.txt").exists())
            assertTrue(root.resolve("exports").listFiles()!!.isEmpty())
        } finally { root.deleteRecursively() }
    }
    @Test fun rejectsLinksAndOutsideWorkspace() {
        val root = Files.createTempDirectory("unpack").toFile()
        try {
            val target = zip(root, "x.txt" to "x")
            Files.createSymbolicLink(root.resolve("alias.zip").toPath(), target.toPath())
            assertThrows(IllegalArgumentException::class.java) { WorkspaceFiles.input(root, "alias.zip") }
            assertThrows(IllegalArgumentException::class.java) { WorkspaceFiles.input(root, "../outside") }
        } finally { root.deleteRecursively() }
    }
    @Test fun cancellationDoesNotPublishFolder() {
        val root = Files.createTempDirectory("unpack").toFile()
        try {
            zip(root, "data" to "hi")
            assertThrows(IllegalStateException::class.java) { WorkspaceFiles.extract(root, "site.zip") { false } }
            assertTrue(root.resolve("exports").listFiles()!!.isEmpty())
        } finally { root.deleteRecursively() }
    }
    @Test fun rejectsTruncatedZipWithoutPublishingOutput() {
        val root = Files.createTempDirectory("unpack").toFile()
        try {
            root.resolve("broken.zip").writeBytes(byteArrayOf(0x50, 0x4b, 0x03, 0x04))
            assertThrows(java.util.zip.ZipException::class.java) { WorkspaceFiles.extract(root, "broken.zip") }
            assertFalse(root.resolve("exports").exists())
        } finally { root.deleteRecursively() }
    }
    @Test fun rejectsCentralDirectoryNameMismatch() {
        val root = Files.createTempDirectory("unpack").toFile()
        try {
            val archive = zip(root, "good.txt" to "hello")
            val bytes = archive.readBytes()
            val signature = byteArrayOf(0x50, 0x4b, 0x01, 0x02)
            val central = (0..bytes.size - signature.size).first { i -> signature.indices.all { bytes[i + it] == signature[it] } }
            bytes[central + 46] = 'b'.code.toByte()
            archive.writeBytes(bytes)
            assertThrows(IllegalArgumentException::class.java) { WorkspaceFiles.extract(root, "site.zip") }
            assertTrue(root.resolve("exports").listFiles()!!.isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun temporaryCleanupDoesNotFollowSymlinkToExternalDirectory() {
        val root = Files.createTempDirectory("cleanup").toFile()
        try {
            val outside = root.resolve("keep").apply { mkdir() }
            val protected = outside.resolve("important.txt").apply { writeText("do not delete") }
            val temp = root.resolve("temporary").apply { mkdir() }
            Files.createSymbolicLink(temp.resolve("link").toPath(), outside.toPath())
            WorkspaceFiles.removeTemporaryTree(temp.toPath())
            assertEquals("do not delete", protected.readText())
            assertFalse(temp.exists())
        } finally { root.deleteRecursively() }
    }

}
