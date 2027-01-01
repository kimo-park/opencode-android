package ai.opencode.android.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests for the pure server-launch builder: command shape and environment
 * contract. These pin the integration points the rest of the port depends on:
 *  - bun is the first command element, `serve --hostname 127.0.0.1 --port <p>` last
 *  - OPENCODE_PASSWORD carries the auth secret (server/src/auth.ts reads it)
 *  - staged executables are reachable via PATH (nativeLibraryDir first) and via the
 *    OPENCODE_*_PATH overrides (patches 0001/0002)
 *  - LD_PRELOAD only appears when the seccomp shim is enabled
 */
class ServerEnvTest {

    private val input = ServerEnv.Input(
        bunPath = "/data/app/~~abc/ai.opencode.android/lib/arm64/libocbun.so",
        entryPath = "/data/user/0/ai.opencode.android/files/runtime/server/index.js",
        runtimeDir = "/data/user/0/ai.opencode.android/files/runtime",
        homeDir = "/data/user/0/ai.opencode.android/files/home",
        tmpDir = "/data/user/0/ai.opencode.android/files/tmp",
        nativeLibDir = "/data/app/~~abc/ai.opencode.android/lib/arm64",
        password = "test-password",
    )

    @Test
    fun commandShape() {
        val launch = ServerEnv.build(input)
        assertEquals(input.bunPath, launch.command[0])
        assertEquals("--smol", launch.command[1])
        assertEquals(input.entryPath, launch.command[2])
        assertEquals("serve", launch.command[3])
        assertEquals("--hostname", launch.command[4])
        assertEquals("127.0.0.1", launch.command[5])
        assertEquals("--port", launch.command[6])
        assertEquals("4096", launch.command[7])
        assertEquals(input.runtimeDir, launch.workingDir)
    }

    @Test
    fun portIsReflected() {
        val launch = ServerEnv.build(input.copy(port = 4097))
        assertTrue(launch.command.contains("4097"))
    }

    @Test
    fun coreEnvironment() {
        val env = ServerEnv.build(input).environment
        assertEquals("test-password", env["OPENCODE_PASSWORD"])
        assertEquals(input.homeDir, env["HOME"])
        assertEquals("${input.homeDir}/.local/share", env["XDG_DATA_HOME"])
        assertEquals("${input.homeDir}/.config", env["XDG_CONFIG_HOME"])
        assertEquals("${input.homeDir}/.cache", env["XDG_CACHE_HOME"])
        assertEquals("${input.homeDir}/.local/state", env["XDG_STATE_HOME"])
        assertEquals(input.tmpDir, env["TMPDIR"])
        assertEquals("${input.homeDir}/.config/opencode", env["OPENCODE_CONFIG_DIR"])
        assertEquals("/system/bin/sh", env["SHELL"])
        assertEquals("xterm-256color", env["TERM"])
        // Loopback-only binding is asserted by the command; the env must not contain a
        // stray host override.
        assertFalse(env.keys.any { it.contains("HOST") && it != "OPENCODE_CONFIG_DIR" })
    }

    @Test
    fun embeddedLinuxIsDisabledUnlessExplicitlyProvided() {
        val normal = ServerEnv.build(input).environment
        assertEquals("/system/bin/sh", normal["SHELL"])
        assertFalse(normal.keys.any { it.startsWith("OC_LINUX_") })
        val linux = ServerEnv.LinuxShell("/files/managed/bash", "/native/libproot.so", "/native/libloader.so",
            "/files/linux/rootfs", "/files/linux/tmp", "/files/home/workspace")
        val env = ServerEnv.build(input.copy(linuxShell = linux)).environment
        assertEquals(linux.launcher, env["SHELL"])
        assertEquals(linux.proot, env["OC_LINUX_PROOT"])
        assertEquals(linux.loader, env["OC_LINUX_LOADER"])
        assertEquals(linux.rootfs, env["OC_LINUX_ROOTFS"])
        assertEquals(linux.temporary, env["OC_LINUX_TMP"])
        assertEquals(linux.workspace, env["OC_LINUX_WORKSPACE"])
        assertFalse(env.containsKey("OC_LINUX_DNS"))
        assertFalse(env.containsKey("OC_LINUX_SHARED"))
        val optional = ServerEnv.build(input.copy(linuxShell = linux.copy(dnsFile = "/files/resolv.conf", sharedStorage = "/storage/emulated/0"))).environment
        assertEquals("/files/resolv.conf", optional["OC_LINUX_DNS"])
        assertEquals("/storage/emulated/0", optional["OC_LINUX_SHARED"])
        assertEquals("test-password", env["OPENCODE_PASSWORD"])
    }

    @Test
    fun pathPrefersNativeLibraryDir() {
        val env = ServerEnv.build(input).environment
        val path = env["PATH"] ?: error("PATH missing")
        val parts = path.split(":")
        assertEquals(input.nativeLibDir, parts[0])
        assertTrue("${input.homeDir}/bin" in parts)
        assertTrue("/system/bin" in parts)
        assertTrue("/system/xbin" in parts)
    }

    @Test
    fun stagedExecutablesAreWiredThrough() {
        val env = ServerEnv.build(
            input.copy(
                ptyBinPath = "/data/app/~~abc/ai.opencode.android/lib/arm64/libocpty.so",
                rgPath = "/data/app/~~abc/ai.opencode.android/lib/arm64/libocrg.so",
                gitPath = "/data/app/~~abc/ai.opencode.android/lib/arm64/libocgit.so",
            ),
        ).environment
        // binary.bun.ts resolveBinary() prefers OPENCODE_PTY_BIN.
        assertEquals("/data/app/~~abc/ai.opencode.android/lib/arm64/libocpty.so", env["OPENCODE_PTY_BIN"])
        // patches/0001 + 0002 read these overrides before any download attempt.
        assertEquals("/data/app/~~abc/ai.opencode.android/lib/arm64/libocrg.so", env["OPENCODE_RG_PATH"])
        assertEquals("/data/app/~~abc/ai.opencode.android/lib/arm64/libocgit.so", env["OPENCODE_GIT_PATH"])
    }

    @Test
    fun androidPtyLibraryIsOptionalAndSeparateFromPersistentHelper() {
        val withoutLibrary = ServerEnv.build(input).environment
        assertFalse(withoutLibrary.containsKey("BUN_PTY_LIB"))
        val env = ServerEnv.build(input.copy(
            ptyBinPath = "/native/libocpty.so",
            bunPtyLibPath = "/native/libocbunpty.so",
        )).environment
        assertEquals("/native/libocpty.so", env["OPENCODE_PTY_BIN"])
        assertEquals("/native/libocbunpty.so", env["BUN_PTY_LIB"])
    }

    @Test
    fun shimOnlyWhenEnabled() {
        val withoutShim = ServerEnv.build(input).environment
        assertFalse(withoutShim.containsKey("LD_PRELOAD"))

        val withShim = ServerEnv.build(
            input.copy(shimPath = "/data/app/~~abc/ai.opencode.android/lib/arm64/libocshim.so"),
        ).environment
        assertEquals("/data/app/~~abc/ai.opencode.android/lib/arm64/libocshim.so", withShim["LD_PRELOAD"])
    }

    @Test
    fun androidToolCredentialIsNotIncludedInVisibleConfig() {
        val env = ServerEnv.build(input.copy(
            androidToolsUrl = "http://127.0.0.1:1234/mcp",
            androidSkillDir = "/a/\"skill\"/dir",
        )).environment
        assertEquals("http://127.0.0.1:1234/mcp", env["OPENCODE_ANDROID_TOOLS_URL"])
        assertFalse(env.containsKey("OPENCODE_ANDROID_TOOLS_TOKEN"))
        assertEquals("{\"skills\":[\"/a/\\\"skill\\\"/dir\"]}", env["OPENCODE_CONFIG_CONTENT"])
        assertFalse(ServerEnv.build(input).environment.containsKey("OPENCODE_ANDROID_TOOLS_URL"))
    }

    @Test
    fun extendedContextIsOptInAndComposesWithSkillConfig() {
        assertFalse(ServerEnv.build(input).environment.containsKey("OPENCODE_CONFIG_CONTENT"))
        val standalone = ServerEnv.build(input.copy(extendedContext = true)).environment
        assertEquals("{\"compaction\":{\"keep\":{\"tokens\":30000}}}", standalone["OPENCODE_CONFIG_CONTENT"])
        val combined = ServerEnv.build(input.copy(
            extendedContext = true,
            androidToolsUrl = "http://127.0.0.1:1234/mcp",
            androidSkillDir = "/a/\"skill\"/dir",
        )).environment
        assertEquals(
            "{\"skills\":[\"/a/\\\"skill\\\"/dir\"],\"compaction\":{\"keep\":{\"tokens\":30000}}}",
            combined["OPENCODE_CONFIG_CONTENT"],
        )
        // A disabled preference never overrides the user's own compaction settings.
        val disabled = ServerEnv.build(input.copy(
            androidToolsUrl = "http://127.0.0.1:1234/mcp", androidSkillDir = "/skill",
        )).environment["OPENCODE_CONFIG_CONTENT"]
        assertEquals("{\"skills\":[\"/skill\"]}", disabled)
    }

    @Test
    fun searchableHistoryIsOptInAndComposesWithoutOtherConfigOverrides() {
        assertFalse(ServerEnv.build(input).environment.containsKey("OPENCODE_CONFIG_CONTENT"))
        val searchOnly = ServerEnv.build(input.copy(searchableHistory = true)).environment
        assertFalse(searchOnly.containsKey("OPENCODE_CONFIG_CONTENT"))
        assertEquals("sqlite_fts", searchOnly["OPENCODE_FLAGS"])
        val combined = ServerEnv.build(input.copy(androidToolsUrl = "http://127.0.0.1:1234/mcp", androidSkillDir = "/skill",
            extendedContext = true, searchableHistory = true)).environment
        assertEquals("sqlite_fts", combined["OPENCODE_FLAGS"])
        assertEquals(
            "{\"skills\":[\"/skill\"],\"compaction\":{\"keep\":{\"tokens\":30000}}}",
            combined["OPENCODE_CONFIG_CONTENT"],
        )
        assertFalse(ServerEnv.build(input.copy(searchableHistory = false)).environment.containsKey("OPENCODE_FLAGS"))
        assertEquals(
            "{\"compaction\":{\"keep\":{\"tokens\":30000}}}",
            ServerEnv.build(input.copy(extendedContext = true, searchableHistory = false)).environment["OPENCODE_CONFIG_CONTENT"],
        )
    }

    @Test
    fun projectGoalInstructionsAreOptIn() {
        // Absent by default: no instructions key is emitted.
        val plain = ServerEnv.build(input).environment
        assertFalse(plain.containsKey("OPENCODE_CONFIG_CONTENT"))
        val goalOnly = ServerEnv.build(input.copy(
            goalInstructionsPath = "/data/user/0/ai.opencode.android/files/home/.config/opencode/android-goal.md",
        )).environment
        assertEquals(
            "{\"instructions\":[\"/data/user/0/ai.opencode.android/files/home/.config/opencode/android-goal.md\"]}",
            goalOnly["OPENCODE_CONFIG_CONTENT"],
        )
        // Composes with the skill and compaction overlays, in a stable order.
        val combined = ServerEnv.build(input.copy(
            androidToolsUrl = "http://127.0.0.1:1234/mcp",
            androidSkillDir = "/skill",
            extendedContext = true,
            goalInstructionsPath = "/goal.md",
        )).environment
        assertEquals(
            "{\"skills\":[\"/skill\"],\"instructions\":[\"/goal.md\"],\"compaction\":{\"keep\":{\"tokens\":30000}}}",
            combined["OPENCODE_CONFIG_CONTENT"],
        )
        // Paths are JSON-escaped like the skill directory value.
        val escaped = ServerEnv.build(input.copy(goalInstructionsPath = "/a/\"goal\"/b.md")).environment
        assertEquals("{\"instructions\":[\"/a/\\\"goal\\\"/b.md\"]}", escaped["OPENCODE_CONFIG_CONTENT"])
    }

    @Test
    fun extraPathDirsAreIncluded() {
        val env = ServerEnv.build(input.copy(extraPathDirs = listOf("/data/extra/bin"))).environment
        assertTrue(env["PATH"]!!.split(":").contains("/data/extra/bin"))
    }
}