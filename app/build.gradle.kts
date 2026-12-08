import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    kotlin("android")
}

android {
    namespace = "com.scantoar"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.scantoar"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets.named("main") {
        java.srcDirs(
            "session/src/main/kotlin",
            "render/src/main/kotlin",
            "storage/src/main/kotlin",
            "../capture/src/main/kotlin",
            "../sfm/frontend/src/main/kotlin",
            "../sfm/backend/src/main/kotlin",
            "../fusion/src/main/kotlin",
        )
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":shared"))
    implementation("com.google.ar:core:1.48.0")
    implementation("org.opencv:opencv:4.12.0")
}
