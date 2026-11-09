plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "jp.manus.flipdateclock"
    compileSdk = 35
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    // 毎回同じ署名で作るための固定キー（上書きインストール用）。
    // 開発用のdebug鍵なので公開リポジトリに置いても問題ありません。
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    defaultConfig {
        applicationId = "jp.manus.flipdateclock"
        minSdk = 26
        targetSdk = 34
        versionCode = 12
        versionName = "1.10.1"
    }
}
