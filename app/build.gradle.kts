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
        // versionCode：Androidが、新旧の判定と、上書きインストールの可否に使う内部の番号。画面には出ない。
        //   絶対に下げない（下げると、すでに入っている版に、上書きインストールできなくなる）。リリースごとに、必ず上げる。
        //   公開済みのv1.1.0は32。v1.2.0は、開発中の版に上書きできるよう、47のままにしてある。
        // versionName：画面（設定画面の最下部）とAPKのファイル名に出る、表示用の名前。
        versionCode = 100
        versionName = "1.8.2"
    }
}
