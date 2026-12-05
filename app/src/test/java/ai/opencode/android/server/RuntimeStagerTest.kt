package ai.opencode.android.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** Pure predicate behind RuntimeStager: when must the payload be re-extracted? */
class RuntimeStagerTest {

    @Test
    fun archiveMigrationPreservesOtherFilesAndIsIdempotent() {
        val root = Files.createTempDirectory("runtime-migration").toFile()
        try {
            val module = root.resolve("chunk-0cpbzqq1.js").apply { writeText(RuntimeStager.LEGACY_ARCHIVE_MODULE) }
            val gitData = root.resolve(".git/config").apply { parentFile!!.mkdirs(); writeText("preserve me") }
            RuntimeStager.fixLegacyUiArchiveModule(module)
            RuntimeStager.fixLegacyUiArchiveModule(module)
            assertEquals(RuntimeStager.FIXED_ARCHIVE_MODULE, module.readText())
            assertEquals("preserve me", gitData.readText())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun archiveMigrationNeverOverwritesAnEditedModule() {
        val root = Files.createTempDirectory("runtime-migration").toFile()
        try {
            val module = root.resolve("chunk-0cpbzqq1.js").apply { writeText("user changes") }
            assertThrows(IllegalStateException::class.java) { RuntimeStager.fixLegacyUiArchiveModule(module) }
            assertEquals("user changes", module.readText())
        } finally {
            root.deleteRecursively()
        }
    }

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

    // ---- copyAssetDir: null-or-empty listing means "file" -------------------------

    @Test
    fun nullListingMeansFile() {
        // The classic AssetManager contract: list() returns null for a file path.
        assertFalse(RuntimeStager.assetListingIsDirectory(null))
    }

    @Test
    fun emptyListingMeansFile() {
        // Some platform versions return [] instead of null for files; treating that
        // as a directory extracted every payload file as an empty directory.
        assertFalse(RuntimeStager.assetListingIsDirectory(emptyArray()))
    }

    @Test
    fun nonEmptyListingMeansDirectory() {
        assertTrue(RuntimeStager.assetListingIsDirectory(arrayOf("index.js", "sub")))
    }
}