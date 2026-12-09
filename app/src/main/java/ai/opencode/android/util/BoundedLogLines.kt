package ai.opencode.android.util

import java.io.Reader

/** Reads complete lines with bounded memory; oversized lines are dropped, never truncated and leaked. */
internal object BoundedLogLines {
    const val OMITTED = "[Oversized server log line omitted]"

    fun read(reader: Reader, maxChars: Int = 16_384, emit: (String) -> Unit) {
        require(maxChars > 0)
        val buffer = CharArray(4096)
        val line = StringBuilder(minOf(maxChars, 4096))
        var oversized = false
        var previousCr = false
        fun flushLine() {
            emit(if (oversized) OMITTED else line.toString())
            line.setLength(0)
            oversized = false
        }
        while (true) {
            val n = reader.read(buffer, 0, buffer.size)
            if (n < 0) break
            for (i in 0 until n) {
                val c = buffer[i]
                if (previousCr && c == '\n') { previousCr = false; continue }
                previousCr = false
                when (c) {
                    '\r' -> { flushLine(); previousCr = true }
                    '\n' -> flushLine()
                    else -> if (!oversized) {
                        if (line.length < maxChars) line.append(c)
                        else { line.setLength(0); oversized = true }
                    }
                }
            }
        }
        if (oversized || line.isNotEmpty()) flushLine()
    }
}
