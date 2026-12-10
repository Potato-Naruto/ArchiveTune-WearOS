/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.player

import java.nio.file.Files
import java.nio.file.Path

/**
 * A libvlc that travelled with the app, rather than one the user installed separately.
 *
 * jpackage sets `jpackage.app-path` to the launcher's own exe, and Compose puts
 * `appResourcesRootDir` beside it under `app/resources`. So a packaged install can be entirely
 * self-contained: no VLC on the machine, no PATH edit, no registry key.
 *
 * Only the packaged app can have one. A development run has no `jpackage.app-path` and keeps
 * using the installed VLC, so `:desktop:run` stays fast instead of copying 180 MB per build.
 */
internal object BundledVlc {
    /** The directory holding a bundled `libvlc.dll`, or null when this is not a packaged install. */
    fun locate(): Path? = locate(System.getProperty("jpackage.app-path"))

    /**
     * The lookup, with the launcher path passed in so it can be tested without jpackage.
     *
     * Both candidate layouts are checked because only one of them is documented and the cost of
     * accepting the other is a single `exists` call: `app/resources/vlc` is where `appResourcesRootDir`
     * lands today, and `app/vlc` is the obvious alternative if the plugin ever changes that.
     */
    internal fun locate(launcherPath: String?): Path? {
        if (launcherPath.isNullOrBlank()) return null
        // A path that cannot be parsed is not a reason to fail startup: the caller falls back to
        // the installed-VLC discovery, which is exactly the behaviour of a development run.
        val imageRoot =
            runCatching { Path.of(launcherPath).toAbsolutePath().parent }.getOrNull() ?: return null

        val candidates =
            listOf(
                imageRoot.resolve("app").resolve("resources").resolve("vlc"),
                imageRoot.resolve("app").resolve("vlc"),
            )
        return candidates.firstOrNull { directory ->
            // The plugin directory is part of the check rather than an afterthought: libvlc loads
            // and then plays silence without its demuxers, which is harder to diagnose than
            // "not found".
            Files.isRegularFile(directory.resolve("libvlc.dll")) &&
                Files.isDirectory(directory.resolve("plugins"))
        }
    }
}
