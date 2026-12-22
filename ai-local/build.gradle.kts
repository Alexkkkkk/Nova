plugins {
    id("com.android.library")
}

// Модуль подключён к :app через settings.gradle.kts. GGUF inference сначала
// использует Llamatik; LiteRT-LM обслуживает совместимые LiteRT-модели.
// Проверяйте обе зависимости на реальных устройствах перед выпуском.
android {
    namespace = "com.nova.app.ai.local"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    // Llamatik: Kotlin API к llama.cpp (streaming, KV-cache сессии, MTP).
    // Maven coordinate зафиксирован явно; SHA-256 реально разрешённого AAR
    // собирается CI в dependency-provenance artifact.
    implementation("com.llamatik:core:2.6.0")

    // LiteRT-LM: GPU/NPU бэкенды из Google Maven. Версия 0.21.0 — фактический
    // pin проекта; не называем её latest без отдельной проверки upstream.
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.21.0")

    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
}
