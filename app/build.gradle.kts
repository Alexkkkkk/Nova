plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// Постоянный ключ подписи (для автообновления). В CI задаётся через env из Secrets.
val ciKeystorePath = System.getenv("KEYSTORE_PATH")

// Нативный слой (JNI, llama.cpp) включается явным флагом:
//   ./gradlew assembleDebug -Pnova.enableNative=true
// По умолчанию выключен: обычная сборка не требует NDK и подключённого llama.cpp,
// а приложение работает на LocalAiEngine.
val enableNative = (findProperty("nova.enableNative") as String?)?.toBoolean() ?: false

// AGP 9 uses built-in Kotlin; configure its compiler at module level.
kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

android {
    namespace = "com.nova.app"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.nova.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 18
        versionName = "0.4.0"
        // Название приложения в системе берётся из этого же versionName:
        // «Nova 0.3.6» — без второго места, где версию нужно править вручную.
        manifestPlaceholders["appVersionName"] = versionName ?: "dev"

        if (enableNative) {
            // Только нужные ABI: arm — для устройств, x86_64 — для эмулятора.
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
            externalNativeBuild {
                cmake {
                    arguments += "-DANDROID_STL=c++_shared"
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
    testImplementation("junit:junit:4.13.2")
    // JVM-тесты разбора ответов: android.jar в unit-тестах — заглушка (Method not mocked),
    // поэтому org.json нужен реальный, как в runtime на устройстве.
    testImplementation("org.json:json:20240303")

    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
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
}
