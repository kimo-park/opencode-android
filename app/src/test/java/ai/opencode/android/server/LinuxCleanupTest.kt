package ai.opencode.android.server

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class LinuxCleanupTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun layout(): Pair<File, File> {
        val root = temporary.newFolder()
        val files = File(root, "files").apply { mkdir() }
        val tmp = File(files, "linux-userland/tmp").apply { mkdirs() }
        File(tmp, "a.txt").writeBytes(ByteArray(100))
        val sub = File(tmp, "sub").apply { mkdir() }
        File(sub, "b.txt").writeBytes(ByteArray(50))
        Files.createSymbolicLink(File(tmp, "link").toPath(), File(tmp, "a.txt").toPath())
        val outside = File(root, "outside").apply { mkdir() }
        val sentinel = File(outside, "sentinel.txt").apply { writeText("keep me") }
        Files.createSymbolicLink(File(tmp, "dirlink").toPath(), outside.toPath())
        val archives = File(files, "linux-userland/rootfs/var/cache/apt/archives").apply { mkdirs() }
        File(archives, "pkg.deb").writeBytes(ByteArray(200))
        return files to sentinel
    }

    @Test fun previewCountsOnlyManagedTargets() {
        val (files, _) = layout()
        val preview = LinuxCleanup.preview(files)
        assertEquals(150L, preview.tmpBytes)
        assertEquals(4, preview.tmpFiles)
        assertEquals(200L, preview.aptBytes)
        assertEquals(1, preview.aptFiles)
        assertEquals(350L, preview.totalBytes)
    }

    @Test fun cleanRemovesContentsWithoutFollowingSymlinksOrTouchingOutside() {
        val (files, sentinel) = layout()
        val result = LinuxCleanup.clean(files)
        assertEquals(350L, result.deletedBytes)
        assertEquals(5, result.deletedFiles)
        assertEquals(0, result.failures)
        val tmp = File(files, "linux-userland/tmp")
        assertTrue(tmp.isDirectory)
        assertEquals(0, tmp.listFiles()?.size ?: 0)
        val archives = File(files, "linux-userland/rootfs/var/cache/apt/archives")
        assertTrue(archives.isDirectory)
        assertEquals(0, archives.listFiles()?.size ?: 0)
        assertEquals("keep me", sentinel.readText())
        val again = LinuxCleanup.preview(files)
        assertEquals(0L, again.totalBytes)
        assertEquals(0, again.totalFiles)
    }

    @Test fun missingUserlandIsZeroPreviewAndNoOp() {
        val files = temporary.newFolder()
        val preview = LinuxCleanup.preview(files)
        assertEquals(0L, preview.totalBytes)
        assertEquals(0, preview.totalFiles)
        val result = LinuxCleanup.clean(files)
        assertEquals(0, result.deletedFiles)
        assertEquals(0, result.failures)
    }
}
