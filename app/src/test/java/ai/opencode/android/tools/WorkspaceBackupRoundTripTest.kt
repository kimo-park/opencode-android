package ai.opencode.android.tools

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class WorkspaceBackupRoundTripTest {
    @Test fun archiveAndExtractRoundTripWithoutChangingOriginals() {
        val root = Files.createTempDirectory("backup-roundtrip").toFile()
        try {
            val project = root.resolve("project").apply { mkdirs() }
            project.resolve("nested").mkdirs()
            val binary = ByteArray(131_073) { (it * 131).toByte() }
            project.resolve("nested/data.bin").writeBytes(binary)
            project.resolve("index.html").writeText("<h1>سلام café</h1>")
            project.resolve(".secret").writeText("do not include")
            project.resolve("empty").mkdir()
            val original = project.resolve("index.html").readBytes()
            val backup = WorkspaceArchive.create(root, "project", "test", false)
            val restored = WorkspaceFiles.extract(root, backup.file.relativeTo(root).path)
            assertEquals(2, restored.files)
            assertArrayEquals(binary, restored.directory.resolve("nested/data.bin").readBytes())
            assertArrayEquals(original, restored.directory.resolve("index.html").readBytes())
            assertFalse(restored.directory.resolve(".secret").exists())
            assertFalse(restored.directory.resolve("empty").exists())
            assertArrayEquals(binary, project.resolve("nested/data.bin").readBytes())
            assertEquals("do not include", project.resolve(".secret").readText())
            assertTrue(backup.file.isFile)
        } finally { root.deleteRecursively() }
    }

    @Test fun explicitlyIncludedHiddenFilesRoundTrip() {
        val root = Files.createTempDirectory("backup-hidden").toFile()
        try {
            val project = root.resolve("project").apply { mkdirs() }
            project.resolve(".config").mkdir()
            project.resolve(".config/settings").writeText("value")
            val backup = WorkspaceArchive.create(root, "project", "test", true)
            val restored = WorkspaceFiles.extract(root, backup.file.relativeTo(root).path)
            assertEquals("value", restored.directory.resolve(".config/settings").readText())
        } finally { root.deleteRecursively() }
    }

    @Test fun rejectsBackslashNameRatherThanCreatingAnUnextractableArchive() {
        val root = Files.createTempDirectory("backup-invalid-name").toFile()
        try {
            val project = root.resolve("project").apply { mkdirs() }
            val original = project.resolve("wrong\\name.txt").apply { writeText("keep") }
            assertThrows(IllegalArgumentException::class.java) { WorkspaceArchive.create(root, "project", "test", false) }
            assertEquals("keep", original.readText())
            assertTrue(root.resolve("exports").listFiles()!!.isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun rejectsExcessiveDepthRatherThanCreatingAnUnextractableArchive() {
        val root = Files.createTempDirectory("backup-invalid-depth").toFile()
        try {
            val project = root.resolve("project").apply { mkdirs() }
            var dir = project
            repeat(64) { dir = dir.resolve("x").apply { mkdir() } }
            val original = dir.resolve("last.txt").apply { writeText("keep") }
            assertThrows(IllegalArgumentException::class.java) { WorkspaceArchive.create(root, "project", "test", false) }
            assertEquals("keep", original.readText())
            assertTrue(root.resolve("exports").listFiles()!!.isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun corruptFileDoesNotPublishRestoredOutput() {
        val root = Files.createTempDirectory("backup-corrupt").toFile()
        try {
            val source = root.resolve("original.zip")
            val body = "original content".toByteArray()
            val crc = java.util.zip.CRC32().apply { update(body) }
            java.util.zip.ZipOutputStream(source.outputStream()).use { zip ->
                val entry = java.util.zip.ZipEntry("file.txt").apply {
                    method = java.util.zip.ZipEntry.STORED
                    size = body.size.toLong(); compressedSize = size; this.crc = crc.value
                }
                zip.putNextEntry(entry); zip.write(body); zip.closeEntry()
            }
            val bytes = source.readBytes()
            val start = bytes.indexOfSlice(body)
            assertTrue(start >= 0)
            bytes[start] = (bytes[start].toInt() xor 1).toByte()
            source.writeBytes(bytes)
            assertThrows(java.util.zip.ZipException::class.java) { WorkspaceFiles.extract(root, source.name) }
            assertTrue(root.resolve("exports").listFiles()!!.isEmpty())
            assertArrayEquals(bytes, source.readBytes())
        } finally { root.deleteRecursively() }
    }

    private fun ByteArray.indexOfSlice(needle: ByteArray): Int =
        (0..size - needle.size).firstOrNull { start -> needle.indices.all { this[start + it] == needle[it] } } ?: -1

    @Test fun refusesArchiveWithMoreFilesThanExtractorAccepts() {
        val root = Files.createTempDirectory("backup-entry-limit").toFile()
        try {
            val project = root.resolve("project").apply { mkdirs() }
            repeat(WorkspaceZipPaths.MAX_ENTRIES + 1) { project.resolve("f$it").writeText("") }
            assertThrows(IllegalArgumentException::class.java) { WorkspaceArchive.create(root, "project", "test", false) }
            assertTrue(project.resolve("f0").isFile)
            assertTrue(root.resolve("exports").listFiles()!!.isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun sharedPathRulesCoverExtractionLimits() {
        assertEquals(listOf("a", "b"), WorkspaceZipPaths.parts("a/b"))
        assertEquals(64, WorkspaceZipPaths.parts(List(64) { "a" }.joinToString("/")).size)
        for (path in listOf("/abs", "a/../b", "a//b", "a\\b", "a\u0000b", "x".repeat(256), List(65) { "x" }.joinToString("/"), List(5) { "x".repeat(205) }.joinToString("/"))) {
            assertThrows(IllegalArgumentException::class.java) { WorkspaceZipPaths.parts(path) }
        }
    }
}
