/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    // Same palette generator the phone uses, so the desktop scheme is the app's scheme rather
    // than a hand-copied table of hex values. The published artifact is multiplatform and this
    // resolves to material-kolor-jvm.
    implementation("com.materialkolor:material-kolor:5.0.0-alpha07")
    // Coil 3 is multiplatform; the JVM variants of coil-compose and the OkHttp network fetcher
    // are what the phone already uses for the same thumbnails.
    implementation(libs.coil)
    implementation(libs.coil.network.okhttp)
    implementation(libs.coroutines.core)
    implementation(project(":devicesync"))
    // :core is a plain kotlin("jvm") module, so everything in it is JVM-usable by construction:
    // it cannot reference android.* at all. That is where YouTube.player() and the n-param/PO-token
    // stream resolution already live.
    implementation(project(":core"))
    // vlcj pulls vlcj-natives transitively (4.12.1 -> natives 4.12.0); declaring natives
    // separately would pin a version that does not exist for every vlcj release.
    implementation(libs.vlcj)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}

compose.desktop {
    application {
        mainClass = "moe.rukamori.archivetune.desktop.MainKt"
    }
}

tasks.test {
    // Network-gated tests must be able to see the flag. A long-lived Gradle daemon keeps the
    // environment it was started with, so a shell variable set afterwards would be swallowed;
    // the system property is forwarded explicitly instead. `-DARCHIVETUNE_NETWORK_TESTS=1` on the
    // command line is the reliable form.
    System.getenv("ARCHIVETUNE_NETWORK_TESTS")?.let { environment("ARCHIVETUNE_NETWORK_TESTS", it) }
    System.getProperty("ARCHIVETUNE_NETWORK_TESTS")?.let { systemProperty("ARCHIVETUNE_NETWORK_TESTS", it) }
}
