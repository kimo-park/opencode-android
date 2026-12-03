package ai.opencode.android.server

import android.content.Context
import java.io.File

/**
 * Extracts the staged OpenCode runtime payload from APK assets into app-private storage.
 *
 * Payload layout (produced by scripts/stage-runtime.sh):
 *   assets/runtime/VERSION            marker: payload version string
 *   assets/runtime/server/**          the Bun-target JS bundle (index.js + chunks + wasm + archive)
 *   assets/runtime/node_modules/**    optional runtime-resolved packages (bun-pty)
 *
 * Executables are NOT staged here: they live in the APK's JNI library directory
 * (nativeLibraryDir), which PackageManager extracts pre-installed and where Android's W^X
 * policy permits exec() for targetSdk >= 29. Only inert data files (JS, wasm) are copied.
 */
class RuntimeStager(private val context: Context) {

    private val runtimeDir: File = File(context.filesDir, "runtime")
    private val markerFile: File = File(runtimeDir, "STAGED_VERSION")

    /** Pure predicate, unit-tested. */
    companion object {
        fun planStaging(stagedVersion: String?, expectedVersion: String?): Boolean =
            expectedVersion != null && stagedVersion != expectedVersion
    }

    fun expectedVersion(): String =
        context.assets.open("runtime/VERSION").bufferedReader().use { it.readText().trim() }

    fun stagedVersion(): String? =
        markerFile.takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }

    fun needsStaging(): Boolean = planStaging(stagedVersion(), runCatching { expectedVersion() }.getOrNull())

    /**
     * Ensures the payload is extracted and matches the version baked into the APK.
     * Blocking; call from a background thread. Returns the runtime directory.
     */
    @Synchronized
    fun ensureStaged(progress: (String) -> Unit = {}): File {
        val expected = expectedVersion()
        if (stagedVersion() == expected && runtimeDir.isDirectory) return runtimeDir

        progress("Extracting OpenCode runtime…")
        // Wipe any previous extraction; the marker is written last so a crash mid-extract
        // forces a clean re-extract on next launch.
        if (runtimeDir.exists()) runtimeDir.deleteRecursively()
        runtimeDir.mkdirs()

        var count = 0
        copyAssetDir("runtime", runtimeDir) { rel ->
            count++
            if (count % 25 == 0) progress("Extracting runtime files… $count")
        }
        markerFile.writeText(expected)
        progress("Runtime ready ($count files)")
        return runtimeDir
    }

    private fun copyAssetDir(assetPath: String, target: File, onFile: (String) -> Unit) {
        val children = context.assets.list(assetPath) ?: return
        for (child in children) {
            val childAsset = "$assetPath/$child"
            val childTarget = File(target, child)
            val sub = context.assets.list(childAsset)
            if (sub != null) {
                childTarget.mkdirs()
                copyAssetDir(childAsset, childTarget, onFile)
            } else {
                childTarget.parentFile?.mkdirs()
                context.assets.open(childAsset).use { input ->
                    childTarget.outputStream().use { output -> input.copyTo(output) }
                }
                onFile(childAsset)
            }
        }
    }
}