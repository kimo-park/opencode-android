package ai.opencode.android.server

import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/** Process-local install coordination. Consent and foreground service policy are caller responsibilities. */
internal class LinuxInstallCoordinator(private val executor: Executor, private val install: (() -> Boolean) -> Unit) {
    sealed interface State {
        data object Idle : State
        data class Running(val cancelling: Boolean) : State
        data object Completed : State
        data object Cancelled : State
        data class Failed(val reason: FailureReason) : State
    }
    // Fixed, non-sensitive categories only: never expose exception messages or paths.
    enum class FailureReason { PERMISSION, IO, INVALID_DATA, UNEXPECTED }
    private fun failureReason(error: Exception): FailureReason = when (error) {
        is java.nio.file.AccessDeniedException, is SecurityException -> FailureReason.PERMISSION
        is java.io.IOException -> FailureReason.IO
        is IllegalArgumentException -> FailureReason.INVALID_DATA
        else -> FailureReason.UNEXPECTED
    }
    private val lock = Any()
    private var current: State = State.Idle
    private var running: AtomicBoolean? = null
    fun state(): State = synchronized(lock) { current }

    /** Starts once per active request; does not imply user approval. */
    fun start(): Boolean {
        val active = AtomicBoolean(true)
        synchronized(lock) {
            if (running != null) return false
            running = active
            current = State.Running(false)
        }
        try {
            executor.execute {
                val result = try {
                    install { active.get() }
                    // A completed install stays installed even if cancellation arrived too late.
                    State.Completed
                } catch (error: Exception) {
                    if (active.get()) State.Failed(failureReason(error)) else State.Cancelled
                }
                synchronized(lock) {
                    if (running === active) {
                        current = result
                        running = null
                    }
                }
            }
        } catch (_: RuntimeException) {
            synchronized(lock) {
                if (running === active) { current = State.Failed(FailureReason.UNEXPECTED); running = null }
            }
            return false
        }
        return true
    }

    fun cancel(): Boolean = synchronized(lock) {
        val task = running ?: return false
        task.set(false)
        current = State.Running(true)
        true
    }
}
