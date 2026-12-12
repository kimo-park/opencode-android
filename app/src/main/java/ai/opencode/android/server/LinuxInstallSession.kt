package ai.opencode.android.server

import java.io.Closeable
import java.util.concurrent.ExecutorService

/** Owns one service lifetime. It does not grant consent or persist installation state. */
internal class LinuxInstallSession(
    private val executor: ExecutorService,
    private val ready: () -> Boolean,
    install: (() -> Boolean) -> Unit,
) : Closeable {
    private val lock = Any()
    private var closed = false
    private val coordinator = LinuxInstallCoordinator(executor, install)

    fun state(): LinuxInstallCoordinator.State = coordinator.state()
    /** Caller must have obtained explicit consent for this particular request. */
    fun startApproved(): Boolean = synchronized(lock) {
        if (closed || !ready()) return false
        coordinator.start()
    }
    fun cancel(): Boolean = coordinator.cancel()
    override fun close() = synchronized(lock) {
        if (!closed) {
            closed = true
            coordinator.cancel()
            // The worker is cooperative; a blocked network read has a finite timeout.
            executor.shutdown()
        }
    }
}
