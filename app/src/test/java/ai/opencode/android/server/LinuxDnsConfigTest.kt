package ai.opencode.android.server

import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress

class LinuxDnsConfigTest {
    private fun ip(value: String) = InetAddress.getByName(value)
    @Test fun usesOnlySelectedNetworkServersWithoutPublicFallbacks() {
        val result = LinuxDnsConfig.render(listOf(ip("192.0.2.1"), ip("192.0.2.1"), ip("2001:db8::1"), ip("127.0.0.1"), ip("0.0.0.0"), ip("224.0.0.1")))
        assertEquals(2, result.lines().count { it.startsWith("nameserver ") })
        assertTrue(result.contains("nameserver 192.0.2.1\n"))
        assertFalse(result.contains("8.8.8.8"))
        assertFalse(result.contains("127.0.0.1"))
    }
    @Test fun noServersDoesNotInjectPublicResolver() {
        val result = LinuxDnsConfig.render(emptyList())
        assertFalse(result.lines().any { it.startsWith("nameserver ") })
        assertTrue(result.contains("resolution may fail"))
    }
    @Test fun limitsGlibcResolverToThree() {
        val result = LinuxDnsConfig.render((1..6).map { ip("192.0.2.$it") })
        assertEquals(3, result.lines().count { it.startsWith("nameserver ") })
    }
}
