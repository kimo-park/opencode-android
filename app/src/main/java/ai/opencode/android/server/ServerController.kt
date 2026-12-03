package ai.opencode.android.server

import android.content.Context
import ai.opencode.android.util.Logs
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

enum class ServerState { STOPPED, STARTING, RUNNING, RESTARTING, FAILED }

data class ServerStatus(
    val state: ServerState,
    val port: Int,
    val pid: Long?,
    val url: String?,
    val lastError: String?,
    val uptimeMillis: Long,
    val restartCount: Int,
)

/**
 * Owns the lifecycle of the local OpenCode server process:
 *  - ensures the runtime payload is staged (RuntimeStager)
 *  - spawns Bun-for-Android with the environment from ServerEnv
 *  - tails process output into logcat + a rotating-ish file log + an in-memory ring
 *  - health-polls the loopback HTTP endpoint and reports RUNNING
 *  - restarts with exponential backoff, with port fallback if the bind fails
 *
 * Runs entirely on-device; no PC, no remote server.
 */
class ServerController(
    private val context: Context,
    private val config: ServerConfig,
    private val onStatus: (ServerStatus) -> Unit = {},
) {

    @Volatile
    private var process: java.lang.Process? = null

    @Volatile
    private var state: ServerState = ServerState.STOPPED

    @Volatile
    private var desiredRunning: Boolean = false

    @Volatile
    private var currentPort: Int = config.port

    @Volatile
    private var lastError: String? = null

    @Volatile
    private var startedAt: Long = 0

    @Volatile
    private var restartCount: Int = 0

    private val monitor = Thread({ monitorLoop() }, "oc-server-monitor").apply { isDaemon = true }
    private val logRing = ArrayDeque<String>()
    private val logFile: File = File(context.filesDir, "logs/server.log").apply { parentFile?.mkdirs() }

    fun status(): ServerStatus {
        val running = state == ServerState.RUNNING
        val current = process
        var pidValue: Long? = null
        if (running && current != null) pidValue = childPid(current)
        val url: String? = if (running) "http://127.0.0.1:$currentPort" else null
        val uptime: Long = if (startedAt > 0) System.currentTimeMillis() - startedAt else 0L
        return ServerStatus(
            state,
            currentPort,
            pidValue,
            url,
            lastError,
            uptime,
            restartCount,
        )
    }

    /**
     * Best-effort child PID for display. Android's `java.lang.Process` (libcore, which
     * shadows the JDK class in android.jar) does not expose the standard Java 9+
     * `pid()`, so reflect for it: runtimes that have it report the PID, others get null.
     * Purely cosmetic — nothing depends on it.
     */
    private fun childPid(proc: java.lang.Process): Long? = runCatching {
        val method = proc.javaClass.methods.firstOrNull { it.name == "pid" && it.parameterCount == 0 }
        (method?.invoke(proc) as? Number)?.toLong()
    }.getOrNull()

    fun logTail(limit: Int = 200): String = synchronized(logRing) { logRing.takeLast(limit).joinToString("\n") }

    fun start() {
        desiredRunning = true
        lastError = null
        if (!monitor.isAlive) monitor.start() else monitor.interrupt()
    }

    fun stop() {
        desiredRunning = false
        destroyProcess()
        setState(ServerState.STOPPED)
    }

    fun restart() {
        destroyProcess()
        lastError = null
        setState(ServerState.RESTARTING)
    }

    private fun setState(next: ServerState) {
        if (state != next) {
            state = next
            onStatus(status())
        }
    }

    // ---- monitor loop -----------------------------------------------------------

    private fun monitorLoop() {
        var backoffMs = 1_000L
        var lastSpawnAt = 0L
        while (desiredRunning) {
            val proc = process
            if (proc == null) {
                val elapsed = System.currentTimeMillis() - lastSpawnAt
                if (elapsed < backoffMs) {
                    sleepQuiet(backoffMs - elapsed)
                    continue
                }
                lastSpawnAt = System.currentTimeMillis()
                val ok = runCatching { spawn() }.getOrElse { err ->
                    lastError = err.message ?: err.toString()
                    appendLog("spawn failed: $lastError")
                    false
                }
                if (!ok) {
                    restartCount++
                    backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
                    setState(ServerState.RESTARTING)
                    onStatus(status())
                    continue
                }
                backoffMs = 1_000L
            } else {
                // Process is alive: once it has run for a while, reset the backoff.
                if (System.currentTimeMillis() - startedAt > 60_000) backoffMs = 1_000L
                sleepQuiet(1_000)
            }
        }
    }

    private fun spawn(): Boolean {
        val stager = RuntimeStager(context)
        if (stager.needsStaging()) stager.ensureStaged { appendLog(it) }

        val nativeLibDir = context.applicationInfo.nativeLibraryDir
        val bun = File(nativeLibDir, "libocbun.so")
        if (!bun.isFile) {
            lastError = "Bun runtime not staged (missing libocbun.so in $nativeLibDir). Run scripts/stage-runtime.sh before building."
            return false
        }
        val runtimeDir = File(context.filesDir, "runtime")
        val entry = File(runtimeDir, "server/index.js")
        if (!entry.isFile) {
            lastError = "Server bundle missing at ${entry.absolutePath}"
            return false
        }
        val homeDir = File(context.filesDir, "home").apply { mkdirs() }
        val tmpDir = File(context.filesDir, "tmp").apply { mkdirs() }

        val launch = ServerEnv.build(
            ServerEnv.Input(
                bunPath = bun.absolutePath,
                entryPath = entry.absolutePath,
                runtimeDir = runtimeDir.absolutePath,
                homeDir = homeDir.absolutePath,
                tmpDir = tmpDir.absolutePath,
                nativeLibDir = nativeLibDir,
                password = config.password,
                port = currentPort,
                ptyBinPath = stagedExec(nativeLibDir, "libocpty.so").takeIf { it != null },
                rgPath = stagedExec(nativeLibDir, "libocrg.so").takeIf { it != null },
                gitPath = stagedExec(nativeLibDir, "libocgit.so").takeIf { it != null },
                shimPath = stagedExec(nativeLibDir, "libocshim.so").takeIf { config.shimEnabled && it != null },
            ),
        )

        val pb = ProcessBuilder(launch.command)
        pb.environment().clear()
        pb.environment().putAll(launch.environment)
        pb.directory(File(launch.workingDir))
        pb.redirectErrorStream(true)
        appendLog("spawn: ${launch.command.joinToString(" ")}")
        val proc = pb.start()
        process = proc
        startedAt = System.currentTimeMillis()

        Thread({ pumpOutput(proc) }, "oc-server-log").apply { isDaemon = true }.start()

        // Health-check window: server should answer HTTP within 90s. If the process dies
        // within 4s of spawn, treat it as a bind/start failure and fall back to the next
        // port (a previous install may have left 4096 occupied by another local server).
        val deadline = System.currentTimeMillis() + 90_000
        var fastExit = false
        while (System.currentTimeMillis() < deadline) {
            if (!proc.isAlive) {
                fastExit = System.currentTimeMillis() - startedAt < 4_000
                break
            }
            if (httpUp(currentPort)) {
                config.port = currentPort
                setState(ServerState.RUNNING)
                appendLog("server up on port $currentPort")
                return true
            }
            sleepQuiet(750)
        }
        if (proc.isAlive && !httpUp(currentPort)) {
            lastError = "server did not become healthy within 90s on port $currentPort"
            appendLog(lastError!!)
        }
        destroyProcess()
        if (fastExit && currentPort - ServerConfig.DEFAULT_PORT < 10) {
            appendLog("server exited immediately; trying next port")
            currentPort += 1
            return false
        }
        lastError = lastError ?: "server process exited"
        return false
    }

    private fun stagedExec(nativeLibDir: String, name: String): String? =
        File(nativeLibDir, name).takeIf { it.isFile }?.absolutePath

    private fun httpUp(port: Int): Boolean = runCatching {
        val conn = URL("http://127.0.0.1:$port/").openConnection() as HttpURLConnection
        conn.connectTimeout = 1_500
        conn.readTimeout = 1_500
        conn.requestMethod = "GET"
        // Any HTTP response (including 404 when the UI archive is empty) means the server
        // is up and listening.
        conn.responseCode
        true
    }.getOrDefault(false)

    private fun pumpOutput(proc: Process) = runCatching {
        proc.inputStream.bufferedReader().forEachLine { line ->
            val trimmed = line.trimEnd()
            if (trimmed.isNotEmpty()) {
                Logs.server(trimmed)
                synchronized(logRing) {
                    logRing.addLast(trimmed)
                    while (logRing.size > 500) logRing.removeFirst()
                }
                runCatching { logFile.appendText("$trimmed\n") }
            }
        }
        val code = runCatching { proc.waitFor() }.getOrNull()
        appendLog("server process exited (code=$code)")
        process = null
        if (desiredRunning) {
            setState(ServerState.RESTARTING)
            onStatus(status())
        } else {
            setState(ServerState.STOPPED)
            onStatus(status())
        }
    }

    private fun destroyProcess() {
        process?.let { proc ->
            runCatching { proc.destroy() }
            runCatching {
                if (!proc.waitFor(5, TimeUnit.SECONDS)) proc.destroyForcibly()
            }
        }
        process = null
    }

    private fun appendLog(line: String) {
        Logs.server(line)
        synchronized(logRing) {
            logRing.addLast(line)
            while (logRing.size > 500) logRing.removeFirst()
        }
        runCatching { logFile.appendText("$line\n") }
    }

    private fun sleepQuiet(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}