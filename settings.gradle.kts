pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories {
        google(); mavenCentral()
        maven("https://api.xposed.info/") { content { includeGroup("de.robv.android.xposed") } }
    }
}
rootProject.name = "Wend"
include(":app", ":platform-stubs", ":video-probe", ":task-fixture", ":maps-bridge", ":grok-bridge", ":thermal-service")
