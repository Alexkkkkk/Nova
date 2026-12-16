plugins {
    // AGP 9.5 supports API 37 and uses built-in Kotlin.
    id("com.android.application") version "9.5.3" apply false
    id("com.android.library") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
    // KSP 2.3.x is decoupled from the Kotlin compiler plugin version.
    id("com.google.devtools.ksp") version "2.3.15" apply false
}
