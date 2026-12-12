package ai.opencode.android.server

/** A failed optional Linux startup must not prevent the Android server from starting. */
internal object LinuxShellSelector {
    data class Selection(val shell: ServerEnv.LinuxShell?, val status: String)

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
            else Selection(null, "Linux shell could not start; using the Android shell")
        } catch (_: Exception) {
            Selection(null, "Linux shell is not ready; using the Android shell")
        }
    }
}
