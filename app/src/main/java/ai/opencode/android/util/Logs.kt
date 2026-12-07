package ai.opencode.android.util

import android.content.Context
import android.util.Log
import ai.opencode.android.server.ServerConfig

object Logs {
    private const val TAG = "OpenCodeAndroid"
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun clean(value: String): String = LogRedactor.redact(value, appContext?.let { ServerConfig.get(it).password })
    fun i(message: String) = Log.i(TAG, clean(message))
    fun w(message: String, t: Throwable? = null) = Log.w(TAG, clean(message + (t?.let { "\n" + Log.getStackTraceString(it) } ?: "")))
    fun e(message: String, t: Throwable? = null) = Log.e(TAG, clean(message + (t?.let { "\n" + Log.getStackTraceString(it) } ?: "")))

    /** Best-effort redaction is not a guarantee that logcat contains no private data. */
    fun server(line: String) {
        val filtered = clean(line)
        Log.i(TAG, if (filtered.length > 4000) filtered.take(4000) + "…" else filtered)
    }
}
