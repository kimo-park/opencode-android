import java.io.File
import java.security.MessageDigest
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "ai.opencode.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "ai.opencode.android"
        minSdk = 30 // Android 11+: MANAGE_EXTERNAL_STORAGE flow, modern FGS types, current WebView baseline.
        targetSdk = 35
        versionCode = 12
        versionName = "2.4.4-android.12"

        // NOTE: no ndk.abiFilters here — AGP rejects ndk abiFilters when splits.abi is
        // configured (they must agree, and the splits list drives native packaging).
        // Payloads are staged per-ABI by scripts/stage-runtime.sh into jniLibs/<abi>.
    }

    // The seccomp/close_range LD_PRELOAD shim is experimental and omitted by default,
    // matching published .9. Explicitly pass -Poc.build.shim=true to build it for testing
    // (e.g. for Android 12-12L seccomp behavior). ServerController only sets
    // LD_PRELOAD when libocshim.so is present and the setting is enabled. The shim is pure C (no STL),
    // and ABI filters come from the splits.abi list below, so the cmake block only
    // needs the path.
    if (providers.gradleProperty("oc.build.shim").orNull == "true") {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
            }
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }

    // Existing private signing key for compatible sideload updates. The keystore
    // and passwords stay outside the repository. Debug builds may use AGP's
    // default key if these variables are not set; release builds must be signed
    // with the existing project key before distributing an in-place update.
    val privateDebugKeystore = providers.environmentVariable("OC_ANDROID_KEYSTORE").orNull
    if (privateDebugKeystore != null) {
        signingConfigs.create("privateDebug") {
            storeFile = file(privateDebugKeystore)
            storePassword = providers.environmentVariable("OC_ANDROID_KEYSTORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("OC_ANDROID_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("OC_ANDROID_KEY_PASSWORD").get()
        }
    }

    buildTypes {
        release {
            isDebuggable = false
            // Keep the first non-debuggable build behavior as close to .7 as possible.
            // Code/resource shrinking needs separate end-to-end device verification.
            isMinifyEnabled = false
            isShrinkResources = false
            if (privateDebugKeystore != null) signingConfig = signingConfigs.getByName("privateDebug")
        }
        debug {
            isMinifyEnabled = false
            if (privateDebugKeystore != null) signingConfig = signingConfigs.getByName("privateDebug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        jniLibs {
            // CRITICAL: the staged Bun runtime, ripgrep, and opencode-pty are executed from
            // nativeLibraryDir — the only location Android's W^X policy lets an untrusted_app
            // exec for targetSdk>=29 (files there carry the apk_data_file SELinux label, which
            // keeps execute/execute_no_trans for untrusted_app). PackageManager only extracts
            // libraries to disk when extractNativeLibs is set; with useLegacyPackaging=false
            // the .so files stay compressed inside the APK and can never be exec'd.
            useLegacyPackaging = true
        }
    }

    lint {
        abortOnError = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// Fail fast when the staged runtime payload is missing: an APK without
// libocbun.so / assets/runtime assembles just fine and only fails at runtime on
// the device. Hooked into assemble* tasks ONLY, so :app:testDebugUnitTest and
// :app:compileReleaseKotlin (what CI runs, on machines without the payload) are
// unaffected. Opt out with -Poc.build.allowMissingPayload=true.
if (providers.gradleProperty("oc.build.allowMissingPayload").orNull != "true") {
    val requiredPayload = listOf(
        file("src/main/jniLibs/arm64-v8a/libocbun.so"),
        file("src/main/assets/runtime/VERSION"),
        file("src/main/assets/runtime/server/index.js"),
    )
    tasks.configureEach {
        if (name.startsWith("assemble")) {
            doFirst {
                val missing = requiredPayload.filter { !it.isFile }
                if (missing.isNotEmpty()) {
                    throw GradleException(
                        "Runtime payload incomplete — missing: ${missing.joinToString { it.path }}. " +
                            "Run scripts/stage-runtime.sh first (see docs/BUILDING.md), or pass " +
                            "-Poc.build.allowMissingPayload=true to build anyway (the APK will " +
                            "fail at runtime on the device).",
                    )
                }
            }
        }
    }
}

// When the experimental Android bun-pty library is staged, fail closed if
// its collected notices are absent, incomplete, or from a different lockfile.
// This is a packaging check, not a substitute for a full license audit.
val verifyPtyNotices = tasks.register("verifyPtyNotices") {
    doLast {
        val libraries = listOf("arm64-v8a", "x86_64").map { file("src/main/jniLibs/$it/libocbunpty.so") }
        if (libraries.none { it.exists() }) return@doLast
        val notices = file("src/main/assets/licenses/android-bun-pty")
        val manifest = notices.resolve("MANIFEST.sha256")
        val lockFile = rootProject.file("third_party/android-bun-pty/rust-pty/Cargo.lock")
        fun digest(f: File): String = MessageDigest.getInstance("SHA-256").digest(f.readBytes())
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        if (!manifest.isFile || !lockFile.isFile) throw GradleException("Android PTY notices or lockfile missing")
        // Update this reviewed manifest digest when intentionally regenerating the notices.
        val expectedManifestSha256 = "7129d43f1ac572ff7188e2c7f6befd63fe375aaa7aa83105b990a4c8e9b6fdf2"
        if (digest(manifest) != expectedManifestSha256) throw GradleException("Android PTY notice manifest changed")
        val lockHash = notices.resolve("CARGO-LOCK-SHA256.txt")
        if (!lockHash.isFile || lockHash.readText().trim() != digest(lockFile)) throw GradleException("Android PTY notices do not match Cargo.lock")
        val paths = mutableSetOf<String>()
        manifest.readLines().forEach { line ->
            val match = Regex("^([0-9a-f]{64})  ([A-Za-z0-9_.+/-]+)$").matchEntire(line)
                ?: throw GradleException("Invalid Android PTY notice manifest")
            val path = match.groupValues[2]
            if (path.startsWith("/") || path.split('/').any { it.isBlank() || it == "." || it == ".." } || !paths.add(path))
                throw GradleException("Invalid Android PTY notice path")
            val item = notices.resolve(path)
            if (!item.isFile || digest(item) != match.groupValues[1]) throw GradleException("Android PTY notice missing or changed: $path")
        }
        if (paths.isEmpty() || "CARGO-LOCK-SHA256.txt" !in paths || "README.txt" !in paths)
            throw GradleException("Incomplete Android PTY notice manifest")
        val actual = notices.walkTopDown().filter { it.isFile && it != manifest }.map { it.relativeTo(notices).invariantSeparatorsPath }.toSet()
        if (paths != actual) throw GradleException("Android PTY notice manifest does not match files")
    }
}
// A PTY binary can be manually staged without running the build script. Fail
// closed for old 4 KiB-aligned PTY libraries; this checks ELF headers only and
// is not a substitute for device tests or checks of the other native binaries.
val verifyPtyElfPages = tasks.register("verifyPtyElfPages") {
    doLast {
        val page = 16384L
        val artifacts = listOf("arm64-v8a" to 183, "x86_64" to 62)
        for ((abi, machine) in artifacts) {
            val library = file("src/main/jniLibs/$abi/libocbunpty.so")
            if (!library.exists()) continue
            fun fail(reason: String): Nothing = throw GradleException("Invalid PTY ELF for $abi: $reason")
            if (!library.isFile || library.length() !in 64..(8L * 1024 * 1024)) fail("missing or oversized file")
            val bytes = library.readBytes()
            val elf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            if (!bytes.copyOfRange(0, 7).contentEquals(byteArrayOf(0x7f, 0x45, 0x4c, 0x46, 2, 1, 1)) ||
                elf.getShort(16).toInt() != 3 || elf.getShort(18).toInt() != machine || elf.getInt(20) != 1
            ) fail("wrong type or architecture")
            val phoff = elf.getLong(32)
            val entsize = elf.getShort(54).toInt() and 0xffff
            val count = elf.getShort(56).toInt() and 0xffff
            if ((elf.getShort(52).toInt() and 0xffff) != 64 || entsize != 56 || count !in 1..4096 ||
                phoff < 0 || phoff > bytes.size || count.toLong() * entsize > bytes.size - phoff
            ) fail("invalid program headers")
            data class Segment(val flags: Int, val start: Long, val end: Long)
            val loads = mutableListOf<Segment>()
            val relros = mutableListOf<Segment>()
            repeat(count) { index ->
                val at = (phoff + index.toLong() * entsize).toInt()
                val type = elf.getInt(at)
                if (type == 1 || type == 0x6474e552) {
                    val flags = elf.getInt(at + 4)
                    val offset = elf.getLong(at + 8)
                    val addr = elf.getLong(at + 16)
                    val fileSize = elf.getLong(at + 32)
                    val memSize = elf.getLong(at + 40)
                    val align = elf.getLong(at + 48)
                    if (offset < 0 || offset > bytes.size || addr < 0 || fileSize < 0 || memSize < fileSize ||
                        fileSize > bytes.size - offset || memSize > Long.MAX_VALUE - addr
                    ) fail("invalid segment bounds")
                    if (type == 1) {
                        if (align < page || (align and (align - 1)) != 0L || offset % align != addr % align)
                            fail("LOAD segment is not 16 KiB aligned")
                        loads.add(Segment(flags, addr, addr + memSize))
                    } else relros.add(Segment(flags, addr, addr + memSize))
                }
            }
            if (loads.isEmpty() || relros.isEmpty()) fail("LOAD or RELRO segment missing")
            for (relro in relros) {
                val container = loads.filter { it.flags and 2 != 0 && it.start <= relro.start && relro.end <= it.end }
                if (container.size != 1) fail("RELRO must fit one writable LOAD")
                if (relro.end % page != 0L) {
                    if (relro.end > Long.MAX_VALUE - (page - 1)) fail("RELRO address overflow")
                    val protectedEnd = ((relro.end + page - 1) / page) * page
                    if (relro.end != container.single().end ||
                        loads.any { it.flags and 2 != 0 && it.start < protectedEnd && it.end > relro.end }
                    ) fail("RELRO overlaps writable data in a 16 KiB page")
                }
            }
        }
    }
}
tasks.configureEach {
    if (name == "preBuild" || name.startsWith("assemble")) dependsOn(verifyPtyNotices, verifyPtyElfPages)
}

// Fail closed if Linux binaries, corresponding sources or notices differ from
// the reviewed pinned set. This does not establish Android compatibility.
val verifyLinuxReleasePayload = tasks.register("verifyLinuxReleasePayload") {
    doLast {
        val expected = mapOf(
            "libproot.so" to "1e97a7fa6d9a52c808c34ed4a54982a634d2c6ec42e6c87ec28e19e44ed3b2fe",
            "libproot-loader.so" to "e427c4fac91d18a197e6624e5907b408b1868f86de9022f06e8f39448b991fe1",
            "liboclinuxshell.so" to "b18e85684029f501bb20addd01ebb6d144660b6bdacdee1e38c744b6ec0ca030",
        )
        val root = file("src/main/jniLibs")
        val staged = if (root.isDirectory) root.walkTopDown().filter { it.isFile && it.name in expected }.toList() else emptyList()
        if (staged.isEmpty()) return@doLast
        val arm = file("src/main/jniLibs/arm64-v8a")
        if (staged.size != expected.size || staged.any { it.parentFile != arm }) throw GradleException("Incomplete or unsupported Linux runtime payload")
        fun digest(f: File): String {
            if (!f.isFile || Files.isSymbolicLink(f.toPath()) || f.length() !in 1..(16L * 1024 * 1024)) throw GradleException("Missing or invalid Linux release file: ${f.name}")
            return MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
        expected.forEach { (name, hash) -> if (digest(arm.resolve(name)) != hash) throw GradleException("Linux binary changed: $name") }
        val notices = file("src/main/assets/licenses/embedded-linux")
        val manifest = notices.resolve("MANIFEST.sha256")
        if (digest(manifest) != "10d18816bb9fb1a18281adc25d1d6b22a547d4848066d345980ed475c63b961e") throw GradleException("Linux notice manifest changed")
        val paths = mutableSetOf<String>()
        manifest.readLines().forEach { line ->
            val m = Regex("^([0-9a-f]{64})  ([A-Za-z0-9_.+/-]+)$").matchEntire(line) ?: throw GradleException("Invalid Linux notice manifest")
            val path = m.groupValues[2]
            if (path.startsWith("/") || path.split('/').any { it.isBlank() || it == "." || it == ".." } || !paths.add(path)) throw GradleException("Invalid Linux notice path")
            if (digest(notices.resolve(path)) != m.groupValues[1]) throw GradleException("Linux notice missing or changed: $path")
        }
        val required = setOf("README.txt", "UPSTREAM-LICENSE.txt", "GPL-2.0.txt", "GPL-3.0.txt", "LGPL-3.0.txt", "NDK-NOTICE.txt", "NDK-NOTICE-TOOLCHAIN.txt", "proot-source.tar.gz.bin")
        val actual = notices.walkTopDown().filter { it.isFile && it != manifest }.map { it.relativeTo(notices).invariantSeparatorsPath }.toSet()
        if (!paths.containsAll(required) || paths != actual) throw GradleException("Linux notices or corresponding source incomplete")
        if (digest(notices.resolve("proot-source.tar.gz.bin")) != "e562089e34755e610bd82f88d2727370449af86da21a12d9fb5dd81316f848c4") throw GradleException("Linux corresponding source changed")
    }
}
tasks.configureEach {
    if ((name.startsWith("package") || name.startsWith("bundle") || name.startsWith("assemble")) && name.contains("Release")) {
        dependsOn(verifyLinuxReleasePayload)
    }
}

// A release must include the exact independently rebuilt ARM64 tools and their
// pinned notices/corresponding source. Hash checks do not establish device behavior.
val verifyMediaReleasePayload = tasks.register("verifyMediaReleasePayload") {
    doLast {
        val binaryHashes = mapOf(
            "libocjq.so" to "4852eec6727a23c39846f37b1dade2db7bbae0321b8f0594c4a594fb183e8797",
            "libocffmpeg.so" to "1a497bb9ffaee29bcbfcce9e2bc051bd5c9349ce59a9ce8a5fe061d420e45634",
            "libocffprobe.so" to "49979c099f9675587a6ad3d9022702e40a906c188b101da00d1b45a1da26fc40",
        )
        fun digest(f: File): String {
            if (!f.isFile || Files.isSymbolicLink(f.toPath()) || f.length() !in 1..(32L * 1024 * 1024))
                throw GradleException("Missing or invalid media release file: ${f.name}")
            return MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
        val arm = file("src/main/jniLibs/arm64-v8a")
        binaryHashes.forEach { (name, wanted) ->
            if (digest(arm.resolve(name)) != wanted) throw GradleException("Media binary changed: $name")
        }
        val nativeRoot = file("src/main/jniLibs")
        val staged = if (nativeRoot.isDirectory) nativeRoot.walkTopDown().filter { it.isFile && it.name in binaryHashes }.toList() else emptyList()
        if (staged.size != binaryHashes.size || staged.any { it.parentFile != arm }) throw GradleException("Unexpected media binary ABI")
        val notices = file("src/main/assets/licenses/media-tools")
        val manifest = notices.resolve("MANIFEST.sha256")
        if (digest(manifest) != "b33467167153c94b7617130d5165e2f25983cdac40f55bb230f9ba7ab04584a4") throw GradleException("Media notice manifest changed")
        val listed = mutableSetOf<String>()
        manifest.readLines().forEach { line ->
            val match = Regex("^([0-9a-f]{64})  ([A-Za-z0-9_.-]+)$").matchEntire(line) ?: throw GradleException("Invalid media notice manifest")
            val name = match.groupValues[2]
            if (!listed.add(name) || digest(notices.resolve(name)) != match.groupValues[1]) throw GradleException("Media notice missing or changed: $name")
        }
        val required = setOf("BUILD-MEDIA-TOOLS.sh", "FFMPEG-LGPL-2.1.txt", "JQ-COPYING.txt", "ONIGURUMA-COPYING.txt", "README.txt")
        if (listed != required || digest(notices.resolve("ffmpeg-source.tar.xz.bin")) != "1a4d394ae63d190a526cd052eb4415c156b5c5e2df37efab41a7de0b8fde2433") throw GradleException("Media notices or corresponding source incomplete")
        val actual = notices.walkTopDown().filter { it.isFile && it != manifest }.map { it.relativeTo(notices).invariantSeparatorsPath }.toSet()
        if (actual != required + "ffmpeg-source.tar.xz.bin") throw GradleException("Unexpected media notice content")
        if (digest(rootProject.file("scripts/build-media-tools.sh")) != digest(notices.resolve("BUILD-MEDIA-TOOLS.sh"))) throw GradleException("Media build script and packaged copy differ")
    }
}
tasks.configureEach {
    if ((name.startsWith("package") || name.startsWith("bundle") || name.startsWith("assemble")) && name.contains("Release")) dependsOn(verifyMediaReleasePayload)
}

dependencies {
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity.ktx)
    testImplementation(libs.junit)
}