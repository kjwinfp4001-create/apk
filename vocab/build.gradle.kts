plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.example.vocab"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.example.vocab"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }
    buildFeatures { buildConfig = true }
    flavorDimensions += "kind"
    productFlavors {
        create("normal") {
            dimension = "kind"
            resValue("string", "app_name", "영어 단어")
            buildConfigField("boolean", "DEMO", "false")
        }
        // 시연용: 기존 앱과 같이 설치되게 패키지 이름을 따로 씀
        create("demo") {
            dimension = "kind"
            applicationIdSuffix = ".demo"
            resValue("string", "app_name", "영어 단어 시연")
            buildConfigField("boolean", "DEMO", "true")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
