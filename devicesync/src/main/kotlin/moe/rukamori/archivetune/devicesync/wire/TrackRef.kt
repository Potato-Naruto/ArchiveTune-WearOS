/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.wire

import kotlinx.serialization.Serializable

/**
 * The only track representation that crosses the wire. Each side rebuilds its own media
 * objects from this — an Android `MediaItem` and a desktop `Track` are never shared.
 */
@Serializable
data class TrackRef(
    val id: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val thumbnail: String? = null,
    val album: String? = null,
) {
    fun normalized(): TrackRef =
        copy(
            id = sanitizeWireString(id),
            title = sanitizeWireString(title),
            artist = sanitizeWireString(artist),
            thumbnail = thumbnail?.let(::sanitizeWireString),
            album = album?.let(::sanitizeWireString),
        )
}
