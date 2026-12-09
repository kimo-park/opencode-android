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

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity.ktx)
    testImplementation(libs.junit)
}