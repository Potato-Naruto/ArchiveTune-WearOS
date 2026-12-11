/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync

import android.os.Handler
import android.os.Looper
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
import timber.log.Timber
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Media3 half of [PlayerControl].
 *
 * [connectionProvider] is a provider, not a captured connection, because `PlayerConnection` is
 * built per Activity and disposed on stop — capturing one would keep driving a dead player
 * after the first background/foreground cycle.
 *
 * Every player touch is bounced onto the main thread and *waited for*. Media3 is thread-confined —
 * an off-thread `pause()` or `currentMediaItem` throws "Player is accessed on the wrong thread" —
 * and the Devices sync sockets run on `Dispatchers.IO`. Waiting (rather than posting) is what keeps
 * the transfer's ordering: the peer's queue must be applied before we ack, or the sender pauses on
 * a promise the receiver has not kept yet.
 */
class PlayerConnectionControl(
    private val connectionProvider: () -> PlayerConnection?,
    private val seekToPosition: (Long) -> Unit,
) : PlayerControl {
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun pause() {
        onMain { connectionProvider()?.player?.pause() }
    }

    override fun resume() {
        onMain { connectionProvider()?.player?.play() }
    }

    override fun skipNext() {
        onMain { connectionProvider()?.seekToNext() }
    }

    override fun skipPrevious() {
        onMain { connectionProvider()?.seekToPrevious() }
    }

    /** Goes through the repository so mid-crossfade seeks land in the song on screen. */
    override fun seekTo(positionMs: Long) {
        onMain { seekToPosition(positionMs.coerceAtLeast(0L)) }
    }

    override fun playQueue(
        tracks: List<TrackRef>,
        index: Int,
        positionMs: Long,
        title: String?,
    ) {
        onMain {
            val connection = connectionProvider() ?: return@onMain
            val items = tracks.map { it.toMediaItem() }
            if (items.isEmpty()) return@onMain
            // Applied as the peer's queue, never routed: sending it straight back over the wire
            // would hand the peer the list it just sent us.
            connection.playQueueLocally(
                ListQueue(
                    title = title,
                    items = items,
                    startIndex = index.coerceIn(items.indices),
                    position = positionMs.coerceAtLeast(0L),
                ),
            )
        }
    }

    /**
     * Splices rows into the queue without re-opening the song that is playing.
     *
     * Media3 keeps the current item playing and moves its index when items are added ahead of it,
     * which is what lets a remote "play next" land in order instead of restarting the track.
     */
    override fun insertIntoQueue(
        tracks: List<TrackRef>,
        index: Int,
    ) {
        if (tracks.isEmpty()) return
        onMain {
            val player = connectionProvider()?.player ?: return@onMain
            val size = player.mediaItemCount
            if (size == 0) return@onMain
            player.addMediaItems(index.coerceIn(0, size), tracks.map { it.toMediaItem() })
        }
    }

    override fun currentState(): DeviceState? =
        onMain {
            val player = connectionProvider()?.player
            if (player == null) {
                null
            } else {
                // The duration travels with the track so the controlling device can draw a
                // progress bar; the wire's state frame has no field of its own for it.
                DeviceState(
                    track =
                        player.currentMediaItem?.toWireTrack(
                            durationMs =
                                if (player.mediaItemCount == 0) 0L else player.windowDurationAt(player.currentMediaItemIndex),
                        ),
                    index = if (player.mediaItemCount == 0) -1 else player.currentMediaItemIndex,
                    positionMs = player.currentPosition.coerceAtLeast(0L),
                    playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED,
                    queueLength = player.mediaItemCount,
                )
            }
        }

    override fun currentQueue(): QueueSnapshot? =
        onMain {
            val player = connectionProvider()?.player
            if (player == null || player.mediaItemCount == 0) {
                null
            } else {
                // Refuse rather than compact: mapNotNull here would drop an unrepresentable item
                // and shift every index after it, so the peer would start on the wrong song at the
                // wrong offset. A visible "nothing to transfer" is recoverable; a wrong queue is not.
                val refs =
                    (0 until player.mediaItemCount).map { index ->
                        player.getMediaItemAt(index).toWireTrack(durationMs = player.windowDurationAt(index))
                    }
                if (refs.any { it == null }) {
                    null
                } else {
                    val queue = refs.filterNotNull()
                    QueueSnapshot(
                        queue = queue,
                        index = player.currentMediaItemIndex.coerceIn(queue.indices),
                        positionMs = player.currentPosition.coerceAtLeast(0L),
                        playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED,
                    )
                }
            }
        }

    /**
     * Runs [block] on the main thread and waits for it.
     *
     * A throw is logged and answered with null: at this point the connection is a remote control
     * for a player that may already be released, and a dead engine must read as "no state" rather
     * than take the app down from a socket's coroutine. Callers treat null as "nothing to report".
     */
    private fun <T> onMain(block: () -> T): T? {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        var result: T? = null
        val done = CountDownLatch(1)
        mainHandler.post {
            try {
                result = block()
            } catch (error: Throwable) {
                Timber.tag(TAG).w(error, "Player call failed on the main thread")
            } finally {
                done.countDown()
            }
        }
        // Bounded: if the main thread is itself waiting on us, the alternative is a permanent
        // freeze of the sync coroutine rather than one dropped reply.
        if (!done.await(PLAYER_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            Timber.tag(TAG).w("Player call did not finish within %d ms", PLAYER_CALL_TIMEOUT_MS)
            return null
        }
        return result
    }

    private fun Player.windowDurationAt(index: Int): Long =
        runCatching {
            currentTimeline
                .getWindow(index, Timeline.Window())
                .durationMs
        }.getOrDefault(0L)

    private fun TrackRef.toMediaItem(): MediaItem =
        MediaMetadata(
            id = id,
            title = title.ifBlank { id },
            artists = listOf(MediaMetadata.Artist(id = null, name = artist.ifBlank { "Unknown artist" })),
            duration = durationMs.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
            thumbnailUrl = thumbnail,
        ).toMediaItem()

    private companion object {
        const val TAG = "DeviceSyncControl"
        const val PLAYER_CALL_TIMEOUT_MS = 3_000L
    }
}
