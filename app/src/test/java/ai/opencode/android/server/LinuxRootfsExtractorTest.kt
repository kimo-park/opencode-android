package ai.opencode.android.server

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.GZIPOutputStream

class LinuxRootfsExtractorTest {
    @get:Rule val temporary = TemporaryFolder()
    private data class Item(val name: String, val contents: String = "", val type: Byte = '0'.code.toByte(), val target: String = "")

    private fun archive(vararg items: Item): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { gzip ->
            TarArchiveOutputStream(gzip).use { tar ->
                for (item in items) {
                    val entry = TarArchiveEntry(item.name, item.type, true)
                    if (item.type == '0'.code.toByte()) entry.size = item.contents.toByteArray().size.toLong()
                    if (item.target.isNotEmpty()) entry.linkName = item.target
                    entry.mode = if (item.type == '5'.code.toByte()) 493 else 420
                    tar.putArchiveEntry(entry)
                    if (entry.isFile) tar.write(item.contents.toByteArray())
                    tar.closeArchiveEntry()
                }
                tar.finish()
            }
        }
        return out.toByteArray()
    }
    private fun extract(vararg items: Item) = LinuxRootfsExtractor.extract(
        ByteArrayInputStream(archive(*items)), temporary.newFolder().toPath(),
    )
    @Test fun extractsFilesAndLinksWithoutHostAbsoluteSymlinks() {
        val root = temporary.newFolder().toPath()
        val data = archive(Item("usr/bin/test", "abc"), Item("hard", type = '1'.code.toByte(), target = "usr/bin/test"),
            Item("bin", type = '2'.code.toByte(), target = "/usr/bin"))
        val result = LinuxRootfsExtractor.extract(ByteArrayInputStream(data), root)
        assertEquals(3, result.entries)
        assertEquals(6L, result.bytes) // Includes the independent hardlink copy.
        assertEquals("abc", root.resolve("bin/test").toFile().readText())
        assertEquals("abc", root.resolve("hard").toFile().readText())
        assertFalse(Files.isSameFile(root.resolve("hard"), root.resolve("usr/bin/test")))
        assertEquals(Files.getPosixFilePermissions(root.resolve("usr/bin/test")), Files.getPosixFilePermissions(root.resolve("hard")))
        assertFalse(Files.readSymbolicLink(root.resolve("bin")).isAbsolute)
    }
    @Test fun rejectsArchiveTraversalAndLinkEscapes() {
        listOf(Item("../escape", "bad"), Item("/absolute", "bad"),
            Item("link", type = '2'.code.toByte(), target = "../../escape"),
            Item("link", type = '1'.code.toByte(), target = "../escape")).forEach { item ->
            assertThrows(Exception::class.java) { extract(item) }
        }
    }
    @Test fun rejectsDuplicatesConflictsAndSpecialFiles() {
        assertThrows(Exception::class.java) { extract(Item("a", "1"), Item("a", "2")) }
        assertThrows(Exception::class.java) { extract(Item("parent", type = '2'.code.toByte(), target = "/tmp"), Item("parent/file", "x")) }
        assertThrows(Exception::class.java) { extract(Item("device", type = '3'.code.toByte())) }
    }
    @Test fun cancellationDoesNotReportSuccess() {
        val root = temporary.newFolder().toPath()
        assertThrows(IllegalStateException::class.java) {
            LinuxRootfsExtractor.extract(ByteArrayInputStream(archive(Item("a", "text"))), root) { false }
        }
    }
    @Test fun verifiedUbuntuFixture() {
        val file = System.getenv("OC_ROOTFS_FIXTURE")
        assumeTrue(file != null && Files.isRegularFile(java.nio.file.Paths.get(file)))
        val root = temporary.newFolder().toPath()
        Files.newInputStream(java.nio.file.Paths.get(file!!)).use { LinuxRootfsExtractor.extract(it, root) }
        assertTrue(Files.isRegularFile(root.resolve("usr/bin/bash")))
        assertTrue(Files.isSymbolicLink(root.resolve("bin")))
        assertTrue(Files.isRegularFile(root.resolve("bin/sh")))
        assertTrue(Files.isRegularFile(root.resolve("usr/bin/apt")))
        for ((copy, target) in listOf("usr/bin/perl5.38.2" to "usr/bin/perl", "usr/bin/uncompress" to "usr/bin/gunzip")) {
            assertArrayEquals(Files.readAllBytes(root.resolve(target)), Files.readAllBytes(root.resolve(copy)))
            assertFalse(Files.isSameFile(root.resolve(target), root.resolve(copy)))
            assertEquals(Files.getPosixFilePermissions(root.resolve(target)), Files.getPosixFilePermissions(root.resolve(copy)))
        }
    }
}
