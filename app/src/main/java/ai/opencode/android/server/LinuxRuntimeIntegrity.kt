package ai.opencode.android.server

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest

/** Detect stale or replaced staged binaries. This does not establish trust or compatibility. */
internal object LinuxRuntimeIntegrity {
    private const val MAX_BINARY_BYTES = 16L * 1024 * 1024
    val expected = mapOf(
        "libproot.so" to "1e97a7fa6d9a52c808c34ed4a54982a634d2c6ec42e6c87ec28e19e44ed3b2fe",
        "libproot-loader.so" to "e427c4fac91d18a197e6624e5907b408b1868f86de9022f06e8f39448b991fe1",
        "liboclinuxshell.so" to "61539f34e4eabcb43f6b6b67dd08928341ab4654fc8de084d63c0d055305f378",
    )

    fun verify(nativeDir: File, hashes: Map<String, String> = expected): Boolean = try {
        hashes.isNotEmpty() && hashes.all { (name, wanted) ->
            require(name.isNotEmpty() && '/' !in name && '\\' !in name && name != "." && name != "..")
            require(wanted.matches(Regex("[0-9a-f]{64}")))
            val file = File(nativeDir, name).toPath()
            if (!Files.isRegularFile(file, NOFOLLOW_LINKS) || Files.size(file) !in 1..MAX_BINARY_BYTES) false
            else {
                val digest = MessageDigest.getInstance("SHA-256")
                Files.newInputStream(file, NOFOLLOW_LINKS).use { input ->
                    val buffer = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        require(total <= MAX_BINARY_BYTES)
                        digest.update(buffer, 0, n)
                    }
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                MessageDigest.isEqual(actual.toByteArray(Charsets.US_ASCII), wanted.toByteArray(Charsets.US_ASCII))
            }
        }
    } catch (_: Exception) { false }
}
