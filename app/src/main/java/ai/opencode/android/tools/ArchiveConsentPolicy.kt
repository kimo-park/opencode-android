package ai.opencode.android.tools

import java.io.File

/** Descriptions shown in a native consent dialog must not disguise the target path. */
internal object ArchiveConsentPolicy {
    fun validatePath(path: String): String {
        require(path.isNotBlank() && path.length <= 500 && path.none { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() } &&
            !File(path).isAbsolute && path.split('/').none { it == ".." }) {
            "Use a workspace-relative path (up to 500 characters) without control characters or .."
        }
        return path
    }

    fun hiddenApprovalMessage(path: String): String =
        "Include hidden files and Git history in an archive of this workspace path?\n\n${validatePath(path)}\n\n" +
            "Hidden files and Git history may contain secrets. Other files can also contain secrets. " +
            "The archive is created in workspace exports; saving or sharing it requires another request."
}
