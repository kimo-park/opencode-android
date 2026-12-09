package ai.opencode.android.platform

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.core.app.NotificationCompat
import ai.opencode.android.OcApp
import ai.opencode.android.R
import ai.opencode.android.util.LogRedactor
import ai.opencode.android.server.OcServerService
import ai.opencode.android.server.ServerConfig
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.CopyOnWriteArrayList

/**
 * JavascriptInterface bridge exposed to the WebView page as `window.AndroidBridge`.
 *
 * The bundled web UI runs unmodified; this bridge exists so the page (and any future
 * local UI additions or debug tooling) can reach Android capabilities the browser
 * sandbox cannot: server lifecycle control, log access, notifications, vibration, and
 * Storage-Access-Framework directory picking.
 *
 * All @JavascriptInterface methods are invoked on a WebView JavaBridge background
 * thread; they never touch views directly. Asynchronous results (pickDirectory) are
 * delivered via `window.__ocBridgeCallback(id, json)` on every registered WebView.
 *
 * ProGuard: keeps are declared in app/proguard-rules.pro (this class and its
 * @JavascriptInterface methods must survive minification — the page looks them up by
 * name at runtime).
 */
class OcPlatformBridge(private val context: Context) {

    private val config get() = ServerConfig.get(context)
    private val pendingPickup = AtomicReference<String?>(null)

    // ---- Synchronous info/control ---------------------------------------------------

    @JavascriptInterface
    fun getVersion(): String =
        "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) / app " +
            runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()

    @JavascriptInterface
    fun getServerInfo(): String {
        val status = OcServerService.controller(context)?.status()
        val json = JSONObject()
            .put("port", config.port)
            .put("state", status?.state?.name ?: "STOPPED")
            .put("url", status?.url ?: JSONObject.NULL)
            .put("pid", status?.pid ?: JSONObject.NULL)
            .put("uptimeMillis", status?.uptimeMillis ?: 0)
            .put("restartCount", status?.restartCount ?: 0)
            .put("lastError", status?.lastError?.let { LogRedactor.redact(it, config.password) } ?: JSONObject.NULL)
        return json.toString()
    }

    @JavascriptInterface
    fun getLogTail(limit: Int): String =
        LogRedactor.redact(OcServerService.controller(context)?.logTail(limit.coerceIn(1, 500)) ?: "", config.password)

    @JavascriptInterface
    fun restartServer() {
        OcServerService.start(context, OcServerService.ACTION_RESTART)
    }

    @JavascriptInterface
    fun stopServer() {
        OcServerService.start(context, OcServerService.ACTION_STOP)
    }

    @JavascriptInterface
    fun showNotification(title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val notification = NotificationCompat.Builder(context, OcApp.CHANNEL_GENERAL)
            .setSmallIcon(R.drawable.ic_stat_opencode)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .build()
        nm.notify(System.currentTimeMillis().toInt(), notification)
    }

    @JavascriptInterface
    fun vibrate(milliseconds: Int) {
        val vm = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            vm.vibrate(VibrationEffect.createOneShot(milliseconds.coerceIn(1, 1000).toLong(), VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vm.vibrate(milliseconds.toLong())
        }
    }

    // ---- Asynchronous: SAF folder picking --------------------------------------------

    /**
     * Asks the host activity to open a Storage-Access-Framework directory picker
     * (ACTION_OPEN_DOCUMENT_TREE). The result is delivered to
     * `window.__ocBridgeCallback(id, json)` with either {ok:true, treeUri, displayName}
     * or {ok:false, error}.
     *
     * NOTE: SAF URIs are not POSIX paths. With MANAGE_EXTERNAL_STORAGE granted the app
     * can resolve picked content to real /sdcard paths for the agent; without it, the
     * picked tree is only reachable through the ContentResolver. See docs/LIMITATIONS.md.
     */
    @JavascriptInterface
    fun pickDirectory(callbackId: String) {
        val activity = currentActivity?.get()
        if (activity == null) {
            deliver(callbackId, JSONObject().put("ok", false).put("error", "no activity attached"))
            return
        }
        if (!pendingPickup.compareAndSet(null, callbackId)) {
            deliver(callbackId, JSONObject().put("ok", false).put("error", "picker already open"))
            return
        }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
            )
            putExtra(Intent.EXTRA_TITLE, "Choose the OpenCode workspace folder")
        }
        activity.runOnUiThread {
            runCatching { activity.startActivityForResult(intent, PICK_REQUEST) }
                .onFailure {
                    if (pendingPickup.compareAndSet(callbackId, null)) {
                        deliver(callbackId, JSONObject().put("ok", false).put("error", "could not open picker"))
                    }
                }
        }
    }

    /** Called by the host activity's onActivityResult when the SAF picker returns. */
    fun onDirectoryPicked(treeUri: Uri?) {
        // The pending callback id is the single outstanding pick (one picker at a time).
        val id = pendingPickup.getAndSet(null) ?: return
        val json = if (treeUri != null) {
            JSONObject()
                .put("ok", true)
                .put("treeUri", treeUri.toString())
                .put("displayName", treeUri.lastPathSegment ?: "")
        } else {
            JSONObject().put("ok", false).put("error", "cancelled")
        }
        deliver(id, json)
    }

    private fun deliver(callbackId: String, json: JSONObject) {
        val script =
            "window.__ocBridgeCallback && window.__ocBridgeCallback(${JSONObject.quote(callbackId)}, $json);"
        for (webView in webViews) {
            runCatching { webView.post { webView.evaluateJavascript(script, null) } }
        }
    }

    companion object {
        const val PICK_REQUEST = 0x0C0DE

        private val currentActivity = AtomicRef<Activity>()
        private val webViews = CopyOnWriteArrayList<WebView>()

        /** Called by the host activity in onCreate/onDestroy. */
        fun attach(activity: Activity) = currentActivity.set(activity)
        fun detach(activity: Activity) = currentActivity.compareAndSet(activity, null)

        fun registerWebView(webView: WebView) {
            webViews.add(webView)
        }

        fun unregisterWebView(webView: WebView) {
            webViews.remove(webView)
        }
    }

    /** Tiny weak-reference holder without java.lang.ref boilerplate at call sites. */
    private class AtomicRef<T> {
        @Volatile
        private var ref: WeakReference<T>? = null
        fun set(value: T) { ref = WeakReference(value) }
        fun get(): T? = ref?.get()
        fun compareAndSet(expected: T, value: T?) {
            if (ref?.get() === expected) ref = value?.let { WeakReference(it) }
        }
    }
}