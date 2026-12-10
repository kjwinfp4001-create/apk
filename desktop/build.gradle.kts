// PC(윈도우)용: 모바일 앱의 인식·판단 코드(Brain, Detector, AutoFind)를 그대로 같이 씀
plugins { id("org.jetbrains.kotlin.jvm") }

kotlin { jvmToolchain(17) }

sourceSets {
    main {
        kotlin {
            srcDir("../app/src/main/java")
            srcDir("../app/src/test/java")   // FakeGame: 윈도우에서 실제로 돌려 보는 시험(E2E)용 가짜 게임
            include("com/example/fishmacro/Brain.kt", "com/example/fishmacro/Detector.kt", "com/example/fishmacro/AutoFind.kt", "com/example/fishmacro/UDetector.kt",
                "com/example/fishmacro/FakeGame.kt", "com/example/fishmacro/desktop/**")
        }
    }
}

dependencies {
    // 게임 창이 앞에 있어도 D·M 키를 감지 (전역 단축키)
    implementation("com.github.kwhat:jnativehook:2.2.2")
    // 빠른 화면 캡처(GDI)·로블록스 창 앞으로
    implementation("net.java.dev.jna:jna:5.14.0")
    implementation("net.java.dev.jna:jna-platform:5.14.0")
}

tasks.jar {
    archiveFileName.set("FishMacro.jar")
    manifest { attributes["Main-Class"] = "com.example.fishmacro.desktop.MainKt" }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) })
}
