package ai.opencode.android.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class ServerControllerTest {
    @Test
    fun persistentPtyUsesPrivateTemporaryDirectoryForSockets() {
        val environment = mutableMapOf<String, String>()
        val temporaryDirectory = File("/data/user/10/ai.opencode.android/files/tmp")
        configurePtySocketDirectory(environment, temporaryDirectory)
        assertEquals(temporaryDirectory.absolutePath, environment["OPENCODE_PTY_SOCKET_DIR"])
    }

    @Test
    fun workingDirectoryContainsServerEntryAndUiArchive() {
        val entry = File("/data/user/0/app/files/runtime/server/index.js")
        assertEquals(File("/data/user/0/app/files/runtime/server"), serverWorkingDirectory(entry))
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
