package ai.opencode.android.server

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Paths

class LinuxRootfsProvisionerTest {
    @get:Rule val temporary = TemporaryFolder()
    @Test fun failedChecksumCleansOnlyOwnStagingFiles() {
        val base = temporary.newFolder().toPath()
        Files.write(base.resolve("unrelated"), byteArrayOf(1))
        assertThrows(IllegalArgumentException::class.java) {
            LinuxRootfsProvisioner.install(ByteArrayInputStream("bad".toByteArray()), base)
        }
        assertTrue(Files.exists(base.resolve("unrelated")))
        assertFalse(Files.exists(base.resolve("rootfs")))
        Files.newDirectoryStream(base).use { assertEquals(listOf("unrelated"), it.map { p -> p.fileName.toString() }.toList()) }
    }
    @Test fun neverOverwritesExistingRootfs() {
        val base = temporary.newFolder().toPath()
        val root = Files.createDirectory(base.resolve("rootfs"))
        Files.write(root.resolve("keep"), byteArrayOf(3))
        assertThrows(IllegalStateException::class.java) {
            LinuxRootfsProvisioner.install(ByteArrayInputStream(byteArrayOf()), base)
        }
        assertEquals(3, Files.readAllBytes(root.resolve("keep"))[0].toInt())
    }
    @Test fun installsVerifiedOfficialRootfsFixture() {
        val fixture = System.getenv("OC_ROOTFS_FIXTURE")
        assumeTrue(fixture != null && Files.isRegularFile(Paths.get(fixture)))
        val base = temporary.newFolder().toPath()
        val root = Files.newInputStream(Paths.get(fixture!!)).use { LinuxRootfsProvisioner.install(it, base) }
        assertTrue(Files.isRegularFile(root.resolve("bin/sh")))
        assertTrue(Files.isRegularFile(root.resolve("usr/bin/apt")))
        assertTrue(Files.isRegularFile(root.resolve(".opencode-rootfs")))
        Files.newDirectoryStream(base).use { assertEquals(listOf("rootfs"), it.map { p -> p.fileName.toString() }.toList()) }
    }
}
