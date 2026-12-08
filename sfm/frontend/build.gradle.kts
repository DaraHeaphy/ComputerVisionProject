import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Plain Kotlin/JVM so the front end can be tested on a laptop. The app compiles these
// sources itself and supplies the Android OpenCV build; both expose the same org.opencv.* API.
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

val opencvDesktopBuild = "org.openpnp:opencv:4.9.0-0"

dependencies {
    implementation(project(":shared"))
    compileOnly(opencvDesktopBuild)
    testImplementation(opencvDesktopBuild)
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
    testLogging { events("passed", "failed") }
}
