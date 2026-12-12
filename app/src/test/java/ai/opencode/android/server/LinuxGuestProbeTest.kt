package ai.opencode.android.server

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LinuxGuestProbeTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun fixture(body: String): ServerEnv.LinuxShell {
        val root = temporary.newFolder()
        val fake = File(root, "fake-proot").apply { writeText("#!/bin/sh\n$body\n"); setExecutable(true) }
        val loader = File(root, "loader").apply { writeText("fixture") }
        val fs = File(root, "rootfs").apply { mkdir() }
        val tmp = File(root, "tmp").apply { mkdir() }
        val workspace = File(root, "workspace").apply { mkdir() }
        return ServerEnv.LinuxShell("/unused", fake.path, loader.path, fs.path, tmp.path, workspace.path)
    }
    @Test fun successRequiresMarkerAndZeroExit() {
        val good = fixture("[ -z \"\$OPENCODE_PASSWORD\" ] || exit 5\nprintf 'opencode-linux-probe-ok'")
        assertTrue(LinuxGuestProbe.probe(good).ok)
        assertFalse(LinuxGuestProbe.probe(fixture("printf 'wrong'")).ok)
        assertFalse(LinuxGuestProbe.probe(fixture("printf 'opencode-linux-probe-ok'; exit 5")).ok)
    }
    @Test fun timeoutIsBoundedAndFailed() {
        val result = LinuxGuestProbe.probe(fixture("exec /bin/sleep 5"), timeoutSeconds = 1)
        assertFalse(result.ok)
        assertTrue(result.message.contains("timed out"))
    }
}
