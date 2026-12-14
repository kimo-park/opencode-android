package ai.opencode.android.tools

import org.junit.Assert.*
import org.junit.Test

class McpProtocolTest {
    private fun request(method: String, params: Any? = emptyMap<String, Any>()): Map<String, Any?> =
        mapOf("jsonrpc" to "2.0", "id" to 1, "method" to method, "params" to params)

    @Suppress("UNCHECKED_CAST")
    private fun result(reply: McpProtocol.Reply): Map<String, Any?> = reply.body!!["result"] as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun error(reply: McpProtocol.Reply): Map<String, Any?> = reply.body!!["error"] as Map<String, Any?>

    private val noCall: (String, Map<String, Any?>) -> McpProtocol.Result = { _, _ -> throw AssertionError("Unexpected call") }

    @Test fun initializeNegotiatesOnlySupportedVersions() {
        val supported = McpProtocol.handle(request("initialize", mapOf("protocolVersion" to "2025-06-18")), noCall)
        assertEquals("2025-06-18", result(supported)["protocolVersion"])
        val unknown = McpProtocol.handle(request("initialize", mapOf("protocolVersion" to "2099-01-01")), noCall)
        assertEquals("2025-11-25", result(unknown)["protocolVersion"])
    }

    @Test fun catalogContainsFourteenNamedToolsAndCompleteSchemas() {
        val tools = result(McpProtocol.handle(request("tools/list"), noCall))["tools"] as List<*>
        assertEquals(14, tools.size)
        assertEquals(McpProtocol.tools.map { it.name }.toSet(), tools.map { (it as Map<*, *>)["name"] }.toSet())
        tools.forEach {
            val schema = (it as Map<*, *>)["inputSchema"] as Map<*, *>
            assertEquals("object", schema["type"])
            assertTrue(schema["properties"] is Map<*, *>)
            assertTrue(schema["required"] is List<*>)
            assertEquals(false, schema["additionalProperties"])
        }
    }

    @Test fun toolResultAndErrorReachClient() {
        val good = McpProtocol.handle(request("tools/call", mapOf("name" to "android_device_info"))) { _, _ ->
            McpProtocol.Result("test")
        }
        assertEquals(false, result(good)["isError"])
        val failure = McpProtocol.handle(request("tools/call", mapOf("name" to "android_device_info"))) { _, _ ->
            throw IllegalStateException("sensitive details")
        }
        assertEquals(true, result(failure)["isError"])
        assertFalse(failure.body.toString().contains("sensitive details"))
    }

    @Test fun clipboardArgumentsMustBeValid() {
        val bad = listOf(
            mapOf("action" to "set"), mapOf("action" to "delete"),
            mapOf("action" to "get", "extra" to "value"), mapOf("action" to 7),
        )
        bad.forEach {
            val r = McpProtocol.handle(request("tools/call", mapOf("name" to "android_clipboard", "arguments" to it)), noCall)
            assertEquals(-32602, error(r)["code"])
        }
    }

    @Test fun shareFileRequiresPath() {
        val invalid = McpProtocol.handle(request("tools/call", mapOf("name" to "android_share_file")), noCall)
        assertEquals(-32602, error(invalid)["code"])
        val good = McpProtocol.handle(request("tools/call", mapOf("name" to "android_share_file", "arguments" to mapOf("path" to "image.png")))) { name, args ->
            assertEquals("android_share_file", name)
            assertEquals("image.png", args["path"])
            McpProtocol.Result("requested")
        }
        assertEquals(false, result(good)["isError"])
    }

    @Test fun archiveSchemaEnforcesRequiredAndBooleanArguments() {
        val absent = McpProtocol.handle(request("tools/call", mapOf("name" to "android_archive")), noCall)
        assertEquals(-32602, error(absent)["code"])
        val bad = McpProtocol.handle(request("tools/call", mapOf("name" to "android_archive", "arguments" to mapOf("path" to ".", "includeHidden" to "true"))), noCall)
        assertEquals(-32602, error(bad)["code"])
        val good = McpProtocol.handle(request("tools/call", mapOf("name" to "android_archive", "arguments" to mapOf("path" to ".", "includeHidden" to true)))) { n, args ->
            assertEquals("android_archive", n); assertEquals(true, args["includeHidden"]); McpProtocol.Result("ok")
        }
        assertEquals(false, result(good)["isError"])
    }
    @Test fun backupProjectRequiresAPathAndExplicitBooleanForHiddenFiles() {
        val missing = McpProtocol.handle(request("tools/call", mapOf("name" to "android_backup_project")), noCall)
        assertEquals(-32602, error(missing)["code"])
        val bad = McpProtocol.handle(request("tools/call", mapOf("name" to "android_backup_project", "arguments" to mapOf("path" to "project", "includeHidden" to "yes"))), noCall)
        assertEquals(-32602, error(bad)["code"])
        val good = McpProtocol.handle(request("tools/call", mapOf("name" to "android_backup_project", "arguments" to mapOf("path" to "project", "includeHidden" to false)))) { n, args ->
            assertEquals("android_backup_project", n); assertEquals(false, args["includeHidden"]); McpProtocol.Result("ok")
        }
        assertEquals(false, result(good)["isError"])
    }
    @Test fun saveDownloadsRequiresPath() {
        val invalid = McpProtocol.handle(request("tools/call", mapOf("name" to "android_save_downloads")), noCall)
        assertEquals(-32602, error(invalid)["code"])
        val good = McpProtocol.handle(request("tools/call", mapOf("name" to "android_save_downloads", "arguments" to mapOf("path" to "report.zip")))) { n, _ ->
            assertEquals("android_save_downloads", n); McpProtocol.Result("ok")
        }
        assertEquals(false, result(good)["isError"])
        val withReserve = McpProtocol.handle(request("tools/call", mapOf("name" to "android_save_downloads", "arguments" to mapOf("path" to "report.zip", "reserveMiB" to 2048)))) { _, args ->
            assertEquals(2048, args["reserveMiB"]); McpProtocol.Result("ok")
        }
        assertEquals(false, result(withReserve)["isError"])
        val badReserve = McpProtocol.handle(request("tools/call", mapOf("name" to "android_save_downloads", "arguments" to mapOf("path" to "report.zip", "reserveMiB" to "large"))), noCall)
        assertEquals(-32602, error(badReserve)["code"])
    }

    @Test fun newToolsRequireCorrectArguments() {
        for (name in listOf("android_extract_zip", "android_resize_image")) {
            val invalid = McpProtocol.handle(request("tools/call", mapOf("name" to name)), noCall)
            assertEquals(-32602, error(invalid)["code"])
        }
        val bad = McpProtocol.handle(request("tools/call", mapOf("name" to "android_resize_image", "arguments" to mapOf("path" to "a.png", "maxWidth" to "500", "maxHeight" to 500))), noCall)
        assertEquals(-32602, error(bad)["code"])
        for ((name, args) in listOf("android_capabilities" to emptyMap<String, Any>(), "android_extract_zip" to mapOf("path" to "test.zip"), "android_resize_image" to mapOf("path" to "a.png", "maxWidth" to 100, "maxHeight" to 200))) {
            val reply = McpProtocol.handle(request("tools/call", mapOf("name" to name, "arguments" to args))) { actual, _ -> assertEquals(name, actual); McpProtocol.Result("ok") }
            assertEquals(false, result(reply)["isError"])
        }
    }

    @Test fun zipInspectionValidatesAndRoutesArguments() {
        val missing = McpProtocol.handle(request("tools/call", mapOf("name" to "android_inspect_zip")), noCall)
        assertEquals(-32602, error(missing)["code"])
        val bad = McpProtocol.handle(request("tools/call", mapOf("name" to "android_inspect_zip", "arguments" to mapOf("path" to "a.zip", "verify" to "true"))), noCall)
        assertEquals(-32602, error(bad)["code"])
        val good = McpProtocol.handle(request("tools/call", mapOf("name" to "android_inspect_zip", "arguments" to mapOf("path" to "a.zip", "offset" to 10, "limit" to 25, "verify" to true)))) { name, args ->
            assertEquals("android_inspect_zip", name); assertEquals(true, args["verify"]); McpProtocol.Result("ok")
        }
        assertEquals(false, result(good)["isError"])
    }

    @Test fun notificationsDoNotReceiveResponses() {
        val reply = McpProtocol.handle(mapOf("jsonrpc" to "2.0", "method" to "notifications/initialized"), noCall)
        assertTrue(reply.notification)
        assertNull(reply.body)
    }

    @Test fun rejectsMalformedRequestAndUnknownMethods() {
        assertEquals(-32600, error(McpProtocol.handle(mapOf("jsonrpc" to "1.0", "id" to 1, "method" to "ping"), noCall))["code"])
        assertEquals(-32601, error(McpProtocol.handle(request("unknown"), noCall))["code"])
        assertEquals(-32602, error(McpProtocol.handle(request("ping", "bad"), noCall))["code"])
    }
}
