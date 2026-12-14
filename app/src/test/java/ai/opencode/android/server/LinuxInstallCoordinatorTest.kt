package ai.opencode.android.server

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

class LinuxInstallCoordinatorTest {
    private class Queue : Executor {
        val tasks = mutableListOf<Runnable>()
        override fun execute(command: Runnable) { tasks.add(command) }
        fun runNext() { tasks.removeAt(0).run() }
    }
    @Test fun serializesRequestsAndAllowsRetry() {
        val queue = Queue()
        val coordinator = LinuxInstallCoordinator(queue) { }
        assertEquals(LinuxInstallCoordinator.State.Idle, coordinator.state())
        assertTrue(coordinator.start())
        assertFalse(coordinator.start())
        assertEquals(LinuxInstallCoordinator.State.Running(false), coordinator.state())
        queue.runNext()
        assertEquals(LinuxInstallCoordinator.State.Completed, coordinator.state())
        assertTrue(coordinator.start())
    }
    @Test fun cancellationIsCooperativeAndLateCompletionIsHonest() {
        val queue = Queue()
        val interrupted = LinuxInstallCoordinator(queue) { active -> check(active()) }
        assertTrue(interrupted.start())
        assertTrue(interrupted.cancel())
        assertEquals(LinuxInstallCoordinator.State.Running(true), interrupted.state())
        queue.runNext()
        assertEquals(LinuxInstallCoordinator.State.Cancelled, interrupted.state())
        assertFalse(interrupted.cancel())
        val late = LinuxInstallCoordinator(queue) { }
        assertTrue(late.start())
        assertTrue(late.cancel())
        queue.runNext()
        assertEquals(LinuxInstallCoordinator.State.Completed, late.state())
    }
    @Test fun reportsFailureAndExecutorRejection() {
        val queue = Queue()
        val failing = LinuxInstallCoordinator(queue) { error("test") }
        assertTrue(failing.start()); queue.runNext()
        assertEquals(LinuxInstallCoordinator.State.Failed(LinuxInstallCoordinator.FailureReason.UNEXPECTED), failing.state())
        val rejected = LinuxInstallCoordinator(Executor { throw RejectedExecutionException() }) { }
        assertFalse(rejected.start())
        assertEquals(LinuxInstallCoordinator.State.Failed(LinuxInstallCoordinator.FailureReason.UNEXPECTED), rejected.state())
    }
    @Test fun failureCategoriesAvoidDisclosingPathsOrMessages() {
        val cases = listOf(
            java.nio.file.AccessDeniedException("/private/path") to LinuxInstallCoordinator.FailureReason.PERMISSION,
            java.io.IOException("sensitive") to LinuxInstallCoordinator.FailureReason.IO,
            IllegalArgumentException("sensitive") to LinuxInstallCoordinator.FailureReason.INVALID_DATA,
            SecurityException("sensitive") to LinuxInstallCoordinator.FailureReason.PERMISSION,
        )
        for ((error, reason) in cases) {
            val queue = Queue()
            val failing = LinuxInstallCoordinator(queue) { throw error }
            assertTrue(failing.start()); queue.runNext()
            assertEquals(LinuxInstallCoordinator.State.Failed(reason), failing.state())
            assertFalse(failing.state().toString().contains("sensitive"))
            assertFalse(failing.state().toString().contains("/private/path"))
        }
    }
}
