package ai.opencode.android.server

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/** Stages the new server beside the old runtime; never deletes an existing project. */
internal class VersionedRuntimeStager(private val context: Context) {
    private val parent = File(context.filesDir, "managed-runtimes")
    private val target = File(parent, "android-6")

    companion object {
        internal fun existingRuntime(target: File, expected: String): Boolean {
            if (!Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) return false
            check(!Files.isSymbolicLink(target.toPath()) && target.isDirectory) { "Unexpected runtime location" }
            val marker = File(target, "STAGED_VERSION")
            check(marker.isFile && marker.readText().trim() == expected && File(target, "server/index.js").isFile &&
                File(target, "android-skills/android-tools/SKILL.md").isFile
            ) { "Existing managed runtime does not match; refusing to overwrite it" }
            return true
        }
    }

    @Synchronized
    fun ensureStaged(progress: (String) -> Unit = {}): File {
        val expected = context.assets.open("runtime/VERSION").bufferedReader().use { it.readText().trim() }
        require(expected.isNotEmpty()) { "Runtime version is missing" }
        if (Files.exists(parent.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            check(!Files.isSymbolicLink(parent.toPath()) && parent.isDirectory) { "Unexpected managed runtime directory" }
        } else check(parent.mkdirs()) { "Unable to create managed runtime directory" }
        if (existingRuntime(target, expected)) return target
        progress("Preparing the new OpenCode runtime...")
        val temporary = Files.createTempDirectory(parent.toPath(), ".android6-").toFile()
        try {
            var count = 0
            copyAssets("runtime", temporary) {
                count++
                if (count % 25 == 0) progress("Preparing runtime files... $count")
            }
            check(File(temporary, "server/index.js").isFile) { "Runtime bundle is missing" }
            val skill = File(temporary, "android-skills/android-tools/SKILL.md")
            check(skill.parentFile?.mkdirs() == true) { "Unable to prepare Android skill" }
            context.assets.open("android-tools/SKILL.md").use { input -> skill.outputStream().use { input.copyTo(it) } }
            File(temporary, "STAGED_VERSION").writeText(expected)
            // The destination is never replaced; an unexpected existing directory is a hard failure.
            check(!Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) { "Runtime destination already exists" }
            Files.move(temporary.toPath(), target.toPath())
            progress("Runtime ready ($count files)")
            return target
        } finally {
            // Only our freshly created, random temporary directory may be removed.
            if (temporary.exists()) temporary.deleteRecursively()
        }
    }

    private fun copyAssets(source: String, dest: File, onFile: () -> Unit) {
        for (name in context.assets.list(source).orEmpty()) {
            val asset = "$source/$name"
            val output = File(dest, name)
            val children = context.assets.list(asset)
            if (RuntimeStager.assetListingIsDirectory(children)) {
                check(output.mkdirs() || output.isDirectory)
                copyAssets(asset, output, onFile)
            } else {
                context.assets.open(asset).use { input -> output.outputStream().use { input.copyTo(it) } }
                onFile()
            }
        }
    }
}
