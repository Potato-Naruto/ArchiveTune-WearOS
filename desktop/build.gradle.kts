/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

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
/** The committed Android version, used when no override is stamped. */
val baseVersionFromApp: String =
    run {
        val appBuildScript = rootProject.file("app/build.gradle.kts")
        Regex("""baseVersionName\s*=\s*"([^"]+)"""")
            .find(appBuildScript.readText())
            ?.groupValues
            ?.get(1)
            ?: "0.0.0"
    }

val desktopDisplayVersion: String =
    System.getenv("VERSION_NAME_OVERRIDE")?.trim()?.takeIf { it.isNotEmpty() } ?: baseVersionFromApp

/**
 * jpackage accepts only `MAJOR.MINOR.BUILD` (255.255.65535), so neither `15.0.0-canary.12` nor a
 * Canary tag like `C202612130601` can be the installer version — and configuration fails outright
 * for the whole build, including the Android tasks, if one is passed through. The display version
 * keeps whatever was stamped; only the installer falls back to the committed triple.
 */
fun jpackageVersion(candidate: String): String? {
    val match = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,5})$""").find(candidate) ?: return null
    val (major, minor, build) = match.destructured
    if (major.toInt() > 255 || minor.toInt() > 255 || build.toInt() > 65535) return null
    return "$major.$minor.$build"
}

val desktopPackageVersion: String =
    jpackageVersion(desktopDisplayVersion) ?: jpackageVersion(baseVersionFromApp) ?: "0.0.0"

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
    // Lyrics are fetched from LrcLib here, which is the same client the phone's provider chain
    // uses. That module is a plain JVM library, so the desktop can call it directly.
    implementation(project(":lyrics:lrclib"))
    // The second selectable lyrics provider; also a plain JVM library shared with the phone.
    implementation(project(":musixmatch"))
    // The word-synced providers: the same modules the phone's priority sweep queries, and plain
    // JVM libraries too, so the desktop picker can offer them without an Android dependency.
    implementation(project(":lyrics:betterlyrics"))
    implementation(project(":lyrics:unison"))
    implementation(project(":lyrics:youlyplus"))
    // :core is a plain kotlin("jvm") module, so everything in it is JVM-usable by construction:
    // it cannot reference android.* at all. That is where YouTube.player() and the n-param/PO-token
    // stream resolution already live.
    implementation(project(":core"))
    // vlcj pulls vlcj-natives transitively (4.12.1 -> natives 4.12.0); declaring natives
    // separately would pin a version that does not exist for every vlcj release.
    implementation(libs.vlcj)
    // The keyboard's media keys are a global registration in user32.dll; JNA is how the desktop
    // reaches it. Same major as the copy vlcj-natives already brings, so nothing is duplicated.
    implementation(libs.jna)
    // JmDNS for mDNS service discovery on Windows, where there is no NsdManager.
    implementation(libs.jmdns)
    // The downloader writes title/artist/album tags and cover art into the saved file. Same tagger
    // and version the phone's export path uses, so a file downloaded here reads the same there.
    implementation("com.github.RouHim:jaudiotagger:1.4.31")
    // jaudiotagger logs through slf4j and bundles no binding; without one it prints a startup
    // warning and drops every log line the tagger would have produced.
    implementation("org.slf4j:slf4j-jdk14:2.0.17")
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

/**
 * Smoke check that the Windows installer carries the build that was just compiled.
 *
 * An MSI once shipped a jar from before the last changes while `packageMsi` reported success, so
 * this goes through msiexec rather than trusting the build directory. `/a` is an administrative
 * install: it lays the files out exactly as the installer would, but in a scratch directory instead
 * of `%LOCALAPPDATA%`. That is deliberate — Windows refuses a normal install of the same version
 * while another copy is present (error 1638), and uninstalling the user's app to run a check is not
 * something a verification task should do.
 *
 * Two comparisons, each catching a different staleness: the extracted jar must hash-match the app
 * image the installer was built from, and a class inside it must byte-match the current compile,
 * which catches an image that was packaged before the latest source change.
 *
 * Both the MSI copy and the scratch tree live in the system temp directory: an administrative
 * install whose target was on a non-local drive produced no output and never returned.
 */
val verifyMsiInstall by
    tasks.registering {
        group = "verification"
        description = "Installs the packaged MSI into a scratch directory and checks its jar is the current build."

        dependsOn("packageMsi")

        onlyIf {
            val onWindows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
            if (!onWindows) logger.lifecycle("[msi] skipped: the installer is Windows-only")
            onWindows
        }

        doLast {
            fun sha256(file: File): String =
                MessageDigest.getInstance("SHA-256")
                    .digest(file.readBytes())
                    .joinToString("") { "%02x".format(it) }

            // `desktop-jvm-<version>.jar` is the Compose dependency and shares the prefix, so the
            // project jar is matched by its hashed file name instead.
            val projectJar = Regex("""desktop-[0-9a-f]{16,}\.jar${'$'}""")

            fun findJar(root: File): File? =
                root.walkTopDown().firstOrNull {
                    it.isFile && it.parentFile?.name == "app" && projectJar.matches(it.name)
                }

            val buildDir = layout.buildDirectory.get().asFile
            val msi =
                buildDir
                    .resolve("compose/binaries/main/msi")
                    .listFiles { it.isFile && it.extension.equals("msi", ignoreCase = true) }
                    ?.maxByOrNull { it.lastModified() }
                    ?: throw GradleException("[msi] no installer under build/compose/binaries/main/msi - run packageMsi first")

            val imageJar =
                findJar(buildDir.resolve("compose/binaries/main/app"))
                    ?: throw GradleException("[msi] no app-image jar to compare the installer against")

            val scratch = File(System.getProperty("java.io.tmpdir"), "archivetune-msi-smoke")
            scratch.deleteRecursively()
            scratch.mkdirs()
            val msiCopy = msi.copyTo(File(scratch, msi.name), overwrite = true)
            val extract = File(scratch, "extract")
            val log = File(scratch, "msiexec.log")

            val msiexec = File(System.getenv("SystemRoot") ?: "C:\\Windows", "System32\\msiexec.exe")
            val process =
                ProcessBuilder(
                    msiexec.absolutePath,
                    "/a",
                    msiCopy.absolutePath,
                    "/qn",
                    "TARGETDIR=${extract.absolutePath}",
                    "/l*v",
                    log.absolutePath,
                )
                    .redirectErrorStream(true)
                    .start()
            val finished = process.waitFor(5, TimeUnit.MINUTES)
            val output = process.inputStream.readBytes().decodeToString()
            if (!finished) {
                process.destroyForcibly()
                throw GradleException("[msi] msiexec /a did not finish within five minutes (log: $log)")
            }
            if (process.exitValue() != 0) {
                throw GradleException("[msi] msiexec /a failed (${process.exitValue()}): $output (log: $log)")
            }

            val installedJar =
                findJar(extract)
                    ?: throw GradleException("[msi] the installer laid out no app jar under $extract (log: $log)")

            val installedHash = sha256(installedJar)
            val imageHash = sha256(imageJar)
            if (installedHash != imageHash) {
                throw GradleException(
                    "[msi] ${installedJar.name} in the installer (${installedHash.take(12)}...) differs from " +
                        "the app image it was built from (${imageHash.take(12)}...) - repackage with packageMsi",
                )
            }

            val marker = "moe/rukamori/archivetune/desktop/MainKt.class"
            val compiled = buildDir.resolve("classes/kotlin/main/$marker")
            val zip = ZipFile(installedJar)
            try {
                val entry =
                    zip.getEntry(marker)
                        ?: throw GradleException("[msi] ${installedJar.name} has no $marker")
                if (!zip.getInputStream(entry).readBytes().contentEquals(compiled.readBytes())) {
                    throw GradleException(
                        "[msi] ${installedJar.name} was packaged before the current sources - rebuild and repackage",
                    )
                }
            } finally {
                zip.close()
            }

            logger.lifecycle(
                "[msi] ${msi.name} carries ${installedJar.name} (${installedHash.take(12)}...), " +
                    "matching the current build",
            )
            // The extracted tree is a few hundred megabytes; it is only worth keeping when the
            // check failed and someone wants to look inside it.
            scratch.deleteRecursively()
        }
    }

/**
 * Adds the quit-the-running-app custom action jpackage leaves out.
 *
 * Without it an uninstall while the app is open reports success and deletes nothing: Windows
 * Installer cannot remove the files the running JVM holds, and it does not fail the uninstall for
 * that. `installer/patch-msi.ps1` explains the two rows it inserts.
 */
val patchMsiQuitAction by
    tasks.registering {
        group = "distribution"
        description = "Adds the action that quits a running ArchiveTune before the uninstaller removes files."

        mustRunAfter("packageMsi")

        onlyIf {
            val onWindows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
            if (!onWindows) logger.lifecycle("[msi] skipped patching: the installer is Windows-only")
            onWindows
        }

        doLast {
            val msi =
                layout.buildDirectory
                    .get()
                    .asFile.resolve("compose/binaries/main/msi")
                    .listFiles { file -> file.isFile && file.extension.equals("msi", ignoreCase = true) }
                    ?.maxByOrNull { it.lastModified() }
                    ?: throw GradleException("[msi] no installer to patch - run packageMsi first")

            val powershell =
                File(System.getenv("SystemRoot") ?: "C:\\Windows", "System32\\WindowsPowerShell\\v1.0\\powershell.exe")
            val process =
                ProcessBuilder(
                    powershell.absolutePath,
                    "-NoProfile",
                    "-ExecutionPolicy",
                    "Bypass",
                    "-File",
                    project.file("installer/patch-msi.ps1").absolutePath,
                    "-Msi",
                    msi.absolutePath,
                )
                    .redirectErrorStream(true)
                    .start()
            val output = process.inputStream.readBytes().decodeToString()
            if (process.waitFor() != 0) {
                throw GradleException("[msi] patching failed (${process.exitValue()}): $output")
            }
            logger.lifecycle(output.trim())
        }
    }

// Both routes matter: `verifyMsiInstall` must smoke-test the patched package, and a plain
// `packageMsi` must not leave an unpatched installer behind for someone to ship.
tasks.matching { it.name == "packageMsi" }.configureEach { finalizedBy(patchMsiQuitAction) }
tasks.matching { it.name == "verifyMsiInstall" }.configureEach { dependsOn(patchMsiQuitAction) }

tasks.test {
    // Network-gated tests must be able to see the flag. A long-lived Gradle daemon keeps the
    // environment it was started with, so a shell variable set afterwards would be swallowed;
    // the system property is forwarded explicitly instead. `-DARCHIVETUNE_NETWORK_TESTS=1` on the
    // command line is the reliable form.
    System.getenv("ARCHIVETUNE_NETWORK_TESTS")?.let { environment("ARCHIVETUNE_NETWORK_TESTS", it) }
    System.getProperty("ARCHIVETUNE_NETWORK_TESTS")?.let { systemProperty("ARCHIVETUNE_NETWORK_TESTS", it) }
}
