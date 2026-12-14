package ai.opencode.android.tools

import org.junit.Assert.*
import org.junit.Test

class StorageGuardTest {
    private val mib = 1024L * 1024
    @Test fun warnsWhenCopyWouldCrossReserveOrExceedFreeSpace() {
        assertTrue(StorageGuard.estimate(1200 * mib, 200 * mib, 1024).low)
        assertTrue(StorageGuard.estimate(100 * mib, 101 * mib, 0).low)
        assertFalse(StorageGuard.estimate(1500 * mib, 200 * mib, 1024).low)
        assertFalse(StorageGuard.estimate(1024 * mib, 0, 1024).low)
    }
    @Test fun reportsUnknownStorageAndRejectsInvalidBounds() {
        assertNull(StorageGuard.estimate(0, 100, 1024).freeBytes)
        assertFalse(StorageGuard.estimate(0, 100, 1024).low)
        assertThrows(IllegalArgumentException::class.java) { StorageGuard.estimate(1, -1, 0) }
        assertThrows(IllegalArgumentException::class.java) { StorageGuard.estimate(1, 1, -1) }
        assertThrows(IllegalArgumentException::class.java) { StorageGuard.estimate(1, 1, 10_241) }
    }
}
