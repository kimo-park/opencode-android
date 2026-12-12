package ai.opencode.android.server

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class VerifiedPayloadTest {
    private val digest = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    @Test fun copiesWhenDigestMatches() {
        val output = ByteArrayOutputStream()
        assertEquals(3L, VerifiedPayload.copy(ByteArrayInputStream("abc".toByteArray()), output, digest, 3))
        assertEquals("abc", output.toString("UTF-8"))
    }
    @Test fun rejectsWrongHashSizeAndBadPins() {
        assertThrows(IllegalArgumentException::class.java) { VerifiedPayload.copy(ByteArrayInputStream("xyz".toByteArray()), ByteArrayOutputStream(), digest, 3) }
        assertThrows(IllegalArgumentException::class.java) { VerifiedPayload.copy(ByteArrayInputStream("abc".toByteArray()), ByteArrayOutputStream(), digest, 2) }
        assertThrows(IllegalArgumentException::class.java) { VerifiedPayload.copy(ByteArrayInputStream(byteArrayOf()), ByteArrayOutputStream(), "BAD", 10) }
    }
    @Test fun rejectsCancellation() {
        assertThrows(IllegalStateException::class.java) { VerifiedPayload.copy(ByteArrayInputStream("abc".toByteArray()), ByteArrayOutputStream(), digest, 10) { false } }
    }
}
