package ai.opencode.android.tools

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class WorkspaceZipInspectorTest {
    private fun zip(root: java.io.File, vararg files: Pair<String, String>): java.io.File = root.resolve("test.zip").apply {
        ZipOutputStream(outputStream()).use { out ->
            files.forEach { (name, body) -> out.putNextEntry(ZipEntry(name)); out.write(body.toByteArray()); out.closeEntry() }
        }
    }

    @Test fun listsAndPagesEntriesWithoutExtracting() {
        val root = Files.createTempDirectory("inspect-zip").toFile()
        try {
            val archive = zip(root, "one.txt" to "one", "dir/two.txt" to "two", "../bad.txt" to "bad")
            val before = archive.readBytes()
            val page = WorkspaceZipInspector.inspect(root, archive.name, 1, 2, false)
            assertEquals(3, page.entries); assertEquals(3, page.files); assertEquals(1, page.unsafePaths)
            assertEquals(listOf("dir/two.txt", "../bad.txt"), page.items.map { it.name })
            assertFalse(page.items[1].pathAccepted); assertFalse(page.verified); assertNull(page.verifiedBytes)
            assertArrayEquals(before, archive.readBytes()); assertFalse(root.resolve("exports").exists())
        } finally { root.deleteRecursively() }
    }

    @Test fun truncatesLongNamesWithoutSplittingUnicode() {
        val root = Files.createTempDirectory("inspect-zip").toFile()
        try {
            zip(root, ("a".repeat(511) + "😀.txt") to "")
            val item = WorkspaceZipInspector.inspect(root, "test.zip", 0, 1, false).items.single()
            assertTrue(item.nameTruncated); assertEquals(511, item.name.length)
            assertFalse(item.name.last().isHighSurrogate()); assertFalse(item.pathAccepted)
            assertTrue(WorkspaceZipInspector.inspect(root, "test.zip", Int.MAX_VALUE, 1, false).items.isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun verifiesContentsAndDetectsDirectoryConflicts() {
        val root = Files.createTempDirectory("inspect-zip").toFile()
        try {
            zip(root, "good.txt" to "hello", "folder/" to "", "folder/child" to "123", "folder" to "file")
            val result = WorkspaceZipInspector.inspect(root, "test.zip", 0, 50, true)
            assertTrue(result.verified); assertEquals(12L, result.verifiedBytes)
            assertTrue(result.pathConflicts >= 1); assertEquals(0, result.unsafePaths)
            assertFalse(root.resolve("exports").exists())
        } finally { root.deleteRecursively() }
    }

    @Test fun reportsDirectoriesContainingData() {
        val root = Files.createTempDirectory("inspect-zip").toFile()
        try {
            zip(root, "dir/" to "not empty")
            val result = WorkspaceZipInspector.inspect(root, "test.zip", 0, 20, true)
            assertEquals(1, result.directoriesWithData); assertEquals(9L, result.verifiedBytes)
        } finally { root.deleteRecursively() }
    }

    @Test fun detectsCorruptBytesOnVerification() {
        val root = Files.createTempDirectory("inspect-zip").toFile()
        try {
            val body = "original data".toByteArray()
            val file = root.resolve("test.zip")
            ZipOutputStream(file.outputStream()).use { out ->
                val crc = CRC32().apply { update(body) }
                val entry = ZipEntry("stored").apply { method = ZipEntry.STORED; size = body.size.toLong(); compressedSize = size; this.crc = crc.value }
                out.putNextEntry(entry); out.write(body); out.closeEntry()
            }
            val bytes = file.readBytes(); val position = (0..bytes.size - body.size).first { i -> body.indices.all { bytes[i + it] == body[it] } }
            bytes[position] = (bytes[position].toInt() xor 1).toByte(); file.writeBytes(bytes)
            assertFalse(WorkspaceZipInspector.inspect(root, file.name, 0, 50, false).verified)
            assertThrows(java.util.zip.ZipException::class.java) { WorkspaceZipInspector.inspect(root, file.name, 0, 50, true) }
            assertArrayEquals(bytes, file.readBytes())
        } finally { root.deleteRecursively() }
    }

    @Test fun detectsCentralDirectoryMismatch() {
        val root = Files.createTempDirectory("inspect-zip").toFile()
        try {
            val file = zip(root, "good.txt" to "hello"); val bytes = file.readBytes()
            val sig = byteArrayOf(0x50, 0x4b, 0x01, 0x02)
            val central = (0..bytes.size - sig.size).first { i -> sig.indices.all { bytes[i + it] == sig[it] } }
            bytes[central + 46] = 'b'.code.toByte(); file.writeBytes(bytes)
            assertEquals("bood.txt", WorkspaceZipInspector.inspect(root, file.name, 0, 50, false).items.single().name)
            assertThrows(IllegalArgumentException::class.java) { WorkspaceZipInspector.inspect(root, file.name, 0, 50, true) }
        } finally { root.deleteRecursively() }
    }

    @Test fun blocksConcurrentInspectionsAndReleasesSlotAfterCompletion() {
        val root = Files.createTempDirectory("inspect-zip").toFile()
        val pool = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            zip(root, "file.txt" to "hi")
            val entered = java.util.concurrent.CountDownLatch(1)
            val release = java.util.concurrent.CountDownLatch(1)
            val first = pool.submit<WorkspaceZipInspector.Result> {
                WorkspaceZipInspector.inspect(root, "test.zip", 0, 50, false) {
                    entered.countDown(); release.await(5, java.util.concurrent.TimeUnit.SECONDS); true
                }
            }
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            try { assertThrows(IllegalStateException::class.java) { WorkspaceZipInspector.inspect(root, "test.zip", 0, 50, false) } }
            finally { release.countDown() }
            assertEquals(1, first.get(5, java.util.concurrent.TimeUnit.SECONDS).entries)
            assertEquals(1, WorkspaceZipInspector.inspect(root, "test.zip", 0, 50, false).entries)
        } finally { pool.shutdownNow(); root.deleteRecursively() }
    }

    @Test fun boundsVerificationAndHandlesCancellation() {
        val root = Files.createTempDirectory("inspect-zip").toFile()
        try {
            val file = zip(root, "file.txt" to "hi")
            assertThrows(IllegalArgumentException::class.java) { WorkspaceZipInspector.inspect(root, file.name, -1, 50, false) }
            assertThrows(IllegalArgumentException::class.java) { WorkspaceZipInspector.inspect(root, file.name, 0, 101, false) }
            assertThrows(IllegalStateException::class.java) { WorkspaceZipInspector.inspect(root, file.name, 0, 50, true) { false } }
            val bytes = file.readBytes(); val sig = byteArrayOf(0x50, 0x4b, 0x01, 0x02)
            val central = (0..bytes.size - sig.size).first { i -> sig.indices.all { bytes[i + it] == sig[it] } }
            val large = 200 * 1024 * 1024 + 1
            for (i in 0..3) bytes[central + 24 + i] = (large ushr (8 * i)).toByte()
            file.writeBytes(bytes)
            assertEquals(large.toLong(), WorkspaceZipInspector.inspect(root, file.name, 0, 50, false).declaredBytes)
            assertThrows(IllegalArgumentException::class.java) { WorkspaceZipInspector.inspect(root, file.name, 0, 50, true) }
        } finally { root.deleteRecursively() }
    }
}
