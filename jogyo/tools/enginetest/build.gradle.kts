plugins { kotlin("jvm") version "1.9.24"; application }
repositories { mavenCentral() }
dependencies { implementation("com.microsoft.onnxruntime:onnxruntime:1.20.0") }
kotlin { jvmToolchain(17) }
sourceSets { main { kotlin.srcDirs("src/main/kotlin", "../../src/main/java/com/example/jogyo"); kotlin.include("Main.kt", "Dsp.kt", "Engine.kt", "Singer.kt", "Listener.kt") } }
application { mainClass.set("MainKt"); applicationDefaultJvmArgs = listOf("-Xmx4g") }
