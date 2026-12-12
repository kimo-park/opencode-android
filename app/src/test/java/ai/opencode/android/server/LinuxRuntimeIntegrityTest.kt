package ai.opencode.android.server

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class LinuxRuntimeIntegrityTest {
    @get:Rule val temp = TemporaryFolder()
    private fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    @Test fun verifiesContentsAndDetectsChanges() {
        val dir = temp.newFolder()
        val file = File(dir, "libsample.so").apply { writeText("binary fixture") }
        val expected = mapOf(file.name to hash("binary fixture"))
        assertTrue(LinuxRuntimeIntegrity.verify(dir, expected))
        file.writeText("changed")
        assertFalse(LinuxRuntimeIntegrity.verify(dir, expected))
        assertFalse(LinuxRuntimeIntegrity.verify(dir, emptyMap()))
        assertFalse(LinuxRuntimeIntegrity.verify(dir, mapOf("missing" to hash("x"))))
    }

    @Test fun rejectsSymlinksAndPathTraversal() {
        val dir = temp.newFolder()
        val file = File(dir, "other").apply { writeText("fixture") }
        Files.createSymbolicLink(File(dir, "libsample.so").toPath(), file.toPath())
        assertFalse(LinuxRuntimeIntegrity.verify(dir, mapOf("libsample.so" to hash("fixture"))))
        assertFalse(LinuxRuntimeIntegrity.verify(dir, mapOf("../other" to hash("fixture"))))
        assertFalse(LinuxRuntimeIntegrity.verify(dir, mapOf("other" to "invalid")))
    }
}
