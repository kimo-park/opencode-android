package ai.opencode.android.server

import android.content.Context
import android.os.Build
import java.security.SecureRandom

/**
 * Persistent server configuration: listen port, autostart preference, seccomp-shim toggle,
 * and the stable per-install server password.
 *
 * The password authenticates the WebView UI against the local server (HTTP Basic, exactly
 * like the desktop sidecar) and is used to pre-seed a session cookie so the user is not
 * asked to type it. It lives in app-private storage only.
 */
class ServerConfig private constructor(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var port: Int
        get() = normalizePort(prefs.getInt(KEY_PORT, DEFAULT_PORT))
        set(value) = prefs.edit().putInt(KEY_PORT, normalizePort(value)).apply()

    var autoStart: Boolean
        get() = prefs.getBoolean(KEY_AUTOSTART, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTOSTART, value).apply()

    /**
     * Whether to LD_PRELOAD the seccomp/close_range shim into the Bun child process.
     * Defaults to on for Android 12/12L (API 31-32), where zygote seccomp policies have
     * been observed to trap `close_range` and SIGSYS Bun at startup; the shim is harmless
     * (it emulates the syscall) but adds per-call overhead, so newer devices default off.
     */
    var shimEnabled: Boolean
        get() = prefs.getBoolean(KEY_SHIM, Build.VERSION.SDK_INT in 31..32)
        set(value) = prefs.edit().putBoolean(KEY_SHIM, value).apply()

    /** Opt-in: retain a larger recent-text tail when OpenCode compacts a conversation. */
    var extendedContext: Boolean
        get() = prefs.getBoolean(KEY_EXTENDED_CONTEXT, false)
        set(value) = prefs.edit().putBoolean(KEY_EXTENDED_CONTEXT, value).apply()

    /** Opt-in to upstream's experimental local index and conversation-search tools. */
    var searchableHistory: Boolean
        get() = prefs.getBoolean(KEY_SEARCHABLE_HISTORY, false)
        set(value) = prefs.edit().putBoolean(KEY_SEARCHABLE_HISTORY, value).apply()

    /** Linux shell and direct DNS are separate, explicitly approved opt-ins. */
    var linuxEnabled: Boolean
        get() = prefs.getBoolean(KEY_LINUX_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_LINUX_ENABLED, value).apply()

    var linuxDirectDns: Boolean
        get() = prefs.getBoolean(KEY_LINUX_DIRECT_DNS, false)
        set(value) = prefs.edit().putBoolean(KEY_LINUX_DIRECT_DNS, value).apply()

    val password: String
        get() {
            prefs.getString(KEY_PASSWORD, null)?.let { return it }
            val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
            val generated = bytes.joinToString("") { "%02x".format(it) }
            prefs.edit().putString(KEY_PASSWORD, generated).apply()
            return generated
        }

    /** Rotates the password (invalidates existing sessions); the server restarts with it. */
    fun rotatePassword(): String {
        val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val generated = bytes.joinToString("") { "%02x".format(it) }
        prefs.edit().putString(KEY_PASSWORD, generated).apply()
        return generated
    }

    companion object {
        const val DEFAULT_PORT = 4096

        /**
         * Pure, unit-tested: accepts 1024..65535; anything else (0, 80, 70000, a typo)
         * falls back to [DEFAULT_PORT]. Applied on both write and read so a bad
         * persisted value can never break spawning either.
         */
        fun normalizePort(raw: Int): Int = if (raw in 1024..65535) raw else DEFAULT_PORT
        private const val PREFS = "opencode-server"
        private const val KEY_PORT = "port"
        private const val KEY_AUTOSTART = "autostart"
        private const val KEY_EXTENDED_CONTEXT = "extended_context"
        private const val KEY_SEARCHABLE_HISTORY = "searchable_history"
        private const val KEY_SHIM = "shim"
        private const val KEY_PASSWORD = "password"
        private const val KEY_LINUX_ENABLED = "linux_enabled"
        private const val KEY_LINUX_DIRECT_DNS = "linux_direct_dns"

        @Volatile
        private var instance: ServerConfig? = null

        fun get(context: Context): ServerConfig =
            instance ?: synchronized(this) {
                instance ?: ServerConfig(context.applicationContext).also { instance = it }
            }
    }
}