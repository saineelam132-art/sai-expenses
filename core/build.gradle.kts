import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.0.21"
}

// Deliberately NO jvmToolchain(...) here.
//
// A toolchain pins an exact JDK version and makes Gradle find or download it. This module used to
// pin 21, which was the JDK in the sandbox it was written in — and that was wrong twice over. On a
// machine without JDK 21 it sends Gradle looking for one, and a toolchain that cannot be resolved
// is a common way for the Kotlin compile daemon to fail to start at all ("Could not connect to
// Kotlin compile daemon"). It also emitted Java 21 bytecode into a library that :app, which
// targets 17, then has to read.
//
// Setting the target instead of the toolchain fixes both: this compiles on whatever JDK runs
// Gradle (Android Studio's bundled one, 17 or 21) and emits Java 17 bytecode, matching
// app/build.gradle.kts. Keep these two in step.
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    useJUnit()
}
