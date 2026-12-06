package ai.opencode.android.tools

import org.junit.Assert.*
import org.junit.Test

class McpHttpPolicyTest {
    private val port = 43123
    private val token = "test-token"
    private val valid = mapOf(
        "host" to "127.0.0.1:$port", "authorization" to "Bearer $token",
        "content-type" to "application/json", "content-length" to "10",
    )
    private fun check(headers: Map<String, String> = valid, method: String = "POST", path: String = "/mcp") =
        McpHttpPolicy.reject(method, path, headers, port, token)

    @Test fun acceptsOnlyCorrectRequest() {
        assertNull(check())
        assertEquals(404, check(path = "/other"))
        assertEquals(405, check(method = "GET"))
        assertEquals(401, check(headers = valid - "authorization"))
        assertEquals(401, check(headers = valid + ("authorization" to "Bearer wrong")))
    }

    @Test fun rejectsBrowserOriginsAndUnexpectedHosts() {
        assertEquals(403, check(headers = valid + ("origin" to "https://example.test")))
        assertEquals(403, check(headers = valid + ("origin" to "http://127.0.0.1:$port")))
        assertEquals(403, check(headers = valid + ("host" to "example.test:$port")))
        assertEquals(403, check(headers = valid - "host"))
    }

    @Test fun rejectsUnsafeBodyEncodingsAndExcessiveLengths() {
        assertEquals(400, check(headers = valid + ("transfer-encoding" to "chunked")))
        assertEquals(415, check(headers = valid + ("content-type" to "text/plain")))
        assertEquals(411, check(headers = valid - "content-length"))
        assertEquals(400, check(headers = valid + ("content-length" to "-1")))
        assertEquals(413, check(headers = valid + ("content-length" to "1048577")))
    }
}
