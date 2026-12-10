/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync

import moe.rukamori.archivetune.devicesync.wire.TrackRef

/**
 * Where an edit made on the controlling device lands in the mirrored queue.
 *
 * "Play next" goes straight behind the row that is playing and "add to queue" to the end, which
 * is the order the local player uses. The index is clamped because the mirror and the player can
 * be one heartbeat apart: a skip may already have shortened the list this edit was built on.
 */
internal fun mergeQueueEdit(
    current: List<TrackRef>,
    tracks: List<TrackRef>,
    currentIndex: Int,
    playNext: Boolean,
): List<TrackRef> {
    if (tracks.isEmpty()) return current
    val at = if (playNext) (currentIndex + 1).coerceIn(0, current.size) else current.size
    return current.toMutableList().apply { addAll(at, tracks) }
}

/**
 * Drops the rows a removal on the controlling device named.
 *
 * Matched by id rather than by index: the mirror can be a heartbeat behind the list the user is
 * looking at, and an index taken from that list would remove the wrong row. Rows the mirror does
 * not have leave it untouched, so a stale removal is a no-op instead of a surprise deletion.
 */
internal fun mergeQueueRemoval(
    current: List<TrackRef>,
    ids: Set<String>,
): List<TrackRef> = if (ids.isEmpty()) current else current.filterNot { it.id in ids }

/**
 * Moves [movedId] to just before [beforeId], or to the end when that row is gone.
 *
 * The player's drag reports a destination index, which the mirror may not share; anchoring on the
 * row that ends up behind the dragged one is what survives a mirror that is a beat out of date.
 */
internal fun mergeQueueMove(
    current: List<TrackRef>,
    movedId: String,
    beforeId: String?,
): List<TrackRef> {
    val from = current.indexOfFirst { it.id == movedId }
    if (from < 0) return current
    val rest = current.toMutableList().apply { removeAt(from) }
    val at =
        beforeId
            ?.let { id -> rest.indexOfFirst { it.id == id } }
            ?.takeIf { it >= 0 }
            ?: rest.size
    return rest.apply { add(at, current[from]) }
}
