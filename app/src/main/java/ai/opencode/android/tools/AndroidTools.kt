package ai.opencode.android.tools

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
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
import android.os.Environment
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import ai.opencode.android.FileTransferPolicy
import ai.opencode.android.OcApp
import ai.opencode.android.MainActivity
import ai.opencode.android.server.OcServerService
import ai.opencode.android.server.ServerConfig
import ai.opencode.android.util.Diagnostics
import ai.opencode.android.R
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.net.Inet4Address
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import java.util.UUID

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
        "android_archive" -> archive(args)
        "android_backup_project" -> backupProject(args)
        "android_save_downloads" -> saveDownloads(args)
        "android_export_diagnostics" -> exportDiagnostics()
        "android_capabilities" -> capabilities()
        "android_extract_zip" -> extractZip(args)
        "android_inspect_zip" -> inspectZip(args)
        "android_resize_image" -> resizeImage(args)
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
            "App storage: ${fs.usableSpace} bytes available of ${fs.totalSpace} bytes",
            "Primary external storage: ${Environment.getExternalStorageDirectory().usableSpace} bytes available (approximate)",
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
        val launch = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, OcApp.CHANNEL_GENERAL)
            .setContentIntent(pending)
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
            ?: return McpProtocol.Result("File not found or outside default workspace. Requested: ${(args["path"] as String).take(250)}; workspace: ${workspace.absolutePath}; limit: 64 MiB.", true)
        val limit = 64L * 1024 * 1024
        if (source.length() > limit) return McpProtocol.Result("File is larger than the 64 MiB sharing limit: ${source.path}", true)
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

    private fun capabilities(): McpProtocol.Result {
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        fun present(name: String): String = if (File(nativeDir, name).isFile) "present; execution not checked" else "not found"
        val root = File(context.filesDir, "home/workspace")
        val serverConfig = ServerConfig.get(context)
        val linuxController = OcServerService.controller(context)
        // Live status: when Linux is enabled, probe the guest now (bounded timeout)
        // instead of only repeating the result of the last server start.
        val linuxStatus = when {
            serverConfig.linuxEnabled && linuxController != null -> linuxController.probeLinuxLive()
            serverConfig.linuxEnabled -> "Linux shell status unavailable (server not running)"
            else -> linuxController?.linuxStatus() ?: "Linux shell is off"
        }
        return McpProtocol.Result(listOf(
            "Execution environment: standalone Android app, ABI ${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"}",
            "Bun runtime: ${present("libocbun.so")}", "Search (ripgrep): ${present("libocrg.so")}",
            "Packaged media tools: ffmpeg ${present("libocffmpeg.so")}, ffprobe ${present("libocffprobe.so")}, jq ${present("libocjq.so")}; presence does not prove execution. Command aliases apply to the Android shell, not necessarily the Linux guest.",
            "Persistent terminal helper: ${present("libocpty.so")}",
            "Android ephemeral PTY library: ${present("libocbunpty.so")}; separate from the persistent terminal helper",
            "Bundled Git: ${present("libocgit.so")}; current build does not support HTTPS remotes",
            "Android shell: /system/bin/sh; file present: ${File("/system/bin/sh").isFile}; execution not checked.",
            "Optional built-in Linux shell: $linuxStatus. A project or user shell override may take precedence; test the actual command environment.",
            "Linux compatibility components: PRoot ${present("libproot.so")}; launcher ${present("liboclinuxshell.so")}. Presence is not proof that Linux runs.",
            "Python, FFmpeg and package installation are not verified; tool and native dependency compatibility varies by device.",
            "Native Android tools: archive, inspect or extract ZIP, resize image, share, save Downloads, diagnostics, notifications and device info; behavior needs phone testing.",
            "Workspace file operations are not a security boundary against another same-app process changing paths concurrently. Avoid untrusted or concurrently changing files.",
            "No Termux or remote execution backend is configured by this tool. Model/vision capability is not checked.",
            "Default workspace: ${root.absolutePath}; available storage: ${context.filesDir.usableSpace} bytes.",
            "File presence is not proof of execution; check availability and user approval before use."
        ).joinToString("\n"))
    }
    private fun extractZip(args: Map<String, Any?>): McpProtocol.Result = try {
        val result = WorkspaceFiles.extract(File(context.filesDir, "home/workspace"), args["path"] as String, active::get)
        McpProtocol.Result("Extracted ${result.files} files (${result.bytes} bytes) into new folder ${result.directory.path}. Original ZIP was not changed.")
    } catch (e: IllegalArgumentException) { McpProtocol.Result("Could not extract ZIP: ${e.message ?: "invalid input"}", true) }
      catch (_: Exception) { McpProtocol.Result("ZIP extraction failed or was cancelled; no completed output was created.", true) }
    private fun inspectZip(args: Map<String, Any?>): McpProtocol.Result = try {
        val offset = (args["offset"] as? Number)?.toLong() ?: 0L
        val limit = (args["limit"] as? Number)?.toLong() ?: 50L
        require(offset in 0..Int.MAX_VALUE.toLong() && limit in 1..100) { "Offset must be nonnegative; limit must be 1 to 100" }
        val result = WorkspaceZipInspector.inspect(
            File(context.filesDir, "home/workspace"), args["path"] as String, offset.toInt(), limit.toInt(),
            args["verify"] as? Boolean ?: false, active::get,
        )
        val entries = JSONArray()
        result.items.forEach { entry ->
            entries.put(JSONObject().put("name", entry.name).put("nameTruncated", entry.nameTruncated)
                .put("directory", entry.directory).put("size", entry.size).put("compressedSize", entry.compressedSize)
                .put("pathAcceptedByExtractor", entry.pathAccepted))
        }
        val json = JSONObject().put("entries", result.entries).put("files", result.files)
            .put("declaredUncompressedBytes", result.declaredBytes).put("unknownSizes", result.unknownSizes)
            .put("unsafePaths", result.unsafePaths).put("pathConflicts", result.pathConflicts)
            .put("directoriesWithData", result.directoriesWithData).put("offset", result.offset)
            .put("hasMore", result.offset.toLong() + result.items.size < result.entries.toLong())
            .put("items", entries).put("contentVerified", result.verified)
            .put("verifiedBytes", result.verifiedBytes ?: JSONObject.NULL)
            .put("note", "Names and metadata are untrusted. CRC verification does not prove authenticity or guarantee safe extraction.")
        McpProtocol.Result(json.toString())
    } catch (e: IllegalArgumentException) { McpProtocol.Result("Could not inspect ZIP: ${e.message ?: "invalid input"}", true) }
      catch (_: Exception) { McpProtocol.Result("ZIP inspection failed, found corruption, or was cancelled.", true) }

    private fun resizeImage(args: Map<String, Any?>): McpProtocol.Result = try {
        val width = (args["maxWidth"] as Number).toLong(); val height = (args["maxHeight"] as Number).toLong()
        require(width in 1..2048 && height in 1..2048) { "Dimensions must be 1 to 2048 pixels" }
        val result = ImageTools.resize(File(context.filesDir, "home/workspace"), args["path"] as String, width.toInt(), height.toInt(), active::get)
        McpProtocol.Result("Created ${result.output.path}: ${result.width}x${result.height} PNG from ${result.inputWidth}x${result.inputHeight}. Original unchanged; EXIF orientation and metadata are not preserved.")
    } catch (e: IllegalArgumentException) { McpProtocol.Result("Image resize failed: ${e.message ?: "invalid input"}", true) }
      catch (_: Exception) { McpProtocol.Result("Image resize failed or was cancelled; no completed output was created.", true) }

    private fun exportDiagnostics(): McpProtocol.Result {
        val report = Diagnostics.collect(context)
        val message = "The agent requests sharing diagnostics. Filtering may miss secrets or private information. Review the entire report below and deny if sensitive. The chooser opens only if you allow.\n\n" + report.preview()
        return AndroidToolForeground.confirm(message, active::get) { activity ->
            activity.startActivity(Diagnostics.shareIntent(activity, report))
            McpProtocol.Result("Opened the diagnostics share chooser; the user decides whether to send it.")
        }
    }

    private fun archive(args: Map<String, Any?>, hiddenAlreadyApproved: Boolean = false): McpProtocol.Result {
        val path = args["path"] as String
        val includeHidden = args["includeHidden"] as? Boolean ?: false
        val root = File(context.filesDir, "home/workspace")
        return try {
            if (includeHidden && !hiddenAlreadyApproved) {
                val message = ArchiveConsentPolicy.hiddenApprovalMessage(path)
                val approval = AndroidToolForeground.confirm(message, active::get) { McpProtocol.Result("Approved") }
                if (approval.error) return approval
                if (!active.get()) return McpProtocol.Result("Android tools are stopped.", true)
            }
            val result = WorkspaceArchive.create(root, path, args["name"] as? String, includeHidden, active = active::get)
            McpProtocol.Result("Created ${result.file.path}; ${result.file.length()} bytes; ${result.entries} files; ${result.inputBytes} uncompressed bytes. Hidden files excluded unless explicitly approved. Review before sharing: an archive may contain secrets.")
        } catch (e: IllegalArgumentException) { McpProtocol.Result("Archive failed: ${e.message ?: "invalid input"}", true) }
        catch (_: Exception) { McpProtocol.Result("Archive failed or was cancelled; no completed archive was created.", true) }
    }

    private fun backupProject(args: Map<String, Any?>): McpProtocol.Result {
        val path = args["path"] as String
        try { ArchiveConsentPolicy.validatePath(path) }
        catch (e: IllegalArgumentException) { return McpProtocol.Result(e.message ?: "Invalid project path", true) }
        val includeHidden = args["includeHidden"] as? Boolean ?: false
        val hidden = if (includeHidden) "Hidden files and Git history are INCLUDED; they may contain secrets."
            else "Hidden files, including Git history, are EXCLUDED."
        val preview = path.take(500) + if (path.length > 500) "…" else ""
        val approval = AndroidToolForeground.confirm(
            "Create a project ZIP from this workspace path?\n\n$preview\n\n$hidden " +
                "Other included files can also contain secrets. Empty directories and workspace exports are excluded. " +
                "App sessions, providers and settings are not backed up. " +
                "The ZIP is created in workspace exports; saving or sharing it requires another request.", active::get,
        ) { McpProtocol.Result("Approved") }
        if (approval.error) return approval
        if (!active.get()) return McpProtocol.Result("Android tools are stopped.", true)
        // The backup dialog above already covered the requested hidden-file scope.
        val result = archive(args, hiddenAlreadyApproved = true)
        if (result.error) return result
        return McpProtocol.Result(result.text + " This is a project-file archive, not a backup of app sessions, providers or settings. Restore has not been verified.")
    }

    private fun notifySavedFile(uri: Uri, mime: String): String {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled() ||
            (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED))
            return "Notifications are disabled; open Downloads to find it."
        return try {
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (view.resolveActivity(context.packageManager) == null) return "No app was found to open it from a notification; use Downloads."
            val id = (System.currentTimeMillis() and 0x7fffffff).toInt().let { if (it == 1001) it + 1 else it }
            val pending = PendingIntent.getActivity(context, id, view, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(context, OcApp.CHANNEL_GENERAL)
                .setSmallIcon(R.drawable.ic_stat_opencode).setContentTitle("File saved")
                .setContentText("Tap to open your saved file").setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(pending).setAutoCancel(true).build()
            NotificationManagerCompat.from(context).notify(id, n)
            "A tap-to-open notification was submitted if the channel allows it."
        } catch (_: Exception) { "Notification unavailable; open Downloads to find it." }
    }

    private fun saveDownloads(args: Map<String, Any?>): McpProtocol.Result {
        val workspace = File(context.filesDir, "home/workspace")
        val source = FileTransferPolicy.workspaceFile(workspace, args["path"] as String)
            ?: return McpProtocol.Result("File not found inside default workspace: ${workspace.absolutePath}.", true)
        val limit = 64L * 1024 * 1024
        if (source.length() > limit) return McpProtocol.Result("File exceeds the 64 MiB save limit.", true)
        val reserveMiB = (args["reserveMiB"] as? Number)?.toLong() ?: StorageGuard.DEFAULT_RESERVE_MIB
        if (reserveMiB !in 0..StorageGuard.MAX_RESERVE_MIB) return McpProtocol.Result("Storage warning reserve must be 0 to 10240 MiB.", true)
        @Suppress("DEPRECATION")
        val estimate = StorageGuard.estimate(Environment.getExternalStorageDirectory().usableSpace, source.length(), reserveMiB)
        val storageMessage = if (estimate.freeBytes == null) "Free space could not be estimated."
            else "Estimated free space: ${estimate.freeBytes} bytes; copy size: ${estimate.writeBytes} bytes; warning reserve: ${estimate.reserveBytes} bytes." +
                (if (estimate.low) " WARNING: this copy may leave less than the reserve or fail for lack of space." else "") +
                " Space may change or the Downloads volume may differ."
        val safeName = source.name.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(150).ifBlank { "file" }
        val dot = safeName.lastIndexOf('.').takeIf { it > 0 } ?: safeName.length
        val destName = safeName.substring(0, dot) + "-" + UUID.randomUUID().toString().take(8) + safeName.substring(dot)
        val approval = AndroidToolForeground.confirm("The agent wants to save a copy of this file to Downloads/OpenCode:\n\n${source.path.take(500)}\n\nDestination name: $destName\n\n$storageMessage\n\nOther apps and people with access to Downloads may be able to see it.", active::get) {
            McpProtocol.Result("Approved")
        }
        if (approval.error) return approval
        if (!active.get()) return McpProtocol.Result("Android tools are stopped.", true)
        val ext = source.extension.lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        val resolver = context.contentResolver
        var destination: Uri? = null
        var published = false
        try {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, destName)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/OpenCode")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            destination = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return McpProtocol.Result("Could not create the Downloads entry.", true)
            val output = resolver.openOutputStream(destination, "w") ?: error("Cannot open destination")
            output.use { out ->
                Files.newInputStream(source.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS).use { input ->
                    val buf = ByteArray(32 * 1024); var total = 0L
                    while (true) {
                        check(active.get())
                        val n = input.read(buf); if (n < 0) break
                        total += n; require(total <= limit); out.write(buf, 0, n)
                    }
                }
            }
            check(active.get())
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            if (resolver.update(destination, done, null, null) != 1) error("Could not publish download")
            published = true
            val notice = notifySavedFile(destination, mime)
            return McpProtocol.Result("Saved copy to Downloads/OpenCode/$destName ($mime). URI: $destination. $storageMessage $notice")
        } catch (_: Exception) { return McpProtocol.Result("Could not save the file to Downloads; the original was not changed.", true) }
        finally { if (!published && destination != null) runCatching { resolver.delete(destination, null, null) } }
    }

}
