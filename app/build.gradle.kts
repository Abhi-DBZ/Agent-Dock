import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// keystore/ is private. Without it, builds fall back to the debug key.
val keyFile = rootProject.file("keystore/key.properties")
val keyProps = Properties().apply { if (keyFile.exists()) keyFile.inputStream().use { load(it) } }
val hasKey = keyFile.exists()

android {
    namespace = "com.agentdock.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.agentdock.app"
        minSdk = 29
        // Must stay 28: from 29 on, Android refuses to run programs the app downloaded
        // (Linux, Claude Code). Same reason Termux stays on 28. Sideload only, not Play Store.
        targetSdk = 28
        versionCode = 33
        versionName = "0.22"
    }

    signingConfigs {
        if (hasKey) create("agentdock") {
            storeFile = rootProject.file("keystore/" + keyProps.getProperty("storeFile"))
            storePassword = keyProps.getProperty("storePassword")
            keyAlias = keyProps.getProperty("keyAlias")
            keyPassword = keyProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        debug {
            if (hasKey) signingConfig = signingConfigs.getByName("agentdock")
            // x86_64 only so the emulator can run a debug build.
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasKey) signingConfigs.getByName("agentdock") else signingConfigs.getByName("debug")
            ndk { abiFilters += "arm64-v8a" }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        jniLibs {
            // proot is a program, not a library: it must be unpacked on install so it can be started.
            useLegacyPackaging = true
            keepDebugSymbols += listOf("**/libproot.so", "**/libproot-loader.so", "**/libtalloc.so", "**/libandroid-shmem.so")
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.maxHeapSize = "2g"; it.maxParallelForks = 2; System.getenv("MAVEN_LOCAL_DIR")?.let { d -> it.systemProperty("maven.repo.local", d) }; it.systemProperty("robolectric.pixelCopyRenderMode", "hardware") }
    }

    lint { disable += "ExpiredTargetSdkVersion" }
}

dependencies {
    implementation(project(":terminal"))
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("com.materialkolor:material-kolor:4.1.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    // Listens and speaks in spoken conversations (OwnSpeech). Only published on GitHub, see settings.gradle.kts.
    implementation("k2-fsa:sherpa-onnx-static-link-onnxruntime:2.0.4@aar")
    // Its files come as .tar.bz2, which Android can't unpack.
    implementation("org.apache.commons:commons-compress:1.28.0")
    testImplementation("junit:junit:4.13.2")
    // Screens run on the PC in tests (ScreensTest).
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation(platform("androidx.compose:compose-bom:2026.09.00"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("org.json:json:20250517") // Android has this built in; tests on the PC need a copy.
}
