package ai.opencode.android.tools

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.zip.ZipFile

class WorkspaceArchiveTest {
    @Test fun producesZipSkipsHiddenAndExportsWithoutChangingOriginals() {
        val root = Files.createTempDirectory("archive-test").toFile()
        try {
            val source = root.resolve("site").apply { mkdirs() }
            source.resolve("index.html").writeText("hello")
            source.resolve("style.css").writeText("a{}")
            source.resolve("main.js").writeText("x()")
            source.resolve(".secret").writeText("private")
            root.resolve("exports").mkdirs(); root.resolve("exports/old.zip").writeText("keep")
            val result = WorkspaceArchive.create(root, "site", "shop", false)
            assertEquals(3, result.entries)
            ZipFile(result.file).use { z -> assertEquals(setOf("index.html", "style.css", "main.js"), z.entries().asSequence().map { it.name }.toSet()) }
            assertEquals("private", source.resolve(".secret").readText())
            assertEquals("keep", root.resolve("exports/old.zip").readText())
        } finally { root.deleteRecursively() }
    }
    @Test fun explicitHiddenAndUniqueNames() {
        val root = Files.createTempDirectory("archive-test").toFile()
        try {
            root.resolve(".hidden").writeText("yes")
            val a = WorkspaceArchive.create(root, ".", "project", true)
            val b = WorkspaceArchive.create(root, ".", "project", true)
            assertNotEquals(a.file.name, b.file.name)
            ZipFile(b.file).use { z -> assertNotNull(z.getEntry(".hidden")); assertNull(z.getEntry("exports/" + a.file.name)) }
        } finally { root.deleteRecursively() }
    }
    @Test fun rejectsTraversalAndBadName() {
        val root = Files.createTempDirectory("archive-test").toFile()
        try {
            assertThrows(IllegalArgumentException::class.java) { WorkspaceArchive.create(root, "../outside", null, false) }
            assertThrows(IllegalArgumentException::class.java) { WorkspaceArchive.create(root, ".", "../oops", false) }
        } finally { root.deleteRecursively() }
    }
    @Test fun rejectsSymlinksAndLeavesNoPartialFiles() {
        val root = Files.createTempDirectory("archive-test").toFile()
        try {
            root.resolve("site").mkdirs()
            Files.createSymbolicLink(root.resolve("site/link").toPath(), root.toPath())
            assertThrows(IllegalArgumentException::class.java) { WorkspaceArchive.create(root, "site", null, true) }
            assertTrue(root.resolve("exports").listFiles()!!.isEmpty())
        } finally { root.deleteRecursively() }
    }
    @Test fun rejectsInputAndOutputCapsWithoutChangingExistingFiles() {
        val root = Files.createTempDirectory("archive-test").toFile()
        try {
            root.resolve("input.txt").writeText("1234567890")
            assertThrows(IllegalArgumentException::class.java) { WorkspaceArchive.create(root, "input.txt", null, false, WorkspaceArchive.Limits(inputBytes = 3)) }
            assertThrows(IllegalArgumentException::class.java) { WorkspaceArchive.create(root, "input.txt", null, false, WorkspaceArchive.Limits(outputBytes = 10)) }
            assertEquals("1234567890", root.resolve("input.txt").readText())
            assertTrue(root.resolve("exports").listFiles()!!.isEmpty())
        } finally { root.deleteRecursively() }
    }
}
