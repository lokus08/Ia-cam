plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.acopioscan.app"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.acopioscan.app"
        // minSdk 29 (Android 10): covers Samsung Galaxy A31 (Android 10-12) AND Galaxy S25 Ultra (Android 15/16)
        minSdk = 29
        targetSdk = 35
        versionCode = 110
        versionName = "1.1.0"

        ndk {
            // Both Galaxy A31 (Helio P65) and Galaxy S25 Ultra (Snapdragon 8 Elite) are 64-bit arm64-v8a
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                // Baseline ARMv8-A NEON (zero SIGILL risk on Helio P65 A31 + full speed on S25 Ultra)
                cppFlags += listOf(
                    "-std=c++20",
                    "-O3",
                    "-fno-exceptions",
                    "-fno-rtti",
                    "-Wall",
                    "-Wextra"
                )
                arguments += listOf("-DANDROID_STL=c++_shared")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        // Zero-copy mmap directly from APK for LiteRT .tflite models
        noCompress += listOf("tflite")
    }

    packaging {
        jniLibs {
            // 16 KB page alignment compatible with Android 10-12 (A31) and Android 15/16 (S25 Ultra)
            useLegacyPackaging = false
            excludes += listOf("lib/armeabi-v7a/**", "lib/x86/**", "lib/x86_64/**")
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.06.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // CameraX (fallback inclinometer camera preview when ARCore is paused/unavailable)
    implementation("androidx.camera:camera-core:1.6.0")
    implementation("androidx.camera:camera-camera2:1.6.0")
    implementation("androidx.camera:camera-lifecycle:1.6.0")
    implementation("androidx.camera:camera-view:1.6.0")

    // ARCore 6DoF (Galaxy A31 Tracking + Galaxy S25 Ultra Raw Depth API, $0, offline)
    implementation("com.google.ar:core:1.58.0")

    // LiteRT 2.5 On-Device AI (ADE20K Segmentation INT8 + Depth-Anything-V2-Small INT8, $0, offline)
    implementation("com.google.ai.edge.litert:litert:2.5.0")

    testImplementation("junit:junit:4.13.2")
}
