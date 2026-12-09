package ai.opencode.android.tools

import org.junit.Assert.*
import org.junit.Test

class ArchiveConsentPolicyTest {
    @Test fun approvalExplainsHiddenDataAndShowsTheSelectedProject() {
        val message = ArchiveConsentPolicy.hiddenApprovalMessage("project/subfolder")
        assertTrue(message.contains("project/subfolder"))
        assertTrue(message.contains("Git history"))
        assertTrue(message.contains("secrets"))
        assertTrue(message.contains("workspace exports"))
        assertTrue(message.contains("another request"))
    }

    @Test fun workspaceRootCanBeExplicitlyApproved() {
        assertEquals(".", ArchiveConsentPolicy.validatePath("."))
        assertTrue(ArchiveConsentPolicy.hiddenApprovalMessage(".").contains("\n\n.\n\n"))
    }

    @Test fun rejectsMisleadingOrOutsidePathsBeforeShowingConsent() {
        for (path in listOf("", "   ", "/outside", "../outside", "foo/../bar", "foo\nbar", "foo\u0000bar", "safe\u202eevil", "x".repeat(501))) {
            assertThrows(IllegalArgumentException::class.java) { ArchiveConsentPolicy.hiddenApprovalMessage(path) }
        }
    }

    @Test fun preservesOrdinaryInternationalNamesInDialog() {
        assertTrue(ArchiveConsentPolicy.hiddenApprovalMessage("مشروع/café").contains("مشروع/café"))
    }
}
