package ai.opencode.android.server

import android.content.Context
import android.os.Build
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors

/** Service-owned installer. Merely extracting an image never enables the Linux shell. */
internal class LinuxRuntimeInstaller(context: Context) : Closeable {
    private val app = context.applicationContext
    private val session = LinuxInstallSession(
        Executors.newSingleThreadExecutor { job -> Thread(job, "oc-linux-install").apply { isDaemon = true } },
        ready = { packagedComponentsPresent() && !hasInstalledBase() },
    ) { active ->
        // Leave room for the archive, unpacked base and future package downloads.
        check(app.filesDir.usableSpace >= MIN_FREE_BYTES) { "Insufficient storage" }
        LinuxRootfsProvisioner.downloadAndInstall(File(app.filesDir, "linux-userland").toPath(), active)
    }

    fun state(): LinuxInstallCoordinator.State = session.state()
    fun hasInstalledBase(): Boolean = File(app.filesDir, "linux-userland/rootfs/.opencode-rootfs").isFile
    fun packagedComponentsPresent(): Boolean {
        if (!Build.SUPPORTED_ABIS.contains("arm64-v8a")) return false
        val native = File(app.applicationInfo.nativeLibraryDir)
        return LinuxRuntimeIntegrity.verify(native)
    }

    /** Only call after the user expressly approves the download and risks. */
    fun startApproved(): Boolean = session.startApproved()
    fun cancel(): Boolean = session.cancel()
    override fun close() = session.close()

    companion object { private const val MIN_FREE_BYTES = 512L * 1024 * 1024 }
}
