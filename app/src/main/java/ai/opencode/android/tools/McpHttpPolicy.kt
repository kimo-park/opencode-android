package ai.opencode.android.tools

import java.security.MessageDigest

/** Stateless checks for the private loopback transport. */
internal object McpHttpPolicy {
    const val MAX_BODY_BYTES = 1024 * 1024
    const val MAX_HEADER_BYTES = 16 * 1024

    /** Returns an HTTP error status, or null when the request may proceed. */
    fun reject(
        method: String,
        path: String,
        headers: Map<String, String>,
        port: Int,
        token: String,
    ): Int? {
        if (path != "/mcp") return 404
        // Our Bun client does not send Origin. Browser-originated requests are never accepted.
        if (headers.containsKey("origin")) return 403
        if (headers["host"] != "127.0.0.1:$port") return 403
        val supplied = headers["authorization"].orEmpty().toByteArray(Charsets.UTF_8)
        val expected = "Bearer $token".toByteArray(Charsets.UTF_8)
        if (!MessageDigest.isEqual(expected, supplied)) return 401
        if (method != "POST") return 405
        if (headers.containsKey("transfer-encoding")) return 400
        if (headers["content-type"]?.substringBefore(';')?.trim()?.lowercase() != "application/json") return 415
        val length = headers["content-length"]?.toIntOrNull() ?: return 411
        if (length < 0) return 400
        if (length > MAX_BODY_BYTES) return 413
        return null
    }
}
