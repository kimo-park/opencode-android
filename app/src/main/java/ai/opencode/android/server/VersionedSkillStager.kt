package ai.opencode.android.server

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest

/** Separately version Android skill instructions without modifying an existing runtime. */
internal class VersionedSkillStager(private val context: Context) {
    companion object {
        internal fun ensure(parent: File, contents: ByteArray): File {
            if (Files.exists(parent.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                check(!Files.isSymbolicLink(parent.toPath()) && parent.isDirectory) { "Unexpected skill parent" }
            } else check(parent.mkdirs()) { "Cannot prepare skill directory" }
            // A changed skill gets a new directory; never replace an older skill
            // that might already be in use by an installed test build.
            val hash = MessageDigest.getInstance("SHA-256").digest(contents)
                .take(12).joinToString("") { "%02x".format(it.toInt() and 0xff) }
            val target = File(parent, "android-10-$hash")
            fun verify(): File {
                check(!Files.isSymbolicLink(target.toPath()) && target.isDirectory) { "Unexpected skill location" }
                val folder = File(target, "android-tools")
                check(!Files.isSymbolicLink(folder.toPath()) && folder.isDirectory) { "Unexpected skill folder" }
                val file = File(folder, "SKILL.md")
                check(!Files.isSymbolicLink(file.toPath()) && file.isFile && file.readBytes().contentEquals(contents)) { "Existing skill differs; refusing to overwrite" }
                return target
            }
            if (Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) return verify()
            val temp = Files.createTempDirectory(parent.toPath(), ".skill10-").toFile()
            try {
                val folder = File(temp, "android-tools")
                check(folder.mkdir())
                File(folder, "SKILL.md").writeBytes(contents)
                check(!Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) { "Skill destination already exists" }
                Files.move(temp.toPath(), target.toPath())
                return verify()
            } finally { if (temp.exists()) temp.deleteRecursively() }
        }
    }
    fun stage(): File = ensure(File(context.filesDir, "managed-skills"), context.assets.open("android-tools/SKILL.md").use { it.readBytes() })
}
