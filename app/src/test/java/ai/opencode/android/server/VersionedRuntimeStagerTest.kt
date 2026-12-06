package ai.opencode.android.server

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class VersionedRuntimeStagerTest {
    @Test fun missingRuntimeDoesNotCountAsStaged() {
        val root = Files.createTempDirectory("new-runtime").toFile()
        try {
            assertFalse(VersionedRuntimeStager.existingRuntime(root.resolve("absent"), "v6"))
        } finally { root.deleteRecursively() }
    }

    @Test fun existingRuntimeIsNeverOverwrittenOnMismatch() {
        val root = Files.createTempDirectory("existing-runtime").toFile()
        try {
            root.resolve("STAGED_VERSION").writeText("v5")
            root.resolve(".git/config").apply { parentFile!!.mkdirs(); writeText("project data") }
            assertThrows(IllegalStateException::class.java) { VersionedRuntimeStager.existingRuntime(root, "v6") }
            assertEquals("project data", root.resolve(".git/config").readText())
        } finally { root.deleteRecursively() }
    }

    @Test fun completeMatchingRuntimeIsReusable() {
        val root = Files.createTempDirectory("matching-runtime").toFile()
        try {
            root.resolve("STAGED_VERSION").writeText("v6")
            root.resolve("server/index.js").apply { parentFile!!.mkdirs(); writeText("server") }
            root.resolve("android-skills/android-tools/SKILL.md").apply { parentFile!!.mkdirs(); writeText("skill") }
            assertTrue(VersionedRuntimeStager.existingRuntime(root, "v6"))
        } finally { root.deleteRecursively() }
    }

    @Test fun refusesSymlinkDestination() {
        val root = Files.createTempDirectory("linked-runtime").toFile()
        try {
            val target = root.resolve("target").apply { mkdirs() }
            val link = root.resolve("link").toPath()
            Files.createSymbolicLink(link, target.toPath())
            assertThrows(IllegalStateException::class.java) { VersionedRuntimeStager.existingRuntime(link.toFile(), "v6") }
        } finally { root.deleteRecursively() }
    }
}
