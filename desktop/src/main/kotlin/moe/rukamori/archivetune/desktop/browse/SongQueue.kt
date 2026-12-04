/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.browse

import moe.rukamori.archivetune.devicesync.wire.TrackRef
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem

/**
 * Turns search results into a queue.
 *
 * Only songs are playable here. Albums, artists and playlists are *containers*: queueing one as if
 * it were a track would ask the player to resolve a browse id as a video id, which fails with a
 * confusing message rather than opening the album. Those are their own screens, not queue entries.
 */
fun List<YTItem>.toSongQueue(): List<TrackRef> = filterIsInstance<SongItem>().map { it.toTrackRef() }

fun SongItem.toTrackRef(): TrackRef =
    TrackRef(
        id = id,
        title = title,
        // A track can credit several artists; the wire has one string, so join rather than drop.
        artist = artists.joinToString(separator = ", ") { it.name },
        // SongItem.duration is whole seconds; the wire and the transport are milliseconds.
        durationMs = (duration ?: 0) * 1_000L,
        thumbnail = thumbnail,
    )
