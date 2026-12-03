/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.player

/** Whether VLCJ has a native VLC it can actually load. */
sealed interface VlcAvailability {
    data object Ready : VlcAvailability

    /** [message] is written for the user, not for a log: no exception text, no stack trace. */
    data class Missing(val message: String) : VlcAvailability
}

/**
 * Decides whether VLC is usable before anything tries to construct a `MediaPlayerFactory`.
 *
 * `MediaPlayerFactory` throws when it cannot load `libvlc`, and that throw happens deep enough
 * that catching it later means the UI is already half-built. Checking first turns a first-launch
 * crash into a sentence naming what to install.
 *
 * A throwing [discover] is treated as "not found" rather than propagated: native discovery pokes
 * at the filesystem and the registry, and an exception there says nothing a user can act on —
 * its text stays out of [VlcAvailability.Missing.message] deliberately.
 */
fun checkVlc(
    discover: () -> Boolean,
    vlcHome: String?,
): VlcAvailability {
    val found = runCatching { discover() }.getOrDefault(false)
    if (found) return VlcAvailability.Ready

    val message =
        buildString {
            append("VLC could not be found, so ArchiveTune cannot play audio on this machine. ")
            append("Install 64-bit VLC from videolan.org, then restart ArchiveTune.")
            if (!vlcHome.isNullOrBlank()) {
                append(" VLC_HOME is set to ")
                append(vlcHome)
                append(", which does not point at a usable VLC installation.")
            }
        }
    return VlcAvailability.Missing(message)
}
