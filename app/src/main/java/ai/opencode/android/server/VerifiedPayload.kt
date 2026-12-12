package ai.opencode.android.server

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** Bounded, cancellable copy with a mandatory pinned SHA-256. Caller owns cleanup. */
internal object VerifiedPayload {
    fun copy(input: InputStream, output: OutputStream, expectedSha256: String, limit: Long, active: () -> Boolean = { true }): Long {
        require(expectedSha256.matches(Regex("[a-f0-9]{64}"))) { "Invalid pinned checksum" }
        require(limit > 0) { "Invalid download limit" }
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32768)
        var size = 0L
        while (true) {
            check(active()) { "Download cancelled" }
            val count = input.read(buffer)
            if (count < 0) break
            require(count > 0 && count.toLong() <= limit - size) { "Download exceeds limit" }
            output.write(buffer, 0, count)
            digest.update(buffer, 0, count)
            size += count
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        require(MessageDigest.isEqual(actual.toByteArray(Charsets.US_ASCII), expectedSha256.toByteArray(Charsets.US_ASCII))) {
            "Download checksum mismatch"
        }
        return size
    }
}
