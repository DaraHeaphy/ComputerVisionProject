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
include(":app", ":shared", ":sfm:backend", ":sfm:frontend", ":fusion", ":storage", ":render")
project(":storage").projectDir = file("app/storage")
project(":render").projectDir = file("app/render")
