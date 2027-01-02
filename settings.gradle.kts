pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "FishMacro"
include(":app", ":desktop", ":vocab", ":numacro", ":pystudy", ":adder", ":applock", ":voice", ":boardengine", ":boardgame", ":autoboard", ":daesinson", ":mockloc", ":cactus", ":apteul", ":secretai", ":ttalkkak", ":ttalkkakplayer")
project(":ttalkkakplayer").projectDir = file("ttalkkak/player")
