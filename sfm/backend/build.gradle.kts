import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Pure Kotlin/JVM so the SfM back end can be unit tested on a laptop.
// The app depends on this module and supplies the Android OpenCV build at runtime;
// both builds expose the same org.opencv.* Java API.
plugins {
    kotlin("jvm")
    `java-test-fixtures`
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

val opencvDesktop = "org.openpnp:opencv:4.9.0-0"

dependencies {
    api(project(":shared"))
    compileOnly(opencvDesktop)

    testFixturesApi(project(":shared"))
    testFixturesApi(opencvDesktop)

    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
}
