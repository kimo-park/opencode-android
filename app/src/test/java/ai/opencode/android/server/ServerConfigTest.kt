package ai.opencode.android.server

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure port validation behind ServerConfig.port (used by both the settings screen
 * and the controller): only 1024..65535 is accepted; everything else falls back
 * to DEFAULT_PORT.
 */
class ServerConfigTest {

    @Test
    fun acceptsOrdinaryPorts() {
        assertEquals(4096, ServerConfig.normalizePort(4096))
        assertEquals(8080, ServerConfig.normalizePort(8080))
        assertEquals(65535, ServerConfig.normalizePort(65535))
    }

    @Test
    fun rejectsBelowRange() {
        assertEquals(ServerConfig.DEFAULT_PORT, ServerConfig.normalizePort(0))
        assertEquals(ServerConfig.DEFAULT_PORT, ServerConfig.normalizePort(80))
        assertEquals(ServerConfig.DEFAULT_PORT, ServerConfig.normalizePort(1023))
        assertEquals(ServerConfig.DEFAULT_PORT, ServerConfig.normalizePort(-1))
    }

    @Test
    fun rejectsAboveRange() {
        assertEquals(ServerConfig.DEFAULT_PORT, ServerConfig.normalizePort(65536))
        assertEquals(ServerConfig.DEFAULT_PORT, ServerConfig.normalizePort(70000))
    }

    @Test
    fun acceptsLowerBound() {
        assertEquals(1024, ServerConfig.normalizePort(1024))
    }

    @Test
    fun sanitizeGoalHandlesBlankAndControlCharacters() {
        assertEquals("", ServerConfig.sanitizeGoal(null))
        assertEquals("", ServerConfig.sanitizeGoal(""))
        assertEquals("", ServerConfig.sanitizeGoal("  \n\t "))
        assertEquals("abc\nd\te", ServerConfig.sanitizeGoal("a\u0001b\u007Fc\nd\te"))
        assertEquals("goal text", ServerConfig.sanitizeGoal("  goal text  "))
    }

    @Test
    fun sanitizeGoalIsBounded() {
        val long = ServerConfig.sanitizeGoal("x".repeat(5000))
        assertEquals(ServerConfig.MAX_GOAL_LENGTH, long.length)
    }
}