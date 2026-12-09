package ai.opencode.android.tools

/** Common ZIP path rules for creation and extraction, not a filesystem race boundary. */
internal object WorkspaceZipPaths {
    const val MAX_ENTRIES = 10_000

    fun parts(name: String): List<String> {
        require(name.isNotBlank() && name.length <= 1024 && !name.contains('\u0000') && !name.contains('\\') && !name.startsWith('/')) { "Invalid ZIP path" }
        val parts = name.trimEnd('/').split('/')
        require(parts.isNotEmpty() && parts.size <= 64 && parts.none { it.isBlank() || it == "." || it == ".." || it.length > 255 }) { "Invalid ZIP path" }
        return parts
    }
}
