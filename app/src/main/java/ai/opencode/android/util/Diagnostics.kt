package ai.opencode.android.util

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import ai.opencode.android.BuildConfig
import ai.opencode.android.server.OcServerService
import ai.opencode.android.server.ServerConfig
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** User-reviewed, explicitly shared diagnostic snapshot; no provider config or sessions. */
internal object Diagnostics {
    data class Report(val device: String, val config: String, val log: String) {
        fun preview() = "DEVICE\n$device\n\nCONFIG\n$config\n\nRECENT SERVER LOG\n$log"
    }
    fun collect(context: Context): Report {
        val config = ServerConfig.get(context)
        val controller = OcServerService.controller(context)
        val status = controller?.status()
        val device = "OpenCode ${BuildConfig.VERSION_NAME}\nAndroid ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
            "Device ${Build.MANUFACTURER} ${Build.MODEL}\nABI ${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"}\n" +
            "App storage available ${context.filesDir.usableSpace} bytes\n"
        val settings = JSONObject().put("port", config.port).put("autostart", config.autoStart)
            .put("shim", config.shimEnabled).put("serverState", status?.state?.name ?: "STOPPED")
            .put("lastError", status?.lastError?.let { LogRedactor.redact(it, config.password) } ?: JSONObject.NULL).toString(2)
        val logs = LogRedactor.redact(controller?.logTail(120)?.takeLast(12_000) ?: "(no running server logs)", config.password)
        return Report(device, settings, logs)
    }
    fun shareIntent(context: Context, report: Report): Intent {
        val root = File(context.cacheDir, "shared")
        check(root.isDirectory || root.mkdirs())
        val dir = Files.createTempDirectory(root.toPath(), "diagnostics-").toFile()
        val file = File(dir, "opencode-diagnostics.zip")
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                listOf("device.txt" to report.device, "config.json" to report.config, "server.log" to report.log).forEach { (name, value) ->
                    zip.putNextEntry(ZipEntry(name)); zip.write(value.toByteArray(Charsets.UTF_8)); zip.closeEntry()
                }
            }
            check(file.length() <= 5L * 1024 * 1024)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            return Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/zip").apply {
                putExtra(Intent.EXTRA_STREAM, uri); clipData = ClipData.newRawUri("Diagnostics", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, "Share reviewed diagnostics")
        } catch (e: Exception) { file.delete(); dir.delete(); throw e }
    }
}
