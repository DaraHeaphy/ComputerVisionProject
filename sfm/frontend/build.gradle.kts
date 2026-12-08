import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// SfM front end: a plain Kotlin/JVM module so its tests run on a laptop.
// OpenCV is compileOnly here: on the phone the app's org.opencv:opencv AAR provides
// the same org.opencv.* classes; in tests the desktop build from OpenPnP does.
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
    compileOnly("org.openpnp:opencv:4.9.0-0")
    testImplementation("org.openpnp:opencv:4.9.0-0")
    testImplementation("org.json:json:20240303")
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
    testLogging { events("passed", "failed"); showStandardStreams = true }
}
