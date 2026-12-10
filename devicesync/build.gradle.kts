/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

plugins {
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    // api: both :app and :desktop pass these types across their own boundaries.
    api(libs.kotlinx.serialization.json)
    api(libs.coroutines.core)
    implementation(libs.bcprov)
    testImplementation(libs.junit)
}
