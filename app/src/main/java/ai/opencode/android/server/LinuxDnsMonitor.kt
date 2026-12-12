package ai.opencode.android.server

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/**
 * Publishes current network DNS to a managed guest bind file. Linux queries those
 * servers directly and may bypass Android Private DNS or VPN DNS protections.
 * Experimental only: do not wire this into the app without an explicit separate
 * informed opt-in and a safe default. No public fallbacks are added.
 */
internal class LinuxDnsMonitor(context: Context) : AutoCloseable {
    private val app = context.applicationContext
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private val lock = Any()
    private var active = false
    private var registered = false
    val resolver: File = File(app.filesDir, "linux-userland/network/resolv.conf")
    @Volatile var lastWarning: String? = null
        private set
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { refreshQuietly() }
        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) { refreshQuietly() }
        override fun onLost(network: Network) { refreshQuietly() }
    }

    fun start(): File {
        synchronized(lock) {
            check(!active) { "Linux DNS monitor already started" }
            val parent = resolver.parentFile ?: error("Missing Linux network directory")
            val base = parent.parentFile ?: error("Missing Linux storage directory")
            require(Files.isDirectory(base.toPath(), NOFOLLOW_LINKS) && !Files.isSymbolicLink(base.toPath())) { "Invalid Linux storage" }
            if (!Files.exists(parent.toPath(), NOFOLLOW_LINKS)) Files.createDirectory(parent.toPath())
            require(Files.isDirectory(parent.toPath(), NOFOLLOW_LINKS) && !Files.isSymbolicLink(parent.toPath())) { "Invalid Linux network directory" }
            active = true
            try {
                writeCurrent()
                connectivity.registerDefaultNetworkCallback(callback)
                registered = true
                // Close the gap between the initial snapshot and registration.
                writeCurrent()
            } catch (error: Exception) {
                active = false
                if (registered) runCatching { connectivity.unregisterNetworkCallback(callback) }
                registered = false
                throw error
            }
            return resolver
        }
    }

    private fun refreshQuietly() = synchronized(lock) {
        if (active) runCatching { writeCurrent() }.onFailure { lastWarning = "Could not update Linux DNS; previous servers may still be used" }
    }

    private fun writeCurrent() {
        val network = connectivity.activeNetwork
        val properties = network?.let { connectivity.getLinkProperties(it) }
        val text = LinuxDnsConfig.render(properties?.dnsServers.orEmpty())
        lastWarning = when {
            text.lineSequence().none { it.startsWith("nameserver ") } -> "No usable network DNS was reported; Linux name resolution may fail"
            else -> "Linux DNS is direct and may bypass Android Private DNS or VPN DNS protections"
        }
        val target = resolver.toPath()
        require(!Files.exists(target, NOFOLLOW_LINKS) || (Files.isRegularFile(target, NOFOLLOW_LINKS) && !Files.isSymbolicLink(target))) { "Invalid DNS file" }
        val temp = Files.createTempFile(target.parent, ".resolver-", ".tmp")
        try {
            Files.write(temp, text.toByteArray(Charsets.UTF_8))
            Files.move(temp, target, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally { Files.deleteIfExists(temp) }
    }

    override fun close() {
        synchronized(lock) {
            active = false
            if (registered) runCatching { connectivity.unregisterNetworkCallback(callback) }
            registered = false
        }
    }
}
