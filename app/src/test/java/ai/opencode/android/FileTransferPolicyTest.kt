package ai.opencode.android

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class FileTransferPolicyTest {
    @Test fun emptyOrExtensionAcceptFallsBackToAllTypes() {
        assertArrayEquals(arrayOf("*/*"), FileTransferPolicy.mimeTypes(arrayOf("")))
        assertArrayEquals(arrayOf("*/*"), FileTransferPolicy.mimeTypes(arrayOf("image/*", ".pdf")))
        assertArrayEquals(arrayOf("image/*", "application/pdf"), FileTransferPolicy.mimeTypes(arrayOf(" IMAGE/*,application/pdf ", "image/*")))
    }

    @Test fun onlyAuthenticatedServerOriginMayReceiveCredentials() {
        assertTrue(FileTransferPolicy.localDownload("http://127.0.0.1:4096/a", 4096))
        assertFalse(FileTransferPolicy.localDownload("https://example.com/a", 4096))
        assertFalse(FileTransferPolicy.localDownload("http://127.0.0.1:4097/a", 4096))
        assertFalse(FileTransferPolicy.localDownload("http://evil@127.0.0.1:4096/a", 4096))
        assertFalse(FileTransferPolicy.localDownload("blob:http://127.0.0.1:4096/uuid", 4096))
    }

    @Test fun onlyExistingFilesUnderWorkspaceAreShareable() {
        val dir = Files.createTempDirectory("transfer-policy").toFile()
        try {
            val root = dir.resolve("workspace").apply { mkdirs() }
            val allowed = root.resolve("result.txt").apply { writeText("ok") }
            val outside = dir.resolve("secret.txt").apply { writeText("secret") }
            assertEquals(allowed.canonicalFile, FileTransferPolicy.workspaceFile(root, "result.txt"))
            assertNull(FileTransferPolicy.workspaceFile(root, "../secret.txt"))
            assertNull(FileTransferPolicy.workspaceFile(root, outside.absolutePath))
            assertNull(FileTransferPolicy.workspaceFile(root, "."))
            Files.createSymbolicLink(root.resolve("link").toPath(), outside.toPath())
            assertNull(FileTransferPolicy.workspaceFile(root, "link"))
        } finally { dir.deleteRecursively() }
    }
    @org.junit.Test fun trustedUiRequiresExactLoopbackAndPort() {
        org.junit.Assert.assertTrue(FileTransferPolicy.trustedUiOrigin("http://127.0.0.1:4096/#/session", 4096))
        for (bad in listOf("http://127.0.0.1:4097/", "http://localhost:4096/", "http://127.0.0.1.evil:4096/", "https://127.0.0.1:4096/", "http://user@127.0.0.1:4096/", "file:///tmp/test")) {
            org.junit.Assert.assertFalse(bad, FileTransferPolicy.trustedUiOrigin(bad, 4096))
        }
    }
    @Test fun permissionRequiresTrustedOriginAndVisiblePage() {
        val trusted = "http://127.0.0.1:4096/"
        assertTrue(FileTransferPolicy.trustedPermission(trusted, trusted + "#/session", 4096))
        assertFalse(FileTransferPolicy.trustedPermission("https://example.com", trusted, 4096))
        assertFalse(FileTransferPolicy.trustedPermission(trusted, "https://example.com", 4096))
        assertFalse(FileTransferPolicy.trustedPermission(trusted, null, 4096))
        assertFalse(FileTransferPolicy.trustedPermission("http://127.0.0.1:4097/", trusted, 4096))
        assertFalse(FileTransferPolicy.trustedPermission(trusted, trusted, 4097))
    }

}
