/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import moe.rukamori.archivetune.devicesync.session.DeviceState
import moe.rukamori.archivetune.devicesync.session.PlayerControl
import moe.rukamori.archivetune.devicesync.session.QueueSnapshot
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.playback.PlayerConnection
import moe.rukamori.archivetune.playback.queues.ListQueue

/**
 * Media3 half of [PlayerControl].
 *
 * [connectionProvider] is a provider, not a captured connection, because `PlayerConnection` is
 * built per Activity and disposed on stop — capturing one would keep driving a dead player
 * after the first background/foreground cycle.
 */
class PlayerConnectionControl(
    private val connectionProvider: () -> PlayerConnection?,
    private val seekToPosition: (Long) -> Unit,
) : PlayerControl {
    override fun pause() {
        connectionProvider()?.player?.pause()
    }

    override fun resume() {
        connectionProvider()?.player?.play()
    }

    override fun skipNext() {
        connectionProvider()?.seekToNext()
    }

    override fun skipPrevious() {
        connectionProvider()?.seekToPrevious()
    }

    /** Goes through the repository so mid-crossfade seeks land in the song on screen. */
    override fun seekTo(positionMs: Long) {
        seekToPosition(positionMs.coerceAtLeast(0L))
    }

    override fun playQueue(
        tracks: List<TrackRef>,
        index: Int,
        positionMs: Long,
        title: String?,
    ) {
        val connection = connectionProvider() ?: return
        val items = tracks.map { it.toMediaItem() }
        if (items.isEmpty()) return
        connection.playQueue(
            ListQueue(
                title = title,
                items = items,
                startIndex = index.coerceIn(items.indices),
                position = positionMs.coerceAtLeast(0L),
            ),
        )
    }

    override fun currentState(): DeviceState? {
        val player = connectionProvider()?.player ?: return null
        val track = player.currentMediaItem?.toTrackRef()
        return DeviceState(
            track = track,
            index = if (player.mediaItemCount == 0) -1 else player.currentMediaItemIndex,
            positionMs = player.currentPosition.coerceAtLeast(0L),
            playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED,
            queueLength = player.mediaItemCount,
        )
    }

    override fun currentQueue(): QueueSnapshot? {
        val player = connectionProvider()?.player ?: return null
        if (player.mediaItemCount == 0) return null
        // Refuse rather than compact: mapNotNull here would drop an unrepresentable item and
        // shift every index after it, so the peer would start on the wrong song at the wrong
        // offset. A visible "nothing to transfer" is recoverable; a silently wrong queue is not.
        val refs =
            (0 until player.mediaItemCount).map { index ->
                player.getMediaItemAt(index).toTrackRef(withDuration = player.windowDurationAt(index))
            }
        if (refs.any { it == null }) return null
        val queue = refs.filterNotNull()
        return QueueSnapshot(
            queue = queue,
            index = player.currentMediaItemIndex.coerceIn(queue.indices),
            positionMs = player.currentPosition.coerceAtLeast(0L),
            playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED,
        )
    }

    private fun Player.windowDurationAt(index: Int): Long =
        runCatching {
            currentTimeline
                .getWindow(index, Timeline.Window())
                .durationMs
        }.getOrDefault(0L)

    private fun MediaItem.toTrackRef(withDuration: Long = 0L): TrackRef? {
        if (mediaId.isBlank()) return null
        val metadata = mediaMetadata
        return TrackRef(
            id = mediaId,
            title = metadata.title?.toString().orEmpty().ifBlank { mediaId },
            artist = metadata.artist?.toString() ?: metadata.subtitle?.toString().orEmpty(),
            durationMs = withDuration.coerceAtLeast(0L),
            thumbnail = metadata.artworkUri?.toString(),
            // The album *title*, not a local database id: the receiving device has no such row,
            // and an id that resolves to nothing would be worse than no album at all.
            album = metadata.albumTitle?.toString()?.takeIf { it.isNotBlank() },
        )
    }

    private fun TrackRef.toMediaItem(): MediaItem =
        MediaMetadata(
            id = id,
            title = title.ifBlank { id },
            artists = listOf(MediaMetadata.Artist(id = null, name = artist.ifBlank { "Unknown artist" })),
            duration = durationMs.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
            thumbnailUrl = thumbnail,
        ).toMediaItem()
}
