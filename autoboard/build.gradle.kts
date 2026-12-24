plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.example.autoboard"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.example.autoboard"
        minSdk = 30
        targetSdk = 34
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "2.1"
        // 새 체스 엔진이 커서 폰용 칩만 넣음 (시험할 때만 -Pabi=x86_64)
        ndk { abiFilters += (findProperty("abi") as String? ?: "arm64-v8a") }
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
    // 디버그 표시가 켜져 있으면 폰이 코드를 느리게 돌림 → 배포용은 끔 (시험할 때만 켬)
    buildTypes { getByName("debug") { isDebuggable = hasProperty("abi") } }
    // 엔진은 실행 파일이라 설치 때 풀려 있어야 함
    packaging { jniLibs { useLegacyPackaging = true; keepDebugSymbols += "**/*.so" } }
    androidResources { noCompress += listOf("bin", "lz4") }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(project(":boardengine"))
    testImplementation("junit:junit:4.13.2")
}
