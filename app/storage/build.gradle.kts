import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Laptop-only module so the storage tests run with ./gradlew :storage:test. The app compiles
// app/storage/src/main/kotlin through its own source folders and does not depend on this module.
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
