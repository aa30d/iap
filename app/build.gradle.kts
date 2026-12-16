import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

/**
 * The Cafe Bazaar app-specific RSA public key (from the Bazaar developer console) is not
 * committed to source control. Provide it in either of these ways:
 *   - `keystore.properties` in the repository root (`BAZAAR_PUBLIC_KEY=...`), or
 *   - `-PBAZAAR_PUBLIC_KEY=...` on the Gradle command line, or
 *   - `BAZAAR_PUBLIC_KEY=...` in `~/.gradle/gradle.properties`.
 * When absent the app still builds; it just reports "Billing key not configured" until a
 * key is entered in Settings > Trusted key.
 */
val localProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val bazaarPublicKey: String = (
    localProps.getProperty("BAZAAR_PUBLIC_KEY")
        ?: (project.findProperty("BAZAAR_PUBLIC_KEY") as String?)
        ?: ""
    ).trim()

/**
 * Release signing is optional and supplied through keystore.properties or environment
 * variables (CI secrets):
 *   RELEASE_KEYSTORE_FILE, RELEASE_KEYSTORE_PASSWORD, RELEASE_KEY_ALIAS, RELEASE_KEY_PASSWORD
 *
 * When no release keystore is configured, `assembleRelease` produces an unsigned APK
 * unless `-PfallbackReleaseSigningToDebug=true` is passed, in which case the debug key is
 * used so CI artifacts stay directly installable. Release builds never bundle the dev
 * signing key asset regardless of this setting.
 */
val releaseKeystorePath: String? = (
    localProps.getProperty("RELEASE_KEYSTORE_FILE") ?: System.getenv("RELEASE_KEYSTORE_FILE")
    )?.takeIf { it.isNotBlank() }
val fallbackReleaseSigningToDebug: Boolean =
    (project.findProperty("fallbackReleaseSigningToDebug") as String?)?.toBoolean() ?: false

fun escapeBuildConfig(value: String): String =
    value.replace("\\", "\\\\").replace("\"", "\\\"")

android {
    namespace = "com.farsitel.bazaar"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.farsitel.bazaar"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        buildConfigField("String", "BAZAAR_PUBLIC_KEY", "\"${escapeBuildConfig(bazaarPublicKey)}\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    signingConfigs {
        if (releaseKeystorePath != null) {
            create("release") {
                storeFile = rootProject.file(releaseKeystorePath)
                storePassword = localProps.getProperty("RELEASE_KEYSTORE_PASSWORD")
                    ?: System.getenv("RELEASE_KEYSTORE_PASSWORD")
                keyAlias = localProps.getProperty("RELEASE_KEY_ALIAS")
                    ?: System.getenv("RELEASE_KEY_ALIAS")
                keyPassword = localProps.getProperty("RELEASE_KEY_PASSWORD")
                    ?: System.getenv("RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // The debug variant ships a throwaway dev key pair (app/src/debug/assets) so the
            // simulator works out of the box. Release never embeds a private key.
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = when {
                releaseKeystorePath != null -> signingConfigs.getByName("release")
                // CI opt-in: debug-sign release artifacts when no release keystore secret exists.
                fallbackReleaseSigningToDebug -> signingConfigs.getByName("debug")
                else -> null
            }
        }
    }

    /**
     * `standard` installs as com.farsitel.bazaar (replaces the store client, same as the
     * spec). `sidecar` appends `.local` to the application id so it can be installed next
     * to an existing Cafe Bazaar client. Note: receipts are bound to the application id
     * that generated them, so pick the flavor that matches your integration.
     */
    flavorDimensions += "distribution"
    productFlavors {
        create("standard") {
            dimension = "distribution"
        }
        create("sidecar") {
            dimension = "distribution"
            applicationIdSuffix = ".local"
            versionNameSuffix = "-sidecar"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    lint {
        // Lint should never block a local build of the sample; run `./gradlew lint` explicitly.
        abortOnError = false
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":billing-core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
}
