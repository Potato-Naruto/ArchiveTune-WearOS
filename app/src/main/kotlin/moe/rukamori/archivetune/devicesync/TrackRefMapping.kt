/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata as WireMetadata
import java.util.Locale
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import moe.rukamori.archivetune.extensions.metadata
import moe.rukamori.archivetune.models.MediaMetadata

/**
 * The wire form of a queued item, or null when it has no identity to send.
 *
 * [durationMs] is an override, not a default: the player measuring its own timeline knows the
 * length in millis, while the tag only carries whole seconds. The receiving device has no timeline
 * of ours at all, so this is the only place the duration can come from.
 */
internal fun MediaItem.toWireTrack(durationMs: Long = 0L): TrackRef? =
    wireTrack(mediaId, metadata, mediaMetadata, durationMs)

/**
 * Split out of [toWireTrack] because media3 only builds a [MediaItem.LocalConfiguration] — and the
 * tag lives in it — once the item carries a URI. A JVM test cannot produce that URI, so the tag
 * path would be unreachable through the item alone.
 */
internal fun wireTrack(
    mediaId: String,
    tag: MediaMetadata?,
    wire: WireMetadata,
    durationMs: Long,
): TrackRef? {
    val id = mediaId.trim()
    if (id.isEmpty()) return null
    val millis = if (durationMs > 0L) durationMs else (tag?.duration ?: 0).toLong() * 1000L
    return TrackRef(
        id = id,
        title = (tag?.title ?: wire.title?.toString()).orEmpty().ifBlank { id },
        artist =
            tag?.artists
                ?.joinToString { it.name }
                .orEmpty()
                .ifEmpty { wire.artist?.toString() ?: wire.subtitle?.toString().orEmpty() },
        durationMs = millis.coerceAtLeast(0L),
        thumbnail = tag?.thumbnailUrl ?: wire.artworkUri?.toString(),
        album = tag?.album?.title?.takeIf { it.isNotBlank() } ?: wire.albumTitle?.toString()?.takeIf { it.isNotBlank() },
    )
}

/**
 * True when [id] names something only this phone can open, so a peer could never start it.
 *
 * Deliberately string-based rather than [moe.rukamori.archivetune.utils.isLocalMediaId]: that one
 * parses a Uri through the Android framework, and this decision is unit-tested on the JVM. A
 * scheme-less absolute path is included because songs imported from storage carry one as their id.
 */
internal fun isLocalOnlyId(id: String): Boolean {
    val trimmed = id.trim()
    if (trimmed.isEmpty()) return false
    val lower = trimmed.lowercase(Locale.US)
    if (lower.startsWith("content:") || lower.startsWith("file:") || lower.startsWith("android.resource:")) {
        return true
    }
    if (lower.startsWith("/") || lower.startsWith("//") || lower.startsWith("\\\\")) return true
    return trimmed.length >= 3 &&
        trimmed[0].isLetter() &&
        trimmed[1] == ':' &&
        (trimmed[2] == '\\' || trimmed[2] == '/')
}
