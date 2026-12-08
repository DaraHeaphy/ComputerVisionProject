pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "ScanToAr"
include(":app", ":shared", ":sfm:frontend")

// Laptop-only test module for storage code (see app/storage/build.gradle.kts).
include(":storage")
project(":storage").projectDir = file("app/storage")
