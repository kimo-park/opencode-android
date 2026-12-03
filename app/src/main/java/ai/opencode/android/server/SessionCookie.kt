package ai.opencode.android.server

import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Kotlin port of the OpenCode server session-cookie scheme
 * (packages/server/src/auth.ts — issueSession/verifySession/sign).
 *
 *   key   = HMAC-SHA256(password, "opencode-session-v1")
 *   token = base64url(HMAC-SHA256(key, payload))      // unpadded
 *   cookie value = "<expiresEpochSeconds>.<token>"
 *   cookie name  = "opencode_session_<port>"
 *
 * The WebView pre-seeds this cookie so the UI loads already authenticated; the server
 * accepts it in middleware/authorization.ts (authorizedSessionCookie → verifySession).
 * Password rotation invalidates every issued session by design.
 */
object SessionCookie {

    const val SESSION_TTL_SECONDS = 30 * 24 * 60 * 60 // 30 days, matches ServerAuth
    private const val KEY_CONTEXT = "opencode-session-v1"
    private const val USERNAME = "opencode"

    /** base64url without padding, exactly like Node's digest("base64url"). */
    fun base64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun hmac(key: ByteArray, data: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data.toByteArray(Charsets.UTF_8))
    }

    /** sign(password, payload) from auth.ts. */
    fun sign(password: String, payload: String): String {
        val key = hmac(password.toByteArray(Charsets.UTF_8), KEY_CONTEXT)
        return base64Url(hmac(key, payload))
    }

    /** issueSession(config, now): "<expires>.<signature>". */
    fun issueSession(password: String, nowMillis: Long = System.currentTimeMillis()): String {
        val expires = nowMillis / 1000 + SESSION_TTL_SECONDS
        return "$expires.${sign(password, expires.toString())}"
    }

    /** Cookie name for a server on [port] (sessionCookieName from auth.ts). */
    fun cookieName(port: Int): String = "opencode_session_$port"

    /** Cookie value to set on http://127.0.0.1:<port>/ before loading the UI. */
    fun cookieValue(password: String, port: Int): String =
        "${cookieName(port)}=${issueSession(password)}; Path=/; Max-Age=$SESSION_TTL_SECONDS; SameSite=Strict"

    /**
     * The `?auth_token=` credential the HTTP authorization middleware also accepts:
     * base64url("opencode:<password>") — used as a belt-and-braces fallback when
     * cookies are unavailable. java.util.Base64 (not android.util.Base64) so the
     * JVM unit tests exercise the real encoder; output is identical to
     * android.util.Base64.URL_SAFE|NO_WRAP|NO_PADDING.
     */
    fun authTokenQuery(password: String): String =
        "auth_token=" + Base64.getUrlEncoder().withoutPadding()
            .encodeToString("$USERNAME:$password".toByteArray(Charsets.UTF_8))
}