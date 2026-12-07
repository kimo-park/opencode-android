package ai.opencode.android.tools

import android.Manifest
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.webkit.MimeTypeMap
import android.os.BatteryManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import ai.opencode.android.FileTransferPolicy
import ai.opencode.android.OcApp
import ai.opencode.android.R
import java.io.File
import java.nio.file.Files
import java.net.Inet4Address
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean

/** Android operations. Clipboard, opening and sharing always require native confirmation. */
internal class AndroidTools(private val context: Context) : AutoCloseable {
    private val active = AtomicBoolean(true)

    override fun close() {
        active.set(false)
        AndroidToolForeground.cancelPending()
    }

    fun call(name: String, args: Map<String, Any?>): McpProtocol.Result {
        if (!active.get()) return McpProtocol.Result("Android tools are stopped.", true)
        return when (name) {
        "android_device_info" -> deviceInfo()
        "android_notify" -> notify(args)
        "android_clipboard" -> clipboard(args)
        "android_open" -> open(args)
        "android_share" -> share(args)
        "android_share_file" -> shareFile(args)
        else -> McpProtocol.Result("Unknown tool.", true)
        }
    }

    private fun deviceInfo(): McpProtocol.Result {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percent = if (level >= 0 && scale > 0) "${level * 100 / scale}%" else "unknown"
        val charging = when (battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL -> "yes"
            BatteryManager.BATTERY_STATUS_DISCHARGING, BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "no"
            else -> "unknown"
        }
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val network = cm?.activeNetwork
        val capabilities = network?.let { cm.getNetworkCapabilities(it) }
        val networkType = when {
            capabilities == null -> "none or unknown"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "other"
        }
        val ip = network?.let { cm.getLinkProperties(it) }?.linkAddresses
            ?.map { it.address }?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress ?: "unavailable"
        val metrics = context.resources.displayMetrics
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "unknown"
        val fs = context.filesDir
        return McpProtocol.Result(listOf(
            "Device: ${Build.MANUFACTURER} ${Build.MODEL}",
            "Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "ABI: ${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"}",
            "App: $version", "Battery: $percent; charging: $charging",
            "Storage: ${fs.usableSpace} bytes available of ${fs.totalSpace} bytes",
            "Network: $networkType; IPv4: $ip",
            "Screen: ${(metrics.widthPixels / metrics.density).toInt()} x ${(metrics.heightPixels / metrics.density).toInt()} dp",
        ).joinToString("\n"))
    }

    private fun notify(args: Map<String, Any?>): McpProtocol.Result {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            return McpProtocol.Result("Notifications are disabled. Enable them in Android settings.", true)
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled())
            return McpProtocol.Result("Notifications are disabled. Enable them in Android settings.", true)
        val title = (args["title"] as String).take(200)
        val body = (args["body"] as String).take(1000)
        if (title.isBlank() || body.isBlank()) return McpProtocol.Result("Notification title and body must not be empty.", true)
        val id = (args["id"] as? Number)?.toLong()?.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())?.toInt()
            ?: (System.currentTimeMillis() and 0x7fffffff).toInt()
        if (id == 1001) return McpProtocol.Result("Notification ID is reserved.", true)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return McpProtocol.Result("Notifications unavailable.", true)
        if (manager.getNotificationChannel(OcApp.CHANNEL_GENERAL)?.importance == NotificationManager.IMPORTANCE_NONE)
            return McpProtocol.Result("The general notification channel is disabled in Android settings.", true)
        val notification = NotificationCompat.Builder(context, OcApp.CHANNEL_GENERAL)
            .setSmallIcon(R.drawable.ic_stat_opencode).setContentTitle(title).setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body)).setAutoCancel(true).build()
        manager.notify(id, notification)
        return McpProtocol.Result("Notification submitted to Android.")
    }

    private fun clipboard(args: Map<String, Any?>): McpProtocol.Result {
        val action = args["action"] as String
        val message = if (action == "get")
            "The agent wants to read your clipboard. It may contain private information."
        else {
            val value = args["text"] as String
            val preview = value.take(500) + if (value.length > 500) "…" else ""
            "The agent wants to replace your clipboard with:\n\n$preview"
        }
        return AndroidToolForeground.confirm(message, active::get) { activity ->
            val manager = activity.getSystemService(ClipboardManager::class.java)
                ?: return@confirm McpProtocol.Result("Clipboard unavailable.", true)
            if (action == "set") {
                manager.setPrimaryClip(ClipData.newPlainText("OpenCode", args["text"] as String))
                McpProtocol.Result("Clipboard text copied.")
            } else {
                val clip = manager.primaryClip
                val text = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).text else null
                if (text == null) McpProtocol.Result("No readable clipboard text; it may be empty or Android may have blocked access.", true)
                else McpProtocol.Result(text.toString().take(16384))
            }
        }
    }

    private fun open(args: Map<String, Any?>): McpProtocol.Result {
        val value = args["url"] as String
        val uri = try { URI(value) } catch (_: Exception) { return McpProtocol.Result("Invalid URL.", true) }
        val scheme = uri.scheme?.lowercase()
        if (value.any { it.isISOControl() } || scheme !in setOf("http", "https", "mailto", "tel", "market", "geo") ||
            ((scheme == "http" || scheme == "https") && (uri.host == null || uri.userInfo != null))
        ) return McpProtocol.Result("This URL is not allowed.", true)
        val preview = value.take(500) + if (value.length > 500) "…" else ""
        return AndroidToolForeground.confirm("The agent wants to open this address:\n\n$preview", active::get) { activity ->
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(value)))
            McpProtocol.Result("Android was asked to open the address.")
        }
    }

    private fun share(args: Map<String, Any?>): McpProtocol.Result {
        val text = args["text"] as String
        if (text.isBlank()) return McpProtocol.Result("Nothing to share.", true)
        val title = (args["title"] as? String)?.take(100) ?: "Share with"
        val preview = text.take(500) + if (text.length > 500) "…" else ""
        return AndroidToolForeground.confirm("The agent wants to open the share chooser for:\n\n$preview", active::get) { activity ->
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            activity.startActivity(Intent.createChooser(send, title))
            McpProtocol.Result("Android was asked to open the share chooser; the user decides whether to share.")
        }
    }

    private fun shareFile(args: Map<String, Any?>): McpProtocol.Result {
        val workspace = File(context.filesDir, "home/workspace")
        val source = FileTransferPolicy.workspaceFile(workspace, args["path"] as String)
            ?: return McpProtocol.Result("File not found inside the default workspace.", true)
        val limit = 16L * 1024 * 1024
        if (source.length() > limit) return McpProtocol.Result("File is larger than the 16 MiB sharing limit.", true)
        // The copy is private cache, never the original; Android may later evict it.
        val shareRoot = File(context.cacheDir, "shared")
        if (!shareRoot.isDirectory && !shareRoot.mkdirs()) return McpProtocol.Result("Cannot prepare file sharing.", true)
        val temporary = runCatching { Files.createTempDirectory(shareRoot.toPath(), "share-").toFile() }.getOrNull()
            ?: return McpProtocol.Result("Cannot prepare file sharing.", true)
        val safeName = source.name.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(160).ifBlank { "file" }
        val copy = File(temporary, safeName)
        var launched = false
        try {
            source.inputStream().use { input ->
                copy.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > limit) throw IllegalArgumentException("File too large")
                        output.write(buffer, 0, count)
                    }
                }
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", copy)
            val extension = source.extension.lowercase()
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
            return AndroidToolForeground.confirm(
                "The agent wants to share a copy of this workspace file:\n\n${source.path.take(500)}\n\nChoose an app in the next step.", active::get,
            ) { activity ->
                val send = Intent(Intent.ACTION_SEND).setType(mime).apply {
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri("Shared file", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                activity.startActivity(Intent.createChooser(send, "Share file"))
                launched = true
                McpProtocol.Result("Android was asked to open the file share chooser. The user decides whether to send it.")
            }
        } catch (_: Exception) {
            return McpProtocol.Result("Could not prepare the file for sharing.", true)
        } finally {
            if (!launched) { copy.delete(); temporary.delete() }
        }
    }

}
