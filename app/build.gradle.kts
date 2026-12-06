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
        versionCode = 6
        versionName = "2.4.4-android.6"

        // NOTE: no ndk.abiFilters here — AGP rejects ndk abiFilters when splits.abi is
        // configured (they must agree, and the splits list drives native packaging).
        // Payloads are staged per-ABI by scripts/stage-runtime.sh into jniLibs/<abi>.
    }

    // The seccomp/close_range LD_PRELOAD shim. Optional: pass -Poc.build.shim=false to skip
    // (e.g. on machines without the NDK — the shim is a safety net for Android 12-12L
    // Termux-style seccomp profiles, not a hard requirement; RuntimeStager only sets
    // LD_PRELOAD when libocshim.so is actually present). The shim is pure C (no STL),
    // and ABI filters come from the splits.abi list below, so the cmake block only
    // needs the path.
    if (providers.gradleProperty("oc.build.shim").orNull != "false") {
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

    // Optional private debug key for repeatable sideload updates. The keystore and
    // passwords remain outside the repository; ordinary local builds use AGP's
    // default debug key when OC_ANDROID_KEYSTORE is unset.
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
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Signing is intentionally not configured here; wire a signingConfig in CI or
            // locally (see docs/REVIEW_GUIDE.md). Unsigned release builds still assemble.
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