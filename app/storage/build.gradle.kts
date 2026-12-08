import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Storage: a plain Kotlin/JVM module ONLY so the storage tests run on a
// laptop with `./gradlew :storage:test`. The app does not depend on this module: it
// still compiles app/storage/src/main/kotlin through its own source dirs, exactly as
// set up in app/build.gradle.kts. This file changes nothing about the app build.
plugins {
    kotlin("jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":shared"))
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
    testLogging { events("passed", "failed") }
}
