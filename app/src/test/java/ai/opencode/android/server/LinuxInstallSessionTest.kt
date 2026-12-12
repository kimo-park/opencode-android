package ai.opencode.android.server

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit

class LinuxInstallSessionTest {
    private class QueueExecutor : AbstractExecutorService() {
        var stopped = false
        val tasks = mutableListOf<Runnable>()
        override fun execute(command: Runnable) { check(!stopped); tasks.add(command) }
        override fun shutdown() { stopped = true }
        override fun shutdownNow(): MutableList<Runnable> { stopped = true; return tasks.toMutableList() }
        override fun isShutdown() = stopped
        override fun isTerminated() = stopped && tasks.isEmpty()
        override fun awaitTermination(timeout: Long, unit: TimeUnit) = isTerminated
        fun runNext() { tasks.removeAt(0).run() }
    }

    @Test fun closedSessionCannotStartAndCloseIsIdempotent() {
        val executor = QueueExecutor()
        val session = LinuxInstallSession(executor, { true }) { error("must not run") }
        session.close()
        session.close()
        assertTrue(executor.isShutdown)
        assertFalse(session.startApproved())
        assertTrue(executor.tasks.isEmpty())
    }

    @Test fun noReadyRuntimeDoesNotQueueAJob() {
        val executor = QueueExecutor()
        val session = LinuxInstallSession(executor, { false }) { error("must not run") }
        assertFalse(session.startApproved())
        assertTrue(executor.tasks.isEmpty())
        session.close()
    }

    @Test fun serviceShutdownRequestsCancellationOfActiveJob() {
        val executor = QueueExecutor()
        var started = false
        val session = LinuxInstallSession(executor, { true }) { active ->
            started = true
            check(active()) { "cancelled" }
        }
        assertTrue(session.startApproved())
        assertFalse(session.startApproved())
        session.close()
        assertEquals(LinuxInstallCoordinator.State.Running(true), session.state())
        executor.runNext()
        assertTrue(started)
        assertEquals(LinuxInstallCoordinator.State.Cancelled, session.state())
        assertFalse(session.startApproved())
    }
}
