package ai.opencode.android.server

import android.content.Context
import ai.opencode.android.util.Logs
import ai.opencode.android.util.LogRedactor
import ai.opencode.android.util.BoundedLogLines
import ai.opencode.android.tools.AndroidToolsEndpoint
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal fun configurePtySocketDirectory(environment: MutableMap<String, String>, tmpDir: File) {
    environment["OPENCODE_PTY_SOCKET_DIR"] = tmpDir.absolutePath
}

/** Expose the extracted executable by its normal name without replacing user files. */
internal fun prepareBundledGitCommand(privateDir: File, gitBinary: File): File {
    require(gitBinary.isFile) { "Bundled Git executable is missing" }
    val target = gitBinary.absoluteFile.toPath().normalize()
    // Package-manager updates can change nativeLibraryDir. Give each target its own
    // directory so a stale symlink never needs to be overwritten or followed.
    val digest = MessageDigest.getInstance("SHA-256").digest(target.toString().toByteArray(Charsets.UTF_8))
        .take(12).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    val binDir = File(privateDir, "git-command/$digest")
    Files.createDirectories(binDir.toPath())
    val link = File(binDir, "git").toPath()
    if (!Files.exists(link, LinkOption.NOFOLLOW_LINKS)) {
        try {
            Files.createSymbolicLink(link, target)
        } catch (e: java.nio.file.FileAlreadyExistsException) {
            // Another start created it; verify its target below.
        }
    }
    check(Files.isSymbolicLink(link) && Files.readSymbolicLink(link) == target) {
        "Refusing to replace an unexpected file at $link"
    }
    return binDir
}

internal fun configureBundledGitCommand(environment: MutableMap<String, String>, binDir: File) {
    val dir = binDir.absolutePath
    val previousPath = environment["PATH"].orEmpty()
    environment["PATH"] = if (previousPath.isEmpty()) dir else "$dir${File.pathSeparator}$previousPath"
    environment["GIT_EXEC_PATH"] = dir
}

// Keep the default project separate from the app's staged runtime and its assets.
internal fun serverWorkingDirectory(homeDir: File): File = File(homeDir, "workspace")

// A listening socket or an HTTP error page is not a usable UI.
internal fun uiResponseError(statusCode: Int, contentType: String?): String? = when {
    statusCode != 200 -> "UI returned HTTP $statusCode"
    !contentType.orEmpty().startsWith("text/html", ignoreCase = true) ->
        "UI returned unexpected content type: ${contentType ?: "none"}"
    else -> null
}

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
    private val androidToolsEndpoint: () -> AndroidToolsEndpoint? = { null },
    private val linuxDnsFile: () -> File = { error("Linux DNS monitor is not configured") },
    private val onStatus: (ServerStatus) -> Unit = {},
) {

    @Volatile
    private var process: java.lang.Process? = null

    @Volatile
    private var state: ServerState = ServerState.STOPPED

    @Volatile
    private var desiredRunning: Boolean = false

    /**
     * Effective listen port. Seeded from config, refreshed from config on every
     * user-initiated start()/restart(), and allowed to drift upward (bounded
     * fallback) while the configured port stays occupied. Never written back to
     * config: the user's setting survives fallbacks. status().port reports this.
     */
    @Volatile
    private var currentPort: Int = config.port

    @Volatile
    private var lastError: String? = null

    @Volatile
    private var linuxStatusText: String = "Linux shell is off"
    internal fun linuxStatus(): String = linuxStatusText

    private val linuxProbing = AtomicBoolean(false)

    /**
     * Build a Linux shell candidate from the *current* install on every call:
     * nativeLibraryDir is re-read from applicationInfo, so an APK update that moves
     * the extracted libraries is picked up without any hardcoded path.
     */
    private fun prepareLinuxCandidate(workspace: File): ServerEnv.LinuxShell {
        check(android.os.Build.SUPPORTED_ABIS.contains("arm64-v8a")) { "Unsupported architecture" }
        val native = File(context.applicationInfo.nativeLibraryDir)
        check(LinuxRuntimeIntegrity.verify(native)) { "Linux runtime integrity check failed" }
        val prepared = LinuxShellPaths.prepare(context.filesDir, native, workspace)
        // Shared storage is included only when Android's existing all-files
        // permission has already been granted. PRoot is not a sandbox.
        @Suppress("DEPRECATION")
        val shared = if (android.os.Environment.isExternalStorageManager()) {
            android.os.Environment.getExternalStorageDirectory().absoluteFile
                .takeIf { it.isDirectory }?.path
        } else null
        return prepared.copy(
            dnsFile = if (config.linuxDirectDns) linuxDnsFile().absolutePath else null,
            sharedStorage = shared,
        )
    }

    /**
     * Live guest probe used by Settings ("Test Linux shell") and android_capabilities.
     * Runs the same prepare + probe as a server start and refreshes the stored status.
     * Safe to call while the server is stopped; never starts the server.
     */
    internal fun probeLinuxLive(timeoutSeconds: Long = 20): String {
        if (!config.linuxEnabled) return "Linux shell is off. Turn it on in Settings, then test again."
        if (!linuxProbing.compareAndSet(false, true)) return "$linuxStatusText (a Linux probe is already running)"
        return try {
            val homeDir = File(context.filesDir, "home")
            val workspace = serverWorkingDirectory(homeDir).apply { mkdirs() }
            runCatching { LinuxShellPaths.removeStaleTmpLauncher(context.filesDir) }
            val selection = LinuxShellSelector.select(
                true,
                prepare = { prepareLinuxCandidate(workspace) },
                probe = { LinuxGuestProbe.probe(it, timeoutSeconds) },
            )
            synchronized(lifecycleLock) { linuxStatusText = selection.status }
            appendLog("Linux shell test: ${selection.status}")
            selection.status
        } catch (error: Exception) {
            val status = "Linux shell test failed (${LinuxShellSelector.sanitizeReason(error.message)}); using the Android shell"
            synchronized(lifecycleLock) { linuxStatusText = status }
            status
        } finally {
            linuxProbing.set(false)
        }
    }

    /** Write the opt-in project goal file for the instructions overlay, or remove it when disabled. */
    private fun prepareProjectGoalFile(homeDir: File): String? {
        val file = File(homeDir, ".config/opencode/android-goal.md")
        val goal = config.projectGoal
        if (!config.projectGoalEnabled || goal.isBlank()) {
            runCatching {
                if (file.isFile && !Files.isSymbolicLink(file.toPath())) Files.delete(file.toPath())
            }
            return null
        }
        val parent = file.parentFile ?: return null
        if (!parent.isDirectory) parent.mkdirs()
        file.writeText(goal + "\n")
        return file.absolutePath
    }

    @Volatile
    private var startedAt: Long = 0

    @Volatile
    private var restartCount: Int = 0

    /** Consecutive failed spawn attempts since the last success or start() call. */
    @Volatile
    private var consecutiveFailures: Int = 0

    @Volatile
    private var monitor: Thread? = null

    /** Single lock guarding start()/stop()/restart() and monitor-thread creation. */
    private val lifecycleLock = Any()
    private var lifecycleGeneration = 0L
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

    fun start() = synchronized(lifecycleLock) {
        consecutiveFailures = 0
        lastError = null
        // Pick up config changes (e.g. a port set while stopped) — but never yank the
        // port out from under a live server.
        if (process == null) currentPort = config.port
        desiredRunning = true
        ensureMonitorLocked()
    }

    fun stop() {
        val previous = synchronized(lifecycleLock) {
            desiredRunning = false
            lifecycleGeneration++
            process
        }
        setState(ServerState.STOPPED)
        // Capture the intended child: a delayed teardown must not kill a newer server.
        destroyProcessAsync("stop", previous)
    }

    fun restart() {
        val previous = synchronized(lifecycleLock) {
            // A user-initiated restart always starts fresh with the configured port.
            currentPort = config.port
            consecutiveFailures = 0
            lastError = null
            desiredRunning = false
            lifecycleGeneration++
            process
        }
        setState(ServerState.RESTARTING)
        destroyProcessAsync("restart", previous)
        start()
    }

    /** Guarantees a live monitor thread; the caller must hold [lifecycleLock]. */
    private fun ensureMonitorLocked() {
        val existing = monitor
        if (existing != null && existing.isAlive) return
        Thread({ monitorLoop() }, "oc-server-monitor").apply {
            isDaemon = true
            monitor = this
            start()
        }
    }

    private fun setState(next: ServerState) {
        if (state != next) {
            state = next
            onStatus(status())
        }
    }

    /** Outcome of a single spawn attempt inside the monitor loop. */
    private enum class SpawnOutcome {
        /** The server passed its health check and is RUNNING. */
        OK,

        /** Transient failure: retry with backoff, until MAX_CONSECUTIVE_SPAWN_FAILURES. */
        RETRY,

        /** Stop or restart invalidated this pending launch. */
        CANCELLED,

        /** Permanent failure (payload missing, staging broken): retrying is pointless. */
        PERMANENT,
    }

    private companion object {
        /** Give up with FAILED after this many consecutive retryable spawn failures. */
        const val MAX_CONSECUTIVE_SPAWN_FAILURES = 3

        /** Port fallback: try at most this many ports above the configured one. */
        const val MAX_PORT_FALLBACK = 10
    }

    /**
     * Records a terminal startup failure: sets FAILED with a concrete reason and stops
     * the monitor loop. The foreground notification and MainActivity's overlay + Retry
     * button pick it up from there; start() clears the state and revives the monitor.
     */
    private fun failStartup(reason: String) {
        lastError = reason
        appendLog("server failed to start: $reason")
        desiredRunning = false
        setState(ServerState.FAILED)
        onStatus(status())
    }

    // ---- monitor loop -----------------------------------------------------------

    private fun monitorLoop() {
        try {
            runMonitorLoop()
        } finally {
            synchronized(lifecycleLock) {
                if (monitor === Thread.currentThread()) monitor = null
                // start() can race with this thread exiting after a stop.
                if (desiredRunning) ensureMonitorLocked()
            }
        }
    }

    private fun runMonitorLoop() {
        var backoffMs = 1_000L
        var lastSpawnAt = 0L
        while (desiredRunning) {
            val proc = process
            if (proc == null) {
                val spawnDueAt = lastSpawnAt + backoffMs
                if (System.currentTimeMillis() < spawnDueAt) {
                    // Sleep in short slices so stop()/start() take effect within ~0.4s
                    // without needing to interrupt this thread.
                    while (desiredRunning && System.currentTimeMillis() < spawnDueAt) sleepQuiet(400)
                    continue
                }
                lastSpawnAt = System.currentTimeMillis()
                val attemptGeneration = synchronized(lifecycleLock) { lifecycleGeneration }
                val outcome = runCatching { spawn() }.getOrElse { err ->
                    lastError = err.message ?: err.toString()
                    appendLog("spawn failed: $lastError")
                    SpawnOutcome.RETRY
                }
                if (synchronized(lifecycleLock) { !desiredRunning || lifecycleGeneration != attemptGeneration }) continue
                if (outcome == SpawnOutcome.CANCELLED) continue
                if (outcome != SpawnOutcome.OK) {
                    if (outcome == SpawnOutcome.PERMANENT) {
                        failStartup(lastError ?: "server failed to start")
                        return
                    }
                    consecutiveFailures++
                    restartCount++
                    if (consecutiveFailures >= MAX_CONSECUTIVE_SPAWN_FAILURES) {
                        failStartup(
                            lastError ?: "server failed to start after $consecutiveFailures attempts",
                        )
                        return
                    }
                    backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
                    setState(ServerState.RESTARTING)
                    onStatus(status())
                    continue
                }
                consecutiveFailures = 0
                backoffMs = 1_000L
            } else {
                // Process is alive: once it has run for a while, reset the backoff.
                if (System.currentTimeMillis() - startedAt > 60_000) backoffMs = 1_000L
                sleepQuiet(1_000)
            }
        }
    }

    private fun spawn(): SpawnOutcome {
        val generation = synchronized(lifecycleLock) { lifecycleGeneration }
        val runtimeDir = try {
            VersionedRuntimeStager(context).ensureStaged { appendLog(it) }
        } catch (t: Throwable) {
            lastError = "Runtime staging failed: ${t.message ?: t.toString()}"
            appendLog(lastError!!)
            return SpawnOutcome.PERMANENT
        }

        val skillDir = try {
            VersionedSkillStager(context).stage()
        } catch (t: Throwable) {
            lastError = "Android skill staging failed: ${t.message ?: "unknown error"}"
            appendLog(lastError!!)
            return SpawnOutcome.PERMANENT
        }

        val nativeLibDir = context.applicationInfo.nativeLibraryDir
        val bun = File(nativeLibDir, "libocbun.so")
        if (!bun.isFile) {
            lastError = "Bun runtime not staged (missing libocbun.so in $nativeLibDir). Run scripts/stage-runtime.sh before building."
            return SpawnOutcome.PERMANENT
        }
        val entry = File(runtimeDir, "server/index.js")
        if (!entry.isFile) {
            lastError = "Server bundle missing at ${entry.absolutePath}"
            return SpawnOutcome.PERMANENT
        }
        val homeDir = File(context.filesDir, "home").apply { mkdirs() }
        val tmpDir = File(context.filesDir, "tmp").apply { mkdirs() }
        // These symlinks only name executables already extracted from the signed APK.
        // A conflict disables the convenience names, not the server itself.
        val toolLinks = try {
            NativeToolLinks.prepare(context.filesDir, File(nativeLibDir))?.absolutePath
        } catch (_: Exception) {
            appendLog("Packaged tool command names unavailable; existing files were left untouched.")
            null
        }
        val gitPath = stagedExec(nativeLibDir, "libocgit.so")
        val tools = androidToolsEndpoint()
        // The UI archive is resolved relative to its module, not the project cwd.
        val workspace = serverWorkingDirectory(homeDir)
        if (!workspace.isDirectory && !workspace.mkdirs()) {
            lastError = "Cannot create the default workspace at ${workspace.absolutePath}"
            return SpawnOutcome.PERMANENT
        }
        val selectedLinux = LinuxShellSelector.select(config.linuxEnabled, prepare = {
            check(android.os.Build.SUPPORTED_ABIS.contains("arm64-v8a")) { "Unsupported architecture" }
            val native = File(nativeLibDir)
            check(LinuxRuntimeIntegrity.verify(native)) { "Linux runtime integrity check failed" }
            val prepared = LinuxShellPaths.prepare(context.filesDir, native, workspace)
            // Shared storage is included only when Android's existing all-files
            // permission has already been granted. PRoot is not a sandbox.
            @Suppress("DEPRECATION")
            val shared = if (android.os.Environment.isExternalStorageManager()) {
                android.os.Environment.getExternalStorageDirectory().absoluteFile
                    .takeIf { it.isDirectory }?.path
            } else null
            prepared.copy(
                dnsFile = if (config.linuxDirectDns) linuxDnsFile().absolutePath else null,
                sharedStorage = shared,
            )
        }, probe = { LinuxGuestProbe.probe(it) })
        synchronized(lifecycleLock) {
            if (!desiredRunning || lifecycleGeneration != generation) return SpawnOutcome.CANCELLED
            linuxStatusText = selectedLinux.status
        }
        if (config.linuxEnabled) appendLog(selectedLinux.status)

        val launch = ServerEnv.build(
            ServerEnv.Input(
                bunPath = bun.absolutePath,
                entryPath = entry.absolutePath,
                runtimeDir = runtimeDir.absolutePath,
                homeDir = homeDir.absolutePath,
                tmpDir = tmpDir.absolutePath,
                nativeLibDir = nativeLibDir,
                extraPathDirs = listOfNotNull(toolLinks),
                password = config.password,
                port = currentPort,
                ptyBinPath = stagedExec(nativeLibDir, "libocpty.so").takeIf { it != null },
                // Only an explicitly packaged Android-native FFI library is selected.
                // Without it, preserve the existing runtime behavior.
                bunPtyLibPath = stagedExec(nativeLibDir, "libocbunpty.so"),
                rgPath = stagedExec(nativeLibDir, "libocrg.so").takeIf { it != null },
                gitPath = gitPath,
                shimPath = stagedExec(nativeLibDir, "libocshim.so").takeIf { config.shimEnabled && it != null },
                androidToolsUrl = tools?.url,
                androidSkillDir = skillDir.absolutePath,
                extendedContext = config.extendedContext,
                searchableHistory = config.searchableHistory,
                linuxShell = selectedLinux.shell,
            ),
        )

        val pb = ProcessBuilder(launch.command)
        pb.environment().clear()
        pb.environment().putAll(launch.environment)
        configurePtySocketDirectory(pb.environment(), tmpDir)
        if (gitPath != null) {
            runCatching { prepareBundledGitCommand(context.filesDir, File(gitPath)) }
                .onSuccess { configureBundledGitCommand(pb.environment(), it) }
                .onFailure { appendLog("Could not expose bundled Git on PATH: ${it.message}") }
        }
        pb.directory(workspace)
        pb.redirectErrorStream(true)
        appendLog("spawn: ${launch.command.joinToString(" ")}")
        val proc = synchronized(lifecycleLock) {
            if (!desiredRunning || lifecycleGeneration != generation) return SpawnOutcome.CANCELLED
            pb.start().also {
                process = it
                startedAt = System.currentTimeMillis()
                try {
                    // A private pipe avoids exposing the tool credential in the child
                    // environment, command line, or user-visible config documents.
                    it.outputStream.use { pipe ->
                        tools?.token?.let { token -> pipe.write(token.toByteArray(Charsets.UTF_8)) }
                    }
                } catch (t: Throwable) {
                    it.destroy()
                    if (process === it) process = null
                    throw t
                }
            }
        }

        Thread({ pumpOutput(proc) }, "oc-server-log").apply { isDaemon = true }.start()

        // Health-check window: server should answer HTTP within 90s. If the process dies
        // within 4s of spawn, treat it as a bind/start failure and fall back to the next
        // port (a previous install may have left 4096 occupied by another local server).
        val deadline = System.currentTimeMillis() + 90_000
        var fastExit = false
        while (System.currentTimeMillis() < deadline) {
            if (synchronized(lifecycleLock) { !desiredRunning || lifecycleGeneration != generation }) {
                destroyProcess(proc)
                return SpawnOutcome.CANCELLED
            }
            if (!proc.isAlive) {
                fastExit = System.currentTimeMillis() - startedAt < 4_000
                break
            }
            if (httpUp(currentPort)) {
                synchronized(lifecycleLock) {
                    if (!desiredRunning || lifecycleGeneration != generation) return SpawnOutcome.CANCELLED
                    lastError = null
                    // Deliberately NOT written back to config: currentPort may be a
                    // fallback port, and the user's configured port must survive it.
                    setState(ServerState.RUNNING)
                }
                appendLog("server up on port $currentPort")
                return SpawnOutcome.OK
            }
            sleepQuiet(750)
        }
        if (proc.isAlive && !httpUp(currentPort)) {
            val detail = lastError?.let { ": $it" } ?: ""
            lastError = "server UI did not become healthy within 90s on port $currentPort$detail"
            appendLog(lastError!!)
        }
        destroyProcess()
        if (fastExit) {
            lastError = "server exited immediately on port $currentPort"
            // Fallback window is relative to the CONFIGURED port, at most +10.
            if (currentPort - config.port < MAX_PORT_FALLBACK) {
                appendLog("server exited immediately; trying next port")
                currentPort += 1
            }
            return SpawnOutcome.RETRY
        }
        lastError = lastError ?: "server process exited"
        return SpawnOutcome.RETRY
    }

    private fun stagedExec(nativeLibDir: String, name: String): String? =
        File(nativeLibDir, name).takeIf { it.isFile }?.absolutePath

    private fun httpUp(port: Int): Boolean = runCatching {
        val conn = URL("http://127.0.0.1:$port/").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 1_500
            conn.readTimeout = 1_500
            conn.requestMethod = "GET"
            conn.setRequestProperty("Cookie", SessionCookie.cookieValue(config.password, port).substringBefore(';'))
            val error = uiResponseError(conn.responseCode, conn.contentType)
            if (error != null) lastError = error
            error == null
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(false)

    private fun pumpOutput(proc: Process) = runCatching {
        proc.inputStream.bufferedReader().use { reader ->
            BoundedLogLines.read(reader) { line ->
                val trimmed = line.trimEnd()
                if (trimmed.isNotEmpty()) appendLog(trimmed)
            }
        }
        val code = runCatching { proc.waitFor() }.getOrNull()
        appendLog("server process exited (code=$code)")
        // Only touch shared state while THIS pump's process is still the current one:
        // a stale pump must never clear (or transition state for) a newer spawn.
        synchronized(lifecycleLock) {
            if (process === proc) {
                process = null
                if (desiredRunning) {
                    setState(ServerState.RESTARTING)
                    onStatus(status())
                } else {
                    setState(ServerState.STOPPED)
                    onStatus(status())
                }
            }
        }
    }

    /**
     * Kills the current child process. Blocks up to ~5s (waitFor) — call only from a
     * non-main thread (the monitor loop or a teardown thread); UI-facing paths use
     * [destroyProcessAsync]. Note: kills the direct child only — Android's Process
     * API offers no process-group kill, so grandchildren (e.g. spawned LSP servers)
     * are reparented rather than signalled.
     */
    private fun destroyProcess(proc: Process? = process) {
        if (proc == null) return
        runCatching { proc.destroy() }
        runCatching {
            if (!proc.waitFor(5, TimeUnit.SECONDS)) proc.destroyForcibly()
        }
        // Identity-guarded under the lifecycle lock: never clear a newer spawn.
        synchronized(lifecycleLock) { if (process === proc) process = null }
    }

    /** Runs [destroyProcess] on a short-lived daemon thread; safe from the main thread. */
    private fun destroyProcessAsync(reason: String, proc: Process?) {
        Thread({ destroyProcess(proc) }, "oc-server-teardown-$reason").apply { isDaemon = true }.start()
    }

    private fun appendLog(line: String) {
        // New logs are filtered and bounded. Existing files are not deleted or rewritten;
        // filtering is not a guarantee that all private information is removed.
        val safe = LogRedactor.redact(line, config.password).take(4000)
        Logs.server(safe)
        synchronized(logRing) {
            logRing.addLast(safe)
            while (logRing.size > 500) logRing.removeFirst()
            runCatching {
                val payload = (safe + "\n").toByteArray(Charsets.UTF_8)
                if (logFile.length() + payload.size <= 2L * 1024 * 1024) {
                    logFile.appendBytes(payload)
                }
            }
        }
    }

    private fun sleepQuiet(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}