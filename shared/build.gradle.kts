import org.jetbrains.kotlin.gradle.dsl.JvmTarget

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
    // FixtureIO reads index.json with org.json. Android already ships
    // org.json, so it is compileOnly here; laptop tests need the real library.
    compileOnly("org.json:json:20260814")
    testImplementation("org.json:json:20260814")
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
}
