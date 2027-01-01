package ai.opencode.android.server

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class LinuxResolvGuardTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun missingSlotIsNoOp() {
        val target = File(temporary.newFolder(), "resolv.conf")
        assertNull(LinuxResolvGuard.ensureRegularFileSlot(target))
        assertFalse(Files.exists(target.toPath()))
    }
    @Test fun regularFileIsKept() {
        val dir = temporary.newFolder()
        val target = File(dir, "resolv.conf").apply { writeText("nameserver 192.0.2.1\n") }
        assertNull(LinuxResolvGuard.ensureRegularFileSlot(target))
        assertEquals("nameserver 192.0.2.1\n", target.readText())
    }
    @Test fun symlinkIsRemovedAndTargetPreserved() {
        val dir = temporary.newFolder()
        val real = File(dir, "real.conf").apply { writeText("keep") }
        val target = File(dir, "resolv.conf")
        Files.createSymbolicLink(target.toPath(), real.toPath())
        assertNull(LinuxResolvGuard.ensureRegularFileSlot(target))
        assertFalse(Files.exists(target.toPath()))
        assertEquals("keep", real.readText())
    }
    @Test fun emptyDirectoryIsRemoved() {
        val dir = temporary.newFolder()
        val target = File(dir, "resolv.conf").apply { mkdir() }
        assertNull(LinuxResolvGuard.ensureRegularFileSlot(target))
        assertFalse(Files.exists(target.toPath()))
    }
    @Test fun nonEmptyDirectoryIsRenamedAsideWithContent() {
        val dir = temporary.newFolder()
        val target = File(dir, "resolv.conf").apply { mkdir() }
        File(target, "inner.txt").writeText("precious")
        val aside = LinuxResolvGuard.ensureRegularFileSlot(target)
        assertNotNull(aside)
        assertFalse(Files.exists(target.toPath()))
        assertEquals("precious", File(aside, "inner.txt").readText())
    }
}
