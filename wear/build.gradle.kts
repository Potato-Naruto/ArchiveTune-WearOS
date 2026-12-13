import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

// The Wearable Data Layer only routes messages between apps that share an applicationId and a
// signing certificate, so everything below that decides either one mirrors :app — the id, the
// ".debug" suffix, and the release keystore.
// Resolved exactly like :app — environment first (CI writes the keystore it wants into
// app/keystore/release.keystore), then local.properties, so a developer machine signs the watch
// with the same key it signs the phone with. Anything else strands the Data Layer, which only
// routes between apps sharing a certificate.
val localProperties =
    Properties().apply {
        rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
    }

val releaseKeystoreFile =
    (localProperties.getProperty("RELEASE_STORE_FILE") ?: System.getenv("RELEASE_STORE_FILE"))
        ?.takeIf { it.isNotBlank() }
        ?.let { rootProject.file(it) }
        ?: rootProject.file("app/keystore/release.keystore")
val releaseStorePassword =
    System.getenv("STORE_PASSWORD")?.takeIf { it.isNotBlank() }
        ?: System.getenv("KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
        ?: localProperties.getProperty("STORE_PASSWORD")?.takeIf { it.isNotBlank() }
val releaseKeyAlias =
    System.getenv("KEY_ALIAS")?.takeIf { it.isNotBlank() }
        ?: localProperties.getProperty("KEY_ALIAS")?.takeIf { it.isNotBlank() }
val releaseKeyPassword =
    System.getenv("KEY_PASSWORD")?.takeIf { it.isNotBlank() }
        ?: localProperties.getProperty("KEY_PASSWORD")?.takeIf { it.isNotBlank() }
val hasReleaseSigningConfig =
    releaseKeystoreFile.isFile &&
        releaseStorePassword != null &&
        releaseKeyAlias != null &&
        releaseKeyPassword != null

// The watch must report the version of the phone it is paired with, so it reads the one
// literal from :app rather than keeping a second copy that goes stale. CI overrides both.
val appVersionName: String =
    run {
        val override = System.getenv("VERSION_NAME_OVERRIDE")?.trim()
        if (!override.isNullOrEmpty()) {
            override
        } else {
            Regex("baseVersionName\\s*=\\s*\"([^\"]+)\"")
                .find(rootProject.file("app/build.gradle.kts").readText())
                ?.groupValues
                ?.get(1)
                ?: "0.0.0"
        }
    }

android {
    namespace = "moe.rukamori.archivetune.wear"
    compileSdk = 37

    defaultConfig {
        applicationId = "moe.rukamori.archivetune"
        minSdk = 26
        targetSdk = 36
        versionCode = System.getenv("VERSION_CODE_OVERRIDE")?.trim()?.toIntOrNull() ?: 1500
        versionName = appVersionName
    }

    signingConfigs {
        create("release") {
            if (hasReleaseSigningConfig) {
                storeFile = releaseKeystoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            if (hasReleaseSigningConfig) {
                signingConfig = signingConfigs.getByName("release")
            } else {
                signingConfig = signingConfigs.getByName("debug")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
    }
}

kotlin {
    jvmToolchain(21)
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

dependencies {
    implementation(libs.activity)
    implementation(libs.wear.compose.material3)
    implementation(libs.wear.compose.foundation)
    implementation(libs.wear.compose.navigation)
    implementation(libs.wear.ongoing)
    implementation(libs.wear.ambient)
    implementation(libs.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.play.services.wearable)
    implementation(libs.coroutines.play.services)

    constraints {
        // play-services-basement resolves Fragment 1.1.0, which predates the ActivityResult APIs
        // MainActivity uses and fails lintVitalRelease.
        implementation("androidx.fragment:fragment:1.8.9")
    }
}
