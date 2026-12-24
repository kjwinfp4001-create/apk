plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
// 가상 폰 시험용 빌드에서만 켜는 스위치 (배포용은 항상 꺼짐)
val hook = project.findProperty("hook") == "1"
android {
    namespace = "com.example.daesinson"
    compileSdk = 34
    buildFeatures { buildConfig = true }
    defaultConfig {
        applicationId = "com.example.daesinson"
        minSdk = 30
        targetSdk = 34
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "1.0"
        buildConfigField("boolean", "HOOK", "$hook")
        buildConfigField("String", "API", if (hook) "\"http://10.0.2.2:8099\"" else "\"https://generativelanguage.googleapis.com\"")
        manifestPlaceholders["clear"] = "$hook"
    }
    // 처음부터 고정 서명 → 지우지 않고 업데이트
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
