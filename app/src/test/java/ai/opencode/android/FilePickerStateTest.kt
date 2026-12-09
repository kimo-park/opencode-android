package ai.opencode.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilePickerStateTest {
    @Test fun rejectsConcurrentRequestsUntilResultArrives() {
        val state = FilePickerState()
        assertTrue(state.begin())
        assertFalse(state.begin())
        assertTrue(state.inFlight)
        state.complete()
        assertFalse(state.inFlight)
        assertTrue(state.begin())
    }

    @Test fun restoredPickerKeepsNewRequestsBlockedUntilOldResultArrives() {
        val first = FilePickerState()
        assertTrue(first.begin())
        val restored = FilePickerState(first.inFlight)
        assertFalse(restored.begin())
        restored.complete()
        assertTrue(restored.begin())
    }

    @Test fun failedLaunchCanBeCompletedAndRetried() {
        val state = FilePickerState()
        assertTrue(state.begin())
        state.complete()
        assertTrue(state.begin())
    }
}
