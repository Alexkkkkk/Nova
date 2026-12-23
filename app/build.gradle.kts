plugins {
    id("com.android.application")
    // org.jetbrains.kotlin.android удалён: AGP 9 использует built-in Kotlin.
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// Постоянный ключ подписи (для автообновления). В CI задаётся через env из Secrets.
val ciKeystorePath = System.getenv("KEYSTORE_PATH")

// Реальный локальный AI-слой собирается по умолчанию. Для служебной stub-сборки
// без NDK можно явно указать -Pnova.enableNative=false.
val enableNative = (findProperty("nova.enableNative") as String?)?.toBoolean() ?: true
val enableVulkan = (findProperty("nova.enableVulkan") as String?)?.toBoolean() ?: false

// Built-in Kotlin (AGP 9): android.kotlinOptions{} заменён на kotlin.compilerOptions{}.
kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

android {
    namespace = "com.nova.app"
    // API 37 требуется новым androidx (Compose BOM 2026.12.00 / material3-ripple 1.5.0,
    // Room 2.8.x) и поддерживается AGP 9.5.
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.nova.app"
        minSdk = 26
        // targetSdk оставлен 35: поведенческие требования API 37
        // подключим отдельным PR после ручного тестирования.
        targetSdk = 35
        versionCode = 66
        versionName = "0.8.27"
        // Название приложения в системе берётся из этого же versionName:
        // «Nova 0.5.0» — без второго места, где версию нужно править вручную.
        manifestPlaceholders["appVersionName"] = versionName ?: "dev"

        if (enableNative) {
            // llama.cpp использует FP16-интринсики, недоступные в armeabi-v7a
            // при текущем Android NDK; поддерживаем современные ARM-устройства
            // и x86_64-эмуляторы.
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
            externalNativeBuild {
                cmake {
                    arguments += "-DANDROID_STL=c++_shared"
                    arguments += "-DNOVA_ENABLE_VULKAN=$enableVulkan"
                    cppFlags += "-std=c++17"
                }
            }
        }
    }

    signingConfigs {
        if (ciKeystorePath != null) {
            create("ci") {
                storeFile = file(ciKeystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (ciKeystorePath != null) {
                signingConfig = signingConfigs.getByName("ci")
            }
        }
        debug {
            // P0-2: debug-сборки подписываются стандартным отладочным ключом
            // (~/.android/debug.keystore), чтобы release-ключ существовал только
            // в CI Secrets и не был скомпрометирован вместе с debug-окружением.
            // Обновление release-APK поверх старого ставится release-ключом;
            // смешивать debug- и release-подписи больше не нужно.
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        abortOnError = true
        checkReleaseBuilds = true
    }

    buildFeatures {
        compose = true
    }

    if (enableNative) {
        // Требуется установленный NDK (AGP скачает его при необходимости).
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }
}

dependencies {
    // Локальный AI-слой: Llamatik (llama.cpp) + LiteRT-LM (GPU/NPU).
    implementation(project(":ai-local"))

    testImplementation("junit:junit:4.13.2")
    // JVM-тесты разбора ответов: android.jar в unit-тестах — заглушка (Method not mocked),
    // поэтому org.json нужен реальный, как в runtime на устройстве.
    testImplementation("org.json:json:20261213")
    testImplementation("androidx.room:room-testing:2.8.5")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("org.robolectric:robolectric:4.14.1")

    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("io.noties.markwon:core:4.6.2")
    implementation("androidx.security:security-crypto:1.1.0")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("androidx.work:work-runtime-ktx:2.11.1")
}
