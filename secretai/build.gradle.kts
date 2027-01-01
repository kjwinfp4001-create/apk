plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.example.secretai"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.example.secretai"
        minSdk = 28
        targetSdk = 34
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "1.$versionCode"
    }
    // 처음부터 고정 서명 → 지우지 않고 업데이트 (대화와 배운 것이 남음)
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    // 배포는 release: 컴퓨터에 꽂아도 앱 안 대화를 못 꺼내 보게
    buildTypes { getByName("release") { signingConfig = signingConfigs.getByName("debug"); isMinifyEnabled = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { checkReleaseBuilds = false }
}
// 바깥 라이브러리 없음 (시험용 제외) → 몰래 인터넷 쓰는 코드가 섞일 틈이 없음
dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
