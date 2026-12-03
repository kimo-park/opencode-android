package ai.opencode.android.server

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure predicate behind RuntimeStager: when must the payload be re-extracted? */
class RuntimeStagerTest {

    @Test
    fun restagesWhenVersionDiffers() {
        assertTrue(RuntimeStager.planStaging(stagedVersion = "2.4.3", expectedVersion = "2.4.4"))
    }

    @Test
    fun skipsWhenVersionMatches() {
        assertFalse(RuntimeStager.planStaging(stagedVersion = "2.4.4", expectedVersion = "2.4.4"))
    }

    @Test
    fun stagesWhenNothingStagedYet() {
        assertTrue(RuntimeStager.planStaging(stagedVersion = null, expectedVersion = "2.4.4"))
    }

    @Test
    fun neverStagesWithoutExpectedVersion() {
        // A missing/undisplayable VERSION asset must not trigger an infinite wipe loop.
        assertFalse(RuntimeStager.planStaging(stagedVersion = "2.4.4", expectedVersion = null))
    }
}