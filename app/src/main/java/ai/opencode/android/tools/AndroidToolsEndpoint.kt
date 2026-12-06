package ai.opencode.android.tools

/** In-memory connection details; never put into diagnostics or persistent configuration. */
class AndroidToolsEndpoint(val port: Int, val token: String) {
    val url: String get() = "http://127.0.0.1:$port/mcp"
    override fun toString(): String = "AndroidToolsEndpoint(port=$port, token=[redacted])"
}
