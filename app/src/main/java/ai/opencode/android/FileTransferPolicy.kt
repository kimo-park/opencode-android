package ai.opencode.android

import java.io.File
import java.net.URI

/** Small, framework-independent policy helpers for Android file transfers. */
internal object FileTransferPolicy {
    fun mimeTypes(raw: Array<String>?): Array<String> {
        val requested = raw.orEmpty().flatMap { it.split(',') }.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        // If an extension or unknown filter occurs, don't silently exclude that file type.
        if (requested.isEmpty() || requested.any { !it.matches(Regex("[a-z0-9!#$&^_.+*-]+/[a-z0-9!#$&^_.+*-]+")) }) {
            return arrayOf("*/*")
        }
        return requested.distinct().toTypedArray()
    }

    /** Limit privileged WebView top-level navigation to the effective loopback server. */
    fun trustedUiOrigin(url: String, port: Int): Boolean = try {
        val uri = URI(url)
        uri.scheme == "http" && uri.host == "127.0.0.1" && uri.port == port && uri.userInfo == null
    } catch (_: Exception) { false }

    /** Permission origin AND the visible top-level page must match the live local UI. */
    fun trustedPermission(origin: String, page: String?, port: Int): Boolean =
        page != null && trustedUiOrigin(origin, port) && trustedUiOrigin(page, port)

    fun localDownload(url: String, port: Int): Boolean = try {
        val uri = URI(url)
        uri.scheme == "http" && uri.host == "127.0.0.1" && uri.port == port &&
            uri.userInfo == null && uri.fragment == null
    } catch (_: Exception) { false }

    fun workspaceFile(workspace: File, requested: String): File? = try {
        val root = workspace.canonicalFile
        val input = File(requested)
        val file = (if (input.isAbsolute) input else File(root, requested)).canonicalFile
        if (file.path.startsWith(root.path + File.separator) && file.isFile) file else null
    } catch (_: Exception) { null }
}
