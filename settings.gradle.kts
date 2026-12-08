pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

@Suppress("UnstableApiUsage") dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "ScanToAr"
include(":app", ":shared", ":sfm:frontend", ":storage")
project(":storage").projectDir = file("app/storage")
