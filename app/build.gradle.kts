plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.hinalauncher"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.hinalauncher"
        minSdk = 24
        targetSdk = 33
        versionCode = 7
        versionName = "0.6.0-alpha"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    val fixedKeystore = file("hina-debug.jks")
    signingConfigs {
        getByName("debug") {
            if (fixedKeystore.exists()) {
                storeFile = fixedKeystore
                storePassword = System.getenv("HINA_STORE_PASS") ?: "hinalauncher"
                keyAlias = System.getenv("HINA_KEY_ALIAS") ?: "hina"
                keyPassword = System.getenv("HINA_KEY_PASS") ?: "hinalauncher"
            }
        }
    }

    buildTypes {
        getByName("debug") {
            isDebuggable = false
        }
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("org.tukaani:xz:1.9")
    implementation("org.apache.commons:commons-compress:1.26.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:text-recognition-japanese:16.0.1")
    implementation("com.google.mlkit:translate:17.0.3")
}
