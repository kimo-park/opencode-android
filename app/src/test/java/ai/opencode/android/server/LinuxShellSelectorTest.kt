package ai.opencode.android.server

import org.junit.Assert.*
import org.junit.Test

class LinuxShellSelectorTest {
    private val shell = ServerEnv.LinuxShell("/shell", "/proot", "/loader", "/rootfs", "/tmp", "/work")

    @Test fun disabledDoesNotPrepareOrProbe() {
        val result = LinuxShellSelector.select(false, { error("must not prepare") }, { error("must not probe") })
        assertNull(result.shell)
        assertTrue(result.status.contains("off"))
    }
    @Test fun successfulProbeSelectsTheExactCandidate() {
        val result = LinuxShellSelector.select(true, { shell }, { LinuxGuestProbe.Result(it == shell, "test") })
        assertEquals(shell, result.shell)
        assertTrue(result.status.contains("not verified"))
    }
    @Test fun failedProbeOrPreparationFallsBackWithoutLeakingErrors() {
        val fail = LinuxShellSelector.select(true, { shell }, { LinuxGuestProbe.Result(false, "sensitive") })
        assertNull(fail.shell)
        assertFalse(fail.status.contains("sensitive"))
        val broken = LinuxShellSelector.select(true, { throw IllegalStateException("sensitive") }, { error("must not probe") })
        assertNull(broken.shell)
        assertFalse(broken.status.contains("sensitive"))
    }
}
