import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Pure Kotlin/JVM so model assembly and depth fusion can be unit tested on a laptop.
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
    api(project(":sfm:backend"))

    testImplementation(testFixtures(project(":sfm:backend")))
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
}
