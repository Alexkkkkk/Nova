plugins {
    // AGP 9.5.3: максимум API 37, минимум Gradle 9.6.0 и JDK 17.
    // (см. developer.android.com/build/releases/agp-9-5-0-release-notes)
    id("com.android.application") version "9.5.3" apply false
    id("com.android.library") version "9.5.3" apply false

    // AGP 9 включает built-in Kotlin: плагин org.jetbrains.kotlin.android
    // больше не применяется. Версия встроенного KGP выравнивается по
    // org.jetbrains.kotlin.plugin.compose (2.5.0 >= минимальных 2.2.10).
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false

    // KSP с версии 2.3.0 не привязан к версии Kotlin (standalone-нумерация);
    // 2.3.15 требует Gradle 8.13+ и KGP 2.2.10+ — оба условия выполнены.
    id("com.google.devtools.ksp") version "2.3.16" apply false
}
