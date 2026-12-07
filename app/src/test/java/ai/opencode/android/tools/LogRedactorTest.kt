package ai.opencode.android.tools

import ai.opencode.android.util.LogRedactor
import org.junit.Assert.*
import org.junit.Test

class LogRedactorTest {
    @Test fun masksKnownSecretTokensSensitiveLinesAndUrlQueries() {
        val input = "normal\npassword=secretValue\nAuthorization: Bearer token123456\nkey sk-abcdefghijklmnopqrst\nhttps://example.com/path?code=private\nplain exactSecret"
        val output = LogRedactor.redact(input, "exactSecret")
        for (secret in listOf("secretValue", "token123456", "sk-abcdefghijklmnopqrst", "code=private", "exactSecret")) assertFalse(output.contains(secret))
        assertTrue(output.contains("normal"))
        assertTrue(output.contains("Sensitive log line removed"))
    }
}
