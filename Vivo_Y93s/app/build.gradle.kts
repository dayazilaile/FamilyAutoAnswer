plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.familyautoanswer.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.familyautoanswer.app"
        minSdk = 23
        targetSdk = 28
        versionCode = 22
        versionName = "0.8.4"
    }

    buildTypes {
        release { isMinifyEnabled = false }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
