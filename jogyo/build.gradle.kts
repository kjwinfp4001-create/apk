plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.example.jogyo"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.example.jogyo"
        minSdk = 29
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += if (System.getenv("E2E") != null) "x86_64" else "arm64-v8a" }
        targetSdk = 34
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "3.8"
        buildConfigField("String", "TALK_URL", "\"https://github.com/kjwinfp4001-create/apk/releases/download/jogyo-talk/\"")
        buildConfigField("String", "TALK_FILE", "\"talk-q8.gguf\"")
        buildConfigField("long", "TALK_SIZE", "1051208960L")
        buildConfigField("String", "TALK_SHA", "\"8b4b06e91c3641f0a33947d5d35266204b3d73551f42707382724f4b0ccc3d72\"")
        buildConfigField("long", "CODEC_SIZE", "341157120L")
        buildConfigField("String", "CODEC_SHA", "\"f553f984c8c82ef1881f4fdb6ff0f68c02f3ac710fd971b63d044cf6ab1c5fd2\"")
        buildConfigField("long", "LISTEN_SIZE", "239233841L")
        buildConfigField("String", "LISTEN_SHA", "\"c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51\"")
        buildConfigField("long", "TOKENS_SIZE", "315894L")
        buildConfigField("String", "TOKENS_SHA", "\"f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc\"")
        externalNativeBuild { cmake { arguments += listOf("-DANDROID_STL=c++_static", "-DCMAKE_BUILD_TYPE=Release"); targets += "talker" } }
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
    buildFeatures { buildConfig = true }
    ndkVersion = "27.2.12479018"
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    androidResources { noCompress += "onnx" }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
    androidTestImplementation("androidx.test:runner:1.5.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
}
