package ai.opencode.android.server

import org.junit.Assert.*
import org.junit.Test

class LinuxShellSelectorTest {
    private val shell = ServerEnv.LinuxShell("/shell", "/proot", "/loader", "/rootfs", "/tmp", "/work")

    @Test fun disabledDoesNotPrepareOrProbe() {
        val result = LinuxShellSelector.select(false, { error("must not prepare") }, { error("must not probe") })
        assertNull(result.shell)
        assertNull(result.reason)
        assertTrue(result.status.contains("off"))
    }
    @Test fun successfulProbeSelectsTheExactCandidate() {
        val result = LinuxShellSelector.select(true, { shell }, { LinuxGuestProbe.Result(it == shell, "test") })
        assertEquals(shell, result.shell)
        assertNull(result.reason)
        assertTrue(result.status.contains("not verified"))
    }
    @Test fun failedProbeSurfacesSanitizedReason() {
        val fail = LinuxShellSelector.select(true, { shell }, {
            LinuxGuestProbe.Result(false, "guest failed at /data/app/~~x/ai.opencode.android-1/base.apk\nsecond line")
        })
        assertNull(fail.shell)
        assertTrue(fail.status.contains("guest failed at <path>"))
        assertFalse(fail.status.contains("/data/app"))
        assertFalse(fail.status.contains("second line"))
        assertEquals("guest failed at <path>", fail.reason)
    }
    @Test fun preparationFailureSurfacesSanitizedReasonWithoutPaths() {
        val broken = LinuxShellSelector.select(true, {
            throw IllegalStateException("missing component in /data/user/0/ai.opencode.android/files/lib.so")
        }, { error("must not probe") })
        assertNull(broken.shell)
        assertTrue(broken.status.contains("missing component in <path>"))
        assertFalse(broken.status.contains("/data/user"))
        assertEquals("missing component in <path>", broken.reason)
    }
    @Test fun sanitizeReasonBoundsLengthAndHandlesBlank() {
        assertEquals("unknown error", LinuxShellSelector.sanitizeReason(null))
        assertEquals("unknown error", LinuxShellSelector.sanitizeReason("  "))
        assertEquals("unknown error", LinuxShellSelector.sanitizeReason("\u0001\u0002"))
        val long = LinuxShellSelector.sanitizeReason("x".repeat(500))
        assertTrue(long.length <= 140)
        assertTrue(long.endsWith("..."))
    }
}
