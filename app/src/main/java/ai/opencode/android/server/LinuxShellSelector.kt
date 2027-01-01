package ai.opencode.android.server

/** A failed optional Linux startup must not prevent the Android server from starting. */
internal object LinuxShellSelector {
    data class Selection(val shell: ServerEnv.LinuxShell?, val status: String, val reason: String? = null)

    fun select(
        enabled: Boolean,
        prepare: () -> ServerEnv.LinuxShell,
        probe: (ServerEnv.LinuxShell) -> LinuxGuestProbe.Result,
    ): Selection {
        if (!enabled) return Selection(null, "Linux shell is off")
        return try {
            val candidate = prepare()
            val result = probe(candidate)
            if (result.ok) Selection(candidate, "Linux shell probe passed; package installation and networking are not verified")
            else {
                val reason = sanitizeReason(result.message)
                Selection(null, "Linux shell could not start ($reason); using the Android shell", reason)
            }
        } catch (error: Exception) {
            val reason = sanitizeReason(error.message ?: error.javaClass.simpleName)
            Selection(null, "Linux shell is not ready ($reason); using the Android shell", reason)
        }
    }

    /**
     * Reduce an internal failure message to a short, user-safe reason: first line
     * only, absolute paths replaced, control characters stripped, length bounded.
     * Secrets must never be placed in these messages by callers.
     */
    internal fun sanitizeReason(raw: String?): String {
        if (raw.isNullOrBlank()) return "unknown error"
        var text = raw.lineSequence().firstOrNull().orEmpty()
        text = text.replace(Regex("""/[^\s"']*"""), "<path>")
        text = text.replace(Regex("""[\u0000-\u001F\u007F]"""), " ").trim()
        if (text.isBlank()) return "unknown error"
        return if (text.length > 140) text.take(137) + "..." else text
    }
}
