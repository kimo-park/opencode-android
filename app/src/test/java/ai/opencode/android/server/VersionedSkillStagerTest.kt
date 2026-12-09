package ai.opencode.android.server

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class VersionedSkillStagerTest {
    @Test fun stagesAndReusesMatchingSkillWithoutChangingOldRuntime() {
        val root = Files.createTempDirectory("skill-stage").toFile()
        try {
            val old = root.resolve("old-runtime/android-skills/android-tools/SKILL.md").apply { parentFile!!.mkdirs(); writeText("old skill") }
            val oldTest = root.resolve("skills/android-10/android-tools/SKILL.md").apply { parentFile!!.mkdirs(); writeText("old test skill") }
            val target = VersionedSkillStager.ensure(root.resolve("skills"), "new skill".toByteArray())
            assertEquals("new skill", target.resolve("android-tools/SKILL.md").readText())
            assertEquals(target, VersionedSkillStager.ensure(root.resolve("skills"), "new skill".toByteArray()))
            assertEquals("old skill", old.readText())
            assertEquals("old test skill", oldTest.readText())
        } finally { root.deleteRecursively() }
    }
    @Test fun refusesToOverwriteMismatchedSkill() {
        val root = Files.createTempDirectory("skill-stage").toFile()
        try {
            val target = VersionedSkillStager.ensure(root, "original".toByteArray())
            val replacement = VersionedSkillStager.ensure(root, "different".toByteArray())
            assertNotEquals(target, replacement)
            assertEquals("original", target.resolve("android-tools/SKILL.md").readText())
            assertEquals("different", replacement.resolve("android-tools/SKILL.md").readText())
            target.resolve("android-tools/SKILL.md").writeText("user-modified")
            assertThrows(IllegalStateException::class.java) { VersionedSkillStager.ensure(root, "original".toByteArray()) }
            assertEquals("user-modified", target.resolve("android-tools/SKILL.md").readText())
        } finally { root.deleteRecursively() }
    }
}
