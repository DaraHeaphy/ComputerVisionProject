import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Laptop-only module so the gesture maths tests run with ./gradlew :render:test. The rest of app/render needs
// Android and ARCore, so only the Android-free file is compiled here; the app compiles everything through its own
// source folders and does not depend on this module.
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
    sourceSets.named("main") {
        kotlin.include("com/scantoar/render/TwistAndPinchAccumulator.kt")
    }
}

dependencies {
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
    testLogging { events("passed", "failed") }
}
