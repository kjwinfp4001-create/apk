plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.example.fishmacro"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.example.fishmacro"
        minSdk = 26
        targetSdk = 34
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "1.0"
    }
    signingConfigs {
        create("fish") {
            storeFile = file("fish.jks")
            storePassword = "fishmacro"
            keyAlias = "fish"
            keyPassword = "fishmacro"
        }
    }
    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("fish") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions {
        unitTests.all {
            it.testLogging {
                showStandardStreams = true
                events("passed", "failed")
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
            }
        }
    }
}
dependencies {
    testImplementation("junit:junit:4.13.2")
}
