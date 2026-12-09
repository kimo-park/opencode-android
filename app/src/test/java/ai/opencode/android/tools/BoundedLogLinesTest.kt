package ai.opencode.android.tools

import ai.opencode.android.util.BoundedLogLines
import org.junit.Assert.*
import org.junit.Test
import java.io.StringReader

class BoundedLogLinesTest {
    private fun lines(input: String, limit: Int): List<String> =
        mutableListOf<String>().also { output -> BoundedLogLines.read(StringReader(input), limit, output::add) }

    @Test fun supportsLineEndingsAndFinalUnterminatedLine() {
        assertEquals(listOf("one", "two", "", "three", "four"), lines("one\r\ntwo\n\rthree\rfour", 20))
        assertEquals(emptyList<String>(), lines("", 20))
        assertEquals(listOf("x"), lines("x\n", 20))
    }
    @Test fun dropsOversizedLineWithoutLeakingItsPrefixOrSuffix() {
        val privateLine = "secret-" + "x".repeat(1_000_000) + "-private"
        assertEquals(listOf("before", BoundedLogLines.OMITTED, "after"), lines("before\n$privateLine\nafter", 16))
        assertEquals(listOf(BoundedLogLines.OMITTED), lines(privateLine, 16))
    }
    @Test fun exactLimitIsKeptAndOneMoreIsDropped() {
        assertEquals(listOf("12345", BoundedLogLines.OMITTED, "ok"), lines("12345\n123456\nok", 5))
    }
    @Test fun handlesCrLfAcrossReadBufferBoundary() {
        val prefix = "a".repeat(4095)
        assertEquals(listOf(prefix, "ok"), lines(prefix + "\r\nok", 5000))
    }
}
