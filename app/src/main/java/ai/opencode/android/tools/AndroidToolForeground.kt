package ai.opencode.android.tools

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Native, per-call consent; an OpenCode "always allow" cannot bypass this gate. */
internal object AndroidToolForeground {
    private val main = Handler(Looper.getMainLooper())
    private val busy = AtomicBoolean(false)
    @Volatile private var activity: WeakReference<Activity>? = null
    private val pendingLock = Any()
    private var cancelPending: (() -> Unit)? = null

    fun cancelPending() {
        synchronized(pendingLock) { cancelPending?.invoke() }
    }

    fun resumed(value: Activity) { activity = WeakReference(value) }
    fun paused(value: Activity) { if (activity?.get() === value) activity = null }

    fun confirm(message: String, allowed: () -> Boolean, action: (Activity) -> McpProtocol.Result): McpProtocol.Result {
        if (!busy.compareAndSet(false, true)) return McpProtocol.Result("Another Android request is awaiting approval.", true)
        val done = CountDownLatch(1)
        val settled = AtomicBoolean(false)
        var answer = McpProtocol.Result("Request timed out or was cancelled.", true)
        var dialog: AlertDialog? = null
        fun finish(value: McpProtocol.Result) {
            if (settled.compareAndSet(false, true)) { answer = value; done.countDown() }
        }
        synchronized(pendingLock) {
            if (!allowed()) {
                busy.set(false)
                return McpProtocol.Result("Android tools are stopped.", true)
            }
            cancelPending = { finish(McpProtocol.Result("Request cancelled because the service stopped.", true)) }
        }
        try {
            main.post {
                val owner = activity?.get()
                if (settled.get()) return@post
                if (owner == null || owner.isFinishing || owner.isDestroyed || !owner.hasWindowFocus()) {
                    finish(McpProtocol.Result("Bring OpenCode to the foreground and try again.", true))
                    return@post
                }
                dialog = AlertDialog.Builder(owner)
                    .setTitle("Allow Android tool?")
                    .setMessage(message)
                    .setNegativeButton("Deny") { _, _ -> finish(McpProtocol.Result("Denied by user.", true)) }
                    .setPositiveButton("Allow") { _, _ ->
                        if (!settled.compareAndSet(false, true)) return@setPositiveButton
                        answer = if (!allowed() || activity?.get() !== owner || owner.isFinishing || owner.isDestroyed) {
                            McpProtocol.Result("OpenCode is no longer in the foreground.", true)
                        } else {
                            try { action(owner) } catch (_: Exception) { McpProtocol.Result("Android could not complete the request.", true) }
                        }
                        done.countDown()
                    }
                    .setOnCancelListener { finish(McpProtocol.Result("Denied by user.", true)) }
                    .create().also { it.show() }
            }
            if (!done.await(45, TimeUnit.SECONDS)) finish(McpProtocol.Result("Request timed out.", true))
            return answer
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            finish(McpProtocol.Result("Request cancelled.", true))
            return answer
        } finally {
            // On timeout, mark settled before dismissing so a late tap cannot perform the action.
            settled.set(true)
            synchronized(pendingLock) { cancelPending = null }
            main.post { dialog?.dismiss() }
            busy.set(false)
        }
    }
}
