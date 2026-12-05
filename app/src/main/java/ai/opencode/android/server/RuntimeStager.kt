package ai.opencode.android.server

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Extracts the staged OpenCode runtime payload from APK assets into app-private storage.
 *
 * Payload layout (produced by scripts/stage-runtime.sh):
 *   assets/runtime/VERSION            marker: payload version string
 *   assets/runtime/server/            the Bun-target JS bundle (entry, chunks, wasm,
 *                                     the embedded web-UI archive file chunk)
 *   assets/runtime/node_modules/      optional runtime-resolved packages (bun-pty)
 *
 * Executables are NOT staged here: they live in the APK's JNI library directory
 * (nativeLibraryDir), which PackageManager extracts pre-installed and where Android's
 * W^X policy permits exec() for targetSdk >= 29. Only inert data files (JS, wasm) are
 * copied here; they are dlopen/read-legal from app data but never exec'd.
 */
class RuntimeStager(private val context: Context) {

    private val runtimeDir: File = File(context.filesDir, "runtime")
    private val markerFile: File = File(runtimeDir, "STAGED_VERSION")

    companion object {
        /** Pure predicate, unit-tested: re-extract when the staged version differs. */
        fun planStaging(stagedVersion: String?, expectedVersion: String?): Boolean =
            expectedVersion != null && stagedVersion != expectedVersion

        /**
         * Pure predicate, unit-tested: AssetManager.list() returns null for a file
         * path — but some platform versions return an empty array instead. Only a
         * non-null, non-empty listing means "directory"; everything else must be
         * copied as a file, or payload files would extract as empty directories.
         */
        fun assetListingIsDirectory(listing: Array<String>?): Boolean =
            listing != null && listing.isNotEmpty()

        // Exact published .2/.3 module: do not modify a different or user-edited file.
        internal const val LEGACY_ARCHIVE_MODULE = "// @bun\nimport{readFileSync as a}from\"fs\";var s=\"./bun-app-archive-android-zv38qpks.bin\";var i=()=>a(s);export{i as default};\n"
        internal const val FIXED_ARCHIVE_MODULE = "// @bun\nimport{readFileSync as a}from\"fs\";var s=\"./bun-app-archive-android-zv38qpks.bin\";var i=()=>a(new URL(s,import.meta.url));export{i as default};\n"

        internal fun fixLegacyUiArchiveModule(module: File) {
            if (!module.exists()) return // A different bundle may already use the corrected loader.
            when (module.readText()) {
                FIXED_ARCHIVE_MODULE -> return
                LEGACY_ARCHIVE_MODULE -> {
                    val temporary = File.createTempFile("archive-loader-", ".tmp", module.parentFile)
                    try {
                        temporary.writeText(FIXED_ARCHIVE_MODULE)
                        Files.move(temporary.toPath(), module.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    } finally {
                        temporary.delete()
                    }
                }
                else -> error("Cannot safely update the web UI archive loader: ${module.name} was modified")
            }
        }
    }

    /** Patch only the known old archive loader, without restaging or deleting runtime data. */
    fun fixLegacyUiArchive() = fixLegacyUiArchiveModule(File(runtimeDir, "server/chunk-0cpbzqq1.js"))

    fun expectedVersion(): String =
        context.assets.open("runtime/VERSION").bufferedReader().use { it.readText().trim() }

    fun stagedVersion(): String? {
        if (!markerFile.isFile) return null
        val text = markerFile.readText().trim()
        return text.ifEmpty { null }
    }

    fun needsStaging(): Boolean = planStaging(stagedVersion(), runCatching { expectedVersion() }.getOrNull())

    /**
     * Ensures the payload is extracted and matches the version baked into the APK.
     * Blocking; call from a background thread. Returns the runtime directory.
     *
     * The marker file is written last: a crash mid-extract leaves the marker absent
     * (or stale), forcing a clean re-extract on the next launch.
     */
    @Synchronized
    fun ensureStaged(progress: (String) -> Unit = {}): File {
        val expected = expectedVersion()
        if (stagedVersion() == expected && runtimeDir.isDirectory) return runtimeDir

        progress("Extracting OpenCode runtime...")
        if (runtimeDir.exists()) runtimeDir.deleteRecursively()
        runtimeDir.mkdirs()

        var count = 0
        copyAssetDir("runtime", runtimeDir) {
            count++
            if (count % 25 == 0) progress("Extracting runtime files... $count")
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
            if (assetListingIsDirectory(sub)) {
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