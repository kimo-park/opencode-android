package ai.opencode.android.server

import java.net.InetAddress
import java.net.Inet6Address

/**
 * Direct DNS for the Linux guest; this may bypass Android Private DNS. The monitor
 * that publishes this file only runs under the separate direct-DNS opt-in, which is
 * also the only case where the fallback resolvers below are used.
 */
internal object LinuxDnsConfig {
    fun render(servers: List<InetAddress>, useFallback: Boolean = true): String {
        val selected = servers.asSequence()
            .filterNot { it.isAnyLocalAddress || it.isLoopbackAddress || it.isLinkLocalAddress || it.isMulticastAddress }
            .filterNot { it is Inet6Address && it.scopeId != 0 }
            .mapNotNull { it.hostAddress }
            .filter { it.isNotBlank() && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F' || ch == ':' || ch == '.' } }
            .distinct().take(3).toList()
        return buildString {
            append("# Managed by OpenCode; Linux DNS is direct and may bypass Android Private DNS.\n")
            when {
                selected.isNotEmpty() -> selected.forEach { append("nameserver ").append(it).append('\n') }
                useFallback -> {
                    append("# No usable network DNS was reported; using fallback resolvers for this direct-DNS session.\n")
                    append("nameserver 1.1.1.1\n")
                    append("nameserver 8.8.8.8\n")
                }
                else -> append("# No usable network DNS addresses were reported; resolution may fail.\n")
            }
            append("options timeout:2 attempts:1\n")
        }
    }
}
