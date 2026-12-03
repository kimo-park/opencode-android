package ai.opencode.android.util

import android.content.Context
import android.util.Log

object Logs {
    private const val TAG = "OpenCodeAndroid"
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun i(message: String) = Log.i(TAG, message)
    fun w(message: String, t: Throwable? = null) = Log.w(TAG, message, t)
    fun e(message: String, t: Throwable? = null) = Log.e(TAG, message, t)

    /** High-volume channel for the server process output. */
    fun server(line: String) {
        if (line.length > 4000) Log.i(TAG, line.take(4000) + "…") else Log.i(TAG, line)
    }
}