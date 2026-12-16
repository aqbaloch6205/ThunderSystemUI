plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.thunder.glass.api"
    compileSdk {
        version = release(37)
    }
    defaultConfig {
        minSdk = 36
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
