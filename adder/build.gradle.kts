plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.example.adder"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.example.vocabadder"
        minSdk = 26
        targetSdk = 34
        versionCode = 3
        versionName = "1.2"
        // 빌드할 때 apk 저장소 비밀 칸(ENGLISH_TOKEN)에서 토큰을 넣어요. 코드에는 남지 않아요
        val tok = (System.getenv("ENGLISH_TOKEN") ?: "").replace("\"", "")
        buildConfigField("String", "TOKEN", "\"$tok\"")
    }
    // 처음부터 고정 서명: 지우지 않고 업데이트되게
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // PDF 글자 뽑기
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
}
