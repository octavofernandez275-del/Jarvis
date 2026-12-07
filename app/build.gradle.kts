plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.jarvis.chat"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.jarvis.chat"
        minSdk = 28
        targetSdk = 34
        versionCode = 2
        versionName = "2.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // El motor (llama-server) va empaquetado como libllama_server.so y se ejecuta desde nativeLibraryDir
    packaging { jniLibs { useLegacyPackaging = true } }
}
