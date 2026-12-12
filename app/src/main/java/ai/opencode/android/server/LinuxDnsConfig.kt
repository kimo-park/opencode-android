package ai.opencode.android.server

import java.net.InetAddress
import java.net.Inet6Address

/** This is direct DNS, not Android Private DNS. Never append third-party fallbacks. */
internal object LinuxDnsConfig {
    fun render(servers: List<InetAddress>): String {
        val selected = servers.asSequence()
            .filterNot { it.isAnyLocalAddress || it.isLoopbackAddress || it.isLinkLocalAddress || it.isMulticastAddress }
            .filterNot { it is Inet6Address && it.scopeId != 0 }
            .mapNotNull { it.hostAddress }
            .filter { it.isNotBlank() && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F' || ch == ':' || ch == '.' } }
            .distinct().take(3).toList()
        return buildString {
            append("# Managed by OpenCode; Linux DNS is direct and may bypass Android Private DNS.\n")
            if (selected.isEmpty()) append("# No usable network DNS addresses were reported; resolution may fail.\n")
            selected.forEach { append("nameserver ").append(it).append('\n') }
            append("options timeout:2 attempts:1\n")
        }
    }
}
