package ai.opencode.android.server

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class LinuxShellPathsTest {
    @get:Rule val temporary = TemporaryFolder()
    private data class Layout(val files: File, val native: File, val workspace: File)
    private fun layout(): Layout {
        val root = temporary.newFolder()
        val files = File(root, "files").apply { mkdir() }
        val native = File(root, "native").apply { mkdir() }
        listOf("liboclinuxshell.so", "libproot.so", "libproot-loader.so").forEach { File(native, it).writeText("fixture") }
        File(files, "linux-userland/rootfs").mkdirs()
        File(files, "linux-userland/rootfs/.opencode-rootfs").writeText("fixture")
        val workspace = File(files, "workspace").apply { mkdir() }
        return Layout(files, native, workspace)
    }
    @Test fun preparesIdempotentNamedShellAndRuntimePaths() {
        val p = layout()
        val first = LinuxShellPaths.prepare(p.files, p.native, p.workspace)
        assertTrue(Files.isSymbolicLink(File(first.launcher).toPath()))
        assertEquals(File(p.native, "liboclinuxshell.so").absoluteFile.toPath(), Files.readSymbolicLink(File(first.launcher).toPath()))
        assertEquals(first, LinuxShellPaths.prepare(p.files, p.native, p.workspace))
        assertEquals(p.workspace.absolutePath, first.workspace)
    }
    @Test fun doesNotReplaceUnexpectedShell() {
        val p = layout()
        val result = LinuxShellPaths.prepare(p.files, p.native, p.workspace)
        val link = File(result.launcher).toPath()
        Files.delete(link)
        Files.write(link, "keep".toByteArray())
        assertThrows(IllegalStateException::class.java) { LinuxShellPaths.prepare(p.files, p.native, p.workspace) }
        assertEquals("keep", link.toFile().readText())
    }
    @Test fun rejectsSymlinkedManagedDirectoryAndMissingPayload() {
        val p = layout()
        Files.createSymbolicLink(File(p.files, "linux-shell").toPath(), temporary.newFolder().toPath())
        assertThrows(IllegalArgumentException::class.java) { LinuxShellPaths.prepare(p.files, p.native, p.workspace) }
        File(p.native, "libproot.so").delete()
        assertThrows(IllegalArgumentException::class.java) { LinuxShellPaths.prepare(p.files, p.native, p.workspace) }
    }
}
