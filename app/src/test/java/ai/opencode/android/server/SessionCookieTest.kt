package ai.opencode.android.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies the Kotlin HMAC session-cookie port against test vectors computed from the
 * TypeScript reference implementation (packages/server/src/auth.ts):
 *
 *   sign("oc-test-password", payload) for two fixed payloads.
 *
 * These vectors are reproducible with:
 *   bun -e 'const {createHmac}=require("node:crypto");const pw="oc-test-password";
 *   const key=createHmac("sha256",pw).update("opencode-session-v1").digest();
 *   console.log(createHmac("sha256",key).update("1767225600").digest("base64url"))'
 */
class SessionCookieTest {

    @Test
    fun signMatchesReferenceVector1() {
        assertEquals(
            "dLUPgi3Q-wgUUTc1YhAO049j7BkqKoQ2h3vXg7zWc10",
            SessionCookie.sign("oc-test-password", "1767225600"),
        )
    }

    @Test
    fun signMatchesReferenceVector2() {
        assertEquals(
            "JQLQqBe3jEQ_366ZD6LPGTnHIGlcpy-xLW3IvUTx3X8",
            SessionCookie.sign("oc-test-password", "1800000000"),
        )
    }

    @Test
    fun issueSessionFormat() {
        // Pick `now` so that expires = now/1000 + 30d lands exactly on vector 1's payload.
        val now = (1_767_225_600L - SessionCookie.SESSION_TTL_SECONDS) * 1000L
        val cookie = SessionCookie.issueSession("oc-test-password", now)
        val parts = cookie.split(".")
        assertEquals(2, parts.size)
        assertEquals("1767225600", parts[0])
        assertEquals(
            "dLUPgi3Q-wgUUTc1YhAO049j7BkqKoQ2h3vXg7zWc10",
            parts[1],
        )
    }

    @Test
    fun cookieNameCarriesPort() {
        assertEquals("opencode_session_4096", SessionCookie.cookieName(4096))
    }

    @Test
    fun authTokenQueryIsBasicCredential() {
        // btoa("opencode:secret") — standard alphabet, padded, no wrapping (the format
        // the desktop shell sends and the format verified against the live server).
        val query = SessionCookie.authTokenQuery("secret")
        assertTrue(query.startsWith("auth_token="))
        val decoded = String(
            java.util.Base64.getDecoder().decode(query.removePrefix("auth_token=")),
        )
        assertEquals("opencode:secret", decoded)
        // GNU base64 cross-check: printf 'opencode:secret' | base64 -w0
        assertEquals("auth_token=b3BlbmNvZGU6c2VjcmV0", query)
    }
}