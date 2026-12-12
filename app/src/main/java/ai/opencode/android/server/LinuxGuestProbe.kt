package ai.opencode.android.server

import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Smoke check guest execution, not a security sandbox or package/network test. */
internal object LinuxGuestProbe {
    private const val MARKER = "opencode-linux-probe-ok"
    private const val MAX_OUTPUT = 16 * 1024
    data class Result(val ok: Boolean, val message: String)

    fun probe(linux: ServerEnv.LinuxShell, timeoutSeconds: Long = 20): Result {
        require(timeoutSeconds in 1..60)
        val workspace = File(linux.workspace).canonicalFile
        if (!workspace.isDirectory) return Result(false, "Workspace is missing")
        val plan = try {
            LinuxCommandPlan.build(LinuxCommandPlan.Input(
                linux.proot, linux.loader, linux.rootfs, linux.temporary,
                workspace.path, workspace.path, "printf '$MARKER'",
            ))
        } catch (_: Exception) { return Result(false, "Invalid Linux runtime paths") }
        var process: Process? = null
        try {
            val builder = ProcessBuilder(plan.argv).directory(workspace).redirectErrorStream(true)
            builder.environment().clear()
            builder.environment().putAll(plan.environment)
            val started = builder.start()
            process = started
            started.outputStream.close()
            val exceeded = AtomicBoolean(false)
            val output = java.io.ByteArrayOutputStream()
            val reader = thread(isDaemon = true, name = "linux-probe-output") {
                try { drain(started.inputStream, output, exceeded) } catch (_: Exception) { exceeded.set(true) }
            }
            val completed = started.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!completed) {
                started.destroyForcibly()
                started.waitFor(2, TimeUnit.SECONDS)
            }
            reader.join(2_000)
            if (reader.isAlive) {
                runCatching { started.inputStream.close() }
                return Result(false, "Linux probe output did not close")
            }
            if (!completed) return Result(false, "Linux probe timed out")
            if (started.exitValue() != 0 || exceeded.get() || output.toString("UTF-8") != MARKER) {
                return Result(false, "Linux guest could not start; check runtime compatibility")
            }
            return Result(true, "Linux shell started; networking and packages have not been checked")
        } catch (_: Exception) {
            return Result(false, "Linux guest could not start; check runtime compatibility")
        } finally {
            process?.let { if (it.isAlive) it.destroyForcibly() }
        }
    }

    private fun drain(input: InputStream, output: java.io.ByteArrayOutputStream, exceeded: AtomicBoolean) {
        val buffer = ByteArray(2048)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return
            val remaining = MAX_OUTPUT - output.size()
            if (n > remaining) exceeded.set(true)
            if (remaining > 0) output.write(buffer, 0, minOf(n, remaining))
        }
    }
}
