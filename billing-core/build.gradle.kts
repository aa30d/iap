import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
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
    // billing-core deliberately has zero runtime dependencies: it is plain Kotlin/JVM
    // (java.security + java.util.Base64) so it can be reused from any Android app or
    // exercised on a desktop JVM.
    testImplementation(libs.junit)
}
