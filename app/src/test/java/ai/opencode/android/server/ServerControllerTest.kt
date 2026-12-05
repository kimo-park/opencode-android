package ai.opencode.android.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ServerControllerTest {
    @Test
    fun bundledGitGetsAnIdempotentNamedLinkAndExecPath() {
        val root = Files.createTempDirectory("bundled-git").toFile()
        try {
            val binary = root.resolve("native/libocgit.so").apply { parentFile!!.mkdirs(); writeText("binary") }
            val bin = prepareBundledGitCommand(root, binary)
            assertEquals(bin, prepareBundledGitCommand(root, binary))
            assertTrue(Files.isSymbolicLink(bin.resolve("git").toPath()))
            assertEquals(binary.absoluteFile.toPath(), Files.readSymbolicLink(bin.resolve("git").toPath()))
            val environment = mutableMapOf("PATH" to "/system/bin")
            configureBundledGitCommand(environment, bin)
            assertEquals("${bin.absolutePath}:/system/bin", environment["PATH"])
            assertEquals(bin.absolutePath, environment["GIT_EXEC_PATH"])
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun bundledGitNeverReplacesUnexpectedFilesAndHandlesChangedNativePath() {
        val root = Files.createTempDirectory("bundled-git").toFile()
        try {
            val old = root.resolve("old/libocgit.so").apply { parentFile!!.mkdirs(); writeText("old") }
            val new = root.resolve("new/libocgit.so").apply { parentFile!!.mkdirs(); writeText("new") }
            val oldBin = prepareBundledGitCommand(root, old)
            val link = oldBin.resolve("git").toPath()
            Files.delete(link)
            link.toFile().writeText("keep user data")
            assertThrows(IllegalStateException::class.java) { prepareBundledGitCommand(root, old) }
            assertEquals("keep user data", link.toFile().readText())
            val newBin = prepareBundledGitCommand(root, new)
            assertTrue(oldBin != newBin)
            assertEquals(new.absoluteFile.toPath(), Files.readSymbolicLink(newBin.resolve("git").toPath()))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun persistentPtyUsesPrivateTemporaryDirectoryForSockets() {
        val environment = mutableMapOf<String, String>()
        val temporaryDirectory = File("/data/user/10/ai.opencode.android/files/tmp")
        configurePtySocketDirectory(environment, temporaryDirectory)
        assertEquals(temporaryDirectory.absolutePath, environment["OPENCODE_PTY_SOCKET_DIR"])
    }

    @Test
    fun workingDirectoryIsSeparateFromRuntime() {
        val home = File("/data/user/0/app/files/home")
        assertEquals(File("/data/user/0/app/files/home/workspace"), serverWorkingDirectory(home))
    }

    @Test
    fun uiHealthRequiresHtmlAndHttp200() {
        assertNull(uiResponseError(200, "text/html; charset=utf-8"))
        assertNull(uiResponseError(200, "TEXT/HTML"))
        assertEquals("UI returned HTTP 500", uiResponseError(500, "text/html"))
        assertEquals("UI returned HTTP 401", uiResponseError(401, "application/json"))
        assertEquals("UI returned unexpected content type: application/json", uiResponseError(200, "application/json"))
        assertEquals("UI returned unexpected content type: none", uiResponseError(200, null))
    }
}
