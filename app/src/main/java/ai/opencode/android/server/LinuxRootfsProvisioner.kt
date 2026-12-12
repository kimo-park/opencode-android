package ai.opencode.android.server

import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.FileVisitResult
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes

/**
 * Experimental, not connected to the UI. Caller must acquire explicit consent,
 * arrange an HTTPS stream from SOURCE, and probe guest execution after installation.
 * A staged filesystem is not evidence that Linux or its package manager works.
 */
internal object LinuxRootfsProvisioner {
    const val SOURCE = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04.5/release/ubuntu-base-24.04.5-base-arm64.tar.gz"
    const val SHA256 = "a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2"
    const val MAX_DOWNLOAD = 64L * 1024 * 1024
    private const val MARKER = ".opencode-rootfs"

    /** Call only after explicit approval. Never sends private data to the image host. */
    fun downloadAndInstall(parent: Path, active: () -> Boolean = { true }): Path {
        var url = URL(SOURCE)
        repeat(4) { redirects ->
            check(active()) { "Installation cancelled" }
            require(url.protocol == "https" && url.host == "cdimage.ubuntu.com" && url.userInfo == null && url.port in listOf(-1, 443)) { "Unsafe download address" }
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 20_000
                connection.readTimeout = 30_000
                connection.setRequestProperty("Accept-Encoding", "identity")
                val status = connection.responseCode
                if (status in listOf(301, 302, 303, 307, 308)) {
                    require(redirects < 3) { "Too many redirects" }
                    val location = connection.getHeaderField("Location") ?: error("Missing redirect")
                    url = URL(url, location)
                } else {
                    check(status == 200) { "Linux image download failed (HTTP $status)" }
                    val advertised = connection.contentLengthLong
                    require(advertised < 0 || advertised in 1..MAX_DOWNLOAD) { "Invalid Linux image size" }
                    connection.inputStream.use { return install(it, parent, active) }
                }
            } finally { connection.disconnect() }
        }
        error("Linux image download failed")
    }

    /** Installs without replacing an existing rootfs. A caller-owned stream is not closed. */
    @Synchronized fun install(input: InputStream, parent: Path, active: () -> Boolean = { true }): Path {
        val base = parent.toAbsolutePath().normalize()
        Files.createDirectories(base)
        require(Files.isDirectory(base, NOFOLLOW_LINKS) && !Files.isSymbolicLink(base)) { "Invalid Linux storage directory" }
        val destination = base.resolve("rootfs")
        check(!Files.exists(destination, NOFOLLOW_LINKS)) { "A Linux rootfs already exists; refusing to replace it" }
        val stage = Files.createTempDirectory(base, ".install-")
        try {
            val blob = stage.resolve("base.tar.gz")
            Files.newOutputStream(blob, CREATE_NEW, WRITE).use { VerifiedPayload.copy(input, it, SHA256, MAX_DOWNLOAD, active) }
            val unpacked = stage.resolve("rootfs")
            Files.createDirectory(unpacked)
            Files.newInputStream(blob).use { LinuxRootfsExtractor.extract(it, unpacked, active) }
            check(active()) { "Installation cancelled" }
            check(Files.isRegularFile(unpacked.resolve("bin/sh")) && Files.isRegularFile(unpacked.resolve("usr/bin/apt"))) {
                "Rootfs is missing expected tools"
            }
            Files.write(unpacked.resolve(MARKER), ("ubuntu-base-24.04.5\nsha256=$SHA256\n").toByteArray(), CREATE_NEW, WRITE)
            check(!Files.exists(destination, NOFOLLOW_LINKS)) { "A Linux rootfs appeared during installation" }
            Files.move(unpacked, destination)
            return destination
        } finally {
            // Only remove this invocation's own temporary directory; do not sweep
            // other installs, existing rootfs trees, projects, or user files.
            if (Files.exists(stage, NOFOLLOW_LINKS)) Files.walkFileTree(stage, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    Files.delete(file); return FileVisitResult.CONTINUE
                }
                override fun postVisitDirectory(dir: Path, exc: java.io.IOException?): FileVisitResult {
                    if (exc != null) throw exc
                    Files.delete(dir); return FileVisitResult.CONTINUE
                }
            })
        }
    }
}
