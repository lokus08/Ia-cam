plugins {
    id("com.android.application")
    // The Flutter Gradle Plugin must be applied after the Android and Kotlin Gradle plugins.
    id("dev.flutter.flutter-gradle-plugin")
}

val buildUniversalAbi = project.findProperty("universal")?.toString()?.toBoolean() == true

android {
    namespace = "com.iacam.ia_cam"
    compileSdk = 37
    ndkVersion = flutter.ndkVersion

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        applicationId = "com.iacam.ia_cam"
        // minSdk 26: habilita Keystore moderno (StrongBox en S25 Ultra), LiteRT GPU y CameraX avanzado
        minSdk = 26
        targetSdk = 35
        versionCode = flutter.versionCode
        versionName = flutter.versionName

        if (!buildUniversalAbi) {
            // Optimización dedicada para Samsung Galaxy S25 Ultra (Snapdragon 8 Elite 64-bit arm64-v8a).
            // Reduce ~55% el tamaño del APK al excluir binarios legacy armeabi-v7a / x86 / x86_64.
            // Usar `-Puniversal=true` si se requiere un APK multi-arquitectura.
            ndk {
                abiFilters += listOf("arm64-v8a")
            }
        }
    }

    androidResources {
        // Zero-copy mmap directo para modelos LiteRT (.tflite); .ort se copia al directorio local
        // y puede comprimirse dentro del APK reduciendo significativamente el peso de descarga.
        noCompress += listOf("tflite", "bin")
    }

    packaging {
        jniLibs {
            // Alineación nativa para páginas de memoria de 16 KB en Android 15/16 (Galaxy S25 Ultra)
            useLegacyPackaging = false
            if (!buildUniversalAbi) {
                // Garantiza APK 100% arm64-v8a puro eliminando ~70 MB de .so x86_64/armeabi-v7a
                excludes += listOf("lib/armeabi-v7a/**", "lib/x86/**", "lib/x86_64/**")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

flutter {
    source = "../.."
}
