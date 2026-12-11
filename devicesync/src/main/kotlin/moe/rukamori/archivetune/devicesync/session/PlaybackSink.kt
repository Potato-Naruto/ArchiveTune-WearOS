/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.session

import kotlinx.coroutines.flow.Flow
import moe.rukamori.archivetune.devicesync.wire.TrackRef

/**
 * What a device is currently playing, in the same shape as a wire `state` frame.
 *
 * [track] is null when nothing is loaded; [index] is -1 in that case so the "idle" state is
 * unambiguous on the wire (it is also one of the golden vectors).
 */
data class DeviceState(
    val track: TrackRef?,
    val index: Int,
    val positionMs: Long,
    val playing: Boolean,
    val queueLength: Int,
)

/**
 * The narrow playback surface a remote peer is allowed to touch. Each platform adapts its own
 * engine to this; the desktop maps it onto its mpv controller, Android onto `PlayerConnection`
 * plus `ImmersivePlayerRepository`.
 *
 * Deliberately no volume and no row-level surgery beyond [insert]: no deleting a single row, no
 * remote reordering, nothing that quietly rewrites a shuffle. A peer may replace the whole queue —
 * an edit made on the device the user is looking at — and [play] already is that operation, keeping
 * the current track where it survived the edit. An addition is [insert], which leaves the playing
 * stream open. Transfer, the five transport actions, [insert] and the whole-list replace are the
 * contract (see the spec's non-goals).
 */
interface PlaybackSink {
    /**
     * Replace the whole queue and start at [positionMs] of `queue[index]`.
     *
     * Whole-queue replacement rather than "append then skip" so a transfer is one atomic
     * operation: a half-applied transfer leaves the device playing the wrong track at the
     * wrong offset, which is worse than refusing the transfer.
     */
    suspend fun play(
        track: TrackRef,
        positionMs: Long,
        queue: List<TrackRef>,
        index: Int,
    )

    /**
     * Splice [tracks] into the loaded queue at [index], leaving playback and position untouched.
     *
     * [play] remains the operation for a new list; this is only for an edit that adds rows, where
     * rebuilding the queue would be heard as a pause in the song that is playing.
     */
    suspend fun insert(
        tracks: List<TrackRef>,
        index: Int,
    )

    suspend fun pause()

    suspend fun resume()

    suspend fun skipNext()

    suspend fun skipPrevious()

    suspend fun seekTo(positionMs: Long)

    /** Local playback changes, so the owner can push `state` frames to the active peer. */
    fun state(): Flow<DeviceState>
}
