package ai.opencode.android

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.MimeTypeMap
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import ai.opencode.android.databinding.ActivityMainBinding
import ai.opencode.android.platform.OcPlatformBridge
import ai.opencode.android.tools.AndroidToolForeground
import ai.opencode.android.server.OcServerService
import ai.opencode.android.server.ServerConfig
import ai.opencode.android.server.ServerController
import ai.opencode.android.server.ServerState
import ai.opencode.android.server.SessionCookie
import ai.opencode.android.util.Logs
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/**
 * Hosts the OpenCode web UI in a WebView pointed at the on-device server
 * (http://127.0.0.1:<port>). The server itself serves the real SolidJS app from its
 * embedded archive, so this activity is a thin shell: authentication bootstrap,
 * Android capability bridges (file chooser, permissions, downloads, deep links),
 * back-button handling, and a boot/error overlay while the server starts.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var webView: WebView
    private lateinit var overlay: View
    private lateinit var overlayText: TextView
    private lateinit var config: ServerConfig

    private var pendingDeepLink: String? = null
    private var serverUp = false
    private var exitPromptAt = 0L

    // ---- File chooser (attachments: images, video, audio, any file) ----------------

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var filePickerState = FilePickerState()

    private val fileChooser =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            filePickerState.complete()
            val callback = filePathCallback
            filePathCallback = null
            if (callback == null) return@registerForActivityResult
            if (uris.isNullOrEmpty()) {
                callback.onReceiveValue(null)
                return@registerForActivityResult
            }
            // Persist read access so the page can re-read the files across reloads.
            for (uri in uris) {
                runCatching {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
            }
            // WebView accepts content:// URIs in file inputs on modern Chromium.
            callback.onReceiveValue(uris.toTypedArray())
        }

    // ---- Downloads (session export, file save) --------------------------------------

    private var pendingDownloadUrl: String? = null

    private val downloadLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val url = pendingDownloadUrl
            pendingDownloadUrl = null
            val target = result.data?.data
            if (result.resultCode != Activity.RESULT_OK || target?.scheme != "content" || url == null) return@registerForActivityResult
            Thread {
                val saved = runCatching {
                    // Only the effective local server may receive credentials. Never follow redirects.
                    val port = OcServerService.controller(this)?.status()?.port ?: config.port
                    check(FileTransferPolicy.localDownload(url, port)) { "Unsupported download address" }
                    val conn = URL(url).openConnection() as HttpURLConnection
                    try {
                        conn.instanceFollowRedirects = false
                        conn.setRequestProperty(
                            "Authorization",
                            "Basic " + Base64.getEncoder().encodeToString(
                                "opencode:${config.password}".toByteArray(),
                            ),
                        )
                        conn.connectTimeout = 10_000
                        conn.readTimeout = 120_000
                        // An unsolicited partial response is not a completed export.
                        check(conn.responseCode == HttpURLConnection.HTTP_OK) { "Server returned an error" }
                        val expected = conn.contentLengthLong
                        val encoding = conn.getHeaderField("Content-Encoding")
                        conn.inputStream.use { input ->
                            val output = contentResolver.openOutputStream(target)
                                ?: error("Destination could not be opened")
                            output.use {
                                val written = input.copyTo(it)
                                check(FileTransferPolicy.downloadLengthMatches(expected, written, encoding)) { "Download was incomplete" }
                            }
                        }
                    } finally { conn.disconnect() }
                }.isSuccess
                runOnUiThread {
                    Toast.makeText(this, if (saved) "File saved" else "Could not save file; the selected document may be incomplete.", Toast.LENGTH_LONG).show()
                }
            }.start()
        }

    // ---- Runtime permissions (microphone for voice input in the UI) ------------------

    private var pendingPermissionGrant: PermissionRequest? = null
    private var audioPermissionInFlight = false

    private val audioPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val request = pendingPermissionGrant
            pendingPermissionGrant = null
            audioPermissionInFlight = false
            if (request == null) return@registerForActivityResult
            if (!granted || !trustedPermissionRequest(request)) {
                request.deny()
                return@registerForActivityResult
            }
            val audio = request.resources.filter { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE }.toTypedArray()
            if (audio.isEmpty()) request.deny() else request.grant(audio)
        }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        config = ServerConfig.get(this)
        // The callback belongs to the old WebView and cannot survive recreation.
        // Keep the picker busy until its outstanding result is consumed, so that
        // that result cannot be delivered to an unrelated new file request.
        filePickerState = FilePickerState(savedInstanceState?.getBoolean("file_picker_in_flight") == true)
        pendingDownloadUrl = savedInstanceState?.getString("pending_download_url")
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        overlay = binding.bootOverlay
        overlayText = binding.bootOverlayText
        OcPlatformBridge.attach(this)

        webView = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                allowFileAccess = false
                allowContentAccess = true
                useWideViewPort = true
                loadWithOverviewMode = true
                cacheMode = WebSettings.LOAD_DEFAULT
                textZoom = 100
            }
            setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.oc_background))
            webViewClient = AppWebViewClient()
            webChromeClient = AppWebChromeClient()
            setDownloadListener { url, _, contentDisposition, mimeType, _ ->
                val port = OcServerService.controller(this@MainActivity)?.status()?.port ?: config.port
                if (!FileTransferPolicy.localDownload(url, port)) {
                    // blob: URLs belong to the WebView and cannot be fetched by URLConnection.
                    Toast.makeText(this@MainActivity, "This download type is not supported yet.", Toast.LENGTH_LONG).show()
                } else if (pendingDownloadUrl != null) {
                    Toast.makeText(this@MainActivity, "Finish the current download first.", Toast.LENGTH_SHORT).show()
                } else {
                    val filename = FileTransferPolicy.downloadName(contentDisposition, url, "opencode-export-${System.currentTimeMillis()}")
                    val suppliedMime = FileTransferPolicy.downloadMimeType(mimeType)
                    val extension = filename.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
                    val guessedMime = if (extension.isNotEmpty()) MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) else null
                    val safeMime = suppliedMime?.takeUnless { it == "application/octet-stream" }
                        ?: FileTransferPolicy.downloadMimeType(guessedMime) ?: suppliedMime ?: "application/octet-stream"
                    val picker = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(safeMime).putExtra(Intent.EXTRA_TITLE, filename)
                    pendingDownloadUrl = url
                    runCatching { downloadLauncher.launch(picker) }
                        .onFailure { pendingDownloadUrl = null; Toast.makeText(this@MainActivity, "Could not open the save picker.", Toast.LENGTH_LONG).show() }
                }
            }
            addJavascriptInterface(bridge, "AndroidBridge")
            OcPlatformBridge.registerWebView(this)
        }
        binding.webRoot.addView(webView)

        // Small always-visible entry point to Server settings (port, shim toggle,
        // password rotation, log tail). Sits above the WebView, below the boot
        // overlay while the overlay is shown.
        val settingsButton = TextView(this).apply {
            text = getString(R.string.server_settings)
            textSize = 12f
            isClickable = true
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.oc_accent))
            setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.oc_background))
            val padH = (12 * resources.displayMetrics.density).toInt()
            val padV = (7 * resources.displayMetrics.density).toInt()
            setPadding(padH, padV, padH, padV)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END,
            ).also {
                it.topMargin = (8 * resources.displayMetrics.density).toInt()
                it.marginEnd = (8 * resources.displayMetrics.density).toInt()
            }
            setOnClickListener {
                startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
            }
        }
        binding.webRoot.addView(settingsButton)

        binding.bootOverlayRetry.visibility = View.GONE
        binding.bootOverlayRetry.setOnClickListener { startServerIfNeeded(force = true) }

        handleIntent(intent)
        CookieManager.getInstance().setAcceptCookie(true)
        startServerIfNeeded(force = false)
    }


    private fun handleIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "opencode") {
            pendingDeepLink = data.toString()
            Logs.i("Received OpenCode deep link")
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
        if (serverUp) deliverDeepLink()
    }

    // ---- Server boot ---------------------------------------------------------------

    private fun startServerIfNeeded(force: Boolean) {
        if (force) {
            serverUp = false
            overlay.visibility = View.VISIBLE
            // The overlay is webRoot's first child but the opaque WebView is added
            // at runtime — raise the overlay so it is actually seen.
            overlay.bringToFront()
            overlayText.text = getString(R.string.server_booting)
            binding.bootOverlayRetry.visibility = View.GONE
            binding.bootProgress.visibility = View.VISIBLE
        }
        OcServerService.start(this)
        watchServerStatus()
    }

    private fun watchServerStatus() {
        val controller: ServerController? = OcServerService.controller(this)
        if (controller == null) {
            // Service not up yet; retry shortly.
            binding.webRoot.postDelayed({ watchServerStatus() }, 250)
            return
        }
        val status = controller.status()
        when (status.state) {
            ServerState.RUNNING -> {
                if (!serverUp) {
                    serverUp = true
                    runOnUiThread { loadUi() }
                }
                overlay.visibility = View.GONE
            }
            ServerState.FAILED -> {
                overlay.visibility = View.VISIBLE
                overlay.bringToFront()
                overlayText.text = getString(R.string.server_boot_failed) +
                    "\n" + (status.lastError ?: "")
                binding.bootOverlayRetry.visibility = View.VISIBLE
                binding.bootProgress.visibility = View.GONE
            }
            else -> {
                overlay.visibility = View.VISIBLE
                overlay.bringToFront()
                overlayText.text = getString(R.string.server_booting)
                binding.webRoot.postDelayed({ watchServerStatus() }, 400)
            }
        }
    }

    private fun loadUi() {
        // Use the controller's EFFECTIVE port: the server may have fallen back to a
        // neighbouring one when the configured port was occupied, and the session
        // cookie is per-port.
        val port = OcServerService.controller(this)?.status()?.port ?: config.port
        runOnUiThread {
            // Pre-seed the session cookie (HMAC scheme ported from server/src/auth.ts)
            // so the UI loads authenticated. This is the ONLY auth path: the URL must
            // never carry credentials — a ?auth_token= query would leak the password
            // into logcat, WebView history and the server's access log.
            CookieManager.getInstance().setCookie(
                "http://127.0.0.1:$port/",
                SessionCookie.cookieValue(config.password, port),
            )
            CookieManager.getInstance().flush()
            webView.loadUrl("http://127.0.0.1:$port/")
        }
    }

    private fun deliverDeepLink() {
        val link = pendingDeepLink ?: return
        pendingDeepLink = null
        // The web UI has no protocol-handler registration inside a WebView; hand the
        // link to the page and let its own routing consume it.
        webView.evaluateJavascript(
            "window.__ocAndroidDeepLink && window.__ocAndroidDeepLink(${org.json.JSONObject.quote(link)});",
            null,
        )
    }

    // ---- WebView clients -------------------------------------------------------------

    private fun trustedPermissionRequest(request: PermissionRequest): Boolean {
        if (!serverUp || isFinishing || isDestroyed) return false
        val port = OcServerService.controller(this)?.status()?.port ?: config.port
        return FileTransferPolicy.trustedPermission(request.origin.toString(), webView.url, port)
    }

    private inner class AppWebViewClient : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url
            val port = OcServerService.controller(this@MainActivity)?.status()?.port ?: config.port
            val trusted = FileTransferPolicy.trustedUiOrigin(url.toString(), port)
            // A subframe must never trigger an external activity. This does not by itself
            // solve JavascriptInterface exposure to all frames; see the security review.
            if (!request.isForMainFrame) return !trusted
            return when {
                url.scheme == "opencode" -> {
                    pendingDeepLink = url.toString()
                    if (serverUp) deliverDeepLink()
                    true
                }
                trusted -> false
                url.scheme in setOf("http", "https", "mailto", "tel", "geo", "market") -> {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, url)) }
                        .onFailure { Logs.e("Could not open external address", it) }
                    true
                }
                else -> true
            }
        }

        override fun onPageFinished(view: WebView, url: String) {
            super.onPageFinished(view, url)
            val port = OcServerService.controller(this@MainActivity)?.status()?.port ?: config.port
            if (FileTransferPolicy.trustedUiOrigin(url, port)) deliverDeepLink()
        }
    }

    private inner class AppWebChromeClient : WebChromeClient() {

        override fun onShowFileChooser(
            view: WebView,
            callback: ValueCallback<Array<Uri>>,
            fileChooserParams: FileChooserParams,
        ): Boolean {
            val port = OcServerService.controller(this@MainActivity)?.status()?.port ?: config.port
            if (!serverUp || view !== webView || !FileTransferPolicy.trustedUiOrigin(view.url.orEmpty(), port) || !filePickerState.begin()) {
                callback.onReceiveValue(null)
                return true
            }
            filePathCallback = callback
            val accepted = FileTransferPolicy.mimeTypes(fileChooserParams.acceptTypes)
            return runCatching {
                fileChooser.launch(accepted)
                true
            }.getOrDefault(false).also { ok ->
                if (!ok) {
                    callback.onReceiveValue(null)
                    filePathCallback = null
                    filePickerState.complete()
                    Toast.makeText(this@MainActivity, "Could not open the file picker.", Toast.LENGTH_LONG).show()
                }
            }.let { true } // callback was handled even if Android could not launch the picker
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            if (!trustedPermissionRequest(request) || pendingPermissionGrant != null || audioPermissionInFlight) {
                request.deny()
                return
            }
            val wanted = request.resources.map { it.toString() }
            val needsAudio = wanted.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
            val hasAudio = ContextCompat.checkSelfPermission(
                this@MainActivity,
                android.Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
            if (needsAudio && !hasAudio) {
                pendingPermissionGrant = request
                audioPermissionInFlight = true
                runCatching { audioPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO) }
                    .onFailure { pendingPermissionGrant = null; audioPermissionInFlight = false; request.deny() }
                return
            }
            // Grant the intersection of what the page wants and what we hold.
            val grantable = wanted.filter { resource ->
                resource == PermissionRequest.RESOURCE_AUDIO_CAPTURE && hasAudio ||
                    resource == PermissionRequest.RESOURCE_MIDI_SYSEX ||
                    resource == "android.webkit.resource.SYNCHRONIZED_MEDIA"
            }
            // Camera/video capture is not offered by this app (no CAMERA permission).
            if (grantable.isEmpty()) request.deny() else request.grant(grantable.toTypedArray())
        }

        override fun onPermissionRequestCanceled(request: PermissionRequest) {
            if (pendingPermissionGrant === request) pendingPermissionGrant = null
        }

        override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
            // ConsoleMessage's accessors are plain methods (message(), sourceId(),
            // lineNumber()) — not JavaBean getters, so no synthetic properties.
            Logs.server("chromium: ${msg.message()} (${msg.sourceId()}:${msg.lineNumber()})")
            return true
        }
    }

    // ---- SAF picker result (routed from OcPlatformBridge.pickDirectory) ---------------

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != OcPlatformBridge.PICK_REQUEST) return
        val uri = if (resultCode == RESULT_OK) data?.data else null
        bridge.onDirectoryPicked(uri)
    }

    /** Single bridge instance shared by the JS interface and the SAF picker callback. */
    private val bridge by lazy { OcPlatformBridge(this) }

    // ---- Back button / lifecycle -------------------------------------------------------

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack()
            return
        }
        val now = System.currentTimeMillis()
        if (now - exitPromptAt < 2200) {
            super.onBackPressed()
            return
        }
        exitPromptAt = now
        Toast.makeText(this, R.string.back_exit, Toast.LENGTH_SHORT).show()
    }

    override fun onPause() {
        AndroidToolForeground.paused(this)
        webView.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        AndroidToolForeground.resumed(this)
        webView.onResume()
        if (serverUp && webView.url == null) loadUi()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("file_picker_in_flight", filePickerState.inFlight)
        // This is an app-private saved state, not a URL exposed to an external app.
        pendingDownloadUrl?.let { outState.putString("pending_download_url", it) }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        pendingPermissionGrant?.deny()
        pendingPermissionGrant = null
        OcPlatformBridge.unregisterWebView(webView)
        OcPlatformBridge.detach(this)
        binding.webRoot.removeView(webView)
        webView.destroy()
        super.onDestroy()
    }
}