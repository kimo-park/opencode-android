package ai.opencode.android.util

/** Best-effort filtering only; logs can still contain private data. */
internal object LogRedactor {
    private val sensitiveLine = Regex("(?i)(authorization|cookie|bearer\\s|password|passphrase|api[_ -]?key|access[_ -]?token|refresh[_ -]?token|client[_ -]?secret|opencode_password)")
    private val key = Regex("\\b(?:sk-[A-Za-z0-9_-]{8,}|AIza[0-9A-Za-z_-]{12,})")
    private val query = Regex("(https?://[^\\s?#]+)\\?[^\\s#]*")
    fun redact(input: String, exactSecret: String? = null): String = input.lineSequence().joinToString("\n") { original ->
        var line = original
        if (!exactSecret.isNullOrEmpty()) line = line.replace(exactSecret, "[REDACTED]")
        if (sensitiveLine.containsMatchIn(line)) "[Sensitive log line removed]"
        else query.replace(key.replace(line, "[REDACTED KEY]"), "$1?[REDACTED]")
    }
}
