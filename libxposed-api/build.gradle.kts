plugins {
    id("com.android.library")
}

android {
    namespace = "io.github.libxposed.api"
    compileSdk = 36

    defaultConfig {
        minSdk = 28
    }

    buildFeatures {
        aidl = false
        buildConfig = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
