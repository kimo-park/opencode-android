package ai.opencode.android.tools

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.CodingErrorAction
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Loopback-only MCP transport, owned by the foreground server service. */
internal class AndroidToolsServer(
    private val token: String,
    private val call: (String, Map<String, Any?>) -> McpProtocol.Result,
) : AutoCloseable {
    private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val clients = Collections.synchronizedSet(mutableSetOf<Socket>())
    private val workers = ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS, ArrayBlockingQueue(8)).apply {
        allowCoreThreadTimeOut(true)
    }
    @Volatile private var closed = false
    private val started = AtomicBoolean(false)
    val port: Int get() = socket.localPort

    fun start() {
        check(!closed && started.compareAndSet(false, true)) { "Tools server already started or closed" }
        Thread({
            while (!closed) {
                val client = try { socket.accept() } catch (_: Exception) { break }
                clients.add(client)
                try {
                    workers.execute { try { handle(client) } finally { clients.remove(client); client.close() } }
                } catch (_: Exception) {
                    clients.remove(client)
                    client.close()
                }
            }
        }, "android-tools-accept").apply { isDaemon = true; start() }
    }

    private fun handle(client: Socket) {
        client.soTimeout = 5_000
        try {
            val input = client.getInputStream()
            val header = readHeader(input) ?: return respond(client, 400)
            val lines = header.split("\r\n")
            val request = lines.first().split(' ')
            if (request.size != 3 || request[2] != "HTTP/1.1") return respond(client, 400)
            val headers = mutableMapOf<String, String>()
            for (line in lines.drop(1)) {
                if (line.isEmpty()) continue
                val at = line.indexOf(':')
                if (at <= 0 || line.first().isWhitespace()) return respond(client, 400)
                val name = line.substring(0, at).lowercase(Locale.ROOT)
                if (!name.matches(Regex("[a-z0-9!#$%&'*+.^_`|~-]+")) || headers.containsKey(name)) return respond(client, 400)
                headers[name] = line.substring(at + 1).trim()
            }
            val rejection = McpHttpPolicy.reject(request[0], request[1], headers, port, token)
            if (rejection != null) return respond(client, rejection)
            val length = headers.getValue("content-length").toInt()
            val bytes = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = input.read(bytes, read, length - read)
                if (n <= 0) return respond(client, 400)
                read += n
            }
            val decoded = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString()
            val tokener = JSONTokener(decoded)
            val json = tokener.nextValue() as? JSONObject ?: return respond(client, 400)
            if (tokener.nextClean() != '\u0000') return respond(client, 400)
            @Suppress("UNCHECKED_CAST")
            val requestBody = fromJson(json, 0) as Map<String, Any?>
            val reply = McpProtocol.handle(requestBody, call)
            if (reply.notification) return respond(client, 202)
            val response = reply.body ?: return respond(client, 400)
            respond(client, 200, JSONObject(response).toString())
        } catch (_: Exception) {
            runCatching { respond(client, 400) }
        }
    }

    private fun readHeader(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        var matched = 0
        val terminator = byteArrayOf(13, 10, 13, 10)
        while (out.size() < McpHttpPolicy.MAX_HEADER_BYTES) {
            val byte = input.read()
            if (byte < 0 || byte == 0 || byte > 127) return null
            out.write(byte)
            matched = if (byte == terminator[matched].toInt()) matched + 1 else if (byte == 13) 1 else 0
            if (matched == 4) return out.toString("US-ASCII").removeSuffix("\r\n\r\n")
        }
        return null
    }

    private fun fromJson(value: Any?, depth: Int): Any? {
        require(depth < 32)
        return when (value) {
            null, JSONObject.NULL -> null
            is JSONObject -> value.keys().asSequence().associateWith { fromJson(value.get(it), depth + 1) }
            is JSONArray -> (0 until value.length()).map { fromJson(value.get(it), depth + 1) }
            is String, is Boolean, is Int, is Long, is Double -> value
            else -> throw IllegalArgumentException("Unsupported JSON")
        }
    }

    private fun respond(client: Socket, status: Int, body: String = "") {
        val reason = when (status) {
            200 -> "OK"; 202 -> "Accepted"; 400 -> "Bad Request"; 401 -> "Unauthorized"
            403 -> "Forbidden"; 404 -> "Not Found"; 405 -> "Method Not Allowed"
            411 -> "Length Required"; 413 -> "Content Too Large"; 415 -> "Unsupported Media Type"
            else -> "Error"
        }
        val payload = body.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 $status $reason\r\nConnection: close\r\nContent-Type: application/json\r\nContent-Length: ${payload.size}\r\n\r\n"
        client.getOutputStream().apply { write(header.toByteArray(Charsets.US_ASCII)); write(payload); flush() }
    }

    override fun close() {
        closed = true
        runCatching { socket.close() }
        synchronized(clients) { clients.toList().forEach { runCatching { it.close() } } }
        workers.shutdownNow()
    }
}
