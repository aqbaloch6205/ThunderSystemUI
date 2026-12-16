buildscript {
    dependencies {
        // AGP 9 brings its own Kotlin Gradle plugin; pinned here so the Compose compiler plugin matches it exactly.
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.3.0")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
