package ai.opencode.android.server

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class NativeToolLinksTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun exposesOnlyPresentPackagedToolsAndIsIdempotent() {
        val files = temporary.newFolder("files")
        val native = temporary.newFolder("native")
        val bun = Files.write(native.toPath().resolve("libocbun.so"), byteArrayOf(1))
        val jq = Files.write(native.toPath().resolve("libocjq.so"), byteArrayOf(2))
        val dir = NativeToolLinks.prepare(files, native)!!.toPath()
        assertEquals(bun.toAbsolutePath(), Files.readSymbolicLink(dir.resolve("bun")))
        assertEquals(jq.toAbsolutePath(), Files.readSymbolicLink(dir.resolve("jq")))
        assertFalse(Files.exists(dir.resolve("ffmpeg")))
        assertEquals(dir.toFile(), NativeToolLinks.prepare(files, native))
    }

    @Test fun hostShellResolvesAndExecutesPackagedAlias() {
        val files = temporary.newFolder("files")
        val native = temporary.newFolder("native")
        val shell = java.nio.file.Paths.get("/bin/sh")
        org.junit.Assume.assumeTrue(Files.isRegularFile(shell))
        val target = native.toPath().resolve("libocjq.so")
        Files.write(target, "#!/bin/sh\nprintf '%s\\n' \"\$1\"\n".toByteArray())
        assertTrue(target.toFile().setExecutable(true))
        val dir = NativeToolLinks.prepare(files, native)!!
        val process = ProcessBuilder("/bin/sh", "-c", "command -v jq && jq alias-ok").apply {
            environment()["PATH"] = dir.absolutePath + ":/bin"
            redirectErrorStream(true)
        }.start()
        val output = process.inputStream.bufferedReader().readText()
        assertEquals("Alias execution failed: $output", 0, process.waitFor())
        assertTrue(output.contains(dir.resolve("jq").absolutePath))
        assertTrue(output.contains("alias-ok"))
    }

    @Test fun refusesConflictingLinkAndNeverOverwritesUserContent() {
        val files = temporary.newFolder("files")
        val native = temporary.newFolder("native")
        Files.write(native.toPath().resolve("libocjq.so"), byteArrayOf(2))
        val dir = NativeToolLinks.prepare(files, native)!!.toPath()
        Files.delete(dir.resolve("jq"))
        Files.write(dir.resolve("jq"), "keep".toByteArray())
        assertThrows(IllegalArgumentException::class.java) { NativeToolLinks.prepare(files, native) }
        assertEquals("keep", String(Files.readAllBytes(dir.resolve("jq")), Charsets.UTF_8))
    }

    @Test fun refusesUnexpectedPathEntriesAndNativeSymlinks() {
        val files = temporary.newFolder("files")
        val native = temporary.newFolder("native")
        val bun = Files.write(native.toPath().resolve("libocbun.so"), byteArrayOf(1))
        Files.createSymbolicLink(native.toPath().resolve("libocjq.so"), bun)
        val dir = NativeToolLinks.prepare(files, native)!!.toPath()
        assertFalse(Files.exists(dir.resolve("jq")))
        Files.write(dir.resolve("unexpected"), byteArrayOf(3))
        assertThrows(IllegalArgumentException::class.java) { NativeToolLinks.prepare(files, native) }
        assertTrue(Files.exists(dir.resolve("unexpected")))
    }
}
