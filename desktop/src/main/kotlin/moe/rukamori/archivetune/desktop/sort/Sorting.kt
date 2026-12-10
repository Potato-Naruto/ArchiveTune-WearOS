/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.sort

import moe.rukamori.archivetune.desktop.account.PlaylistSummary
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import java.util.Comparator

/**
 * The column a track list can be ordered by.
 *
 * The stored name is deliberately not `enum.name`: settings.json is user-editable and long-lived,
 * so the names here are the contract and a future rename of the enum must not lose the choice.
 */
enum class TrackSortKey(val storageKey: String) {
    Original("original"),
    Title("title"),
    Artist("artist"),
    Duration("duration"),
    DateAdded("date-added"),
    ;

    companion object {
        /** Unknown or missing storage values fall back to the library's own order. */
        fun fromStorage(raw: String?): TrackSortKey =
            entries.firstOrNull { it.storageKey == raw?.trim()?.lowercase() } ?: Original
    }
}

/** The column the playlist list can be ordered by. */
enum class PlaylistSortKey(val storageKey: String) {
    Original("original"),
    Title("title"),
    Author("author"),
    DateAdded("date-added"),
    ;

    companion object {
        /** Unknown or missing storage values fall back to the library's own order. */
        fun fromStorage(raw: String?): PlaylistSortKey =
            entries.firstOrNull { it.storageKey == raw?.trim()?.lowercase() } ?: Original
    }
}

/**
 * A sorted *copy*, except for [TrackSortKey.Original], which hands back the receiver itself.
 *
 * Sorting is presentation: callers keep the source list and must pass this result to both the
 * list they draw and the playback callback, or a sorted row would play a different track.
 */
fun List<TrackRef>.sortedFor(key: TrackSortKey, descending: Boolean = false): List<TrackRef> =
    when (key) {
        TrackSortKey.Original -> this
        TrackSortKey.Title -> sortedByText(descending) { it.title }
        TrackSortKey.Artist -> sortedByText(descending) { it.artist.ifBlank { null } }
        TrackSortKey.Duration -> sortedByDuration(descending)
        TrackSortKey.DateAdded -> sortedByAdditionOrder(descending)
    }

/** A sorted *copy*, except for [PlaylistSortKey.Original], which hands back the receiver itself. */
fun List<PlaylistSummary>.sortedFor(
    key: PlaylistSortKey,
    descending: Boolean = false,
): List<PlaylistSummary> =
    when (key) {
        PlaylistSortKey.Original -> this
        PlaylistSortKey.Title -> sortedByText(descending) { it.title }
        PlaylistSortKey.Author -> sortedByText(descending) { it.author?.ifBlank { null } }
        PlaylistSortKey.DateAdded -> sortedByAdded(descending)
    }

/**
 * First-seen order, with playlists that have no stamp last.
 *
 * The library endpoint returns no dates, so the desktop records when it first saw a playlist (see
 * `AccountController`). A playlist carried over from before that stamp existed is not "the oldest":
 * guessing zero would put the whole legacy library ahead of everything the user adds later.
 */
private fun List<PlaylistSummary>.sortedByAdded(descending: Boolean): List<PlaylistSummary> {
    val (known, unknown) = partition { it.addedAtMs > 0 }
    val comparator = compareBy<PlaylistSummary> { it.addedAtMs }
    return known.sortedWith(if (descending) comparator.reversed() else comparator) + unknown
}

/**
 * Case-insensitive text order, with rows that have no text always after the rows that do.
 *
 * The partition is what makes that hold in both directions: reversing the comparator would
 * otherwise move blanks to the top when descending. Both halves are sorted stably, so equal
 * keys (for example "Apple" and "apple") keep the order the library returned them in.
 */
private fun <T> List<T>.sortedByText(
    descending: Boolean,
    value: (T) -> String?,
): List<T> {
    val (known, unknown) = partition { !value(it).isNullOrBlank() }
    val comparator =
        Comparator<T> { left, right ->
            CASE_INSENSITIVE.compare(value(left).orEmpty(), value(right).orEmpty())
        }
    return known.sortedWith(if (descending) comparator.reversed() else comparator) + unknown
}

/**
 * Playlist order, reversed when descending.
 *
 * `TrackRef` carries no date, and a playlist page carries none either: YouTube Music lists entries
 * in the order it keeps them, which is the order they were added unless the user arranged the
 * playlist by hand. Sorting by a timestamp we do not have would be an invention shown as a fact,
 * so this column is that position read forwards (oldest first) or backwards (newest first).
 */
private fun List<TrackRef>.sortedByAdditionOrder(descending: Boolean): List<TrackRef> =
    if (descending) asReversed() else this

/**
 * Numeric duration order, with unknown durations (`0`, or anything negative) always last.
 *
 * A missing duration is not "the shortest track": a zero is what the library reports when it
 * never resolved one, so treating it as a value would make those rows lead every ascending list.
 */
private fun List<TrackRef>.sortedByDuration(descending: Boolean): List<TrackRef> {
    val (known, unknown) = partition { it.durationMs > 0 }
    val comparator = compareBy<TrackRef> { it.durationMs }
    return known.sortedWith(if (descending) comparator.reversed() else comparator) + unknown
}

private val CASE_INSENSITIVE: Comparator<String> = String.CASE_INSENSITIVE_ORDER
