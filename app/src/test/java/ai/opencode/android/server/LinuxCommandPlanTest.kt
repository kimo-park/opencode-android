package ai.opencode.android.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class LinuxCommandPlanTest {
    private val input = LinuxCommandPlan.Input(
        proot = "/data/app/native/libproot.so",
        loader = "/data/app/native/libproot-loader.so",
        rootfs = "/data/user/0/app/files/linux/rootfs",
        temporary = "/data/user/0/app/files/linux/tmp",
        workspace = "/data/user/0/app/files/home/workspace",
        workingDirectory = "/data/user/0/app/files/home/workspace/my project",
        command = "printf '%s' 'one; two'",
    )

    @Test fun constructsExplicitArgumentsAndKeepsCommandIntact() {
        val plan = LinuxCommandPlan.build(input)
        assertEquals(input.proot, plan.argv.first())
        assertEquals(input.command, plan.argv.last())
        assertEquals(listOf("/bin/sh", "-c", input.command), plan.argv.takeLast(3))
        assertEquals("--cwd=${input.workingDirectory}", plan.argv[2])
        assertEquals("--bind=${input.workspace}:${input.workspace}", plan.argv[9])
        assertEquals(input.loader, plan.environment["PROOT_LOADER"])
        assertEquals(input.temporary, plan.environment["PROOT_TMP_DIR"])
        assertFalse(plan.environment.containsKey("LD_PRELOAD"))
    }

    @Test fun rejectsOutsideAndPrefixConfusion() {
        listOf("/etc", input.workspace + "-other", input.workspace + "/../secret").forEach {
            assertThrows(IllegalArgumentException::class.java) { LinuxCommandPlan.build(input.copy(workingDirectory = it)) }
        }
    }

    @Test fun rejectsInvalidPathAndCommands() {
        listOf("relative", "/", "/data//tmp", "/data/a:b", "/data/a\nfile").forEach {
            assertThrows(IllegalArgumentException::class.java) { LinuxCommandPlan.build(input.copy(rootfs = it)) }
        }
        listOf("", "bad\u0000command").forEach {
            assertThrows(IllegalArgumentException::class.java) { LinuxCommandPlan.build(input.copy(command = it)) }
        }
    }
}
