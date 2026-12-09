package ai.opencode.android

import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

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

    /** A provider receives a concrete, validated MIME type, never a wildcard or header parameters. */
    fun downloadMimeType(raw: String?): String? {
        val type = raw?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT) ?: return null
        if (type.length > 127 || !type.matches(Regex("[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+"))) return null
        return type
    }

    /** Compare length when it describes the actual response bytes; unknown/encoded sizes cannot be verified here. */
    fun downloadLengthMatches(expected: Long, written: Long, contentEncoding: String?): Boolean {
        require(written >= 0)
        val identity = contentEncoding.isNullOrBlank() || contentEncoding.equals("identity", ignoreCase = true)
        return expected < 0 || !identity || expected == written
    }

    /** Sanitize an untrusted server-supplied suggestion; the user chooses the final name. */
    fun downloadName(disposition: String?, url: String, fallback: String): String {
        val header = disposition?.take(8192).orEmpty()
        fun parameter(name: String): String? {
            val match = Regex("(?:^|;)\\s*${Regex.escape(name)}\\s*=\\s*(?:\"([^\"]*)\"|([^;]*))", RegexOption.IGNORE_CASE).find(header)
            return match?.let { (if (it.groups[1] != null) it.groupValues[1] else it.groupValues[2]).trim() }?.takeIf { it.isNotBlank() }
        }
        val encoded = parameter("filename*")?.let { value ->
            if (!value.startsWith("UTF-8''", ignoreCase = true)) null
            else runCatching { URLDecoder.decode(value.substring(7).replace("+", "%2B"), "UTF-8") }.getOrNull()
        }
        val fromUrl = runCatching { URI(url).path?.substringAfterLast('/') }.getOrNull()
        val raw = encoded ?: parameter("filename") ?: fromUrl ?: fallback
        var name = raw.map { char ->
            if (char == '/' || char == '\\' || char.isISOControl() || Character.getType(char) == Character.FORMAT.toInt()) '_' else char
        }.joinToString("").trim().take(180)
        if (name.lastOrNull()?.isHighSurrogate() == true) name = name.dropLast(1)
        if (name.isBlank() || name == "." || name == "..") return fallback
        return name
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
