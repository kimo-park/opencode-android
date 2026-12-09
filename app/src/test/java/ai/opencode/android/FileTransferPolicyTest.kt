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

    @Test fun saveMimeMustBeConcreteAndFreeOfHeaderParameters() {
        assertEquals("text/html", FileTransferPolicy.downloadMimeType(" Text/HTML; charset=utf-8"))
        assertEquals("application/vnd.example+json", FileTransferPolicy.downloadMimeType("application/vnd.example+json"))
        for (raw in listOf("*/*", "image/*", "text", "text /plain", "text/plain\ninvalid", "text/", "application/" + "x".repeat(150))) {
            assertNull(raw, FileTransferPolicy.downloadMimeType(raw))
        }
        assertNull(FileTransferPolicy.downloadMimeType(null))
    }

    @Test fun detectsShortOrLongIdentityResponsesWhenLengthIsKnown() {
        assertTrue(FileTransferPolicy.downloadLengthMatches(5, 5, null))
        assertFalse(FileTransferPolicy.downloadLengthMatches(5, 4, "identity"))
        assertFalse(FileTransferPolicy.downloadLengthMatches(5, 6, "IDENTITY"))
        assertTrue(FileTransferPolicy.downloadLengthMatches(-1, 4, null))
        assertTrue(FileTransferPolicy.downloadLengthMatches(5, 10, "gzip"))
        assertThrows(IllegalArgumentException::class.java) { FileTransferPolicy.downloadLengthMatches(5, -1, null) }
    }

    @Test fun downloadNamesPreserveNamesButRemoveUnsafeCharacters() {
        val url = "http://127.0.0.1:4096/export"
        assertEquals("report.pdf", FileTransferPolicy.downloadName("attachment; filename=\"report.pdf\"", url, "fallback"))
        assertEquals("sales report + café.pdf", FileTransferPolicy.downloadName("attachment; filename*=UTF-8''sales%20report%20+%20caf%C3%A9.pdf", url, "fallback"))
        assertEquals(".._outside_name.txt", FileTransferPolicy.downloadName("attachment; filename=\"../outside\\name.txt\"", url, "fallback"))
        assertEquals("bad_name.txt", FileTransferPolicy.downloadName("attachment; filename=\"bad\u202ename.txt\"", url, "fallback"))
        assertEquals("backup.zip", FileTransferPolicy.downloadName(null, "http://127.0.0.1:4096/a/backup.zip?ignored=1", "fallback"))
        assertEquals("fallback", FileTransferPolicy.downloadName("attachment; filename=\"..\"", url, "fallback"))
    }

    @Test fun downloadNameLengthDoesNotSplitSurrogatePairs() {
        val header = "attachment; filename=\"" + "a".repeat(179) + "😀.txt\""
        val name = FileTransferPolicy.downloadName(header, "http://127.0.0.1:4096/", "fallback")
        assertEquals(179, name.length)
        assertFalse(name.last().isHighSurrogate())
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
