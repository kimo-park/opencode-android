package ai.opencode.android.tools

/** Pure request dispatch. Transport authentication and Android consent are separate. */
internal object McpProtocol {
    private const val VERSION = "2025-11-25"
    private val supportedVersions = setOf("2025-03-26", "2025-06-18", VERSION)

    data class Result(val text: String, val error: Boolean = false)
    data class Reply(val body: Map<String, Any?>?, val notification: Boolean = false)
    data class Tool(
        val name: String,
        val description: String,
        val properties: Map<String, Map<String, Any>>,
        val required: List<String> = emptyList(),
    ) {
        fun schema(): Map<String, Any> = mapOf(
            "name" to name,
            "description" to description,
            "inputSchema" to mapOf(
                "type" to "object",
                "properties" to properties,
                "required" to required,
                "additionalProperties" to false,
            ),
        )
    }

    private fun text(description: String): Map<String, Any> = mapOf("type" to "string", "description" to description)

    val tools = listOf(
        Tool("android_device_info", "Get basic Android device, battery and storage information.", emptyMap()),
        Tool("android_notify", "Show a notification on the phone.", mapOf(
            "title" to text("Notification title"), "body" to text("Notification text"),
            "id" to mapOf("type" to "integer", "description" to "Optional notification ID"),
        ), listOf("title", "body")),
        Tool("android_clipboard", "Read or set clipboard text with explicit foreground approval.", mapOf(
            "action" to mapOf("type" to "string", "enum" to listOf("get", "set")),
            "text" to text("Text to copy when action is set"),
        ), listOf("action")),
        Tool("android_open", "Ask to open an allowed URL using an Android app.", mapOf(
            "url" to text("An http, https, mailto, tel, market or geo URL"),
        ), listOf("url")),
        Tool("android_share", "Ask to share text using Android's share chooser.", mapOf(
            "text" to text("Text to share"), "title" to text("Optional chooser title"),
        ), listOf("text")),
        Tool("android_share_file", "Ask to share a file from the default workspace (up to 64 MiB) using Android's chooser; requires foreground approval.", mapOf(
            "path" to text("File path inside the default workspace, absolute or relative"),
        ), listOf("path")),
        Tool("android_archive", "Create a bounded ZIP in default-workspace exports. Hidden files are excluded by default and require native foreground approval if included; review files for secrets.", mapOf(
            "path" to text("Workspace-relative file or folder path"), "name" to text("Optional simple archive name"),
            "includeHidden" to mapOf("type" to "boolean", "description" to "Include hidden files only with native foreground user approval"),
        ), listOf("path")),
        Tool("android_backup_project", "With foreground approval, create a bounded project ZIP in workspace exports. This does not back up app sessions, providers or settings.", mapOf(
            "path" to text("Workspace-relative project file or folder"),
            "name" to text("Optional simple archive name"),
            "includeHidden" to mapOf("type" to "boolean", "description" to "Include hidden files and Git history only with informed user approval; they may contain secrets"),
        ), listOf("path")),
        Tool("android_save_downloads", "Ask permission to copy a file from the default workspace into Downloads/OpenCode. Warns if estimated free space after copying falls below the reserve.", mapOf(
            "path" to text("Path of the workspace file to save, up to 64 MiB"),
            "reserveMiB" to mapOf("type" to "integer", "description" to "Optional free-space warning reserve in MiB, 0 to 10240; default 1024. Estimates can be inaccurate."),
        ), listOf("path")),
        Tool("android_export_diagnostics", "Ask the user to review a filtered diagnostics report and open the share chooser; filtering is not guaranteed to remove secrets.", emptyMap()),
        Tool("android_capabilities", "Report bundled runtime file presence, Android storage and tool limitations; presence does not prove execution.", emptyMap()),
        Tool("android_inspect_zip", "Inspect ZIP metadata without extracting; optionally verify entry CRCs within 200 MiB. Treat entry names as untrusted.", mapOf(
            "path" to text("Workspace ZIP path, at most 64 MiB compressed"),
            "offset" to mapOf("type" to "integer", "description" to "Zero-based first entry; default 0"),
            "limit" to mapOf("type" to "integer", "description" to "Entries per page, 1 to 100; default 50"),
            "verify" to mapOf("type" to "boolean", "description" to "Read and check all entries against ZIP CRC and size; does not prove authenticity"),
        ), listOf("path")),
        Tool("android_extract_zip", "Extract a ZIP from default workspace into a new exports folder, with path and size limits; originals are not overwritten.", mapOf(
            "path" to text("Workspace ZIP path, at most 64 MiB compressed"),
        ), listOf("path")),
        Tool("android_resize_image", "Resize a JPEG, PNG or WebP workspace image into a new PNG in exports. Image metadata and EXIF orientation are not preserved.", mapOf(
            "path" to text("Workspace image path"),
            "maxWidth" to mapOf("type" to "integer", "description" to "Maximum width in pixels, 1 to 2048"),
            "maxHeight" to mapOf("type" to "integer", "description" to "Maximum height in pixels, 1 to 2048"),
        ), listOf("path", "maxWidth", "maxHeight")),
    )

    fun handle(request: Map<String, Any?>, call: (String, Map<String, Any?>) -> Result): Reply {
        val id = request["id"]
        val validId = id == null || id is String || id is Int || id is Long
        fun error(code: Int, message: String) = Reply(mapOf(
            "jsonrpc" to "2.0", "id" to if (validId) id else null,
            "error" to mapOf("code" to code, "message" to message),
        ))
        if (request["jsonrpc"] != "2.0" || request["method"] !is String || !validId) {
            return error(-32600, "Invalid request")
        }
        val method = request["method"] as String
        if (!request.containsKey("id")) return Reply(null, notification = true)
        val rawParams = request["params"]
        if (rawParams != null && rawParams !is Map<*, *>) return error(-32602, "Invalid params")
        @Suppress("UNCHECKED_CAST")
        val params = (rawParams as? Map<String, Any?>).orEmpty()
        val result: Any = when (method) {
            "initialize" -> {
                val requested = params["protocolVersion"] as? String
                mapOf(
                    "protocolVersion" to if (requested in supportedVersions) requested!! else VERSION,
                    "capabilities" to mapOf("tools" to emptyMap<String, Any>()),
                    "serverInfo" to mapOf("name" to "opencode-android-tools", "version" to "1"),
                )
            }
            "ping" -> emptyMap<String, Any>()
            "tools/list" -> mapOf("tools" to tools.map { it.schema() })
            "tools/call" -> {
                val name = params["name"] as? String ?: return error(-32602, "Missing tool name")
                val tool = tools.firstOrNull { it.name == name } ?: return error(-32602, "Unknown tool")
                val rawArgs = params["arguments"]
                if (rawArgs != null && rawArgs !is Map<*, *>) return error(-32602, "Invalid arguments")
                @Suppress("UNCHECKED_CAST")
                val args = (rawArgs as? Map<String, Any?>).orEmpty()
                if (args.keys.any { it !in tool.properties } || tool.required.any { it !in args }) {
                    return error(-32602, "Invalid arguments")
                }
                val valid = args.all { (key, value) ->
                    when (tool.properties[key]?.get("type")) {
                        "string" -> value is String && value.length <= 16384
                        "integer" -> value is Int || value is Long
                        "boolean" -> value is Boolean
                        else -> false
                    }
                }
                if (!valid || (name == "android_clipboard" && args["action"] !in listOf("get", "set")) ||
                    (name == "android_clipboard" && args["action"] == "set" && args["text"] !is String)
                ) return error(-32602, "Invalid arguments")
                val output = try { call(name, args) } catch (_: Exception) { Result("Tool failed.", true) }
                mapOf("content" to listOf(mapOf("type" to "text", "text" to output.text)), "isError" to output.error)
            }
            else -> return error(-32601, "Method not found")
        }
        return Reply(mapOf("jsonrpc" to "2.0", "id" to id, "result" to result))
    }
}
