import java.io.File
import java.security.MessageDigest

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
        versionCode = 10
        versionName = "2.4.4-android.10"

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
tasks.configureEach {
    if (name == "preBuild" || name.startsWith("assemble")) dependsOn(verifyPtyNotices)
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity.ktx)
    testImplementation(libs.junit)
}