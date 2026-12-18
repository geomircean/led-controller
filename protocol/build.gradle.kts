import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Pure Kotlin: the byte-level protocol for each light family.
// No Android dependencies, so its tests run on any JVM in seconds.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    testImplementation(libs.junit)
}
