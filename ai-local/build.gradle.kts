plugins {
    id("com.android.library")
}

// Модуль НЕ подключён к settings.gradle.kts намеренно: :app остаётся зелёным,
// пока новый стек (Llamatik + LiteRT-LM) не проверен на устройстве.
// Подключение — одна строка: include(":ai-local") в settings.gradle.kts.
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
    // Версия сверена с Maven Central: com/llamatik/core -> latest 2.6.0.
    implementation("com.llamatik:core:2.6.0")

    // LiteRT-LM: GPU/NPU бэкенды. Живёт в репозитории Google Maven (google()),
    // в Maven Central артефакта нет. latest на dl.google.com: 0.20.1.
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.20.1")

    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}
