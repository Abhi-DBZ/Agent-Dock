// The terminal screen: terminal-emulator + terminal-view from termux-app v0.118.3 (Apache 2.0),
// copied unchanged. See LICENSE-termux.md.
plugins {
    id("com.android.library")
}

android {
    namespace = "com.termux.view"
    compileSdk = 37
    ndkVersion = "28.2.13676358"

    defaultConfig {
        minSdk = 29
        externalNativeBuild { cmake { abiFilters += listOf("arm64-v8a", "x86_64") } }
    }

    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint { abortOnError = false }
}

dependencies {
    implementation("androidx.annotation:annotation:1.9.1")
}
