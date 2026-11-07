plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "jp.manus.flipdateclock"
    compileSdk = 35
    defaultConfig {
        applicationId = "jp.manus.flipdateclock"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }
}
