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
    // The account store persists the signed-in session and UI settings as JSON on disk.
    alias(libs.plugins.kotlin.serialization)
}

/**
 * The desktop release version, taken from the phone build rather than duplicated here.
 *
 * `release.yml` already derives the Android version from `baseVersionName` and injects it as
 * `VERSION_NAME_OVERRIDE`, so reading the same field keeps one number for both products. The
 * override is honoured for the same reason: a CI build must be able to stamp a version without
 * editing this file.
 */
val desktopDisplayVersion: String =
    run {
        val override = System.getenv("VERSION_NAME_OVERRIDE")?.trim()
        if (!override.isNullOrEmpty()) {
            override
        } else {
            val appBuildScript = rootProject.file("app/build.gradle.kts")
            Regex("""baseVersionName\s*=\s*"([^"]+)"""")
                .find(appBuildScript.readText())
                ?.groupValues
                ?.get(1)
                ?: "0.0.0"
        }
    }

/**
 * jpackage accepts at most three numeric components with no suffix, so `15.0.0-canary.12` becomes
 * `15.0.0` and a nightly stamp of `N20260211` becomes `20260211` (one component, still monotonic).
 */
val desktopPackageVersion: String = Regex("""\d+(\.\d+){0,2}""").find(desktopDisplayVersion)?.value ?: "0.0.0"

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
    implementation(libs.kotlinx.serialization.json)
    implementation(project(":devicesync"))
    // :core is a plain kotlin("jvm") module, so everything in it is JVM-usable by construction:
    // it cannot reference android.* at all. That is where YouTube.player() and the n-param/PO-token
    // stream resolution already live.
    implementation(project(":core"))
    // vlcj pulls vlcj-natives transitively (4.12.1 -> natives 4.12.0); declaring natives
    // separately would pin a version that does not exist for every vlcj release.
    implementation(libs.vlcj)
    // JmDNS for mDNS service discovery on Windows, where there is no NsdManager.
    implementation(libs.jmdns)
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}

/**
 * Where the bundled libvlc comes from.
 *
 * A portable VLC or a normal install both work: only `libvlc.dll`, `libvlccore.dll` and `plugins/`
 * are copied. CI points this at an extracted portable zip, which is a version the workflow pins
 * rather than whatever the runner happens to have.
 */
val vlcRuntimeDir: String =
    providers.gradleProperty("archivetune.vlcDir")
        .orElse(providers.environmentVariable("VLC_DIR"))
        .orElse("C:\\Program Files\\VideoLAN\\VLC")
        .get()

val requireBundledVlc: Boolean =
    providers.gradleProperty("archivetune.requireVlc").map { it.toBoolean() }.getOrElse(false)

val appResourcesRoot = layout.buildDirectory.dir("app-resources")

/**
 * Stages the libvlc runtime into app resources, which jpackage places at
 * `<image>/app/resources` — the location `BundledVlc` looks in.
 *
 * `prepareAppResources` only copies the `common` and per-platform subdirectories of
 * `appResourcesRootDir`, so the runtime belongs under `common/vlc`; a bare `vlc` beside them is
 * silently dropped.
 *
 * libvlc is LGPL-2.1, so the licence files travel with the binaries; the plugin directory is
 * included in full because guessing which demuxers a music app needs produced silent playback
 * in practice, and 120 MB of plugins is cheaper than a bug that looks like a broken stream.
 */
val stageVlcRuntime by
    tasks.registering(Sync::class) {
        group = "distribution"
        description = "Copies the VLC runtime (libvlc + plugins) into the packaged app resources."

        onlyIf {
            val present = file(vlcRuntimeDir).isDirectory
            if (!present && !requireBundledVlc) {
                logger.warn(
                    "[desktop] No VLC at $vlcRuntimeDir: packaging without it, and the app will " +
                        "ask the user to install VLC. Set -Parchivetune.vlcDir=<path> to bundle it.",
                )
            }
            present || requireBundledVlc
        }

        // Declared inside the action so a missing directory is a clear build error on a release
        // build instead of a silently smaller installer.
        doFirst {
            if (!file(vlcRuntimeDir).isDirectory) {
                throw GradleException(
                    "archivetune.requireVlc=true but no VLC runtime was found at $vlcRuntimeDir. " +
                        "Pass -Parchivetune.vlcDir=<path to an extracted VLC>.",
                )
            }
        }

        from(vlcRuntimeDir) {
            include("libvlc.dll")
            include("libvlccore.dll")
            include("plugins/**")
            include("lua/**")
            include("COPYING")
            include("COPYING.LIB")
            include("AUTHORS")
        }
        into(appResourcesRoot.map { it.dir("common").dir("vlc") })

        // VLC records each plugin's timestamp in plugins.dat. A runtime whose DLLs are newer than
        // that file - a VLC updated in place, or a copy taken after one - makes libvlc dlopen all
        // ~365 plugins on every launch to rebuild the cache, which is seconds of startup each time
        // the app opens. Regenerating it here ships a cache that matches the DLLs beside it.
        doLast {
            val plugins = appResourcesRoot.get().dir("common/vlc/plugins").asFile
            val cacheGen = file(vlcRuntimeDir).resolve("vlc-cache-gen.exe")
            if (!plugins.isDirectory) return@doLast
            if (!cacheGen.isFile) {
                logger.warn("[desktop] No vlc-cache-gen at $vlcRuntimeDir: plugin cache ships as copied.")
                return@doLast
            }
            val process =
                ProcessBuilder(cacheGen.absolutePath, plugins.absolutePath)
                    // The tool resolves libvlc beside its own executable, not beside the argument.
                    .directory(file(vlcRuntimeDir))
                    .redirectErrorStream(true)
                    .start()
            val output = process.inputStream.readBytes().decodeToString()
            if (process.waitFor() != 0) {
                logger.warn("[desktop] vlc-cache-gen failed (${process.exitValue()}): $output")
            }
        }
    }

// Ordered before the resources are assembled for the image, not merely before packaging starts:
// both are dependencies of `createDistributable`, and Gradle does not order sibling dependencies.
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(stageVlcRuntime) }

compose.desktop {
    application {
        mainClass = "moe.rukamori.archivetune.desktop.MainKt"

        nativeDistributions {
            // Without this, `prepareAppResources` has no source and the staged VLC runtime is
            // never copied into `<image>/app/resources`: the MSI then silently ships without
            // libvlc while `-Parchivetune.requireVlc=true` still passes, because that check runs
            // in the staging task. `BundledVlc` looks for `app/resources/vlc`, so this is what
            // makes the installer self-contained.
            appResourcesRootDir.set(appResourcesRoot)
            targetFormats(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi)
            // jlink trims the runtime to the JDK modules named here plus what the plugin detects.
            // `jdk.crypto.ec` is not optional: without it an HTTPS handshake from a packaged image
            // has no EC ciphers and every request fails, which looks like the network being down.
            // `jdk.unsupported` is for JNA (Sun.misc.Unsafe), which libvlc is reached through.
            modules("java.naming", "jdk.crypto.ec", "jdk.unsupported", "java.management", "jdk.zipfs")
            packageName = "ArchiveTune"
            packageVersion = desktopPackageVersion
            description = "ArchiveTune for Windows — YouTube Music, with the phone's look."
            vendor = "Rukamori"
            copyright = "© 2026 Rukamori. GPL-3.0 licensed."
            // Shown by the installer. The app is GPL-3.0, so the licence must travel with it.
            licenseFile.set(project.file("../LICENSE"))

            windows {
                iconFile.set(project.file("icons/archivetune.ico"))
                menuGroup = "ArchiveTune"
                shortcut = true
                // Per-user by default: a music player should not need an administrator, and the
                // updater then writes where the user already has rights.
                perUserInstall = true
                dirChooser = true
                // This value keys upgrades. Changing it makes Windows treat the next release as a
                // different product and install it alongside the old one, so it must never change.
                upgradeUuid = "09a0912b-02f1-433f-87f0-0c781a87628b"
            }
        }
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
